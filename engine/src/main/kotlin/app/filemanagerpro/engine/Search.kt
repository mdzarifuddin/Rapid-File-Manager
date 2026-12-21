package app.filemanagerpro.engine

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

object Search {
    /**
     * Finds files and folders whose name contains [query], ignoring case. Nearby folders come first.
     * [onFound] gets each match; [keepGoing] is asked before every item, so a search stops at once.
     * Unreadable folders are skipped and links are not followed.
     */
    fun run(roots: List<Path>, query: String, showHidden: Boolean, keepGoing: () -> Boolean, onFound: (FileEntry) -> Unit) {
        val folders = ArrayDeque(roots)
        while (folders.isNotEmpty()) {
            val dir = folders.removeFirst()
            try {
                Files.newDirectoryStream(dir).use { stream ->
                    for (p in stream) {
                        if (!keepGoing()) return
                        val name = p.fileName.toString()
                        if (name.startsWith(INTERNAL_PREFIX) || (!showHidden && name.startsWith("."))) continue
                        val entry = Listing.entry(p) ?: continue
                        if (entry.isDirectory) folders.addLast(p)
                        if (name.contains(query, ignoreCase = true)) onFound(entry)
                    }
                }
            } catch (_: IOException) {
                // No access, or the folder just disappeared.
            } catch (_: java.nio.file.DirectoryIteratorException) {
                // The drive was removed while reading.
            } catch (_: SecurityException) {
            }
        }
    }
}
