package app.filemanagerpro.engine

import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

data class FileEntry(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val modified: Long,
) {
    val isHidden: Boolean get() = name.startsWith(".")
    val extension: String get() = if (isDirectory) "" else name.substringAfterLast('.', "").lowercase()
}

enum class SortKey { NAME, DATE, SIZE, TYPE }

data class SortOrder(val key: SortKey = SortKey.NAME, val descending: Boolean = false)

object Listing {
    /** Reads one folder. Files that disappear or can't be read while listing are left out. */
    @Throws(IOException::class)
    fun list(dir: Path, showHidden: Boolean): List<FileEntry> {
        val out = ArrayList<FileEntry>()
        try {
            Files.newDirectoryStream(dir).use { stream ->
                for (p in stream) {
                    val name = p.fileName.toString()
                    if (name.startsWith(INTERNAL_PREFIX) || (!showHidden && name.startsWith("."))) continue
                    entry(p)?.let(out::add)
                }
            }
        } catch (e: DirectoryIteratorException) {
            throw e.cause ?: IOException("The storage couldn't be read")
        }
        return out
    }

    fun entry(p: Path): FileEntry? = try {
        val a = Files.readAttributes(p, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        FileEntry(
            path = p.toString(),
            name = p.fileName.toString(),
            isDirectory = a.isDirectory,
            size = if (a.isDirectory) 0 else a.size(),
            modified = a.lastModifiedTime().toMillis(),
        )
    } catch (_: IOException) {
        null
    }

    /** Folders always come first; ties fall back to the name. */
    fun sort(items: List<FileEntry>, order: SortOrder): List<FileEntry> {
        val byName = Comparator<FileEntry> { a, b -> NaturalOrder.compare(a.name, b.name) }
        val primary: Comparator<FileEntry> = when (order.key) {
            SortKey.NAME -> byName
            SortKey.DATE -> compareBy { it.modified }
            SortKey.SIZE -> compareBy { it.size }
            SortKey.TYPE -> compareBy { it.extension }
        }
        val directed = if (order.descending) primary.reversed() else primary
        return items.sortedWith(compareByDescending<FileEntry> { it.isDirectory }.then(directed).then(byName))
    }
}

/** Orders "file2" before "file10", ignoring case. */
object NaturalOrder : Comparator<String> {
    private fun digit(c: Char) = c in '0'..'9'

    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            if (digit(a[i]) && digit(b[j])) {
                while (i < a.length && a[i] == '0') i++
                while (j < b.length && b[j] == '0') j++
                val si = i
                val sj = j
                while (i < a.length && digit(a[i])) i++
                while (j < b.length && digit(b[j])) j++
                if (i - si != j - sj) return (i - si) - (j - sj)
                for (k in 0 until i - si) {
                    val d = a[si + k] - b[sj + k]
                    if (d != 0) return d
                }
            } else {
                val d = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
                if (d != 0) return d
                i++
                j++
            }
        }
        val rest = (a.length - i) - (b.length - j)
        return if (rest != 0) rest else a.compareTo(b)
    }
}
