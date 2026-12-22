package app.filemanagerpro

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.filemanagerpro.engine.ArchiveNames
import app.filemanagerpro.engine.BinItem
import app.filemanagerpro.engine.FileEntry
import app.filemanagerpro.engine.Kind
import app.filemanagerpro.ui.AnalyzerScreen
import app.filemanagerpro.ui.AppLogo
import app.filemanagerpro.ui.AppTheme
import app.filemanagerpro.ui.AppsScreen
import app.filemanagerpro.ui.BookmarksScreen
import app.filemanagerpro.ui.BrowserScreen
import app.filemanagerpro.ui.ChangePinDialog
import app.filemanagerpro.ui.CleanerScreen
import app.filemanagerpro.ui.CompressDialog
import app.filemanagerpro.ui.ConfirmDeleteDialog
import app.filemanagerpro.ui.ConflictDialog
import app.filemanagerpro.ui.DetailsDialog
import app.filemanagerpro.ui.DuplicatesScreen
import app.filemanagerpro.ui.ExitDialog
import app.filemanagerpro.ui.ExtractDialog
import app.filemanagerpro.ui.FailuresDialog
import app.filemanagerpro.ui.FileItem
import app.filemanagerpro.ui.Files
import app.filemanagerpro.ui.FolderMenu
import app.filemanagerpro.ui.Frame
import app.filemanagerpro.ui.HomeScreen
import app.filemanagerpro.ui.LocalShowHidden
import app.filemanagerpro.ui.MiniPlayer
import app.filemanagerpro.ui.NameDialog
import app.filemanagerpro.ui.NextTabHint
import app.filemanagerpro.ui.Notice
import app.filemanagerpro.ui.OpenAs
import app.filemanagerpro.ui.OpenAsDialog
import app.filemanagerpro.ui.OperationBar
import app.filemanagerpro.ui.PasswordDialog
import app.filemanagerpro.ui.PasteButtons
import app.filemanagerpro.ui.PictureViewer
import app.filemanagerpro.ui.RenameManyDialog
import app.filemanagerpro.ui.SearchField
import app.filemanagerpro.ui.SelectionBar
import app.filemanagerpro.ui.SideMenu
import app.filemanagerpro.ui.SlowLoading
import app.filemanagerpro.ui.SymbolButton
import app.filemanagerpro.ui.TabStrip
import app.filemanagerpro.ui.UpdateDialog
import app.filemanagerpro.ui.VaultScreen
import app.filemanagerpro.ui.ViewButton
import app.filemanagerpro.ui.ZipScreen
import app.filemanagerpro.ui.bytes
import app.filemanagerpro.ui.day
import app.filemanagerpro.ui.rememberTabSlide
import app.filemanagerpro.ui.slidesWith
import app.filemanagerpro.ui.wide
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.teamaos.pdfreader.Office

