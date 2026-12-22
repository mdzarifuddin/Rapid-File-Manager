package app.filemanagerpro

import android.app.Application
import android.content.Context
import android.os.Environment
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import app.filemanagerpro.engine.ArchiveNames
import app.filemanagerpro.engine.BatchRename
import app.filemanagerpro.engine.BinItem
import app.filemanagerpro.engine.DuplicateGroup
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
import app.filemanagerpro.engine.Vault
import app.filemanagerpro.engine.VaultItem
import app.filemanagerpro.engine.VaultLockedException
import app.filemanagerpro.engine.ZipContents
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job as CoroutineJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.UncheckedIOException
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
    data object Duplicates : Screen
    data object Vault : Screen

    /** Inside the ZIP [path], at [folder]; empty is its top level. */
    data class Zip(val path: String, val folder: String = "") : Screen

    /** [root] is null when searching every drive. */
    data class Search(val root: String?) : Screen
}

sealed interface Content {
    data object Loading : Content
    data class Ready(val items: List<FileEntry>) : Content
    /** [shizuku]: Android/data or obb, which Shizuku can open. */
    data class Failed(val reason: String, val shizuku: Boolean = false) : Content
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

private const val APPS_OWN = "Android keeps this folder for its apps. Shizuku can open it"

class Message(val text: String, val undo: (() -> Unit)? = null)

class MainViewModel(application: Application, private val saved: SavedStateHandle) : AndroidViewModel(application) {
    private val app = application as App
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Home, and the places that were open last time. */
    val tabs = mutableStateListOf(Tab(0, Screen.Home)).apply {
        prefs.getString("tabs", "").orEmpty().split('\n').mapNotNull(::savedScreen).distinct().take(MAX_SAVED_TABS).forEachIndexed { i, s -> add(Tab(i + 1, s)) }
    }
    var current by mutableStateOf(0)
        private set
    private var nextTabId = MAX_SAVED_TABS + 1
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

    /** Folders folded shut in Images, Videos and Music. */
    var folded by mutableStateOf(prefs.getStringSet("folded", emptySet()).orEmpty())
        private set

    fun fold(folder: String) {
        folded = if (folder in folded) folded - folder else folded + folder
        prefs.edit { putStringSet("folded", folded) }
    }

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
    /** While the cleaner looks: folders checked and bytes found so far. */
    var scanFolders by mutableStateOf(0)
        private set
    var scanFound by mutableStateOf(0L)
        private set
    /** Bytes the last clean gave back, shown once on the cleaner. */
    var freed by mutableStateOf<Long?>(null)
    var apps by mutableStateOf<List<AppItem>?>(null)
        private set

    var duplicates by mutableStateOf<List<DuplicateGroup>?>(null)
        private set
    var duplicateProgress by mutableStateOf(0 to 0)
        private set

    val vaultOpen: Boolean get() = app.vaultOpen
    var vaultState by mutableStateOf<Vault.State?>(null)
        private set
    var vaultItems by mutableStateOf<List<VaultItem>?>(null)
        private set
    var vaultBusy by mutableStateOf(false)
        private set
    var vaultProblem by mutableStateOf<String?>(null)
    /** Shown only once, so it must survive Android closing the app while the user writes it down elsewhere. */
    var newRecoveryKey by mutableStateOf(saved.get<String>(RECOVERY_KEY))
        private set

    /** Files waiting for the vault to be unlocked. */
    var toVault by mutableStateOf<List<String>>(emptyList())
        private set

    var zip by mutableStateOf<ZipContents?>(null)
        private set

    /** The last password that worked, kept in memory only so that a protected ZIP doesn't ask for every file. */
    private var zipPassword: Pair<String, String>? = null

    /** Files to show once they have been taken out of a ZIP. */
    val toOpen = Channel<FileEntry>(Channel.BUFFERED)
    val toEdit = Channel<String>(Channel.BUFFERED)

    /** Selected paths. A state map, so toggling one row redraws only that row. */
    val selected = mutableStateMapOf<String, FileEntry>()
    val messages = Channel<Message>(Channel.BUFFERED)
    /** Texts waiting or on screen. Tapping the same thing again doesn't line up the same message again. */
    private val waiting = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    fun post(message: Message) {
        // A message with Undo is always shown: each one undoes its own files.
        if (message.undo == null && !waiting.add(message.text)) return
        if (messages.trySend(message).isFailure) waiting.remove(message.text)
    }

