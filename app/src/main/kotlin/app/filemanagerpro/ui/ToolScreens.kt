package app.filemanagerpro.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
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
import java.io.File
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

fun Category.icon() = when (this) {
    Category.IMAGES -> R.drawable.ic_image_fill
    Category.VIDEOS -> R.drawable.ic_movie_fill
    Category.AUDIO -> R.drawable.ic_music_note
    Category.DOCUMENTS -> R.drawable.ic_description_fill
    Category.ARCHIVES -> R.drawable.ic_folder_zip_fill
    Category.APKS -> R.drawable.ic_android
}

private class Part(val label: String, val color: Color, val icon: Int, val size: Long, val category: Category?)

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
    val known = Category.entries.map { Part(it.label, it.color(), it.icon(), sizes[it] ?: 0L, it) }
    val other = (drive.used - known.sumOf { it.size }).coerceAtLeast(0)
    val parts = known.sortedByDescending { it.size } + Part("Apps, system and other", Color(0xFF8A94A0), R.drawable.ic_grid_view_fill, other, null)
    val largest = (vm.content as? Content.Ready)?.items.orEmpty()
    // The ring fills once when the numbers arrive, so the result builds up instead of popping in.
    val grow = remember { Animatable(0f) }
    LaunchedEffect(Unit) { grow.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    val track = MaterialTheme.colorScheme.surfaceVariant
    Files(vm.gridView, padding = padding) {
        wide {
            Column(Modifier.padding(16.dp)) {
                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), Alignment.Center) {
                    Canvas(Modifier.size(210.dp)) {
                        val stroke = 26.dp.toPx()
                        val box = Size(size.width - stroke, size.height - stroke)
                        val corner = Offset(stroke / 2, stroke / 2)
                        drawArc(track, 0f, 360f, false, corner, box, style = Stroke(stroke))
                        var at = -90f
                        for (part in parts) {
                            val sweep = 360f * part.size / drive.total * grow.value
                            if (sweep > 0.5f) drawArc(part.color, at, (sweep - 1.2f).coerceAtLeast(0.5f), false, corner, box, style = Stroke(stroke))
                            at += sweep
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${(drive.used * 100 / drive.total.coerceAtLeast(1))}%", style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.Bold))
                        Text("used", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(
                    "${context.bytes(drive.used)} of ${context.bytes(drive.total)}  ·  ${context.bytes(drive.free)} free",
                    Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
                for (part in parts) {
                    val share = if (drive.used > 0) part.size.toFloat() / drive.used else 0f
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = part.category != null) { part.category?.let { vm.open(Screen.Media(it)) } }
                            .padding(horizontal = 4.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(painterResource(part.icon), null, Modifier.size(26.dp), part.color)
                        Column(Modifier.weight(1f).padding(start = 14.dp)) {
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(part.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                Text(context.bytes(part.size), style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
                            }
                            Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(track)) {
                                Box(Modifier.fillMaxWidth(share * grow.value).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(part.color))
                            }
                        }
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
fun BookmarksScreen(vm: MainViewModel, padding: PaddingValues, openFile: (FileEntry) -> Unit) {
    if (vm.bookmarks.isEmpty()) {
        Notice("No favorites yet", "Hold a file or folder, then More, Add to favorites. Folders can also be added from their menu.")
        return
    }
    Files(vm.gridView, padding = padding) {
        items(vm.bookmarks, key = { it }) {
            val remove = { vm.removeFavorites(listOf(it)) }
            if (vm.gridView) BookmarkCell(it, onRemove = remove) { openFavorite(vm, it, openFile) }
            else BookmarkRow(it, { openFavorite(vm, it, openFile) }, remove)
        }
    }
}

/** A favorite opens like it would in its folder. One that was moved or deleted says so instead. */
fun openFavorite(vm: MainViewModel, path: String, openFile: (FileEntry) -> Unit) {
    val entry = favoriteAt(path)
    when {
        entry == null -> vm.say("It is no longer there. Hold it to remove it from favorites")
        entry.isDirectory -> vm.open(Screen.Folder(path))
        else -> openFile(entry)
    }
}

private fun favoriteAt(path: String): FileEntry? = File(path).takeIf { it.exists() }?.let {
    FileEntry(path, it.name, it.isDirectory, if (it.isDirectory) 0 else it.length(), it.lastModified())
}

/** Shown even when it is gone, so that it can still be removed. */
private fun shownAt(path: String) = favoriteAt(path) ?: FileEntry(path, path.substringAfterLast('/'), false, 0, 0)

/** Holding it offers to remove it from favorites. */
@Composable
fun BookmarkCell(path: String, modifier: Modifier = Modifier, onRemove: (() -> Unit)? = null, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box(modifier) {
        FileCell(remember(path) { shownAt(path) }, false, onClick, { if (onRemove != null) menu = true else onClick() })
        if (onRemove != null) {
            DropdownMenu(menu, { menu = false }) { MenuRow("Remove from favorites", R.drawable.ic_close) { menu = false; onRemove() } }
        }
    }
}

@Composable
fun BookmarkRow(path: String, onClick: () -> Unit, onRemove: (() -> Unit)? = null) {
    val entry = remember(path) { favoriteAt(path) }
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 4.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        FileMark(entry ?: remember(path) { shownAt(path) }, 38.dp)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(path.substringAfterLast('/'), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (entry == null) "No longer there" else path.substringBeforeLast('/').replace(internalRoot, "Internal storage"),
                style = MaterialTheme.typography.bodySmall,
                color = if (entry == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onRemove != null) SymbolButton(R.drawable.ic_close, "Remove from favorites", onRemove)
    }
}

