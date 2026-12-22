package app.filemanagerpro.engine

import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.exception.ZipException
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.FileHeader
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.EncryptionMethod
import java.io.IOException
import java.io.InputStream
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.UUID

/** What a ZIP holds. Paths inside use "/" and never start or end with it. */
class ZipContents(private val files: Map<String, FileEntry>, val needsPassword: Boolean) {
    val fileCount: Int get() = files.values.count { !it.isDirectory }

    /** The files and folders directly inside [folder], folders first. Empty means the top level. */
    fun list(folder: String): List<FileEntry> {
        val prefix = if (folder.isEmpty()) "" else "$folder/"
        val out = LinkedHashMap<String, FileEntry>()
        for ((path, entry) in files) {
            if (!path.startsWith(prefix) || path.length == prefix.length) continue
            val name = path.substring(prefix.length).substringBefore('/')
            // Many ZIPs never mention their folders, only the files in them.
            val isDirect = prefix.length + name.length == path.length
            if (isDirect) out[name] = entry else out.getOrPut(name) { FileEntry(prefix + name, name, true, 0, 0) }
        }
        return out.values.sortedWith(compareByDescending<FileEntry> { it.isDirectory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }
}

/** Reads ZIP itself and everything else through [others]; writes ZIP only. */
class Zip(private val journal: TempJournal, private val io: DeviceIo = DeviceIo(), private val others: ArchiveFormat? = null) {

    @Throws(IOException::class)
    fun read(archive: Path): ZipContents = opened(archive, null) { zip ->
        val files = LinkedHashMap<String, FileEntry>()
        for (h in zip.items) {
            val path = safePath(h.name) ?: continue
            files[path] = FileEntry(path, path.substringAfterLast('/'), h.isDirectory, h.size, h.modified)
        }
        ZipContents(files, zip.needsPassword)
    }

    /**
     * Extracts everything, or just the file [only], into [dir]; with [newFolder] into a new folder of that name.
     * Each file is written under a temporary name and appears only when it is complete and its checksum is right.
     */
    fun extract(archive: Path, dir: Path, job: Job, password: String? = null, newFolder: String? = null, only: String? = null): OpResult {
        val outputs = ArrayList<String>()
        val failures = ArrayList<Failure>()
        val created = ArrayList<Path>()
        var done = 0
        var skipped = 0
        var cancelled = false
        try {
            opened(archive, password) { zip ->
                val headers = zip.items.filter { only == null || safePath(it.name) == only }
                val total = headers.sumOf { it.size }
                if (total > io.usableSpace(dir)) throw NoSpaceException()
                val base = newFolder?.let { name ->
                    Names.problem(name)?.let { throw IOException(it) }
                    val wanted = dir.resolve(name)
                    (if (Files.exists(wanted, NOFOLLOW_LINKS)) Names.free(dir, name, true) else wanted).also { makeFolders(it, created) }
                } ?: dir
                var bytes = 0L
                for ((i, h) in headers.withIndex()) {
                    val path = safePath(h.name)
                    val name = path?.substringAfterLast('/') ?: h.name
                    fun report() {
                        job.check()
                        job.onProgress(Progress(i, headers.size, bytes, total, name))
                    }
                    report()
                    if (path == null) {
                        failures.add(Failure(h.name, "Skipped: its name points outside the folder"))
                        continue
                    }
                    if (h.problem != null) {
                        failures.add(Failure(path, h.problem))
                        continue
                    }
                    try {
                        var target = if (only != null) base.resolve(name) else base.resolve(path)
                        if (h.isDirectory) {
                            makeFolders(target, created)
                            continue
                        }
                        makeFolders(target.parent, created)
                        var replace = false
                        if (Files.exists(target, NOFOLLOW_LINKS)) {
                            val existing = Listing.entry(target) ?: throw IOException("The existing file can't be read")
                            val choice = job.onConflict(Conflict(FileEntry(path, name, false, h.size, h.modified), existing))
                            job.check()
                            if (choice == ConflictChoice.SKIP) {
                                skipped++
                                continue
                            }
                            replace = choice == ConflictChoice.REPLACE && !existing.isDirectory
                            if (!replace) target = Names.free(target.parent, name, false)
                        }
                        val start = bytes
                        try {
                            outputs.add(write(zip, h, target, replace) { bytes += it; report() }.toString())
                            done++
                        } finally {
                            bytes = start + h.size
                        }
                    } catch (e: IOException) {
                        // These would fail in the same way for every other file.
                        if (e is NoSpaceException || e is WrongPasswordException) throw e
                        failures.add(Failure(path, FileOps.describe(e)))
                    }
                }
            }
        } catch (_: CancelledException) {
            cancelled = true
        } catch (e: IOException) {
            failures.add(Failure("", FileOps.describe(e)))
        }
        // Don't leave empty folders behind when nothing could be extracted.
        if (done == 0 && (cancelled || failures.isNotEmpty())) for (d in created.asReversed()) runCatching { Files.delete(d) }
        return OpResult(done, skipped, failures, cancelled, outputs)
    }

    private fun write(zip: OpenArchive, h: ArchiveItem, target: Path, replace: Boolean, onBytes: (Int) -> Unit): Path = temporary(target.parent) { temp ->
        var written = 0L
        try {
            zip.open(h).use { input ->
                io.openOutput(temp).use { output ->
                    val buffer = ByteArray(BUFFER)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        written += n
                        // A file made to unpack into far more than it claims must not fill the phone.
                        if (written > h.size) throw IOException("The archive is damaged")
                        output.write(buffer, 0, n)
                        onBytes(n)
                    }
                    // Replacing a file: the old one is gone after the rename, so the new one must be complete on the drive.
                    if (replace && Files.exists(target, NOFOLLOW_LINKS)) output.fd.sync()
                }
            }
        } catch (e: IOException) {
            throw readable(e, zip.needsPassword)
        }
        if (written != h.size) throw IOException("The archive is damaged")
        runCatching { Files.setLastModifiedTime(temp, FileTime.fromMillis(h.modified)) }
        val final = if (!replace && Files.exists(target, NOFOLLOW_LINKS)) Names.free(target.parent, target.fileName.toString(), false) else target
        io.rename(temp, final)
        final
    }

    /** Packs [sources] into a new ZIP called [name] in [dir]. An existing file is never replaced. */
    fun compress(sources: List<Path>, dir: Path, name: String, job: Job, password: String? = null): OpResult {
        val failures = ArrayList<Failure>()
        val found = ArrayList<Pair<Path, String>>()
        var total = 0L

        fun scan(p: Path, inside: String) {
            job.check()
            val entry = Listing.entry(p)
            when {
                entry == null || Files.isSymbolicLink(p) -> failures.add(Failure(p.toString(), "This file can't be read"))
                !entry.isDirectory -> {
                    found.add(p to inside)
                    total += entry.size
                }
                else -> {
                    found.add(p to "$inside/")
                    val children = try {
                        Files.newDirectoryStream(p).use { it.toList() }
                    } catch (_: IOException) {
                        null
                    } catch (_: DirectoryIteratorException) {
                        null
                    }
                    if (children == null) failures.add(Failure(p.toString(), "This folder can't be read"))
                    children?.filterNot { it.fileName.toString().startsWith(INTERNAL_PREFIX) }?.forEach { scan(it, "$inside/${it.fileName}") }
                }
            }
        }

        var done = 0
        try {
            Names.problem(name)?.let { throw IOException(it) }
            for (s in sources) scan(s, s.fileName.toString())
            val fileCount = found.count { !it.second.endsWith("/") }
            var bytes = 0L
            val target = temporary(dir) { temp ->
                ZipOutputStream(io.openOutput(temp), password?.toCharArray()).use { out ->
                    val buffer = ByteArray(BUFFER)
                    for ((p, inside) in found) {
                        fun report() {
                            job.check()
                            job.onProgress(Progress(done, fileCount, bytes, total, p.fileName.toString()))
                        }
                        report()
                        val isFolder = inside.endsWith("/")
                        val size = if (isFolder) 0L else Files.size(p)
                        val how = ZipParameters().apply {
                            fileNameInZip = inside
                            lastModifiedFileTime = Files.getLastModifiedTime(p).toMillis()
                            // Photos, videos and archives don't get smaller; packing them again only costs time and battery.
                            // The fastest level rather than "stored": some programs can't read stored files written in one pass.
                            compressionLevel = if (inside.substringAfterLast('.').lowercase() in PACKED) CompressionLevel.FASTEST else CompressionLevel.NORMAL
                            entrySize = size
                            if (password != null && !isFolder) {
                                isEncryptFiles = true
                                encryptionMethod = EncryptionMethod.AES
                                aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                            }
                        }
                        if (isFolder) {
                            out.putNextEntry(how)
                            out.closeEntry()
                            continue
                        }
                        // Opened first: an unreadable file is reported and left out instead of ending up empty in the ZIP.
                        val input = try {
                            Files.newInputStream(p)
                        } catch (e: IOException) {
                            failures.add(Failure(p.toString(), FileOps.describe(e)))
                            continue
                        }
                        input.use {
                            out.putNextEntry(how)
                            var written = 0L
                            while (true) {
                                val n = it.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                written += n
                                bytes += n
                                report()
                            }
                            if (written != size) throw IOException("${p.fileName} changed while it was being read")
                            out.closeEntry()
                        }
                        done++
                    }
                }
                val wanted = dir.resolve(name)
                val final = if (Files.exists(wanted, NOFOLLOW_LINKS)) Names.free(dir, name, false) else wanted
                io.rename(temp, final)
                final
            }
            return OpResult(done, 0, failures, false, listOf(target.toString()))
        } catch (_: CancelledException) {
            return OpResult(0, 0, failures, true)
        } catch (e: IOException) {
            return OpResult(0, 0, failures + Failure("", FileOps.describe(e)), false)
        }
    }

    private fun <T> temporary(dir: Path, use: (Path) -> T): T {
        val temp = dir.resolve(INTERNAL_PREFIX + UUID.randomUUID() + PART_SUFFIX)
        journal.add(temp)
        try {
            return use(temp)
        } finally {
            runCatching { Files.deleteIfExists(temp) }
            journal.remove(temp)
        }
    }

    private fun makeFolders(dir: Path, created: MutableList<Path>) {
        if (Files.isDirectory(dir)) return
        dir.parent?.let { makeFolders(it, created) }
        Files.createDirectory(dir)
        created.add(dir)
    }

    private fun <T> opened(archive: Path, password: String?, use: (OpenArchive) -> T): T {
        if (!Files.isReadable(archive)) throw IOException("This file can't be read")
        val name = archive.fileName.toString()
        val format = if (others == null || ArchiveNames.isZip(name) || !ArchiveNames.isArchive(name)) ArchiveFormat(::OpenZip) else others
        return try {
            format.open(archive, password).use(use)
        } catch (e: ZipException) {
            throw readable(e, false)
        }
    }

    private class OpenZip(archive: Path, password: String?) : OpenArchive {
        private val zip = ZipFile(archive.toFile(), password?.toCharArray())
        private val headers: Map<ArchiveItem, FileHeader> = zip.fileHeaders.associateByTo(LinkedHashMap()) {
            ArchiveItem(it.fileName, it.isDirectory, it.uncompressedSize.coerceAtLeast(0), it.lastModifiedTimeEpoch)
        }
        override val items = headers.keys.toList()
        override val needsPassword: Boolean = zip.isEncrypted
        override fun open(item: ArchiveItem): InputStream = zip.getInputStream(headers.getValue(item))
        override fun close() = zip.close()
    }

    private fun readable(e: IOException, encrypted: Boolean): IOException = when {
        e is ZipException && e.type == ZipException.Type.WRONG_PASSWORD -> WrongPasswordException()
        // Older ZIP encryption can't always tell a wrong password from damaged data.
        e is ZipException && encrypted -> IOException("Wrong password, or the ZIP is damaged")
        e is ZipException && e.type == ZipException.Type.UNSUPPORTED_ENCRYPTION -> IOException("This kind of protection isn't supported")
        e is ZipException -> IOException("The ZIP is damaged or uses a format that isn't supported")
        else -> e
    }

    companion object {
        private const val BUFFER = 256 * 1024
        private val PACKED = setOf(
            "jpg", "jpeg", "png", "webp", "heic", "gif", "mp4", "mkv", "mov", "3gp", "webm", "mp3", "m4a", "aac", "ogg", "opus",
            "zip", "rar", "7z", "gz", "xz", "apk", "docx", "xlsx", "pptx", "epub",
        )

        /** The path inside the ZIP in a form that is safe to create, or null when it tries to leave the folder. */
        internal fun safePath(raw: String): String? {
            val parts = raw.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
            if (parts.isEmpty() || ".." in parts) return null
            val clean = parts.map { part -> part.map { if (it in ":*?\"<>|" || it.code < 32) '_' else it }.joinToString("") }
            return if (clean.any { Names.problem(it) != null }) null else clean.joinToString("/")
        }
    }
}

class WrongPasswordException : IOException("Wrong password")
