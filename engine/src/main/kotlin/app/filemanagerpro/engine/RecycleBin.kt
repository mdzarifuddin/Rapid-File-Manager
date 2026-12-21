package app.filemanagerpro.engine

import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Properties
import java.util.UUID

data class BinItem(
    val id: String,
    val root: String,
    val originalPath: String,
    val deletedAt: Long,
    val entry: FileEntry,
)

/**
 * One bin per drive, stored on that drive, so deleting is a rename and never copies data.
 * Layout: root/.fmp-bin/id/info and root/.fmp-bin/id/item/original-name
 */
class RecycleBin(
    private val ops: FileOps,
    private val io: DeviceIo = DeviceIo(),
    private val roots: () -> List<Path>,
) {
    fun put(targets: List<Path>, job: Job): OpResult = each(targets, job, { it.toString() }, ::putOne)

    /** Puts items back where they were. If the name was taken meanwhile, the restored one gets a number. */
    fun restore(items: List<BinItem>, job: Job): OpResult {
        val outputs = ArrayList<String>()
        val result = each(items, job, { it.originalPath }) { item ->
            val original = Paths.get(item.originalPath)
            Files.createDirectories(original.parent)
            val taken = Files.exists(original, NOFOLLOW_LINKS)
            val target = if (taken) Names.free(original.parent, original.fileName.toString(), item.entry.isDirectory) else original
            io.rename(Paths.get(item.entry.path), target)
            outputs.add(target.toString())
            removeSlot(item)
        }
        return result.copy(outputs = outputs)
    }

    fun deleteForever(items: List<BinItem>, job: Job): OpResult {
        val result = ops.delete(items.map { Paths.get(it.entry.path) }, job)
        for (item in items) if (!Files.exists(Paths.get(item.entry.path), NOFOLLOW_LINKS)) removeSlot(item)
        return result
    }

    fun list(): List<BinItem> {
        val out = ArrayList<BinItem>()
        for (root in roots()) {
            val bin = root.resolve(BIN)
            if (!Files.isDirectory(bin)) continue
            val slots = runCatching { Files.newDirectoryStream(bin).use { it.toList() } }.getOrDefault(emptyList())
            for (slot in slots) read(root, slot)?.let(out::add)
        }
        return out.sortedByDescending { it.deletedAt }
    }

    private fun <T> each(items: List<T>, job: Job, label: (T) -> String, step: (T) -> Unit): OpResult {
        var done = 0
        val failures = ArrayList<Failure>()
        for ((i, item) in items.withIndex()) {
            if (job.isCancelled) return OpResult(done, 0, failures, true)
            job.onProgress(Progress(i, items.size, currentName = label(item).substringAfterLast('/')))
            try {
                step(item)
                done++
            } catch (e: IOException) {
                failures.add(Failure(label(item), FileOps.describe(e)))
            }
        }
        return OpResult(done, 0, failures, false)
    }

    private fun putOne(target: Path) {
        val root = roots().filter { target.startsWith(it) }.maxByOrNull { it.nameCount }
            ?: throw IOException("This location has no recycle bin")
        if (target == root) throw IOException("A whole drive can't be deleted")
        val bin = root.resolve(BIN)
        if (target.startsWith(bin)) throw IOException("This is already in the recycle bin")
        if (!Files.exists(target, NOFOLLOW_LINKS)) throw NoSuchFileException(target.toString())

        val slot = bin.resolve(UUID.randomUUID().toString())
        val holder = Files.createDirectories(slot.resolve(ITEM))
        try {
            // Keeps deleted photos out of the gallery.
            val noMedia = bin.resolve(".nomedia")
            if (!Files.exists(noMedia)) runCatching { Files.createFile(noMedia) }
            val info = Properties()
            info.setProperty("path", target.toString())
            info.setProperty("deletedAt", System.currentTimeMillis().toString())
            Files.newBufferedWriter(slot.resolve(INFO)).use { info.store(it, null) }
            io.rename(target, holder.resolve(target.fileName))
        } catch (e: IOException) {
            // Deleting a non-empty holder fails, so this only clears slots the item never reached.
            runCatching {
                Files.delete(holder)
                Files.deleteIfExists(slot.resolve(INFO))
                Files.delete(slot)
            }
            throw e
        }
    }

    private fun read(root: Path, slot: Path): BinItem? {
        val item = runCatching { Files.newDirectoryStream(slot.resolve(ITEM)).use { it.firstOrNull() } }.getOrNull()
            ?: return null
        val entry = Listing.entry(item) ?: return null
        val info = Properties()
        // A damaged info file must not hide the item: fall back to restoring at the drive's top level.
        runCatching { Files.newBufferedReader(slot.resolve(INFO)).use { info.load(it) } }
        return BinItem(
            id = slot.fileName.toString(),
            root = root.toString(),
            originalPath = info.getProperty("path") ?: root.resolve(item.fileName).toString(),
            deletedAt = info.getProperty("deletedAt")?.toLongOrNull() ?: entry.modified,
            entry = entry,
        )
    }

    private fun removeSlot(item: BinItem) {
        val slot = Paths.get(item.root).resolve(BIN).resolve(item.id)
        runCatching {
            Files.deleteIfExists(slot.resolve(ITEM))
            Files.deleteIfExists(slot.resolve(INFO))
            Files.deleteIfExists(slot)
        }
    }

    companion object {
        const val BIN = INTERNAL_PREFIX + "bin"
        private const val ITEM = "item"
        private const val INFO = "info"
    }
}
