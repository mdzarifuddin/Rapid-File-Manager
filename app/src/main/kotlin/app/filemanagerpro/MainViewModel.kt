package app.filemanagerpro

import android.app.Application
import android.content.Context
import android.os.Environment
import android.os.SystemClock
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
import app.filemanagerpro.engine.JunkReport
import app.filemanagerpro.engine.Listing
import app.filemanagerpro.engine.OpResult
import app.filemanagerpro.engine.Search
import app.filemanagerpro.engine.SortKey
import app.filemanagerpro.engine.SortOrder
import app.filemanagerpro.engine.ZipContents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.UUID

sealed interface Screen {
    data object Home : Screen
    data class Folder(val path: String) : Screen
    data class Media(val category: Category) : Screen
    data object Bin : Screen
    data object Analyzer : Screen
    data object Cleaner : Screen
    data object Bookmarks : Screen
    data object Apps : Screen

    /** Inside the ZIP [path], at [folder]; empty is its top level. */
    data class Zip(val path: String, val folder: String = "") : Screen

    /** [root] is null when searching every drive. */
    data class Search(val root: String?) : Screen
}

sealed interface Content {
    data object Loading : Content
    data class Ready(val items: List<FileEntry>) : Content
    data class Failed(val reason: String) : Content
}

/** One open location with its own way back. */
class Tab(val id: Int, start: Screen) {
    val stack = mutableStateListOf(start)
    var query by mutableStateOf("")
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

    val tabs = mutableStateListOf(Tab(0, Screen.Home))
    var current by mutableStateOf(0)
        private set
    private var nextTabId = 1
    val tab: Tab get() = tabs[current]
    private val stack get() = tab.stack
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

    val query: String get() = tab.query
    var searching by mutableStateOf(false)
        private set

    var bookmarks by mutableStateOf(prefs.getString("bookmarks", "").orEmpty().split('\n').filter { it.isNotEmpty() })
        private set
    var showNewFiles by mutableStateOf(prefs.getBoolean("newFiles", true))
        private set
    var sizes by mutableStateOf<Map<Category, Long>?>(null)
        private set
    var junk by mutableStateOf<JunkReport?>(null)
        private set
    var apps by mutableStateOf<List<AppItem>?>(null)
        private set

    var zip by mutableStateOf<ZipContents?>(null)
        private set

    /** The last password that worked, kept in memory only so that a protected ZIP doesn't ask for every file. */
    private var zipPassword: Pair<String, String>? = null

    /** Files to show once they have been taken out of a ZIP. */
    val toOpen = Channel<FileEntry>(Channel.BUFFERED)

    /** Selected paths. A state map, so toggling one row redraws only that row. */
    val selected = mutableStateMapOf<String, FileEntry>()
    val messages = Channel<Message>(Channel.BUFFERED)
    val operation = app.operations.running

    private var loading: kotlinx.coroutines.Job? = null

    // Navigation

    /** Home is a fixed tab, so anything opened from it gets a tab of its own. */
    fun open(target: Screen) {
        if (screen == Screen.Home) goTo(target) else {
            stack.add(target)
            show()
        }
    }

    /** Shows [target] at the start of a tab, reusing the tab that began there. */
    fun goTo(target: Screen) {
        val i = tabs.indexOfFirst { it.stack.first() == target }
        if (i < 0) {
            openInNewTab(target)
            return
        }
        current = i
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
        show()
    }

    fun openInNewTab(target: Screen) {
        tabs.add(Tab(nextTabId++, target))
        current = tabs.lastIndex
        show()
    }

    fun switchTo(index: Int) {
        if (index == current || index !in tabs.indices) return
        current = index
        show()
    }

