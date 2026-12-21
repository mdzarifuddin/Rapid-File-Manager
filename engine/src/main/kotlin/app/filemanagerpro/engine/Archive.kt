package app.filemanagerpro.engine

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.nio.file.Path

/** One file or folder in an archive. [name] is what the archive says and must not be trusted. */
class ArchiveItem(
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val modified: Long,
    /** Why this item can't be extracted, or null when it can. */
    val problem: String? = null,
)

/** An archive that is open for reading. */
interface OpenArchive : Closeable {
    val items: List<ArchiveItem>
    val needsPassword: Boolean

    /** Must be called in the order of [items]: solid archives can only be read forwards. */
    @Throws(IOException::class)
    fun open(item: ArchiveItem): InputStream
}

fun interface ArchiveFormat {
    @Throws(IOException::class)
    fun open(archive: Path, password: String?): OpenArchive
}

object ArchiveNames {
    /** Longest first, so that "a.tar.gz" loses both parts. */
    private val ENDINGS = listOf(".tar.gz", ".tar.bz2", ".tar.xz", ".tar.zst", ".tgz", ".tbz2", ".txz", ".tar", ".rar", ".7z", ".zip")

    fun isArchive(name: String) = ENDINGS.any { name.endsWith(it, ignoreCase = true) }

    fun isZip(name: String) = name.endsWith(".zip", ignoreCase = true)

    /** "photos.tar.gz" becomes "photos". */
    fun stem(name: String): String {
        val ending = ENDINGS.firstOrNull { name.endsWith(it, ignoreCase = true) } ?: return name.substringBeforeLast('.')
        return name.dropLast(ending.length).ifEmpty { name }
    }
}