    fun shown(message: Message) {
        waiting.remove(message.text)
    }
    val operation = app.operations.running

    private var loading: CoroutineJob? = null
    private var loadingFor: Screen? = null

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
        saveTabs()
        if (screen != Screen.Vault) toVault = emptyList()
        vaultItems = null
        vaultProblem = null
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
        if (!hasAccess) return
        // Coming back from a file must not start a long scan over; "Scan again" and file changes still do.
        val kept = when (screen) {
            Screen.Cleaner -> junk != null
            Screen.Apps -> apps != null
            Screen.Duplicates -> duplicates != null
            else -> false
        }
        if (!kept) refresh()
    }

    fun refresh() = refresh(typing = false)

    /** Only folders and simple screens come back: the vault, archives and searches start fresh. */
    private fun saveTabs() {
        val lines = tabs.drop(1).mapNotNull {
            when (val s = it.stack.last()) {
                is Screen.Folder -> "folder:${s.path}"
                is Screen.Media -> "media:${s.category.name}"
                Screen.Apps -> "apps:"
                Screen.Bookmarks -> "bookmarks:"
                else -> null
            }
        }.filter { '\n' !in it }
        prefs.edit { putString("tabs", lines.joinToString("\n")) }
    }

    private fun savedScreen(line: String): Screen? {
        val value = line.substringAfter(':')
        return when (line.substringBefore(':')) {
            "folder" -> Screen.Folder(value).takeIf { File(value).isDirectory }
            "media" -> Category.entries.firstOrNull { it.name == value }?.let { Screen.Media(it) }
            "apps" -> Screen.Apps
            "bookmarks" -> Screen.Bookmarks
            else -> null
        }
    }

    private fun refresh(typing: Boolean) {
        val target = screen
        // Comparing files can take a while; coming back to the app must not start it over.
        if (target == Screen.Duplicates && loadingFor == target && loading?.isActive == true) return
        loading?.cancel()
        loadingFor = target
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
                Screen.Duplicates -> {
                    val known = duplicates
                    if (known == null) duplicateProgress = 0 to 0
                    duplicates = withContext(Dispatchers.IO) {
                        val context = currentCoroutineContext()
                        known?.map { g -> DuplicateGroup(g.files.filter { File(it.path).exists() }) }?.filter { it.files.size > 1 }
                            ?: app.duplicates.scan(app.drives.list().map { Paths.get(it.path) }, { context.isActive }) { done, total ->
                                duplicateProgress = done to total
                            }.also { context.ensureActive() }
                    }
                }
                Screen.Vault -> {
                    vaultState = withContext(Dispatchers.IO) { app.vault.state() }
                    vaultItems = if (!app.vaultOpen) null else withContext(Dispatchers.IO) {
                        try {
                            app.vault.list()
                        } catch (_: VaultLockedException) {
                            null
                        }
                    }
                }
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
                    junk = null
                    val (found, bin) = withContext(Dispatchers.IO) {
                        val context = currentCoroutineContext()
                        withContext(Dispatchers.Main) { scanFolders = 0; scanFound = 0 }
                        app.junk.scan(app.drives.list().map { Paths.get(it.path) }, onProgress = { folders, found ->
                            scanFolders = folders
                            scanFound = found
                        }) { context.isActive } to app.bin.list()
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
            is Screen.Folder -> when {
                !isAppsOwn(target.path) -> Content.Ready(Listing.sort(Listing.list(Paths.get(target.path), showHidden), order))
                AppsFolders.state() == AppsFolders.State.READY -> Content.Ready(Listing.sort(AppsFolders.list(app, target.path, showHidden), order))
                else -> Content.Failed(APPS_OWN, shizuku = true)
            }
            is Screen.Media -> Content.Ready(
                if (target.category.byFolder) {
                    // Like a gallery: a folder's files stay together, the folder with the newest file first.
                    app.media.files(target.category).groupBy { it.path.substringBeforeLast('/') }.values.flatMap { Listing.sort(it, order) }
                } else {
                    Listing.sort(app.media.files(target.category), order)
                },
            )
            else -> Content.Ready(emptyList())
        }
    } catch (e: IOException) {
        Content.Failed(if (target is Screen.Folder && isAppsOwn(target.path)) e.message ?: APPS_OWN else FileOps.describe(e))
    } catch (_: SecurityException) {
        Content.Failed("Android doesn't allow access here")
    }

