package app.filemanagerpro

import app.filemanagerpro.engine.ArchiveFormat
import app.filemanagerpro.engine.ArchiveItem
import app.filemanagerpro.engine.OpenArchive
import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.file.Path

/** RAR, 7z and TAR, read with libarchive. These formats are only ever read, never written. */
object OtherArchives : ArchiveFormat {
    override fun open(archive: Path, password: String?): OpenArchive = Opened(archive)

    private class Opened(private val path: Path) : OpenArchive {
        override val needsPassword = false
        override val items: List<ArchiveItem>

        /** Where reading has got to. A second pass over the file, started with the first extracted item. */
        private var reader = 0L
        private var next = 0

        init {
            val handle = start()
            items = try {
                readable {
                    val found = ArrayList<ArchiveItem>()
                    while (true) {
                        val entry = Archive.readNextHeader(handle)
                        if (entry == 0L) break
                        found.add(describe(entry))
                    }
                    if (Archive.readHasEncryptedEntries(handle) > 0) throw IOException(PROTECTED)
                    found
                }
            } finally {
                Archive.free(handle)
            }
        }

        private fun start(): Long {
            val handle = Archive.readNew()
            try {
                Archive.setCharset(handle, "UTF-8".toByteArray())
                Archive.readSupportFilterAll(handle)
                // Only what the app offers to open. Every further format would be more code facing unknown files.
                Archive.readSupportFormatRar(handle)
                Archive.readSupportFormatRar5(handle)
                Archive.readSupportFormat7zip(handle)
                Archive.readSupportFormatTar(handle)
                readable { Archive.readOpenFileName(handle, path.toString().toByteArray(), BLOCK) }
            } catch (e: IOException) {
                Archive.free(handle)
                throw e
            }
            return handle
        }

        private fun describe(entry: Long): ArchiveItem {
            val type = ArchiveEntry.filetype(entry)
            val name = ArchiveEntry.pathnameUtf8(entry) ?: ArchiveEntry.pathname(entry)?.toString(Charsets.UTF_8).orEmpty()
            val isFolder = type == ArchiveEntry.AE_IFDIR
            return ArchiveItem(
                name = name,
                isDirectory = isFolder,
                size = if (isFolder) 0 else ArchiveEntry.size(entry).coerceAtLeast(0),
                modified = ArchiveEntry.mtime(entry) * 1000,
                problem = when {
                    isFolder -> null
                    ArchiveEntry.isDataEncrypted(entry) -> PROTECTED
                    type != ArchiveEntry.AE_IFREG -> "Links inside archives aren't extracted"
                    !ArchiveEntry.sizeIsSet(entry) -> "The archive doesn't say how large this file is"
                    else -> null
                },
            )
        }

        override fun open(item: ArchiveItem): InputStream {
            val wanted = items.indexOf(item)
            if (reader == 0L || wanted < next) {
                close()
                reader = start()
            }
            readable {
                while (next <= wanted) {
                    if (Archive.readNextHeader(reader) == 0L) throw IOException("The archive is damaged")
                    next++
                }
            }
            return Data(reader)
        }

        override fun close() {
            if (reader != 0L) Archive.free(reader)
            reader = 0
            next = 0
        }
    }

    private class Data(private val handle: Long) : InputStream() {
        private val buffer = ByteBuffer.allocateDirect(256 * 1024).apply { limit(0) }

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (!buffer.hasRemaining()) {
                buffer.clear()
                readable { Archive.readData(handle, buffer) }
                buffer.flip()
                if (!buffer.hasRemaining()) return -1
            }
            val n = minOf(len, buffer.remaining())
            buffer.get(b, off, n)
            return n
        }
    }

    private const val BLOCK = 64L * 1024
    private const val PROTECTED = "Password-protected RAR and 7z files can't be opened here"

    private inline fun <T> readable(step: () -> T): T = try {
        step()
    } catch (e: ArchiveException) {
        val reason = e.message.orEmpty()
        throw IOException(
            when {
                "ncrypt" in reason || "assphrase" in reason -> PROTECTED
                "olume" in reason || "multi" in reason -> "Archives split into several parts can't be opened here"
                else -> "The archive is damaged or uses a format that isn't supported"
            },
            e,
        )
    }
}
