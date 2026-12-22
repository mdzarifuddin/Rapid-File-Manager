package app.filemanagerpro.engine

import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.DirectoryIteratorException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.util.UUID
import java.util.zip.CRC32

class FileOps(private val journal: TempJournal, private val io: DeviceIo = DeviceIo()) {

    fun copy(sources: List<Path>, destDir: Path, job: Job): OpResult = transfer(sources, destDir, job, move = false)

    fun move(sources: List<Path>, destDir: Path, job: Job): OpResult = transfer(sources, destDir, job, move = true)

    /** Deletes for good. Links are removed, never followed. */
    fun delete(targets: List<Path>, job: Job): OpResult = Run(job).guarded {
        total = targets.size
        for (t in targets) {
            report(t)
            if (deleteTree(t)) done++
        }
    }

    @Throws(IOException::class)
    fun rename(source: Path, newName: String): Path {
        Names.problem(newName)?.let { throw IOException(it) }
        if (source.fileName.toString() == newName) return source
        val target = source.resolveSibling(newName)
        if (!Files.exists(target, NOFOLLOW_LINKS)) {
            io.rename(source, target)
            return target
        }
        if (!Files.isSameFile(source, target)) throw IOException("$newName already exists")
        // Phone storage ignores case, so "a.txt" -> "A.txt" finds itself. Go through a temporary name.
        val temp = source.resolveSibling(INTERNAL_PREFIX + UUID.randomUUID())
        io.rename(source, temp)
        try {
            io.rename(temp, target)
        } catch (e: IOException) {
            io.rename(temp, source)
            throw e
        }
        return target
    }

    @Throws(IOException::class)
    fun createFolder(dir: Path, name: String): Path = create(dir, name) { Files.createDirectory(it) }

    @Throws(IOException::class)
    fun createFile(dir: Path, name: String): Path = create(dir, name) { Files.createFile(it) }

    private fun create(dir: Path, name: String, make: (Path) -> Path): Path {
        Names.problem(name)?.let { throw IOException(it) }
        val p = dir.resolve(name)
        if (Files.exists(p, NOFOLLOW_LINKS)) throw IOException("$name already exists")
        return make(p)
    }

    private fun transfer(sources: List<Path>, destDir: Path, job: Job, move: Boolean): OpResult = Run(job).guarded {
        val dest = destDir.toRealPath()
        val valid = sources.filter { src ->
            attempt(src) {
                if (!Files.exists(src, NOFOLLOW_LINKS)) throw NoSuchFileException(src.toString())
                if (Files.isDirectory(src, NOFOLLOW_LINKS) && dest.startsWith(src.toRealPath())) {
                    throw IOException("A folder can't be placed inside itself")
                }
            }
        }
        // Same-drive moves are renames: do those first, so only real copying needs scanning and space.
        total = valid.size
        val remaining = if (move) valid.filterNot { quickMove(it, dest) } else valid
        total = done
        for (src in remaining) scan(src)
        if (!move && bytesTotal > io.usableSpace(dest)) throw NoSpaceException()
        for (src in remaining) transferNode(src, dest, move)
    }