    /** Android/data and Android/obb, on the phone or a card. Since Android 11 these belong to each app alone. */
    fun isAppsOwn(path: String) = AppsFolders.isAppsOwn(path)

    fun useShizuku() = when (AppsFolders.state()) {
        AppsFolders.State.MISSING -> post(Message("Install Shizuku, start it, then try again"))
        AppsFolders.State.NEEDS_PERMISSION -> AppsFolders.ask { granted -> if (granted) refresh() else post(Message("Shizuku access was not given")) }
        AppsFolders.State.READY -> refresh()
    }

    /** Files in Android/data are copied out first, so the player, readers and other apps can open them. */
    fun fetchAppsFile(entry: FileEntry, then: (FileEntry) -> Unit) {
        viewModelScope.launch {
            try {
                val file = withContext(Dispatchers.IO) { AppsFolders.fetch(app, entry.path, File(app.previews, "apps")) }
                then(entry.copy(path = file.path))
            } catch (e: IOException) {
                post(Message(e.message ?: "The file can't be read"))
            }
        }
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

    /** Favorites: files and folders kept at hand. Stored under the old name "bookmarks", which held folders only. */
    fun toggleBookmark(path: String) = setFavorites(if (path in bookmarks) bookmarks - path else bookmarks + path)

    fun addFavorites(entries: List<FileEntry>) {
        val added = entries.map { it.path }.filter { it !in bookmarks }
        setFavorites(bookmarks + added)
        selected.clear()
        say(if (added.isEmpty()) "Already in favorites" else "${items(added.size)} added to favorites")
    }

    fun removeFavorites(paths: Collection<String>) {
        setFavorites(bookmarks - paths.toSet())
        selected.clear()
        say("Removed from favorites")
    }

    private fun setFavorites(paths: List<String>) {
        bookmarks = paths.distinct()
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

    /** In the order they are shown, which is the order numbers are given in. */
    fun selectedInOrder(): List<FileEntry> {
        val shown = (content as? Content.Ready)?.items.orEmpty().filter { it.path in selected }
        return if (shown.size == selected.size) shown else selected.values.toList()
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
        val n = items(clip.paths.size)
        if (isAppsOwn(dest) || clip.paths.any(::isAppsOwn)) {
            run(if (clip.move) "Moving $n" else "Copying $n", if (clip.move) "moved" else "copied") { AppsFolders.copy(app, clip.paths, dest, clip.move, it) }
            return
        }
        val sources = clip.paths.map { Paths.get(it) }
        run(if (clip.move) "Moving $n" else "Copying $n", if (clip.move) "moved" else "copied") {
            if (clip.move) app.ops.move(sources, Paths.get(dest), it) else app.ops.copy(sources, Paths.get(dest), it)
        }
    }

    fun deleteSelected() {
        if (selected.keys.any(::isAppsOwn)) {
            // The recycle bin can't reach in here, so these go for good.
            val paths = selected.keys.toList()
            selected.clear()
            run("Deleting ${items(paths.size)}", "deleted") { AppsFolders.delete(app, paths, it) }
            return
        }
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
        val sizes = files.associate { it.path to it.size }
        val binBytes = if (withBin) binSize ?: 0 else 0
        run("Cleaning ${items(ticked.size + bin.size)}", "removed", after = { result ->
            // Only what really went, and nothing if it was stopped.
            val failed = result.failures.sumOf { sizes[it.path] ?: 0 }
            freed = if (result.cancelled || result.done == 0) null else sizes.values.sum() - failed + if (result.failures.isEmpty()) binBytes else 0
        }) { job ->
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
            app.zip.extract(path, path.parent, it, password, if (newFolder) ArchiveNames.stem(name) else null)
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

    private fun run(title: String, verb: String, undo: (() -> Unit)? = null, after: (OpResult) -> Unit = {}, work: (Job) -> OpResult) {
        app.operations.start(title, work) { result ->
            app.media.update(result.outputs)
            withContext(Dispatchers.Main) {
                after(result)
                refresh()
                if (result.failures.isNotEmpty()) failures = result.failures
                val text = when {
                    result.cancelled -> "Cancelled. ${items(result.done)} $verb"
                    result.done > 0 -> "${items(result.done)} $verb"
                    result.skipped > 0 -> "Nothing changed. ${items(result.skipped)} skipped"
                    else -> return@withContext
                }
                post(Message(text, undo.takeIf { result.done > 0 }))
            }
        }
    }

    fun batchRename(entries: List<FileEntry>, rule: BatchRename.Rule) {
        selected.clear()
        run("Renaming ${items(entries.size)}", "renamed") { app.batchRename.rename(entries, rule, it) }
    }

    // Duplicates

    fun scanDuplicates() {
        loading?.cancel()
        duplicates = null
        refresh()
    }

    fun removeDuplicates(groups: List<DuplicateGroup>, ticked: Set<String>) {
        run("Removing ${items(ticked.size)}", "moved to the recycle bin") { app.duplicates.remove(groups, ticked, it) }
    }

    // Vault

    /** Checks a PIN or makes keys, which is slow on purpose. */
    private fun vaultStep(step: () -> String?) {
        if (vaultBusy) return
        vaultBusy = true
        vaultProblem = null
        viewModelScope.launch {
            try {
                vaultProblem = withContext(Dispatchers.IO) { step() }
            } catch (e: IOException) {
                vaultProblem = FileOps.describe(e)
            }
            app.vaultOpen = app.vault.isOpen
            vaultBusy = false
            refresh()
            if (app.vaultOpen && toVault.isNotEmpty()) addToVault(toVault)
        }
    }

    fun createVault(pin: String) = vaultStep {
        val key = app.vault.create(pin)
        viewModelScope.launch {
            saved[RECOVERY_KEY] = key
            newRecoveryKey = key
        }
        null
    }

    fun recoveryKeyNoted() {
        saved.remove<String>(RECOVERY_KEY)
        newRecoveryKey = null
    }

    /**
     * Time left after too many wrong PINs. Counted on the clock since the phone started, so moving the
     * phone's date forward doesn't end it. After a restart that clock starts again, and the date is used.
     */
    private fun pinWait(): Long =
        if (prefs.getInt("vaultWaitBoot", -1) == bootCount()) prefs.getLong("vaultWaitUntil", 0) - SystemClock.elapsedRealtime()
        else prefs.getLong("vaultWait", 0) - System.currentTimeMillis()

    private fun bootCount() = Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0)

    fun unlockVault(pin: String, onWrong: () -> Unit) {
        val wait = pinWait()
        if (wait > 0) {
            vaultProblem = "Too many wrong PINs. Try again in ${if (wait > 60_000) "${wait / 60_000 + 1} minutes" else "${wait / 1000 + 1} seconds"}"
            return
        }
        vaultStep {
            if (app.vault.unlock(pin)) {
                prefs.edit { remove("vaultTries").remove("vaultWait").remove("vaultWaitUntil").remove("vaultWaitBoot") }
                null
            } else {
                viewModelScope.launch { onWrong() }
                val tries = prefs.getInt("vaultTries", 0) + 1
                // Five free tries, then 30 seconds, doubling up to an hour.
                val pause = if (tries < FREE_TRIES) 0L else (30_000L shl (tries - FREE_TRIES).coerceAtMost(7)).coerceAtMost(3_600_000L)
                prefs.edit(commit = true) {
                    putInt("vaultTries", tries)
                    putLong("vaultWait", System.currentTimeMillis() + pause)
                    putLong("vaultWaitUntil", SystemClock.elapsedRealtime() + pause)
                    putInt("vaultWaitBoot", bootCount())
                }
                "Wrong PIN"
            }
        }
    }

    fun recoverVault(key: String, pin: String) = vaultStep {
        if (!app.vault.recover(key, pin)) "This recovery key isn't right"
        else {
            prefs.edit { remove("vaultTries").remove("vaultWait").remove("vaultWaitUntil").remove("vaultWaitBoot") }
            null
        }
    }

    /** The PIN dialog is already closed by now, so the outcome is told in a message. */
    fun changeVaultPin(pin: String) {
        if (vaultBusy) return say("PIN not changed. Try again")
        vaultStep {
            try {
                app.vault.changePin(pin)
                say("PIN changed")
            } catch (e: IOException) {
                say("The PIN was not changed. ${FileOps.describe(e)}")
            }
            null
        }
    }

    fun lockVault() {
        app.lockVault()
        refresh()
    }

    /** From the selection: goes to the vault, which asks for the PIN first when it is locked. */
    fun moveToVault(entries: List<FileEntry>) {
        if (entries.any { it.isDirectory }) return say("Folders can't go into the vault")
        val paths = entries.map { it.path }
        selected.clear()
        if (app.vaultOpen) addToVault(paths) else {
            goTo(Screen.Vault)
            toVault = paths
        }
    }

    private fun addToVault(paths: List<String>) {
        toVault = emptyList()
        run("Encrypting ${items(paths.size)}", "moved to the vault") { app.vault.add(paths.map { Paths.get(it) }, it) }
    }

    fun takeOutOfVault(items: List<VaultItem>) =
        run("Taking out ${items(items.size)}", "taken out of the vault") { app.vault.takeOut(items, Paths.get(downloadsPath), it) }

    fun deleteFromVault(items: List<VaultItem>) = run("Deleting ${items(items.size)}", "deleted") { app.vault.delete(items, it) }

    /** Decrypts one file into the app's private cache, which is emptied when the vault locks. */
    fun openFromVault(item: VaultItem) {
        app.operations.start("Opening ${item.entry.name}", { app.vault.preview(item, File(app.vaultPreviews, UUID.randomUUID().toString()).toPath(), it) }) { result ->
            withContext(Dispatchers.Main) {
                if (result.failures.isNotEmpty()) failures = result.failures
                result.outputs.firstOrNull()?.let { Listing.entry(Paths.get(it)) }?.let { toOpen.trySend(it) }
            }
        }
    }

    // Updates

    var update by mutableStateOf<Update?>(null)
        private set
    /** 0 to 1 while the new version downloads. */
    var updateProgress by mutableStateOf<Float?>(null)
        private set
    private var updateJob: CoroutineJob? = null

    /** On start this stays quiet; asked from the menu, it always answers. */
    fun checkForUpdate(byUser: Boolean) {
        val updater = app.updater
        if (!byUser && !updater.isCheckDue()) return
        if (byUser && !updater.isAvailable) return say("This test version can't update itself")
        viewModelScope.launch {
            try {
                val found = withContext(Dispatchers.IO) { updater.check() }
                if (found != null) update = found
                else if (byUser) say("You have the newest version, ${updater.currentVersion}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (byUser) say("Couldn't check for a new version. ${e.message ?: "Check the internet connection"}")
            }
        }
    }

    fun postponeUpdate() {
        app.updater.snooze()
        update = null
    }

    fun downloadUpdate() {
        val wanted = update ?: return
        if (updateJob?.isActive == true) return
        updateProgress = 0f
        updateJob = viewModelScope.launch {
            try {
                val apk = withContext(Dispatchers.IO) { app.updater.download(wanted) { updateProgress = it } }
                update = null
                app.updater.install(apk)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                update = null
                say("The update didn't download. ${e.message ?: "Check the internet connection"}")
            } finally {
                updateProgress = null
            }
        }
    }

    fun cancelUpdate() {
        updateJob?.cancel()
        update = null
    }

    fun say(text: String) {
        post(Message(text))
    }

    fun rename(entry: FileEntry, name: String) = quick {
        app.media.update(listOf(app.ops.rename(Paths.get(entry.path), name).toString()))
        null
    }

    fun createFolder(name: String) = create { app.ops.createFolder(it, name) }

    /** A new text file opens in the editor right away. */
    fun createFile(name: String) = create { dir ->
        val file = app.ops.createFile(dir, name)
        if (EditActivity.canEdit(name.substringAfterLast('.', "").lowercase())) toEdit.trySend(file.toString())
    }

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
            if (text != null) post(Message(text))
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
            } catch (_: UncheckedIOException) {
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
        private const val MAX_SAVED_TABS = 8
        private const val FREE_TRIES = 5
        private const val RECOVERY_KEY = "recoveryKey"
        private val downloadsPath = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path

        fun items(n: Int) = if (n == 1) "1 item" else "$n items"
    }
}
