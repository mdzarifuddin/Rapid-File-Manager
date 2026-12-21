package app.filemanagerpro

import android.app.Application
import android.content.Context
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.filemanagerpro.engine.BinItem
import app.filemanagerpro.engine.Failure
import app.filemanagerpro.engine.FileEntry
import app.filemanagerpro.engine.FileOps
import app.filemanagerpro.engine.Job
import app.filemanagerpro.engine.Listing
import app.filemanagerpro.engine.OpResult
import app.filemanagerpro.engine.SortKey
import app.filemanagerpro.engine.SortOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Paths

sealed interface Screen {
    data object Home : Screen
    data class Folder(val path: String) : Screen
    data class Media(val category: Category) : Screen
    data object Bin : Screen
}

sealed interface Content {
    data object Loading : Content
    data class Ready(val items: List<FileEntry>) : Content
    data class Failed(val reason: String) : Content
}

data class HomeData(
    val drives: List<Drive>,
    val counts: Map<Category, Int>,
    val recent: List<FileEntry>,
    val binCount: Int,
)

data class Clipboard(val paths: List<String>, val move: Boolean)

class Message(val text: String, val undo: (() -> Unit)? = null)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as App
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    val stack = mutableStateListOf<Screen>(Screen.Home)
    val screen: Screen get() = stack.last()

    var hasAccess by mutableStateOf(Environment.isExternalStorageManager())
        private set
    var home by mutableStateOf<HomeData?>(null)
        private set
    var content by mutableStateOf<Content>(Content.Loading)
        private set
    var binItems by mutableStateOf<List<BinItem>?>(null)
        private set
    var binSize by mutableStateOf<Long?>(null)
        private set
    var clipboard by mutableStateOf<Clipboard?>(null)
        private set
    var failures by mutableStateOf<List<Failure>>(emptyList())
    var order by mutableStateOf(
        SortOrder(
            SortKey.entries.firstOrNull { it.name == prefs.getString("sort", null) } ?: SortKey.NAME,
            prefs.getBoolean("descending", false),
        ),
    )
        private set
    var showHidden by mutableStateOf(prefs.getBoolean("hidden", false))
        private set

    var gridView by mutableStateOf(prefs.getBoolean("grid", true))
        private set

    /** Selected paths. A state map, so toggling one row redraws only that row. */
    val selected = mutableStateMapOf<String, FileEntry>()
    val messages = Channel<Message>(Channel.BUFFERED)
    val operation = app.operations.running

    private var loading: kotlinx.coroutines.Job? = null

    // Navigation

    fun open(target: Screen) {
        stack.add(target)
        show()
    }

    /** Goes to a folder from the path bar, reusing the back history when it's already there. */
    fun jumpTo(path: String) {
        val i = stack.indexOfLast { it == Screen.Folder(path) }
        if (i >= 0) while (stack.size > i + 1) stack.removeAt(stack.lastIndex) else stack.add(Screen.Folder(path))
        show()
    }

    fun back() {
        if (selected.isNotEmpty()) {
            selected.clear()
        } else if (stack.size > 1) {
            stack.removeAt(stack.lastIndex)
            show()
        }
    }

    private fun show() {
        selected.clear()
        content = Content.Loading
        binItems = null
        binSize = null
        refresh()
    }

    fun onResume() {
        hasAccess = Environment.isExternalStorageManager()
        if (hasAccess) refresh()
    }

    fun refresh() {
        loading?.cancel()
        val target = screen
        loading = viewModelScope.launch {
            when (target) {
                Screen.Home -> home = withContext(Dispatchers.IO) {
                    HomeData(
                        drives = app.drives.list(),
                        counts = Category.entries.associateWith { app.media.count(it) },
                        recent = app.media.recent(RECENT),
                        binCount = app.bin.list().size,
                    )
                }
                Screen.Bin -> {
                    val items = withContext(Dispatchers.IO) { app.bin.list() }
                    binItems = items
                    binSize = measure(items.map { it.entry }).first
                }
                is Screen.Folder, is Screen.Media -> {
                    val result = withContext(Dispatchers.IO) { load(target) }
                    if (result is Content.Ready && selected.isNotEmpty()) {
                        val present = result.items.mapTo(HashSet()) { it.path }
                        selected.keys.filterNot { it in present }.forEach(selected::remove)
                    }
                    content = result
                }
            }
        }
    }

    private fun load(target: Screen): Content = try {
        when (target) {
            is Screen.Folder -> Content.Ready(Listing.sort(Listing.list(Paths.get(target.path), showHidden), order))
            is Screen.Media -> Content.Ready(Listing.sort(app.media.files(target.category), order))
            else -> Content.Ready(emptyList())
        }
    } catch (e: IOException) {
        Content.Failed(FileOps.describe(e))
    } catch (_: SecurityException) {
        Content.Failed("Android doesn't allow access here")
    }

    // View options

    fun sortBy(key: SortKey) {
        // Newest and largest first is what people look for; names and types read A to Z.
        val firstDescending = key == SortKey.DATE || key == SortKey.SIZE
        order = SortOrder(key, if (order.key == key) !order.descending else firstDescending)
        prefs.edit { putString("sort", order.key.name).putBoolean("descending", order.descending) }
        refresh()
    }

    fun toggleView() {
        gridView = !gridView
        prefs.edit { putBoolean("grid", gridView) }
    }

    /** From the side menu: the target opens directly above Home. */
    fun goTo(target: Screen) {
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
        if (target != Screen.Home) stack.add(target)
        show()
    }

    fun toggleHidden() {
        showHidden = !showHidden
        prefs.edit { putBoolean("hidden", showHidden) }
        refresh()
    }

    // Selection

    fun toggle(entry: FileEntry) {
        if (selected.remove(entry.path) == null) selected[entry.path] = entry
    }

    fun toggleAll() {
        val items = (content as? Content.Ready)?.items ?: return
        if (selected.size == items.size) selected.clear() else selected.putAll(items.associateBy { it.path })
    }

    fun toClipboard(move: Boolean) {
        clipboard = Clipboard(selected.keys.toList(), move)
        selected.clear()
    }

    fun clearClipboard() {
        clipboard = null
    }

    // Operations

    fun paste() {
        val clip = clipboard ?: return
        val dest = (screen as? Screen.Folder)?.path ?: return
        clipboard = null
        val sources = clip.paths.map { Paths.get(it) }
        val n = items(sources.size)
        run(if (clip.move) "Moving $n" else "Copying $n", if (clip.move) "moved" else "copied") {
            if (clip.move) app.ops.move(sources, Paths.get(dest), it) else app.ops.copy(sources, Paths.get(dest), it)
        }
    }

    fun deleteSelected() {
        val targets = selected.keys.map { Paths.get(it) }
        selected.clear()
        val started = System.currentTimeMillis()
        val paths = targets.mapTo(HashSet()) { it.toString() }
        run("Deleting ${items(targets.size)}", "moved to the recycle bin", undo = {
            run("Restoring ${items(targets.size)}", "restored") { job ->
                app.bin.restore(app.bin.list().filter { it.deletedAt >= started && it.originalPath in paths }, job)
            }
        }) { app.bin.put(targets, it) }
    }

    fun restore(items: List<BinItem>) = run("Restoring ${items(items.size)}", "restored") { app.bin.restore(items, it) }

    fun deleteForever(items: List<BinItem>) =
        run("Deleting ${items(items.size)}", "deleted") { app.bin.deleteForever(items, it) }

    fun cancelOperation() = app.operations.cancel()

    private fun run(title: String, verb: String, undo: (() -> Unit)? = null, work: (Job) -> OpResult) {
        app.operations.start(title, work) { result ->
            withContext(Dispatchers.Main) {
                refresh()
                if (result.failures.isNotEmpty()) failures = result.failures
                val text = when {
                    result.cancelled -> "Cancelled. ${items(result.done)} $verb"
                    result.done > 0 -> "${items(result.done)} $verb"
                    result.skipped > 0 -> "Nothing changed. ${items(result.skipped)} skipped"
                    else -> return@withContext
                }
                messages.trySend(Message(text, undo.takeIf { result.done > 0 }))
            }
        }
    }

    fun rename(entry: FileEntry, name: String) = quick {
        app.ops.rename(Paths.get(entry.path), name)
        null
    }

    fun createFolder(name: String) = quick {
        app.ops.createFolder(Paths.get((screen as Screen.Folder).path), name)
        null
    }

    /** Hiding is the Android convention: a leading dot. Gallery and other apps then skip it too. */
    fun setHidden(entries: List<FileEntry>, hide: Boolean) = quick {
        var changed = 0
        for (e in entries) {
            val name = if (hide) "." + e.name else e.name.trimStart('.')
            if (e.isHidden == hide || name.isEmpty()) continue
            app.ops.rename(Paths.get(e.path), name)
            changed++
        }
        "${items(changed)} ${if (hide) "hidden" else "no longer hidden"}"
    }

    private fun quick(step: () -> String?) {
        selected.clear()
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                try {
                    step()
                } catch (e: IOException) {
                    FileOps.describe(e)
                }
            }
            refresh()
            if (text != null) messages.trySend(Message(text))
        }
    }

    /** Total size and file count, following folders. */
    suspend fun measure(entries: Collection<FileEntry>): Pair<Long, Int> = withContext(Dispatchers.IO) {
        var size = 0L
        var count = 0
        for (e in entries) {
            if (!e.isDirectory) {
                size += e.size
                count++
                continue
            }
            try {
                Files.walk(Paths.get(e.path)).use { walk ->
                    for (p in walk) Listing.entry(p)?.takeIf { !it.isDirectory }?.let { size += it.size; count++ }
                }
            } catch (_: java.io.UncheckedIOException) {
                // Part of the folder isn't readable. Show what could be counted.
            } catch (_: IOException) {
            }
        }
        size to count
    }

    companion object {
        private const val RECENT = 8

        fun items(n: Int) = if (n == 1) "1 item" else "$n items"
    }
}
