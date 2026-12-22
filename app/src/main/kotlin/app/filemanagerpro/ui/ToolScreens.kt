package app.filemanagerpro.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import app.filemanagerpro.AppItem
import app.filemanagerpro.Category
import app.filemanagerpro.Content
import app.filemanagerpro.MainViewModel
import app.filemanagerpro.R
import app.filemanagerpro.Screen
import app.filemanagerpro.engine.FileEntry
import app.filemanagerpro.internalRoot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun Category.color() = when (this) {
    Category.IMAGES -> Color(0xFFF5A800)
    Category.VIDEOS -> Color(0xFF12BFA4)
    Category.AUDIO -> Color(0xFFF4476B)
    Category.DOCUMENTS -> Color(0xFF2B82F0)
    Category.ARCHIVES -> Color(0xFF9A6B45)
    Category.APKS -> Color(0xFFB944D8)
}

/** What fills the phone, and the biggest files, which can be selected like anywhere else. */
@Composable
fun AnalyzerScreen(vm: MainViewModel, padding: PaddingValues, openFile: (FileEntry) -> Unit) {
    val context = LocalContext.current
    val sizes = vm.sizes
    val drive = vm.home?.drives?.firstOrNull { it.isPrimary }
    if (sizes == null || drive == null) {
        Box(Modifier.padding(padding)) { SlowLoading() }
        return
    }
    val known = Category.entries.map { Triple(it.label, it.color(), sizes[it] ?: 0L) }
    val other = (drive.used - known.sumOf { it.third }).coerceAtLeast(0)
    val parts = known + Triple("Apps, system and other", Color(0xFF8A94A0), other)
    val largest = (vm.content as? Content.Ready)?.items.orEmpty()
    Files(vm.gridView, padding = padding) {
        wide {
            Column(Modifier.padding(16.dp)) {
                Text("${context.bytes(drive.used)} used of ${context.bytes(drive.total)}", style = MaterialTheme.typography.titleLarge)
                Row(
                    Modifier.padding(vertical = 14.dp).fillMaxWidth().height(14.dp).clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    for ((_, color, size) in parts) {
                        if (size > 0) Box(Modifier.weight(size.toFloat()).fillMaxHeight().background(color))
                    }
                    if (drive.free > 0) Box(Modifier.weight(drive.free.toFloat()))
                }
                for ((i, part) in parts.withIndex()) {
                    val category = Category.entries.getOrNull(i)
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = category != null) { category?.let { vm.open(Screen.Media(it)) } }.padding(vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(12.dp).background(part.second, CircleShape))
                        Text(part.first, Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
                        Text(context.bytes(part.third), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (largest.isNotEmpty()) wide { SectionTitle("Largest files") }
        items(largest, key = { it.path }) { f ->
            FileItem(
                vm.gridView,
                f,
                "${context.bytes(f.size)}  ·  ${f.path.substringBeforeLast('/').removePrefix("$internalRoot/")}",
                context.bytes(f.size),
                vm.selected.containsKey(f.path),
                { if (vm.selected.isNotEmpty()) vm.toggle(f) else openFile(f) },
                { vm.toggle(f) },
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium)
}

/** Nothing is removed unless it is ticked here and confirmed. */
@Composable
fun CleanerScreen(vm: MainViewModel, padding: PaddingValues) {
    val context = LocalContext.current
    val report = vm.junk
    if (report == null) {
        Column(Modifier.padding(padding)) {
            SlowLoading()
            Text("Looking for files you may not need…", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
        }
        return
    }
    val bin = vm.binItems.orEmpty()
    if (report.temporary.isEmpty() && report.emptyFolders.isEmpty() && report.installers.isEmpty() && bin.isEmpty()) {
        Notice("Nothing to clean", "No temporary files, empty folders or installers were found.")
        return
    }
    val ticked = remember(report) {
        mutableStateMapOf<String, FileEntry>().apply { putAll((report.temporary + report.emptyFolders).associateBy { it.path }) }
    }
    var withBin by remember(report) { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val size = ticked.values.sumOf { it.size } + if (withBin) vm.binSize ?: 0 else 0
    val count = ticked.size + if (withBin) bin.size else 0

    Column(Modifier.fillMaxSize().padding(padding)) {
        Files(vm.gridView, Modifier.weight(1f)) {
            group(vm.gridView, "Temporary files", "Left behind by apps, unchanged for over a day", report.temporary, ticked)
            group(vm.gridView, "Empty folders", "Contain no files at all", report.emptyFolders, ticked)
            group(vm.gridView, "App installers", "APK files. Installed apps keep working without them", report.installers, ticked)
            if (bin.isNotEmpty()) {
                wide {
                    TickRow("Recycle bin", "${MainViewModel.items(bin.size)}  ·  ${context.bytes(vm.binSize ?: 0)}", withBin, true) { withBin = !withBin }
                }
            }
        }
        Button({ asking = true }, Modifier.fillMaxWidth().padding(16.dp).height(48.dp), enabled = count > 0, shape = MaterialTheme.shapes.small) {
            Text(if (count == 0) "Nothing selected" else "Clean ${MainViewModel.items(count)}  ·  ${context.bytes(size)}")
        }
    }
    if (asking) {
        ConfirmDeleteDialog(count, { asking = false }) {
            asking = false
            vm.clean(ticked.values.toList(), withBin)
        }
    }
}

private fun LazyGridScope.group(grid: Boolean, title: String, about: String, files: List<FileEntry>, ticked: MutableMap<String, FileEntry>) {
    if (files.isEmpty()) return
    wide(title) {
        val all = files.all { it.path in ticked }
        TickRow(title, about, all, true) {
            if (all) files.forEach { ticked.remove(it.path) } else ticked.putAll(files.associateBy { it.path })
        }
    }
    items(files, key = { it.path }) { f ->
        val context = LocalContext.current
        val place = f.path.substringBeforeLast('/').removePrefix(internalRoot).trimStart('/').ifEmpty { "Internal storage" }
        val tick = { if (ticked.remove(f.path) == null) ticked[f.path] = f }
        if (grid) FileCell(f, f.path in ticked, tick, tick, if (f.isDirectory) place else context.bytes(f.size))
        else TickRow(f.name, if (f.isDirectory) place else "${context.bytes(f.size)}  ·  $place", f.path in ticked, false, tick)
    }
}

@Composable
private fun TickRow(title: String, detail: String, on: Boolean, isHeading: Boolean, onClick: () -> Unit) {
    val type = MaterialTheme.typography
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = if (isHeading) 4.dp else 20.dp, end = 16.dp, top = if (isHeading) 8.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(on, { onClick() })
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Text(title, style = if (isHeading) type.titleMedium else type.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(detail, style = type.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun BookmarksScreen(vm: MainViewModel, padding: PaddingValues) {
    if (vm.bookmarks.isEmpty()) {
        Notice("No bookmarks yet", "Open a folder and choose Add bookmark from the menu.")
        return
    }
    Files(vm.gridView, padding = padding) {
        items(vm.bookmarks, key = { it }) {
            if (vm.gridView) BookmarkCell(it, onRemove = { vm.toggleBookmark(it) }) { vm.open(Screen.Folder(it)) }
            else BookmarkRow(it, { vm.open(Screen.Folder(it)) }) { vm.toggleBookmark(it) }
        }
    }
}

private fun folderAt(path: String) = FileEntry(path, path.substringAfterLast('/'), true, 0, 0)

/** Holding it offers to remove the bookmark. */
@Composable
fun BookmarkCell(path: String, modifier: Modifier = Modifier, onRemove: (() -> Unit)? = null, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box(modifier) {
        FileCell(remember(path) { folderAt(path) }, false, onClick, { if (onRemove != null) menu = true else onClick() })
        if (onRemove != null) {
            DropdownMenu(menu, { menu = false }) { MenuRow("Remove bookmark", R.drawable.ic_close) { menu = false; onRemove() } }
        }
    }
}

@Composable
fun BookmarkRow(path: String, onClick: () -> Unit, onRemove: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 4.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        FileMark(remember(path) { folderAt(path) }, 38.dp)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(path.substringAfterLast('/'), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                path.substringBeforeLast('/').replace(internalRoot, "Internal storage"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onRemove != null) SymbolButton(R.drawable.ic_close, "Remove bookmark", onRemove)
    }
}

@Composable
fun AppsScreen(vm: MainViewModel, padding: PaddingValues) {
    val context = LocalContext.current
    val apps = vm.apps
    var picked by remember { mutableStateOf<AppItem?>(null) }
    // Android removes the app after its own prompt has closed, so wait for the news instead of guessing.
    DisposableEffect(Unit) {
        val removed = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = vm.refresh()
        }
        val filter = IntentFilter(Intent.ACTION_PACKAGE_REMOVED).apply { addDataScheme("package") }
        ContextCompat.registerReceiver(context, removed, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(removed) }
    }
    fun uninstall(app: AppItem) {
        runCatching { context.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}"))) }
    }
    // Apps that came with the phone can't be uninstalled; their options are shown instead.
    fun hold(app: AppItem) = if (app.isSystem) picked = app else uninstall(app)
    if (apps == null) {
        Box(Modifier.padding(padding)) { SlowLoading() }
        return
    }
    Files(vm.gridView, padding = padding) {
        items(apps, key = { it.packageName }) { app ->
            if (vm.gridView) Column(
                Modifier.fillMaxWidth().combinedClickable(onLongClickLabel = "Uninstall", onLongClick = { hold(app) }) { picked = app }.padding(horizontal = 4.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AppIcon(app.packageName, 52.dp)
                Text(
                    app.label,
                    Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                Text(context.bytes(app.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else Row(
                Modifier.fillMaxWidth().combinedClickable(onLongClickLabel = "Uninstall", onLongClick = { hold(app) }) { picked = app }.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                AppIcon(app.packageName)
                Column {
                    Text(app.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        context.bytes(app.size) + if (app.isSystem) "  ·  System app" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    picked?.let { app ->
        val target = Uri.parse("package:${app.packageName}")
        fun go(intent: Intent?) {
            picked = null
            if (intent != null) runCatching { context.startActivity(intent) }
        }
        AlertDialog(
            onDismissRequest = { picked = null },
            title = { Text(app.label, style = MaterialTheme.typography.titleLarge) },
            text = {
                Column {
                    TextButton({ go(context.packageManager.getLaunchIntentForPackage(app.packageName)) }) { Text("Open") }
                    TextButton({ go(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, target)) }) { Text("App info and cache") }
                    if (!app.isSystem) {
                        TextButton({ picked = null; uninstall(app) }) { Text("Uninstall", color = MaterialTheme.colorScheme.error) }
                    }
                }
            },
            confirmButton = { TextButton({ picked = null }) { Text("Close") } },
        )
    }
}

@Composable
private fun AppIcon(packageName: String, size: Dp = 42.dp) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, packageName) {
        value = withContext(Dispatchers.IO) {
            try {
                context.packageManager.getApplicationIcon(packageName).toBitmap(144, 144).asImageBitmap()
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        }
    }
    Box(Modifier.size(size)) { icon?.let { Image(it, null, Modifier.fillMaxSize()) } }
}