private sealed interface Dialog {
    data object NewFolder : Dialog
    data object NewFile : Dialog
    data class Rename(val entry: FileEntry) : Dialog
    data class Details(val entries: List<FileEntry>) : Dialog
    data class Bin(val item: BinItem) : Dialog
    data class Compress(val entries: List<FileEntry>) : Dialog
    data class Extract(val zip: String) : Dialog
    data class OpenLocked(val zip: String, val inside: String) : Dialog
    data class Purge(val items: List<BinItem>) : Dialog
    data class RenameMany(val entries: List<FileEntry>) : Dialog
    data object ChangePin : Dialog
    data class OpenWay(val entry: FileEntry) : Dialog
}

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private var appLock by mutableStateOf(false)
    private val confirmLock = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val guard = (application as App).guard
        guard.isOn = !guard.isOn
        appLock = guard.isOn
        // Screenshots work again right away, not only after the screen is next made.
        if (!appLock) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        vm.say(if (appLock) "App lock is on" else "App lock is off")
    }

    private fun toggleAppLock() {
        if ((application as App).guard.canLock) confirmLock.launch(Intent(this, LockActivity::class.java).putExtra(LockActivity.CONFIRM, true))
        else vm.say("Set a screen lock in your phone's settings first")
    }

    private var askOnExit by mutableStateOf(true)

    /** What plays in the background, for the small player at the bottom. Connected only while this screen is visible. */
    private var media by mutableStateOf<MediaController?>(null)
    private var connecting: ListenableFuture<MediaController>? = null

    override fun onStart() {
        super.onStart()
        val future = MediaController.Builder(this, SessionToken(this, ComponentName(this, MusicService::class.java))).buildAsync()
        connecting = future
        future.addListener({ if (connecting === future) media = runCatching { future.get() }.getOrNull() }, ContextCompat.getMainExecutor(this))
    }

    override fun onStop() {
        media = null
        connecting?.let(MediaController::releaseFuture)
        connecting = null
        super.onStop()
    }

    /** A picture from the vault, shown here instead of in the gallery. */
    private var picture by mutableStateOf<File?>(null)

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appLock = (application as App).guard.isOn
        askOnExit = getSharedPreferences("settings", MODE_PRIVATE).getBoolean("askOnExit", true)
        if (savedInstanceState == null) vm.checkForUpdate(byUser = false)
        // White status bar icons: the bar behind them is always dark.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        setContent {
            AppTheme {
                CompositionLocalProvider(LocalShowHidden provides vm.showHidden) { if (vm.hasAccess) Main() else Welcome() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.onResume()
    }

    @Composable
    private fun Welcome() {
        Scaffold(topBar = { Box(Modifier.fillMaxWidth().background(Frame.bar).statusBarsPadding()) }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(24.dp)) {
                Box(Modifier.padding(top = 40.dp)) { AppLogo(76.dp) }
                Text("Rapid File Manager", Modifier.padding(top = 20.dp), style = MaterialTheme.typography.headlineSmall)
                Text(
                    "To show and manage your files, the app needs access to all files on this phone. Your files stay on the phone.",
                    Modifier.padding(top = 12.dp, bottom = 24.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(::requestAccess, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small) { Text("Allow file access") }
            }
        }
    }

    private fun requestAccess() {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Main() {
        val screen = vm.screen
        val op by vm.operation.collectAsStateWithLifecycle()
        val snackbar = remember { SnackbarHostState() }
        val savedScroll = rememberSaveableStateHolder()
        var dialog by remember { mutableStateOf<Dialog?>(null) }
        val drawer = rememberDrawerState(DrawerValue.Closed)
        val scope = rememberCoroutineScope()
        val selecting = vm.selected.isNotEmpty()

        // Registered first, so that closing the menu or a selection still comes before it.
        var exiting by remember { mutableStateOf(false) }
        BackHandler(!selecting && vm.current == 0 && askOnExit) { exiting = true }
        BackHandler(selecting || vm.current > 0, vm::back)
        BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }
        LaunchedEffect(Unit) {
            for (m in vm.messages) {
                val result = try {
                    snackbar.showSnackbar(m.text, if (m.undo != null) "Undo" else null, duration = SnackbarDuration.Short)
                } finally {
                    vm.shown(m)
                }
                if (result == SnackbarResult.ActionPerformed) m.undo?.invoke()
            }
        }
        val slide = rememberTabSlide(vm)
        LaunchedEffect(Unit) { for (f in vm.toOpen) openFile(f) }
        LaunchedEffect(Unit) { for (path in vm.toEdit) EditActivity.open(this@MainActivity, path) }
        // The vault can also lock by itself, a while after the app was left.
        LaunchedEffect(vm.vaultOpen) { if (screen == Screen.Vault) vm.refresh() }
        val isWorking = op != null && op?.question == null
        LaunchedEffect(isWorking) {
            // Only a long operation needs a notification. Never cover our own question with Android's.
            if (isWorking) {
                delay(1500)
                maybeAskNotifications()
            }
        }

        ModalNavigationDrawer(
            drawerState = drawer,
            // Sideways swipes switch tabs; the menu opens with its button.
            gesturesEnabled = drawer.isOpen,
            drawerContent = {
                SideMenu(
                    vm.home, screen, vm.showHidden, { scope.launch { drawer.close() }; vm.toggleHidden() },
                    appLock, { scope.launch { drawer.close() }; toggleAppLock() },
                    (application as App).updater.currentVersion, { scope.launch { drawer.close() }; vm.checkForUpdate(byUser = true) },
                ) {
                    scope.launch { drawer.close() }
                    vm.goTo(it)
                }
            },
        ) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = {
                            if (screen is Screen.Search && !selecting) SearchField(vm.query, vm::search)
                            else if (selecting) Text("${vm.selected.size} selected", style = MaterialTheme.typography.titleLarge)
                            else TabStrip(vm.tabs.map { it.id }, vm.tabs.map { title(it.stack.last()) to icon(it.stack.last()) }, vm.current, slide::goTo, slide::close)
                        },
                        navigationIcon = {
                            if (selecting) SymbolButton(R.drawable.ic_close, "Clear selection", vm::back)
                            else if (screen is Screen.Search) SymbolButton(R.drawable.ic_arrow_back, "Back", vm::back)
                            else SymbolButton(R.drawable.ic_menu, "Menu") { scope.launch { drawer.open() } }
                        },
                        actions = {
                            when {
                                selecting -> SymbolButton(R.drawable.ic_select_all, "Select all", vm::toggleAll)
                                screen == Screen.Home -> {
                                    ViewButton(vm)
                                    SymbolButton(R.drawable.ic_search, "Search", vm::startSearch)
                                }
                                screen is Screen.Folder || screen is Screen.Media -> {
                                    if (screen is Screen.Folder) SymbolButton(R.drawable.ic_search, "Search", vm::startSearch)
                                    FolderMenu(vm, { dialog = Dialog.NewFolder }, { dialog = Dialog.NewFile })
                                }
                                else -> {
                                    if (screen is Screen.Search && vm.query.isNotEmpty()) {
                                        SymbolButton(R.drawable.ic_close, "Clear search") { vm.search("") }
                                    }
                                    if (screen == Screen.Bin && !vm.binItems.isNullOrEmpty()) {
                                        SymbolButton(R.drawable.ic_delete_forever, "Empty bin") { dialog = Dialog.Purge(vm.binItems.orEmpty()) }
                                    }
                                    if (screen == Screen.Duplicates && vm.duplicates != null) SymbolButton(R.drawable.ic_refresh, "Scan again", vm::scanDuplicates)
                                    if (screen == Screen.Vault && vm.vaultOpen) {
                                        SymbolButton(R.drawable.ic_edit, "Change PIN") { dialog = Dialog.ChangePin }
                                        SymbolButton(R.drawable.ic_lock, "Lock vault", vm::lockVault)
                                    }
                                    ViewButton(vm)
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Frame.bar,
                            scrolledContainerColor = Frame.bar,
                            navigationIconContentColor = Frame.text,
                            titleContentColor = Frame.text,
                            actionIconContentColor = Frame.text,
                        ),
                    )
                },
                bottomBar = {
                    val running = op
                    val clip = vm.clipboard
                    when {
                        selecting -> SelectionBar(
                            vm,
                            onRename = { vm.selected.values.toList().let { dialog = if (it.size == 1) Dialog.Rename(it[0]) else Dialog.RenameMany(vm.selectedInOrder()) } },
                            onEdit = { EditActivity.open(this@MainActivity, vm.selected.keys.first()); vm.selected.clear() },
                            onVault = { vm.moveToVault(vm.selected.values.toList()) },
                            onDetails = { dialog = Dialog.Details(vm.selected.values.toList()) },
                            onNewTab = { vm.openInNewTab(Screen.Folder(vm.selected.keys.first())) },
                            onCompress = { dialog = Dialog.Compress(vm.selected.values.toList()) },
                            onExtract = { dialog = Dialog.Extract(vm.selected.keys.first()) },
                            onOpenWith = { openElsewhere(vm.selected.values.first(), choose = true) },
                            onOpenAs = { dialog = Dialog.OpenWay(vm.selected.values.first()); vm.selected.clear() },
                            onShare = { share(vm.selected.values.toList()) },
                        )
                        running != null -> OperationBar(running, vm::cancelOperation)
                        else -> media?.takeUnless { PlayerActivity.onScreen || FloatingWindow.showing }?.let { MiniPlayer(it) { path -> PlayerActivity.open(this@MainActivity, path) } }
                    }
                },
                snackbarHost = { SnackbarHost(snackbar) },
                floatingActionButton = {
                    vm.clipboard?.takeIf { !selecting && op == null }?.let { PasteButtons(it, screen is Screen.Folder, vm::clearClipboard, vm::paste) }
                },
            ) { padding ->
                NextTabHint(slide, vm.tabs.map { title(it.stack.last()) to icon(it.stack.last()) }, vm.current)
                // Remembers the scroll position of every folder on the way back.
                savedScroll.SaveableStateProvider("${vm.tab.id}:${vm.tab.stack.size}:$screen") {
                    Box(Modifier.fillMaxSize().slidesWith(slide, !selecting)) {
                        when (screen) {
                            Screen.Home -> HomeScreen(vm, padding, { scope.launch { drawer.open() } }, ::openFile)
                            Screen.Analyzer -> AnalyzerScreen(vm, padding, ::openFile)
                            Screen.Cleaner -> CleanerScreen(vm, padding)
                            Screen.Bookmarks -> BookmarksScreen(vm, padding, ::openFile)
                            Screen.Apps -> AppsScreen(vm, padding)
                            Screen.Duplicates -> DuplicatesScreen(vm, padding, ::openFile)
                            Screen.Vault -> VaultScreen(vm, padding)
                            is Screen.Zip -> ZipScreen(vm, screen, padding, { dialog = Dialog.Extract(screen.path) }) { inside ->
                                val password = vm.passwordFor(screen.path)
                                if (vm.zip?.needsPassword == true && password == null) dialog = Dialog.OpenLocked(screen.path, inside)
                                else vm.openFromZip(screen.path, inside, password)
                            }
                            Screen.Bin -> BinScreen(padding) { dialog = Dialog.Bin(it) }
                            else -> BrowserScreen(vm, padding, ::openFile)
                        }
                    }
                }
            }
        }

        Dialogs(dialog) { dialog = it }
        if (exiting) ExitDialog(working = op != null, onStay = { exiting = false }) { dontAsk ->
            if (dontAsk) {
                askOnExit = false
                getSharedPreferences("settings", MODE_PRIVATE).edit { putBoolean("askOnExit", false) }
            }
            finish()
        }
        vm.update?.let { UpdateDialog(it, vm.updateProgress, vm::downloadUpdate, vm::postponeUpdate, vm::cancelUpdate) }
        picture?.let { PictureViewer(it, secure = it.path.startsWith((application as App).vaultPreviews.path)) { picture = null } }
        LaunchedEffect(vm.vaultOpen) { if (!vm.vaultOpen) picture = null }
        op?.question?.let { ConflictDialog(it) }
        if (vm.failures.isNotEmpty()) FailuresDialog(vm.failures) { vm.failures = emptyList() }
    }

    private fun icon(screen: Screen): Int = when (screen) {
        Screen.Home -> R.drawable.ic_home_fill
        Screen.Bin -> R.drawable.ic_delete
        Screen.Analyzer -> R.drawable.ic_pie_chart
        Screen.Cleaner -> R.drawable.ic_cleaning_services
        Screen.Bookmarks -> R.drawable.ic_star
        Screen.Apps -> R.drawable.ic_android
        Screen.Duplicates -> R.drawable.ic_content_copy
        Screen.Vault -> R.drawable.ic_lock
        is Screen.Zip -> R.drawable.ic_folder_zip
        is Screen.Media -> screen.category.icon
        else -> if (vm.home?.drives?.any { it.path == (screen as? Screen.Folder)?.path } == true) R.drawable.ic_smartphone else R.drawable.ic_folder_fill
    }

    private fun title(screen: Screen): String = when (screen) {
        Screen.Home -> "Home"
        Screen.Bin -> "Recycle bin"
        Screen.Analyzer -> "Space analyzer"
        Screen.Cleaner -> "Cleaner"
        Screen.Bookmarks -> "Favorites"
        Screen.Apps -> "Apps"
        Screen.Duplicates -> "Duplicates"
        Screen.Vault -> "Vault"
        is Screen.Zip -> screen.path.substringAfterLast('/')
        is Screen.Media -> screen.category.label
        is Screen.Search -> "Search"
        is Screen.Folder -> vm.home?.drives?.firstOrNull { it.path == screen.path }?.name ?: screen.path.substringAfterLast('/')
    }

    @Composable
    private fun BinScreen(padding: PaddingValues, onPick: (BinItem) -> Unit) {
        val items = vm.binItems
        when {
            items == null -> Box(Modifier.padding(padding)) { SlowLoading() }
            items.isEmpty() -> Notice("The bin is empty", null)
            else -> Files(vm.gridView, padding = padding) {
                wide {
                    Text(
                        vm.binSize?.let { "Using ${bytes(it)}" } ?: "Measuring…",
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(items, key = { it.id }) {
                    FileItem(vm.gridView, it.entry, "Deleted ${day(it.deletedAt)}", day(it.deletedAt), false, { onPick(it) })
                }
            }
        }
    }

    @Composable
    private fun Dialogs(dialog: Dialog?, set: (Dialog?) -> Unit) {
        if (dialog == null) return
        val close = { set(null) }
        val taken = remember(vm.content) {
            (vm.content as? Content.Ready)?.items?.mapTo(HashSet()) { it.name.lowercase() } ?: emptySet()
        }
        when (dialog) {
            Dialog.NewFolder -> NameDialog("New folder", "Create", "", false, taken, close) { close(); vm.createFolder(it) }
            Dialog.NewFile -> NameDialog("New text file", "Create", "New file.txt", true, taken, close) { close(); vm.createFile(it) }
            is Dialog.Rename -> NameDialog("Rename", "Rename", dialog.entry.name, !dialog.entry.isDirectory, taken, close, renaming = true) {
                close()
                vm.rename(dialog.entry, it)
            }
            is Dialog.RenameMany -> RenameManyDialog(dialog.entries, taken, close) { close(); vm.batchRename(dialog.entries, it) }
            Dialog.ChangePin -> ChangePinDialog(vm, close)
            is Dialog.OpenWay -> {
                val ext = dialog.entry.extension
                OpenAsDialog(dialog.entry.name, ext, defaultWay(ext), close, { close(); setDefaultWay(ext, null) }) { way, always ->
                    close()
                    if (always && ext.isNotEmpty()) setDefaultWay(ext, way)
                    openAs(dialog.entry, way)
                }
            }
            is Dialog.Details -> DetailsDialog(dialog.entries, vm, close)
            is Dialog.Bin -> AlertDialog(
                onDismissRequest = close,
                title = { Text(dialog.item.entry.name, style = MaterialTheme.typography.titleLarge) },
                text = { Text("Was in ${dialog.item.originalPath.substringBeforeLast('/')}", style = MaterialTheme.typography.bodyMedium) },
                confirmButton = { TextButton({ close(); vm.restore(listOf(dialog.item)) }) { Text("Restore") } },
                dismissButton = {
                    TextButton({ set(Dialog.Purge(listOf(dialog.item))) }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                },
            )
            is Dialog.Compress -> CompressDialog(dialog.entries, taken, close) { name, password ->
                close()
                vm.compress(dialog.entries, name, password)
            }
            is Dialog.Extract -> ExtractDialog(vm, dialog.zip, close) { password, newFolder ->
                close()
                vm.extract(dialog.zip, password, newFolder)
            }
            is Dialog.OpenLocked -> PasswordDialog(close) {
                close()
                vm.openFromZip(dialog.zip, dialog.inside, it)
            }
            is Dialog.Purge -> ConfirmDeleteDialog(dialog.items.size, close) { close(); vm.deleteForever(dialog.items) }
        }
    }

    private fun maybeAskNotifications() {
        if (Build.VERSION.SDK_INT < 33) return
        val permission = Manifest.permission.POST_NOTIFICATIONS
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED || prefs.getBoolean("askedNotifications", false)) return
        prefs.edit { putBoolean("askedNotifications", true) }
        askNotifications.launch(permission)
    }

    private fun uriOf(path: String): Uri = FileProvider.getUriForFile(this, "$packageName.files", File(path))

    private fun mimeOf(entry: FileEntry): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(entry.extension) ?: "application/octet-stream"

    /** Documents, archives, videos and music open inside the app, pictures in the gallery, the rest in the app Android picks. */
    private fun openFile(entry: FileEntry): Unit = when {
        isFromVault(entry) -> openFromVault(entry)
        vm.isAppsOwn(entry.path) -> vm.fetchAppsFile(entry, ::openFile)
        defaultWay(entry.extension) != null -> openAs(entry, defaultWay(entry.extension)!!)
        ArchiveNames.isArchive(entry.name) -> vm.open(Screen.Zip(entry.path))
        Kind.of(entry.extension) == Kind.IMAGE -> openInGallery(entry)
        PlayerActivity.canPlay(Kind.of(entry.extension)) -> PlayerActivity.open(this, entry.path)
        Office.canOpen(entry.name) -> Office.open(this, File(entry.path))
        else -> openElsewhere(entry, choose = false)
    }

    // "Open as": a chosen way to open a kind of file, kept per extension.
    private val ways by lazy { getSharedPreferences("openAs", MODE_PRIVATE) }

    private fun defaultWay(extension: String): OpenAs? =
        extension.takeIf { it.isNotEmpty() }?.let { ways.getString(it, null) }?.let { name -> OpenAs.entries.firstOrNull { it.name == name } }

    private fun setDefaultWay(extension: String, way: OpenAs?) {
        ways.edit { if (way == null) remove(extension) else putString(extension, way.name) }
        if (way == null) vm.say(".$extension files open the usual way again")
        else vm.say(".$extension files now open as ${way.label.lowercase()}. Change it with Open as")
    }

    private fun openAs(entry: FileEntry, way: OpenAs) {
        val file = File(entry.path)
        when (way) {
            OpenAs.TEXT -> EditActivity.open(this, entry.path)
            OpenAs.VIDEO -> PlayerActivity.open(this, entry.path, asVideo = true)
            OpenAs.MUSIC -> PlayerActivity.open(this, entry.path, asVideo = false)
            OpenAs.PICTURE -> picture = file
            OpenAs.PDF -> Office.open(this, file, asPdf = true)
            OpenAs.DOCUMENT -> Office.open(this, file, asPdf = false)
            OpenAs.ARCHIVE -> vm.open(Screen.Zip(entry.path))
            OpenAs.OTHER -> openElsewhere(entry, choose = true)
        }
    }

    private fun isFromVault(entry: FileEntry) = entry.path.startsWith((application as App).vaultPreviews.path + "/")

    /** Another app could keep its own copy of a decrypted file, so vault files open only inside this app. */
    private fun openFromVault(entry: FileEntry) {
        val kind = Kind.of(entry.extension)
        when {
            kind == Kind.IMAGE -> picture = File(entry.path)
            PlayerActivity.canPlay(kind) -> PlayerActivity.open(this, entry.path)
            Office.canOpen(entry.name) -> Office.open(this, File(entry.path))
            else -> vm.say("This file can only be opened by another app. Take it out of the vault first")
        }
    }

    private fun openInGallery(entry: FileEntry) {
        lifecycleScope.launch {
            val (uri, gallery) = withContext(Dispatchers.IO) {
                (application as App).media.pictureUri(entry.path) to galleryPackage()
            }
            val view = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri ?: uriOf(entry.path), mimeOf(entry))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .setPackage(gallery)
            try {
                startActivity(view)
            } catch (_: ActivityNotFoundException) {
                openElsewhere(entry, choose = false)
            } catch (_: SecurityException) {
                openElsewhere(entry, choose = false)
            }
        }
    }

    /** The gallery that came with the phone. Google Photos counts only when there is no other. */
    private fun galleryPackage(): String? {
        val galleries = packageManager
            .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_GALLERY), 0)
            .map { it.activityInfo.applicationInfo }
        return galleries.minByOrNull {
            (if (it.flags and ApplicationInfo.FLAG_SYSTEM != 0) 0 else 2) + (if (it.packageName == "com.google.android.apps.photos") 1 else 0)
        }?.packageName
    }

    private fun openElsewhere(entry: FileEntry, choose: Boolean) {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uriOf(entry.path), mimeOf(entry))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(if (choose) Intent.createChooser(intent, null) else intent)
        } catch (_: ActivityNotFoundException) {
            vm.post(Message("No app can open this file"))
        }
    }

    private fun share(entries: List<FileEntry>) {
        if (entries.any { it.isDirectory }) {
            vm.post(Message("Folders can't be shared"))
            return
        }
        if (entries.size > MAX_SHARE) {
            vm.post(Message("You can share up to $MAX_SHARE files at once"))
            return
        }
        val uris = entries.map { uriOf(it.path) }
        // "image/*" for a mix of pictures, so that apps which only take pictures are offered too.
        val types = entries.map(::mimeOf).distinct()
        val type = types.singleOrNull() ?: types.map { it.substringBefore('/') }.distinct().singleOrNull()?.let { "$it/*" } ?: "*/*"
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        intent.setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        startActivity(Intent.createChooser(intent, null))
    }

    private companion object {
        const val MAX_SHARE = 200
    }
}
