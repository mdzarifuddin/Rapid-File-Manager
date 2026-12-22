package app.filemanagerpro.engine

import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.security.MessageDigest

/** Files with exactly the same contents, the oldest first. */
data class DuplicateGroup(val files: List<FileEntry>) {
    val size: Long get() = files.first().size
    val wasted: Long get() = size * (files.size - 1)
}

/** Finds copies by contents, never by name. Only files of equal size are ever read. */
class Duplicates(private val bin: RecycleBin) {

    fun scan(roots: List<Path>, keepGoing: () -> Boolean, onProgress: (Int, Int) -> Unit = { _, _ -> }): List<DuplicateGroup> {
        val bySize = HashMap<Long, MutableList<FileEntry>>()
        for (root in roots) collect(root, true, keepGoing, bySize)
        val suspects = bySize.values.filter { it.size > 1 }
        val total = suspects.sumOf { it.size }
        var checked = 0
        val groups = ArrayList<DuplicateGroup>()
        for (sameSize in suspects) {
            // The start of a file already tells most apart, so few files are read to the end.
            val sameStart = sameSize.groupBy { digest(it, HEAD, keepGoing) }.filterKeys { it != null }.values.filter { it.size > 1 }
            for (group in sameStart) {
                val equal = if (group.first().size <= HEAD) listOf(group)
                else group.groupBy { digest(it, Long.MAX_VALUE, keepGoing) }.filterKeys { it != null }.values.filter { it.size > 1 }
                equal.mapTo(groups) { same -> DuplicateGroup(same.sortedWith(compareBy({ it.modified }, { it.path.length }, { it.path }))) }
            }
            if (!keepGoing()) return emptyList()
            checked += sameSize.size
            onProgress(checked, total)
        }
        return groups.sortedByDescending { it.wasted }
    }

    private fun collect(dir: Path, isRoot: Boolean, keepGoing: () -> Boolean, into: MutableMap<Long, MutableList<FileEntry>>) {
        val children = try {
            Files.newDirectoryStream(dir).use { it.toList() }
        } catch (_: IOException) {
            return
        } catch (_: DirectoryIteratorException) {
            return
        } catch (_: SecurityException) {
            return
        }
        for (p in children) {
            if (!keepGoing()) return
            val e = Listing.entry(p) ?: continue
            // Hidden files and "Android" belong to apps, which may need every copy.
            if (e.isHidden || (isRoot && e.name == "Android") || Files.isSymbolicLink(p)) continue
            if (e.isDirectory) collect(p, false, keepGoing, into) else if (e.size > 0) into.getOrPut(e.size) { ArrayList(1) }.add(e)
        }
    }

    private fun digest(e: FileEntry, limit: Long, keepGoing: () -> Boolean): String? = try {
        val sha = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(Paths.get(e.path)).use { input ->
            val buffer = ByteArray(minOf(limit, BUFFER).toInt())
            var left = limit
            while (left > 0 && keepGoing()) {
                val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                if (n < 0) break
                sha.update(buffer, 0, n)
                left -= n
            }
        }
        if (keepGoing()) sha.digest().joinToString("") { "%02x".format(it) } else null
    } catch (_: IOException) {
        null
    }

    /** Moves the ticked copies to the recycle bin, but only while an unticked copy is still there unchanged. */
    fun remove(groups: List<DuplicateGroup>, ticked: Set<String>, job: Job): OpResult {
        val go = ArrayList<Path>()
        val kept = ArrayList<Failure>()
        for (g in groups) {
            val (out, stay) = g.files.partition { it.path in ticked }
            if (out.isEmpty()) continue
            val stayed = stay.filter { Listing.entry(Paths.get(it.path)) == it }.map { Paths.get(it.path) }
            for (f in out) {
                // The same file can be reached twice, through a link or two overlapping folders. It is not its own copy.
                val other = stayed.any { s -> runCatching { !Files.isSameFile(s, Paths.get(f.path)) }.getOrDefault(false) }
                if (!other) kept.add(Failure(f.path, "Kept: no other copy is left"))
                else if (Listing.entry(Paths.get(f.path)) != f) kept.add(Failure(f.path, "Kept: it changed since the scan"))
                else go.add(Paths.get(f.path))
            }
        }
        val result = bin.put(go, job)
        return result.copy(failures = kept + result.failures, outputs = go.map { it.toString() })
    }

    private companion object {
        const val HEAD = 64L * 1024
        const val BUFFER = 512L * 1024
    }
}
