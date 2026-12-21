package app.filemanagerpro.ui

import android.os.Environment
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.filemanagerpro.Category
import app.filemanagerpro.Drive
import app.filemanagerpro.HomeData
import app.filemanagerpro.R
import app.filemanagerpro.Screen
import app.filemanagerpro.engine.FileEntry
import java.text.NumberFormat

@Composable
fun HomeScreen(data: HomeData?, padding: PaddingValues, open: (Screen) -> Unit, openFile: (FileEntry) -> Unit) {
    if (data == null) return
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
        items(data.drives, key = { it.path }) { DriveRow(it) { open(Screen.Folder(it.path)) } }
        item {
            HorizontalDivider(Modifier.padding(top = 8.dp, bottom = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Shortcuts(data, open)
            HorizontalDivider(Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
        }
        if (data.recent.isNotEmpty()) {
            item {
                Text(
                    "Recent files",
                    Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(data.recent, key = { "recent:" + it.path }) {
                FileRow(
                    entry = it,
                    detail = fileDetail(it),
                    isSelected = false,
                    onClick = { openFile(it) },
                    onLongClick = { open(Screen.Folder(it.path.substringBeforeLast('/'))) },
                )
            }
        }
    }
}

@Composable
private fun DriveRow(drive: Drive, onClick: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Symbol(if (drive.isPrimary) R.drawable.ic_smartphone else R.drawable.ic_sd_card, null, colors.primary)
            Text(drive.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text("${context.bytes(drive.free)} free", style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
        }
        val fraction = if (drive.total > 0) drive.used.toFloat() / drive.total else 0f
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp).height(6.dp),
            color = if (fraction > 0.95f) colors.error else colors.primary,
            trackColor = colors.surfaceVariant,
            strokeCap = StrokeCap.Butt,
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
        Text(
            "${context.bytes(drive.used)} used of ${context.bytes(drive.total)}",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
    }
}

private class Shortcut(val label: String, val icon: Int, val count: Int?, val target: Screen)

@Composable
private fun Shortcuts(data: HomeData, open: (Screen) -> Unit) {
    val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path
    val all = listOf(Shortcut("Downloads", R.drawable.ic_download, null, Screen.Folder(downloads))) +
        Category.entries.map { Shortcut(it.label, it.icon, data.counts[it], Screen.Media(it)) } +
        Shortcut("Recycle bin", R.drawable.ic_delete, data.binCount, Screen.Bin)
    for (pair in all.chunked(2)) {
        Row(Modifier.fillMaxWidth()) {
            for (s in pair) ShortcutCell(s, Modifier.weight(1f)) { open(s.target) }
            if (pair.size == 1) Row(Modifier.weight(1f)) {}
        }
    }
}

@Composable
private fun ShortcutCell(s: Shortcut, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.clickable(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Symbol(s.icon, null, colors.onSurfaceVariant)
        Text(s.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1)
        if (s.count != null) {
            Text(NumberFormat.getInstance().format(s.count), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}