    private inner class Run(val job: Job) {
        var done = 0
        var skipped = 0
        var total = 0
        var bytesDone = 0L
        var bytesTotal = 0L
        val failures = ArrayList<Failure>()
        val outputs = ArrayList<String>()

        fun guarded(body: Run.() -> Unit): OpResult {
            var cancelled = false
            try {
                body()
            } catch (_: CancelledException) {
                cancelled = true
            } catch (e: IOException) {
                failures.add(Failure("", describe(e)))
            }
            return OpResult(done, skipped, failures, cancelled, outputs)
        }

        fun report(p: Path) {
            job.check()
            job.onProgress(Progress(done, total, bytesDone, bytesTotal, p.fileName?.toString().orEmpty()))
        }

        /** Runs one step; a failure is recorded against [p] and the rest continues. A full drive stops everything. */
        fun attempt(p: Path, step: () -> Unit): Boolean = try {
            step()
            true
        } catch (e: NoSpaceException) {
            throw e
        } catch (e: IOException) {
            failures.add(Failure(p.toString(), describe(e)))
            false
        } catch (_: SecurityException) {
            failures.add(Failure(p.toString(), NO_ACCESS))
            false
        }

        fun scan(p: Path) {
            job.check()
            if (Files.isDirectory(p, NOFOLLOW_LINKS)) {
                // Unreadable folders are reported by the copy itself, not twice.
                val list = runCatching { Files.newDirectoryStream(p).use { it.toList() } }.getOrDefault(emptyList())
                for (c in list) scan(c)
            } else {
                total++
                Listing.entry(p)?.let { bytesTotal += it.size }
            }
        }

        /** Returns true when [src] needs no further work, whether it was moved or failed. */
        fun quickMove(src: Path, dest: Path): Boolean {
            report(src)
            val target = dest.resolve(src.fileName)
            if (Files.exists(target, NOFOLLOW_LINKS)) return false
            var handled = true
            attempt(src) {
                try {
                    io.rename(src, target)
                    outputs.add(target.toString())
                    done++
                } catch (_: AtomicMoveNotSupportedException) {
                    handled = false
                }
            }
            return handled
        }

        /** Returns true when nothing of [src] was left behind by a skip or failure. */
        fun transferNode(src: Path, destDir: Path, move: Boolean): Boolean {
            report(src)
            var complete = false
            attempt(src) {
                if (Files.isSymbolicLink(src)) throw IOException("Links can't be copied")
                complete = place(src, destDir, move)
            }
            return complete
        }

        private fun place(src: Path, destDir: Path, move: Boolean): Boolean {
            val isDir = Files.isDirectory(src, NOFOLLOW_LINKS)
            val name = src.fileName.toString()
            var target = destDir.resolve(name)
            var replace = false
            if (Files.exists(target, NOFOLLOW_LINKS)) {
                val targetIsDir = Files.isDirectory(target, NOFOLLOW_LINKS)
                if (Files.isSameFile(src, target)) {
                    if (move) return true
                    target = Names.free(destDir, name, isDir)
                } else if (isDir && targetIsDir) {
                    return transferChildren(src, target, move)
                } else {
                    val a = Listing.entry(src) ?: throw NoSuchFileException(src.toString())
                    val b = Listing.entry(target) ?: throw IOException("The existing file can't be read")
                    val choice = job.onConflict(Conflict(a, b))
                    job.check()
                    if (choice == ConflictChoice.SKIP) {
                        skipped++
                        return false
                    }
                    // A file never replaces a folder or the reverse: that would silently delete a whole tree.
                    replace = choice == ConflictChoice.REPLACE && !isDir && !targetIsDir
                    if (!replace) target = Names.free(destDir, name, isDir)
                }
            }
            if (move) {
                try {
                    io.rename(src, target)
                    outputs.add(target.toString())
                    done++
                    return true
                } catch (_: AtomicMoveNotSupportedException) {
                    // Different drive: copy, verify, then delete.
                }
            }
            if (isDir) {
                Files.createDirectory(target)
                return transferChildren(src, target, move)
            }
            copyFile(src, target, replace, move)
            done++
            return true
        }

        private fun transferChildren(src: Path, target: Path, move: Boolean): Boolean {
            val modified = Files.getLastModifiedTime(src)
            val list = children(src) ?: return false
            var all = true
            for (c in list) if (!transferNode(c, target, move)) all = false
            runCatching { Files.setLastModifiedTime(target, modified) }
            if (move && all) {
                try {
                    Files.delete(src)
                } catch (_: DirectoryNotEmptyException) {
                    // Something was added meanwhile. Keep it.
                }
            }
            return all
        }

        private fun copyFile(src: Path, target: Path, replace: Boolean, move: Boolean) {
            val before = Listing.entry(src) ?: throw NoSuchFileException(src.toString())
            if (before.size > io.usableSpace(target.parent)) throw NoSpaceException()
            val startBytes = bytesDone
            val temp = target.resolveSibling(INTERNAL_PREFIX + UUID.randomUUID() + PART_SUFFIX)
            journal.add(temp)
            try {
                val crc = CRC32()
                var written = 0L
                val buffer = ByteArray(before.size.coerceIn(MIN_BUFFER, MAX_BUFFER).toInt())
                Files.newInputStream(src).use { input ->
                    io.openOutput(temp).use { output ->
                        while (true) {
                            job.check()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            if (move) crc.update(buffer, 0, n)
                            written += n
                            bytesDone += n
                            report(src)
                        }
                        // Either the original or the file being replaced is about to go, so the copy must really be on the drive.
                        if (move || replace) output.fd.sync()
                    }
                }
                if (Files.size(temp) != written) throw IOException("The copy is incomplete")
                if (move) {
                    val now = Listing.entry(src)
                    if (now == null || now != before || written != before.size) {
                        throw IOException("The file changed while it was being moved")
                    }
                    if (checksum(temp, buffer) != crc.value) throw IOException("The copy doesn't match the original")
                }
                runCatching { Files.setLastModifiedTime(temp, Files.getLastModifiedTime(src)) }
                val takenMeanwhile = !replace && Files.exists(target, NOFOLLOW_LINKS)
                val final = if (takenMeanwhile) Names.free(target.parent, target.fileName.toString(), false) else target
                io.rename(temp, final)
                outputs.add(final.toString())
            } catch (e: IOException) {
                bytesDone = startBytes
                throw if (isFull(e)) NoSpaceException() else e
            } finally {
                runCatching { Files.deleteIfExists(temp) }
                journal.remove(temp)
            }
            if (move) Files.delete(src)
        }

        private fun checksum(p: Path, buffer: ByteArray): Long {
            val crc = CRC32()
            Files.newInputStream(p).use { input ->
                while (true) {
                    job.check()
                    val n = input.read(buffer)
                    if (n < 0) break
                    crc.update(buffer, 0, n)
                }
            }
            return crc.value
        }

        fun deleteTree(p: Path): Boolean {
            job.check()
            var ok = true
            if (Files.isDirectory(p, NOFOLLOW_LINKS)) {
                for (c in children(p) ?: return false) if (!deleteTree(c)) ok = false
            }
            return ok && attempt(p) { Files.delete(p) }
        }

        private fun children(dir: Path): List<Path>? {
            var out: List<Path>? = null
            attempt(dir) {
                try {
                    out = Files.newDirectoryStream(dir).use { it.toList() }
                } catch (e: DirectoryIteratorException) {
                    throw e.cause ?: IOException("The storage couldn't be read")
                }
            }
            return out
        }
    }

    companion object {
        private const val MIN_BUFFER = 8L * 1024
        private const val MAX_BUFFER = 1024L * 1024
        private const val NO_ACCESS = "Android doesn't allow access here"

        private fun isFull(e: IOException): Boolean {
            val m = e.message.orEmpty()
            return e is NoSpaceException || "ENOSPC" in m || "No space left" in m || "not enough space" in m
        }

        fun describe(e: IOException): String = when {
            isFull(e) -> "Not enough free space"
            e is NoSuchFileException -> "The file is no longer there"
            e is AccessDeniedException -> NO_ACCESS
            e is AtomicMoveNotSupportedException -> "This can't be done between these two places"
            e is FileAlreadyExistsException -> "A file with this name already exists"
            else -> e.message ?: "The storage couldn't be read or written"
        }
    }
}