    fun closeTab() {
        if (current == 0) return
        val closing = current
        current = closing - 1
        tabs.removeAt(closing)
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
        } else {
            switchTo(0)
        }
    }

    private fun show() {
        selected.clear()
        content = Content.Loading
        binItems = null
        binSize = null
        junk = null
        searching = false
        refresh()
    }

    fun startSearch() {
        val target = Screen.Search((screen as? Screen.Folder)?.path)
        open(target)
        search("")
    }

    fun search(text: String) {
        tab.query = text
        refresh(typing = true)
    }

    /** Fills the list while the search is still running. */
    private suspend fun runSearch(target: Screen.Search, typing: Boolean) {
        val wanted = query.trim()
        if (wanted.isEmpty()) {
            searching = false
            content = Content.Ready(emptyList())
            return
        }
        searching = true
        if (typing) delay(TYPING_PAUSE_MS)
        val found = ArrayList<FileEntry>()
        withContext(Dispatchers.IO) {
            val context = currentCoroutineContext()
            val roots = target.root?.let { listOf(it) } ?: app.drives.list().map { it.path }
            var shown = 0L
            Search.run(roots.map { Paths.get(it) }, wanted, showHidden, { context.isActive && found.size < MAX_RESULTS }) {
                found.add(it)
                val now = SystemClock.elapsedRealtime()
                if (now - shown > SHOW_EVERY_MS) {
                    shown = now
                    val soFar = Content.Ready(ArrayList(found))
                    viewModelScope.launch { if (context.isActive && screen == target) content = soFar }
                }
            }
        }
        content = Content.Ready(found)
        searching = false
        keepExistingSelection(found)
    }

    private fun keepExistingSelection(items: List<FileEntry>) {
        if (selected.isEmpty()) return
        val present = items.mapTo(HashSet()) { it.path }
        selected.keys.filterNot { it in present }.forEach(selected::remove)
    }

    fun onResume() {
        hasAccess = Environment.isExternalStorageManager()
        if (hasAccess) refresh()
    }

    fun refresh() = refresh(typing = false)

    private fun refresh(typing: Boolean) {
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
                is Screen.Search -> runSearch(target, typing)
                Screen.Bookmarks -> {}
                is Screen.Zip -> {
                    zip = null
                    try {
                        val read = readZip(target.path)
                        zip = read
                        content = Content.Ready(read.list(target.folder))
                    } catch (e: IOException) {
                        content = Content.Failed(FileOps.describe(e))
                    }
                }
                Screen.Apps -> apps = withContext(Dispatchers.IO) { installedApps(app) }
                Screen.Analyzer -> {
                    val (perKind, largest) = withContext(Dispatchers.IO) {
                        Category.entries.associateWith { app.media.size(it) } to app.media.largest(LARGEST)
                    }
                    keepExistingSelection(largest)
                    content = Content.Ready(largest)
                    sizes = perKind
                }
                Screen.Cleaner -> {
                    val (found, bin) = withContext(Dispatchers.IO) {
                        val context = currentCoroutineContext()
                        app.junk.scan(app.drives.list().map { Paths.get(it.path) }) { context.isActive } to app.bin.list()
                    }
                    binItems = bin
                    binSize = measure(bin.map { it.entry }).first
                    junk = found
                }
                is Screen.Folder, is Screen.Media -> {
                    val result = withContext(Dispatchers.IO) { load(target) }
                    if (result is Content.Ready) keepExistingSelection(result.items)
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

    fun toggleHidden() {
        showHidden = !showHidden
        prefs.edit { putBoolean("hidden", showHidden) }
        refresh()
    }

    fun toggleBookmark(path: String) {
        bookmarks = if (path in bookmarks) bookmarks - path else bookmarks + path
        prefs.edit { putString("bookmarks", bookmarks.joinToString("\n")) }
    }

    fun toggleNewFiles() {
        showNewFiles = !showNewFiles
        prefs.edit { putBoolean("newFiles", showNewFiles) }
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

    /** Deletes what was ticked in the cleaner, for good, so the space is really freed. */
    fun clean(ticked: List<FileEntry>, withBin: Boolean) {
        val (folders, files) = ticked.partition { it.isDirectory }
        val bin = if (withBin) binItems.orEmpty() else emptyList()
        run("Cleaning ${items(ticked.size + bin.size)}", "removed") { job ->
            val results = listOf(
                app.ops.delete(files.map { Paths.get(it.path) }, job),
                app.junk.removeEmpty(folders.map { Paths.get(it.path) }, job),
                app.bin.deleteForever(bin, job),
            )
            OpResult(results.sumOf { it.done }, 0, results.flatMap { it.failures }, results.any { it.cancelled })
        }
    }

    suspend fun readZip(path: String): ZipContents = withContext(Dispatchers.IO) { app.zip.read(Paths.get(path)) }

    fun passwordFor(zip: String): String? = zipPassword?.takeIf { it.first == zip }?.second

    fun extract(zip: String, password: String?, newFolder: Boolean) {
        val path = Paths.get(zip)
        val name = path.fileName.toString()
        selected.clear()
        run("Extracting $name", "extracted") {
            app.zip.extract(path, path.parent, it, password, if (newFolder) name.substringBeforeLast('.') else null)
        }
    }

    /** Takes one file out of a ZIP into the cache and shows it. */
    fun openFromZip(zip: String, inside: String, password: String?) {
        app.operations.start("Opening ${inside.substringAfterLast('/')}", { job ->
            val dir = File(app.previews, UUID.randomUUID().toString()).apply { mkdirs() }
            app.zip.extract(Paths.get(zip), dir.toPath(), job, password, only = inside)
        }) { result ->
            withContext(Dispatchers.Main) {
                if (result.failures.isNotEmpty()) failures = result.failures
                val file = result.outputs.firstOrNull()?.let { Listing.entry(Paths.get(it)) } ?: return@withContext
                if (password != null) zipPassword = zip to password
                toOpen.trySend(file)
            }
        }
    }

    fun compress(entries: List<FileEntry>, name: String, password: String?) {
        val sources = entries.map { Paths.get(it.path) }
        val dir = sources.firstOrNull()?.parent ?: return
        selected.clear()
        run("Compressing ${items(sources.size)}", "compressed into $name") { app.zip.compress(sources, dir, name, it, password) }
    }

    fun cancelOperation() = app.operations.cancel()

    private fun run(title: String, verb: String, undo: (() -> Unit)? = null, work: (Job) -> OpResult) {
        app.operations.start(title, work) { result ->
            app.media.update(result.outputs)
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
        app.media.update(listOf(app.ops.rename(Paths.get(entry.path), name).toString()))
        null
    }

    fun createFolder(name: String) = create { app.ops.createFolder(it, name) }

    fun createFile(name: String) = create { app.ops.createFile(it, name) }

    /** The folder is fixed here, on the main thread: the user may move on before the work runs. */
    private fun create(make: (Path) -> Unit) {
        val dir = Paths.get((screen as? Screen.Folder)?.path ?: return)
        quick {
            make(dir)
            null
        }
    }

    /** Hiding is the Android convention: a leading dot. Gallery and other apps then skip it too. */
    fun setHidden(entries: List<FileEntry>, hide: Boolean) = quick {
        var changed = 0
        for (e in entries) {
            val name = if (hide) "." + e.name else e.name.trimStart('.')
            if (e.isHidden == hide || name.isEmpty()) continue
            app.media.update(listOf(e.path, app.ops.rename(Paths.get(e.path), name).toString()))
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
                } catch (_: SecurityException) {
                    "Android doesn't allow access here"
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
        private const val LARGEST = 50
        private const val TYPING_PAUSE_MS = 250L
        private const val SHOW_EVERY_MS = 200L
        private const val MAX_RESULTS = 5000

        fun items(n: Int) = if (n == 1) "1 item" else "$n items"
    }
}
