package app.filemanagerpro.engine

import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.Paths

data class JunkReport(
    val temporary: List<FileEntry>,
    val emptyFolders: List<FileEntry>,
    val installers: List<FileEntry>,
)

/**
 * Finds files that are safe to offer for cleaning. It only looks; nothing is deleted without the user's tick.
 * Deliberately narrow: documents, media and anything recently changed are never listed as junk.
 */
class Junk(private val now: () -> Long = System::currentTimeMillis) {

    fun scan(roots: List<Path>, keepGoing: () -> Boolean): JunkReport {
        val temporary = ArrayList<FileEntry>()
        val empty = ArrayList<FileEntry>()
        val installers = ArrayList<FileEntry>()

        /** Returns true when [dir] holds no files at any depth. */
        fun visit(dir: Path, depth: Int): Boolean {
            val children = try {
                Files.newDirectoryStream(dir).use { it.toList() }
            } catch (_: IOException) {
                return false
            } catch (_: DirectoryIteratorException) {
                return false
            } catch (_: SecurityException) {
                return false
            }
            var allEmpty = true
            val emptyHere = ArrayList<FileEntry>()
            for (p in children) {
                if (!keepGoing()) return false
                val entry = Listing.entry(p)
                // "Android" belongs to the apps, and hidden folders are often markers that apps rely on.
                if (entry == null || (entry.isDirectory && (entry.isHidden || (depth == 0 && entry.name == "Android")))) {
                    allEmpty = false
                    continue
                }
                if (entry.isDirectory) {
                    if (visit(p, depth + 1) && isOld(entry)) emptyHere.add(entry) else allEmpty = false
                } else {
                    allEmpty = false
                    if (entry.extension == "apk") { if (isOld(entry)) installers.add(entry) } else if (isTemporary(entry)) temporary.add(entry)
                }
            }
            // Report the topmost empty folder only. Top-level folders such as Music stay even when empty.
            if (!allEmpty || depth == 0) empty.addAll(if (depth == 0) emptyHere.flatMap(::keepTopLevel) else emptyHere)
            return allEmpty
        }
        for (root in roots) visit(root, 0)
        return JunkReport(temporary, empty, installers)
    }

    private fun keepTopLevel(folder: FileEntry): List<FileEntry> = try {
        Listing.list(Paths.get(folder.path), showHidden = true)
    } catch (_: IOException) {
        emptyList()
    }

    private fun isTemporary(e: FileEntry) = isOld(e) && (e.extension in TEMPORARY || e.name.lowercase() in LEFTOVERS)

    /** Something changed in the last day may still be in use. */
    private fun isOld(e: FileEntry) = now() - e.modified > DAY_MS

    /** Removes folders only while they are still empty, so a file added since the scan is never lost. */
    fun removeEmpty(folders: List<Path>, job: Job): OpResult {
        var done = 0
        val failures = ArrayList<Failure>()
        for ((i, f) in folders.withIndex()) {
            if (job.isCancelled) return OpResult(done, 0, failures, true)
            job.onProgress(Progress(i, folders.size, currentName = f.fileName.toString()))
            try {
                removeIfEmpty(f)
                done++
            } catch (_: DirectoryNotEmptyException) {
                failures.add(Failure(f.toString(), "The folder is no longer empty"))
            } catch (e: IOException) {
                failures.add(Failure(f.toString(), FileOps.describe(e)))
            }
        }
        return OpResult(done, 0, failures, false)
    }

    private fun removeIfEmpty(dir: Path) {
        val children = Files.newDirectoryStream(dir).use { it.toList() }
        if (children.any { !Files.isDirectory(it, NOFOLLOW_LINKS) }) throw DirectoryNotEmptyException(dir.toString())
        children.forEach(::removeIfEmpty)
        Files.delete(dir)
    }

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
        val TEMPORARY = setOf("tmp", "temp", "log", "dmp", "crdownload")
        val LEFTOVERS = setOf("thumbs.db", ".ds_store", "desktop.ini")
    }
}
