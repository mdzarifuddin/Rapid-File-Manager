package app.filemanagerpro.engine

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.Paths
import java.util.UUID

/** Text read for editing, with what is needed to write it back the way it was stored. */
class LoadedText(val text: String, val source: FileEntry, internal val charset: Charset, internal val mark: ByteArray, internal val windowsLines: Boolean)

class ChangedMeanwhileException : IOException("Another app changed this file")

class TextFile(private val journal: TempJournal, private val io: DeviceIo = DeviceIo()) {

    /** Refuses anything it couldn't write back without damage. */
    @Throws(IOException::class)
    fun load(path: Path): LoadedText {
        val entry = Listing.entry(path) ?: throw IOException("This file can't be read")
        // Saving swaps in a new file, which would replace the link instead of changing what it points to.
        if (Files.isSymbolicLink(path)) throw IOException("This is a link to another file. Open that file to edit it")
        if (entry.size > MAX_BYTES) throw IOException("This file is too large to edit here")
        val bytes = Files.readAllBytes(path)
        val (charset, mark) = MARKS.firstOrNull { (_, m) -> bytes.size >= m.size && m.indices.all { bytes[it] == m[it] } }
            ?: (StandardCharsets.UTF_8 to ByteArray(0))
        val raw = try {
            charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, mark.size, bytes.size - mark.size)).toString()
        } catch (_: CharacterCodingException) {
            throw IOException("This file isn't plain text in a format that can be edited safely")
        }
        if ('\u0000' in raw) throw IOException("This isn't a text file")
        val lines = raw.count { it == '\n' }
        val windows = lines > 0 && raw.windowed(2).count { it == "\r\n" } == lines && raw.count { it == '\r' } == lines
        return LoadedText(if (windows) raw.replace("\r\n", "\n") else raw, entry, charset, mark, windows)
    }

    /** Writes a complete new file first and then swaps it in, so a crash or full storage can't leave half a file. */
    @Throws(IOException::class)
    fun save(loaded: LoadedText, text: String, asCopy: Boolean = false): LoadedText {
        val path = Paths.get(loaded.source.path)
        if (!asCopy && Listing.entry(path) != loaded.source) throw ChangedMeanwhileException()
        val target = if (asCopy || Files.exists(path, NOFOLLOW_LINKS).not()) Names.free(path.parent, path.fileName.toString(), false) else path
        val bytes = loaded.mark + (if (loaded.windowsLines) text.replace("\n", "\r\n") else text).toByteArray(loaded.charset)
        if (bytes.size > io.usableSpace(path.parent)) throw NoSpaceException()
        val temp = path.resolveSibling(INTERNAL_PREFIX + UUID.randomUUID() + PART_SUFFIX)
        journal.add(temp)
        try {
            io.openOutput(temp).use {
                it.write(bytes, 0, bytes.size)
                it.fd.sync()
            }
            if (Files.size(temp) != bytes.size.toLong()) throw IOException("The file couldn't be written completely")
            io.rename(temp, target)
        } finally {
            runCatching { Files.deleteIfExists(temp) }
            journal.remove(temp)
        }
        return LoadedText(text, Listing.entry(target) ?: throw IOException("This file can't be read"), loaded.charset, loaded.mark, loaded.windowsLines)
    }

    companion object {
        const val MAX_BYTES = 512 * 1024L
        private val MARKS = listOf(
            StandardCharsets.UTF_8 to byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()),
            StandardCharsets.UTF_16LE to byteArrayOf(0xFF.toByte(), 0xFE.toByte()),
            StandardCharsets.UTF_16BE to byteArrayOf(0xFE.toByte(), 0xFF.toByte()),
        )
    }
}
