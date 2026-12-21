package app.filemanagerpro.ui

import android.os.Environment
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.filemanagerpro.Category
import app.filemanagerpro.Drive
import app.filemanagerpro.HomeData
import app.filemanagerpro.R
import app.filemanagerpro.Screen
import app.filemanagerpro.engine.FileEntry
import java.text.NumberFormat

private class Shortcut(val label: String, val icon: Int, val color: Color, val count: Int?, val target: Screen)

private fun Category.color() = when (this) {
    Category.IMAGES -> Hue.Image
    Category.VIDEOS -> Hue.Video
    Category.AUDIO -> Hue.Audio
    Category.DOCUMENTS -> Hue.Document
    Category.ARCHIVES -> Hue.Archive
    Category.APKS -> Hue.Apk
}

private fun shortcuts(data: HomeData?): List<Shortcut> {
    val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path
    return Category.entries.map { Shortcut(it.label, it.icon, it.color(), data?.counts?.get(it), Screen.Media(it)) } +
        Shortcut("Downloads", R.drawable.ic_download, Hue.Download, null, Screen.Folder(downloads)) +
        Shortcut("Recycle bin", R.drawable.ic_delete, Hue.Other, data?.binCount, Screen.Bin)
}

@Composable
fun HomeScreen(data: HomeData?, padding: PaddingValues, open: (Screen) -> Unit, openFile: (FileEntry) -> Unit) {
    if (data == null) return
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Panel {
            data.drives.forEachIndexed { i, drive ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                DriveRow(drive) { open(Screen.Folder(drive.path)) }
            }
        }
        Panel {
            Column(Modifier.padding(vertical = 8.dp)) {
                for (row in shortcuts(data).chunked(4)) {
                    Row(Modifier.fillMaxWidth()) {
                        for (s in row) ShortcutCell(s, Modifier.weight(1f)) { open(s.target) }
                    }
                }
            }
        }
        if (data.recent.isNotEmpty()) {
            Panel {
                Text("Recent files", Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall)
                for (f in data.recent) {
                    FileRow(f, fileDetail(f), false, { openFile(f) }, { open(Screen.Folder(f.path.substringBeforeLast('/'))) })
                }
            }
        }
    }
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(4.dp), MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 1.dp) {
        Column(content = content)
    }
}

@Composable
private fun DriveRow(drive: Drive, onClick: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val fraction = if (drive.total > 0) drive.used.toFloat() / drive.total else 0f
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        RoundMark(if (drive.isPrimary) R.drawable.ic_smartphone else R.drawable.ic_sd_card, if (drive.isPrimary) Hue.Document else Hue.Download)
        Column(Modifier.weight(1f)) {
            Row {
                Text(drive.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text("${(fraction * 100).toInt()}%", style = MaterialTheme.typography.titleMedium, color = colors.primary)
            }
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp).height(6.dp),
                color = if (fraction > 0.95f) colors.error else colors.primary,
                trackColor = colors.surfaceVariant,
                strokeCap = StrokeCap.Butt,
                gapSize = 0.dp,
                drawStopIndicator = {},
            )
            Row {
                Text(
                    "${context.bytes(drive.used)} of ${context.bytes(drive.total)}",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                Text("${context.bytes(drive.free)} free", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ShortcutCell(s: Shortcut, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clickable(onClick = onClick).padding(vertical = 10.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        RoundMark(s.icon, s.color, 50.dp)
        Text(s.label, Modifier.padding(top = 7.dp), style = MaterialTheme.typography.bodySmall, maxLines = 1, textAlign = TextAlign.Center)
        Text(
            s.count?.let { NumberFormat.getInstance().format(it) }.orEmpty(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun SideMenu(data: HomeData?, current: Screen, showHidden: Boolean, onToggleHidden: () -> Unit, goTo: (Screen) -> Unit) {
    Column(
        Modifier.width(280.dp).fillMaxHeight().background(Frame.menu).verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding(),
    ) {
        Text("File Manager Pro", Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge, color = Frame.text)
        val all = shortcuts(data)
        MenuGroup("Local") {
            MenuItem("Homepage", R.drawable.ic_home, current == Screen.Home) { goTo(Screen.Home) }
            for (d in data?.drives.orEmpty()) {
                val target = Screen.Folder(d.path)
                MenuItem(d.name, if (d.isPrimary) R.drawable.ic_smartphone else R.drawable.ic_sd_card, current == target) { goTo(target) }
            }
            for (s in all.filter { it.target is Screen.Folder }) MenuItem(s.label, s.icon, current == s.target) { goTo(s.target) }
        }
        MenuGroup("Library") {
            for (s in all.filter { it.target is Screen.Media }) MenuItem(s.label, s.icon, current == s.target) { goTo(s.target) }
        }
        MenuGroup("Tools") {
            MenuItem("Recycle bin", R.drawable.ic_delete, current == Screen.Bin) { goTo(Screen.Bin) }
            MenuItem(
                if (showHidden) "Don't show hidden files" else "Show hidden files",
                if (showHidden) R.drawable.ic_visibility_off else R.drawable.ic_visibility,
                false,
                onToggleHidden,
            )
        }
    }
}

@Composable
private fun MenuGroup(label: String, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable(label) { mutableStateOf(true) }
    HorizontalDivider(color = Frame.line)
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Collapse" else "Expand") { open = !open }.padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = Frame.text)
        Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp).rotate(if (open) -90f else 90f), Frame.quiet)
    }
    if (open) Column(Modifier.background(Frame.menuGroup), content = content)
}

@Composable
private fun MenuItem(label: String, icon: Int, active: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Symbol(icon, null, if (active) Frame.accent else Frame.quiet)
        Text(label, style = MaterialTheme.typography.bodyLarge, color = if (active) Frame.accent else Frame.text)
    }
}
