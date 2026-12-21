package app.filemanagerpro.engine

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

data class Progress(
    val itemsDone: Int = 0,
    val itemsTotal: Int = 0,
    val bytesDone: Long = 0,
    val bytesTotal: Long = 0,
    val currentName: String = "",
)

data class Conflict(val source: FileEntry, val existing: FileEntry)

enum class ConflictChoice { REPLACE, SKIP, KEEP_BOTH }

data class Failure(val path: String, val reason: String)

data class OpResult(
    val done: Int,
    val skipped: Int,
    val failures: List<Failure>,
    val cancelled: Boolean,
    /** Where files ended up, so Android's file index can be told about them. */
    val outputs: List<String> = emptyList(),
)

class CancelledException : RuntimeException()

class NoSpaceException : IOException("Not enough free space")

/** One running operation: carries cancellation, progress and conflict questions. */
class Job(
    val onProgress: (Progress) -> Unit = {},
    val onConflict: (Conflict) -> ConflictChoice = { ConflictChoice.KEEP_BOTH },
) {
    @Volatile
    var isCancelled = false
        private set

    fun cancel() {
        isCancelled = true
    }

    fun check() {
        if (isCancelled) throw CancelledException()
    }
}

/** The few calls that depend on the device, replaceable so tests can simulate full disks and separate drives. */
open class DeviceIo {
    open fun usableSpace(dir: Path): Long = dir.toFile().usableSpace

    /** Must throw [java.nio.file.AtomicMoveNotSupportedException] when the paths are on different drives. */
    open fun rename(from: Path, to: Path) {
        Files.move(from, to, StandardCopyOption.ATOMIC_MOVE)
    }

    open fun openOutput(path: Path): FileOutputStream = FileOutputStream(path.toFile())
}

internal const val PART_SUFFIX = ".part"

/** Remembers unfinished copies on disk so a crash can't leave stray partial files behind. */
class TempJournal(private val file: File) {
    private val active = HashSet<String>()

    /** Leftovers on a drive that isn't connected right now. They are removed once it is back. */
    private val waiting = HashSet<String>()

    @Synchronized
    fun add(p: Path) {
        active.add(p.toString())
        file.parentFile?.mkdirs()
        file.appendText(p.toString() + "\n")
    }

    @Synchronized
    fun remove(p: Path) {
        active.remove(p.toString())
        if (active.isEmpty()) save()
    }

    /** Call once at startup, before any operation. */
    @Synchronized
    fun cleanUp(): Int {
        if (!file.exists()) return 0
        var removed = 0
        for (line in file.readLines()) {
            val f = File(line)
            if (!f.name.startsWith(INTERNAL_PREFIX) || !f.name.endsWith(PART_SUFFIX)) continue
            if (f.delete()) removed++ else if (f.exists() || f.parentFile?.exists() != true) waiting.add(line)
        }
        save()
        return removed
    }

    private fun save() {
        if (waiting.isEmpty()) file.delete() else file.writeText(waiting.joinToString("") { it + "\n" })
    }
}
