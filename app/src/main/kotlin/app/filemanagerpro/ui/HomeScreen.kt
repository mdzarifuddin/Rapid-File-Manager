package app.filemanagerpro.ui

import android.os.Environment
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanagerpro.Category
import app.filemanagerpro.Drive
import app.filemanagerpro.HomeData
import app.filemanagerpro.MainViewModel
import app.filemanagerpro.R
import app.filemanagerpro.Screen
import app.filemanagerpro.engine.FileEntry

private class Shortcut(val label: String, val icon: Int, val target: Screen)

private val downloads: Screen
    get() = Screen.Folder(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path)

@Composable
fun HomeScreen(vm: MainViewModel, padding: PaddingValues, openMenu: () -> Unit, openFile: (FileEntry) -> Unit) {
    val data = vm.home ?: return Box(Modifier.fillMaxSize().padding(padding)) { SlowLoading() }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding).padding(horizontal = 12.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            KindButton("Images", R.drawable.ic_image_fill, Color(0xFFFFC61A), Color(0xFFF39C00)) { vm.open(Screen.Media(Category.IMAGES)) }
            KindButton("Videos", R.drawable.ic_videocam_fill, Color(0xFF2CDCC4), Color(0xFF0EAE95)) { vm.open(Screen.Media(Category.VIDEOS)) }
            KindButton("Documents", R.drawable.ic_description_fill, Color(0xFF3DA5FB), Color(0xFF1F6FEB)) { vm.open(Screen.Media(Category.DOCUMENTS)) }
            KindButton("Music", R.drawable.ic_music_note, Color(0xFFFF6B88), Color(0xFFF03A60)) { vm.open(Screen.Media(Category.AUDIO)) }
            KindButton("Apps", R.drawable.ic_android, Color(0xFFDB62F0), Color(0xFFA633CC)) { vm.open(Screen.Apps) }
        }
        for (pair in data.drives.chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (d in pair) StorageCard(d, Modifier.weight(1f)) { vm.open(Screen.Folder(d.path)) }
            }
        }
        Card(Modifier.clickable { vm.open(Screen.Analyzer) }) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(34.dp).drawBehind {
                        drawArc(Color(0xFF2B82F0), 45f, 225f, true)
                        drawArc(Color(0xFF85BDF9), 270f, 90f, true)
                        drawArc(Color(0xFFFFC014), 0f, 45f, true)
                    },
                )
                Text("Space analyzer", Modifier.padding(start = 14.dp), style = MaterialTheme.typography.titleMedium)
            }
        }
        Card {
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                ToolButton("Cleaner", R.drawable.ic_cleaning_services_fill) { vm.open(Screen.Cleaner) }
                ToolButton("Recycle bin", R.drawable.ic_delete_fill) { vm.open(Screen.Bin) }
                ToolButton("Downloads", R.drawable.ic_download) { vm.open(downloads) }
                ToolButton("All tools", R.drawable.ic_grid_view_fill, openMenu)
            }
        }
        Card {
            Row(Modifier.padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("New files", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                IconButton(vm::toggleNewFiles) {
                    Symbol(
                        if (vm.showNewFiles) R.drawable.ic_visibility else R.drawable.ic_visibility_off,
                        if (vm.showNewFiles) "Hide new files" else "Show new files",
                        MaterialTheme.colorScheme.outline,
                    )
                }
            }
            if (vm.showNewFiles) {
                key(vm.gridView) { NewFiles(vm.gridView, data.recent, openFile) { vm.open(Screen.Folder(it.path.substringBeforeLast('/'))) } }
            }
        }
        Card {
            Text("Favorites", Modifier.padding(start = 16.dp, top = 14.dp, bottom = 6.dp), style = MaterialTheme.typography.titleMedium)
            if (vm.bookmarks.isEmpty()) {
                Text(
                    "Hold a file, then More, Add to favorites",
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            key(vm.gridView) { FirstBookmarks(vm.gridView, vm.bookmarks.take(4)) { openFavorite(vm, it, openFile) } }
            if (vm.bookmarks.isNotEmpty()) Text(
                "View all  >",
                Modifier.fillMaxWidth().clickable { vm.open(Screen.Bookmarks) }.padding(14.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

// The grid and the list are always called under key(grid). Without it Compose reuses the state of one view
// for the other and the app crashes when the view is switched.
@Composable
private fun NewFiles(grid: Boolean, files: List<FileEntry>, onOpen: (FileEntry) -> Unit, onShowFolder: (FileEntry) -> Unit) {
    if (grid) {
        files.chunked(4).forEach { four ->
            CellRow(four) { f, slot -> FileCell(f, false, { onOpen(f) }, { onShowFolder(f) }, modifier = slot) }
        }
    } else {
        files.forEach { f -> key(f.path) { FileRow(f, fileDetail(f), false, { onOpen(f) }, { onShowFolder(f) }) } }
    }
}

@Composable
private fun FirstBookmarks(grid: Boolean, paths: List<String>, onOpen: (String) -> Unit) {
    if (grid) {
        CellRow(paths) { b, slot -> BookmarkCell(b, slot) { onOpen(b) } }
    } else {
        paths.forEach { b -> key(b) { BookmarkRow(b, { onOpen(b) }) } }
    }
}

/** Four equal places, so that a short row lines up with a full one. */
@Composable
private fun <T> CellRow(items: List<T>, cell: @Composable (T, Modifier) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
        for (i in 0 until 4) {
            val item = items.getOrNull(i)
            if (item == null) Spacer(Modifier.weight(1f)) else cell(item, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer).then(modifier), content = content)
}

/** Wide rounded button for a kind of file, each in its own color. */
@Composable
private fun RowScope.KindButton(label: String, icon: Int, top: Color, bottom: Color, onClick: () -> Unit) {
    Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(56.dp, 40.dp).background(Brush.verticalGradient(listOf(top, bottom)), CircleShape), Alignment.Center) {
            Icon(painterResource(icon), null, Modifier.size(24.dp), Color.White)
        }
        Text(label, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
    }
}

@Composable
private fun RowScope.ToolButton(label: String, icon: Int, onClick: () -> Unit) {
    Column(Modifier.weight(1f).clickable(onClick = onClick).padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(painterResource(icon), null, Modifier.size(28.dp), MaterialTheme.colorScheme.primary)
        Text(label, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
    }
}

@Composable
private fun StorageCard(drive: Drive, modifier: Modifier, onClick: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val fraction = if (drive.total > 0) drive.used.toFloat() / drive.total else 0f
    val ring = if (fraction > 0.95f) colors.error else colors.primary
    Row(
        modifier.clip(RoundedCornerShape(12.dp)).background(colors.surfaceContainer).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(46.dp).drawBehind {
                val w = 4.dp.toPx()
                val box = Size(size.width - w, size.height - w)
                drawArc(colors.surfaceVariant, 0f, 360f, false, Offset(w / 2, w / 2), box, style = Stroke(w))
                drawArc(ring, -90f, 360f * fraction, false, Offset(w / 2, w / 2), box, style = Stroke(w, cap = StrokeCap.Round))
            },
            Alignment.Center,
        ) {
            Text("${(fraction * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
        }
        Column(Modifier.padding(start = 10.dp)) {
            Text(drive.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${context.bytes(drive.used)} / ${context.bytes(drive.total)}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun SideMenu(
    data: HomeData?,
    current: Screen,
    showHidden: Boolean,
    onToggleHidden: () -> Unit,
    appLock: Boolean,
    onToggleLock: () -> Unit,
    version: String,
    onCheckForUpdate: () -> Unit,
    goTo: (Screen) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    // A Surface, so every text in the menu gets the right color in dark mode too.
    Surface(Modifier.width(290.dp).fillMaxHeight(), color = colors.surfaceContainer) {
    Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()) {
        Column(Modifier.fillMaxWidth().background(Frame.bar).statusBarsPadding().padding(16.dp)) {
            AppLogo()
            Spacer(Modifier.height(10.dp))
            Text("Rapid File Manager", style = MaterialTheme.typography.headlineSmall, color = Frame.text)
        }
        // Only what Home doesn't already show: the kinds of files on Home are not repeated here.
        MenuGroup("Files") {
            for (d in data?.drives.orEmpty()) {
                val target = Screen.Folder(d.path)
                MenuItem(d.name, if (d.isPrimary) R.drawable.ic_smartphone else R.drawable.ic_sd_card, current == target) { goTo(target) }
            }
            Item(Shortcut("Downloads", R.drawable.ic_download, downloads), current, goTo)
            Item(Shortcut("Favorites", R.drawable.ic_star, Screen.Bookmarks), current, goTo)
            Item(Shortcut(Category.ARCHIVES.label, Category.ARCHIVES.icon, Screen.Media(Category.ARCHIVES)), current, goTo)
            Item(Shortcut(Category.APKS.label, Category.APKS.icon, Screen.Media(Category.APKS)), current, goTo)
        }
        MenuGroup("Tools") {
            Item(Shortcut("Space analyzer", R.drawable.ic_pie_chart, Screen.Analyzer), current, goTo)
            Item(Shortcut("Cleaner", R.drawable.ic_cleaning_services, Screen.Cleaner), current, goTo)
            Item(Shortcut("Duplicates", R.drawable.ic_content_copy, Screen.Duplicates), current, goTo)
            Item(Shortcut("Recycle bin", R.drawable.ic_delete, Screen.Bin), current, goTo)
        }
        MenuGroup("Privacy") {
            Item(Shortcut("Vault", R.drawable.ic_lock, Screen.Vault), current, goTo)
            MenuItem(if (appLock) "Turn off app lock" else "Turn on app lock", R.drawable.ic_lock, false, onToggleLock)
            MenuItem(
                if (showHidden) "Don't show hidden files" else "Show hidden files",
                if (showHidden) R.drawable.ic_visibility_off else R.drawable.ic_visibility,
                false,
                onToggleHidden,
            )
        }
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onCheckForUpdate).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Symbol(R.drawable.ic_refresh, null, colors.onSurfaceVariant)
            Column {
                Text("Check for updates", style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
                Text("Version $version", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
    }
}

@Composable
private fun MenuGroup(label: String, content: @Composable ColumnScope.() -> Unit) {
    Text(
        label,
        Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
    Column(content = content)
}

@Composable
private fun Item(s: Shortcut, current: Screen, goTo: (Screen) -> Unit) = MenuItem(s.label, s.icon, current == s.target) { goTo(s.target) }

@Composable
private fun MenuItem(label: String, icon: Int, active: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (active) colors.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Symbol(icon, null, if (active) colors.primary else colors.onSurfaceVariant)
        Text(label, style = MaterialTheme.typography.bodyLarge, color = if (active) colors.primary else colors.onSurface)
    }
}
