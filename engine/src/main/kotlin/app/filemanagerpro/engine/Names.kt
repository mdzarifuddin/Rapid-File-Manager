package app.filemanagerpro.engine

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/** Names starting with this belong to the app and never show up in listings. */
const val INTERNAL_PREFIX = ".fmp-"

object Names {
    private const val MAX_BYTES = 255
    private const val FORBIDDEN = "/\\:*?\"<>|"

    /** Returns what is wrong with a name in plain words, or null when it is fine. */
    fun problem(name: String): String? = when {
        name.isBlank() -> "Enter a name"
        name == "." || name == ".." -> "This name is reserved"
        name.startsWith(INTERNAL_PREFIX) -> "This name is reserved"
        name.any { it in FORBIDDEN || it.code < 32 } -> "Names can't contain $FORBIDDEN"
        name.toByteArray().size > MAX_BYTES -> "This name is too long"
        else -> null
    }

    /** "photo.jpg" becomes "photo (1).jpg", or the next free number. */
    fun free(dir: Path, name: String, isDirectory: Boolean): Path {
        val dot = if (isDirectory) -1 else name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 1
        while (true) {
            val suffix = " (${n++})$ext"
            val p = dir.resolve(trimToBytes(stem, MAX_BYTES - suffix.toByteArray().size) + suffix)
            if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) return p
        }
    }

    private fun trimToBytes(s: String, max: Int): String {
        var t = s
        while (t.isNotEmpty() && t.toByteArray().size > max) {
            t = t.dropLast(if (t.length > 1 && t.last().isLowSurrogate()) 2 else 1)
        }
        return t
    }
}
