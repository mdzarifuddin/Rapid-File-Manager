package app.filemanagerpro.engine

import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.Path

enum class Kind(vararg val extensions: String) {
    IMAGE("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif", "svg"),
    VIDEO("mp4", "mkv", "webm", "3gp", "mov", "avi"),
    AUDIO("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "amr"),
    PDF("pdf"),
    DOCUMENT("doc", "docx", "odt", "rtf", "txt", "md", "epub", "mobi"),
    SHEET("xls", "xlsx", "csv", "ods"),
    SLIDES("ppt", "pptx", "odp"),
    ARCHIVE("zip", "rar", "7z", "tar", "gz"),
    APK("apk", "apks", "xapk"),

    /** Only for folders: photos together with videos, and no clear main kind. */
    MEDIA,
    MIXED;

    companion object {
        private val byExtension = entries.flatMap { k -> k.extensions.map { it to k } }.toMap()

        fun of(extension: String): Kind? = byExtension[extension]
    }
}

/** [kind] is null when nothing recognisable is inside. [count] stops at [FolderInfo.MOST]. */
data class FolderInfo(val count: Int, val kind: Kind?) {
    companion object {
        const val MOST = 5000
        private const val SUBFOLDERS = 4

        /** Reads names only, never the files, so it stays quick. Returns null when the folder can't be read. */
        fun read(dir: Path, showHidden: Boolean): FolderInfo? {
            val found = HashMap<Kind, Int>()
            val unknown = ArrayList<Path>()
            val count = tally(dir, showHidden, found, unknown) ?: return null
            // A folder of folders is described by what the first few of them hold.
            if (found.isEmpty()) for (p in unknown.take(SUBFOLDERS)) if (Files.isDirectory(p)) tally(p, showHidden, found, null)
            return FolderInfo(count, main(found))
        }

        private fun tally(dir: Path, showHidden: Boolean, found: MutableMap<Kind, Int>, unknown: MutableList<Path>?): Int? {
            var count = 0
            try {
                Files.newDirectoryStream(dir).use { stream ->
                    for (p in stream) {
                        val name = p.fileName.toString()
                        if (name.startsWith(INTERNAL_PREFIX) || (!showHidden && name.startsWith("."))) continue
                        val kind = Kind.of(name.substringAfterLast('.', "").lowercase())
                        if (kind != null) found.merge(kind, 1, Int::plus) else if (unknown != null && unknown.size < SUBFOLDERS) unknown.add(p)
                        if (++count >= MOST) break
                    }
                }
            } catch (_: IOException) {
                return null
            } catch (_: DirectoryIteratorException) {
                return null
            } catch (_: SecurityException) {
                return null
            }
            return count
        }

        private fun main(found: Map<Kind, Int>): Kind? {
            val half = found.values.sum() / 2
            val top = found.maxByOrNull { it.value } ?: return null
            fun together(vararg kinds: Kind) = kinds.sumOf { found[it] ?: 0 } > half
            return when {
                top.value > half -> top.key
                together(Kind.IMAGE, Kind.VIDEO) -> Kind.MEDIA
                together(Kind.PDF, Kind.DOCUMENT, Kind.SHEET, Kind.SLIDES) -> Kind.DOCUMENT
                else -> Kind.MIXED
            }
        }
    }
}
