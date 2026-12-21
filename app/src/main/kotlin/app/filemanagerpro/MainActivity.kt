package app.filemanagerpro

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.filemanagerpro.engine.BinItem
import app.filemanagerpro.engine.FileEntry
import app.filemanagerpro.ui.AppTheme
import app.filemanagerpro.ui.BrowserScreen
import app.filemanagerpro.ui.ConfirmDeleteDialog
import app.filemanagerpro.ui.ConflictDialog
import app.filemanagerpro.ui.DetailsDialog
import app.filemanagerpro.ui.FailuresDialog
import app.filemanagerpro.ui.FileRow
import app.filemanagerpro.ui.FolderBar
import app.filemanagerpro.ui.Frame
import app.filemanagerpro.ui.HomeScreen
import app.filemanagerpro.ui.NameDialog
import app.filemanagerpro.ui.Notice
import app.filemanagerpro.ui.OperationBar
import app.filemanagerpro.ui.PasteBar
import app.filemanagerpro.ui.SelectionBar
import app.filemanagerpro.ui.SideMenu
import app.filemanagerpro.ui.SlowLoading
import app.filemanagerpro.ui.SymbolButton
import app.filemanagerpro.ui.bytes
import app.filemanagerpro.ui.day
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

private sealed interface Dialog {
    data object NewFolder : Dialog
    data class Rename(val entry: FileEntry) : Dialog
    data class Details(val entries: List<FileEntry>) : Dialog
    data class Bin(val item: BinItem) : Dialog
    data class Purge(val items: List<BinItem>) : Dialog
}

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // White status bar icons: the bar behind them is always dark.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        setContent { AppTheme { if (vm.hasAccess) Main() else Welcome() } }
    }

    override fun onResume() {
        super.onResume()
        vm.onResume()
    }

    @Composable
    private fun Welcome() {
        Scaffold(topBar = { Box(Modifier.fillMaxWidth().background(Frame.bar).statusBarsPadding()) }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(24.dp)) {
                Text("File Manager Pro", Modifier.padding(top = 48.dp), style = MaterialTheme.typography.headlineSmall)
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

        BackHandler(selecting || vm.stack.size > 1, vm::back)
        BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }
        LaunchedEffect(Unit) {
            for (m in vm.messages) {
                val result = snackbar.showSnackbar(m.text, if (m.undo != null) "Undo" else null, duration = SnackbarDuration.Short)
                if (result == SnackbarResult.ActionPerformed) m.undo?.invoke()
            }
        }
        LaunchedEffect(op != null) {
            // Only a long operation needs a notification, so don't ask before one happens.
            if (op != null) {
                delay(1500)
                maybeAskNotifications()
            }
        }

        ModalNavigationDrawer(
            drawerState = drawer,
            gesturesEnabled = !selecting,
            drawerContent = {
                SideMenu(vm.home, screen, vm.showHidden, { scope.launch { drawer.close() }; vm.toggleHidden() }) {
                    scope.launch { drawer.close() }
                    vm.goTo(it)
                }
            },
        ) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = {
                            Text(
                                if (selecting) "${vm.selected.size} selected" else title(screen),
                                maxLines = 1,
                                overflow = TextOverflow.MiddleEllipsis,
                                style = MaterialTheme.typography.titleLarge,
                            )
                        },
                        navigationIcon = {
                            if (selecting) SymbolButton(R.drawable.ic_close, "Clear selection", vm::back)
                            else SymbolButton(R.drawable.ic_menu, "Menu") { scope.launch { drawer.open() } }
                        },
                        actions = {
                            when {
                                selecting -> SymbolButton(R.drawable.ic_select_all, "Select all", vm::toggleAll)
                                screen == Screen.Bin && !vm.binItems.isNullOrEmpty() ->
                                    TextButton({ dialog = Dialog.Purge(vm.binItems.orEmpty()) }) { Text("Empty bin", color = Frame.text) }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Frame.bar,
                            scrolledContainerColor = Frame.bar,
                            navigationIconContentColor = Frame.accent,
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
                            onRename = { dialog = Dialog.Rename(vm.selected.values.first()) },
                            onDetails = { dialog = Dialog.Details(vm.selected.values.toList()) },
                            onShare = { share(vm.selected.values.toList()) },
                        )
                        running != null -> OperationBar(running, vm::cancelOperation)
                        clip != null && screen is Screen.Folder -> PasteBar(clip, vm::clearClipboard, vm::paste)
                        screen is Screen.Folder || screen is Screen.Media -> FolderBar(vm) { dialog = Dialog.NewFolder }
                    }
                },
                snackbarHost = { SnackbarHost(snackbar) },
            ) { padding ->
                // Remembers the scroll position of every folder on the way back.
                savedScroll.SaveableStateProvider("${vm.stack.size}:$screen") {
                    when (screen) {
                        Screen.Home -> HomeScreen(vm.home, padding, vm::open, ::openFile)
                        Screen.Bin -> BinScreen(padding) { dialog = Dialog.Bin(it) }
                        else -> BrowserScreen(vm, padding, ::openFile)
                    }
                }
            }
        }

        Dialogs(dialog) { dialog = it }
        op?.question?.let { ConflictDialog(it) }
        if (vm.failures.isNotEmpty()) FailuresDialog(vm.failures) { vm.failures = emptyList() }
    }

    private fun title(screen: Screen): String = when (screen) {
        Screen.Home -> "File Manager Pro"
        Screen.Bin -> "Recycle bin"
        is Screen.Media -> screen.category.label
        is Screen.Folder -> vm.home?.drives?.firstOrNull { it.path == screen.path }?.name ?: screen.path.substringAfterLast('/')
    }

    @Composable
    private fun BinScreen(padding: PaddingValues, onPick: (BinItem) -> Unit) {
        val items = vm.binItems
        when {
            items == null -> Box(Modifier.padding(padding)) { SlowLoading() }
            items.isEmpty() -> Notice("The recycle bin is empty", "Deleted files stay here until you empty the bin.")
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
                item {
                    Text(
                        vm.binSize?.let { "Using ${bytes(it)}" } ?: "Measuring…",
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(items, key = { it.id }) {
                    FileRow(it.entry, "Deleted ${day(it.deletedAt)}", false, { onPick(it) }, { onPick(it) })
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
            is Dialog.Rename -> NameDialog("Rename", "Rename", dialog.entry.name, !dialog.entry.isDirectory, taken, close) {
                close()
                vm.rename(dialog.entry, it)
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
            is Dialog.Purge -> ConfirmDeleteDialog(dialog.items.size, close) { close(); vm.deleteForever(dialog.items) }
        }
    }

    private fun maybeAskNotifications() {
        if (Build.VERSION.SDK_INT < 33) return
        val permission = Manifest.permission.POST_NOTIFICATIONS
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED || prefs.getBoolean("askedNotifications", false)) return
        prefs.edit().putBoolean("askedNotifications", true).apply()
        askNotifications.launch(permission)
    }

    private fun uriOf(path: String): Uri = FileProvider.getUriForFile(this, "$packageName.files", File(path))

    private fun mimeOf(entry: FileEntry): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(entry.extension) ?: "application/octet-stream"

    private fun openFile(entry: FileEntry) {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uriOf(entry.path), mimeOf(entry))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            vm.messages.trySend(Message("No app on this phone can open this file"))
        }
    }

    private fun share(entries: List<FileEntry>) {
        if (entries.size > MAX_SHARE) {
            vm.messages.trySend(Message("You can share up to $MAX_SHARE files at once"))
            return
        }
        val uris = entries.map { uriOf(it.path) }
        val type = entries.map(::mimeOf).distinct().singleOrNull() ?: "*/*"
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
