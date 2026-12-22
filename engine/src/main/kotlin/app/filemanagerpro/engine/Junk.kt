package app.filemanagerpro.engine

import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.stream.Collectors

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

    /**
     * [onProgress] gets the folders looked at so far and the bytes found; it is called from several threads.
     * The folders at the top of each drive are scanned side by side, which is several times faster on flash storage.
     */
    fun scan(roots: List<Path>, onProgress: (folders: Int, found: Long) -> Unit = { _, _ -> }, keepGoing: () -> Boolean): JunkReport {
        val temporary = ConcurrentLinkedQueue<FileEntry>()
        val empty = ConcurrentLinkedQueue<FileEntry>()
        val installers = ConcurrentLinkedQueue<FileEntry>()
        val folders = AtomicInteger()
        val found = AtomicLong()
        fun junk(into: ConcurrentLinkedQueue<FileEntry>, entry: FileEntry) {
            into.add(entry)
            onProgress(folders.get(), found.addAndGet(entry.size))
        }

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
            if (folders.incrementAndGet() % PROGRESS_EVERY == 0) onProgress(folders.get(), found.get())
            var allEmpty = true
            val emptyHere = ArrayList<FileEntry>()
            val subfolders = ArrayList<Pair<Path, FileEntry>>()
            for (p in children) {
                if (!keepGoing()) return false
                val entry = Listing.entry(p)
                // "Android" belongs to the apps, and hidden folders are often markers that apps rely on.
                if (entry == null || (entry.isDirectory && (entry.isHidden || (depth == 0 && entry.name == "Android")))) {
                    allEmpty = false
                    continue
                }
                if (entry.isDirectory) {
                    subfolders.add(p to entry)
                } else {
                    allEmpty = false
                    if (entry.extension == "apk") { if (isOld(entry)) junk(installers, entry) } else if (isTemporary(entry)) junk(temporary, entry)
                }
            }
            val emptyBelow = if (depth == 0 && subfolders.size > 1) {
                pool.submit<List<Boolean>> { subfolders.parallelStream().map { visit(it.first, 1) }.collect(Collectors.toList()) }.get()
            } else {
                subfolders.map { visit(it.first, depth + 1) }
            }
            for ((i, sub) in subfolders.withIndex()) {
                if (emptyBelow[i] && isOld(sub.second)) emptyHere.add(sub.second) else allEmpty = false
            }
            // Report the topmost empty folder only. Top-level folders such as Music stay even when empty.
            if (!allEmpty || depth == 0) empty.addAll(if (depth == 0) emptyHere.flatMap(::keepTopLevel) else emptyHere)
            return allEmpty
        }
        for (root in roots) visit(root, 0)
        onProgress(folders.get(), found.get())
        val byPath = compareBy<FileEntry> { it.path }
        return JunkReport(temporary.sortedWith(byPath), empty.sortedWith(byPath), installers.sortedWith(byPath))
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
        const val PROGRESS_EVERY = 25
        /** Four at a time: more only makes the storage seek back and forth. */
        val pool = ForkJoinPool(4)
        val TEMPORARY = setOf("tmp", "temp", "log", "dmp", "crdownload")
        val LEFTOVERS = setOf("thumbs.db", ".ds_store", "desktop.ini")
    }
}
