package app.filemanagerpro.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanagerpro.Clipboard
import app.filemanagerpro.Content
import app.filemanagerpro.Drive
import app.filemanagerpro.EditActivity
import app.filemanagerpro.MainViewModel
import app.filemanagerpro.R
import app.filemanagerpro.RunningOp
import app.filemanagerpro.Screen
import app.filemanagerpro.engine.ArchiveNames
import app.filemanagerpro.engine.FileEntry
import app.filemanagerpro.engine.SortKey
import app.filemanagerpro.engine.SortOrder
import app.filemanagerpro.internalRoot
import kotlinx.coroutines.delay

@Composable
fun BrowserScreen(vm: MainViewModel, padding: PaddingValues, openFile: (FileEntry) -> Unit) {
    Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
        val screen = vm.screen
        if (screen is Screen.Folder) {
            PathBar(screen.path, vm.home?.drives.orEmpty(), vm::jumpTo)
        }
        if (vm.searching) LinearProgressIndicator(Modifier.fillMaxWidth())
        when (val content = vm.content) {
            Content.Loading -> SlowLoading()
            is Content.Failed -> Notice("This folder can't be opened", content.reason, "Try again", vm::refresh)
            is Content.Ready -> if (content.items.isEmpty()) {
                when {
                    screen !is Screen.Search -> Notice(if (screen is Screen.Folder) "This folder is empty" else "Nothing here yet", null)
                    vm.query.isBlank() -> Notice("Type part of a name", if (screen.root == null) "Searches all storage" else "Searches this folder and everything inside it")
                    !vm.searching -> Notice("No matches", "Nothing here has \"${vm.query.trim()}\" in its name.")
                }
            } else {
                val bottom = PaddingValues(bottom = padding.calculateBottomPadding())
                val click = { entry: FileEntry ->
                    when {
                        vm.selected.isNotEmpty() -> vm.toggle(entry)
                        entry.isDirectory -> vm.open(Screen.Folder(entry.path))
                        else -> openFile(entry)
                    }
                }
                if (vm.gridView) {
                    LazyVerticalGrid(GridCells.Adaptive(88.dp), Modifier.fillMaxSize(), contentPadding = bottom) {
                        items(content.items, key = { it.path }, contentType = { it.isDirectory }) { entry ->
                            FileCell(entry, vm.selected.containsKey(entry.path), { click(entry) }, { vm.toggle(entry) }, if (screen is Screen.Search) entry.path.substringBeforeLast('/').substringAfterLast('/') else null)
                        }
                    }
                } else {
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = bottom) {
                        items(content.items, key = { it.path }, contentType = { it.isDirectory }) { entry ->
                            val detail = if (screen is Screen.Search) entry.path.substringBeforeLast('/').removePrefix("$internalRoot/") else fileDetail(entry)
                            FileRow(entry, detail, vm.selected.containsKey(entry.path), { click(entry) }, { vm.toggle(entry) })
                        }
                    }
                }
            }
        }
    }
}

/** Most folders open instantly, so only a slow one gets an indicator. */
@Composable
fun SlowLoading() {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(250)
        visible = true
    }
    if (visible) LinearProgressIndicator(Modifier.fillMaxWidth())
}

@Composable
private fun PathBar(path: String, drives: List<Drive>, jumpTo: (String) -> Unit) {
    val drive = drives.filter { path == it.path || path.startsWith(it.path + "/") }.maxByOrNull { it.path.length }
    val root = drive?.path ?: "/"
    val parts = path.removePrefix(root).split('/').filter { it.isNotEmpty() }
    val scroll = rememberScrollState()
    LaunchedEffect(path, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(scroll).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            for (i in -1..parts.lastIndex) {
                if (i >= 0) Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), colors.outline)
                val last = i == parts.lastIndex
                val target = root.trimEnd('/') + parts.take(i + 1).joinToString("") { "/$it" }
                Box(
                    Modifier.clickable(enabled = !last, role = Role.Button) { jumpTo(target) }.heightIn(min = 46.dp).padding(horizontal = 8.dp),
                    Alignment.Center,
                ) {
                    Text(
                        if (i < 0) drive?.name ?: "Storage" else parts[i],
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (last) colors.onSurface else colors.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
        if (drive != null && drive.total > 0) UsageBadge((drive.used * 100 / drive.total).toInt())
    }
}

/** How full this drive is. */
@Composable
private fun UsageBadge(percent: Int) {
    val color = if (percent >= 75) Frame.usage else MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        "$percent% used",
        Modifier.padding(end = 12.dp).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelMedium,
        color = color,
    )
}

@Composable
fun SortMenu(open: Boolean, order: SortOrder, close: () -> Unit, onSort: (SortKey) -> Unit) {
    Box {
        DropdownMenu(open, close) {
            for (key in SortKey.entries) {
                val label = when (key) {
                    SortKey.NAME -> "Name"
                    SortKey.DATE -> "Date"
                    SortKey.SIZE -> "Size"
                    SortKey.TYPE -> "Type"
                }
                val direction = when {
                    key != order.key -> null
                    key == SortKey.DATE -> if (order.descending) "Newest first" else "Oldest first"
                    key == SortKey.SIZE -> if (order.descending) "Largest first" else "Smallest first"
                    else -> if (order.descending) "Z to A" else "A to Z"
                }
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                            if (direction != null) {
                                Text(direction, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    },
                    trailingIcon = { if (direction != null) Symbol(R.drawable.ic_check, null, MaterialTheme.colorScheme.primary) },
                    onClick = { onSort(key); close() },
                )
            }
        }
    }
}

@Composable
private fun BottomPanel(colored: Boolean = false, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(color = if (colored) Frame.bar else colors.surfaceContainer, contentColor = if (colored) Frame.text else colors.onSurface) {
        Column {
            if (!colored) HorizontalDivider(color = colors.outlineVariant)
            Box(Modifier.navigationBarsPadding()) { content() }
        }
    }
}

@Composable
fun SelectionBar(vm: MainViewModel, onRename: () -> Unit, onDetails: () -> Unit, onNewTab: () -> Unit, onCompress: () -> Unit, onExtract: () -> Unit, onOpenWith: () -> Unit, onShare: () -> Unit, onEdit: () -> Unit, onVault: () -> Unit) {
    val entries = vm.selected.values
    var more by remember { mutableStateOf(false) }
    BottomPanel(colored = true) {
        Row(Modifier.fillMaxWidth()) {
            Action(R.drawable.ic_content_copy, "Copy") { vm.toClipboard(move = false) }
            Action(R.drawable.ic_content_cut, "Cut") { vm.toClipboard(move = true) }
            Action(R.drawable.ic_delete, "Delete", onClick = vm::deleteSelected)
            Action(R.drawable.ic_edit, "Rename", onClick = onRename)
            Action(R.drawable.ic_share, "Share", onClick = onShare)
            Box(Modifier.weight(1f)) {
                Row { Action(R.drawable.ic_more_vert, "More") { more = true } }
                DropdownMenu(more, { more = false }) {
                    val allHidden = entries.isNotEmpty() && entries.all { it.isHidden }
                    MenuRow(if (allHidden) "Unhide" else "Hide", if (allHidden) R.drawable.ic_visibility else R.drawable.ic_visibility_off) {
                        more = false
                        vm.setHidden(entries.toList(), !allHidden)
                    }
                    if (entries.singleOrNull()?.isDirectory == true) {
                        MenuRow("Open in new tab", R.drawable.ic_add) { more = false; onNewTab() }
                    }
                    if (entries.singleOrNull()?.let { !it.isDirectory && ArchiveNames.isArchive(it.name) } == true) MenuRow("Extract", R.drawable.ic_folder_zip) { more = false; onExtract() }
                    MenuRow("Compress to ZIP", R.drawable.ic_folder_zip) { more = false; onCompress() }
                    if (entries.singleOrNull()?.let { !it.isDirectory && EditActivity.canEdit(it.extension) } == true) {
                        MenuRow("Edit text", R.drawable.ic_edit) { more = false; onEdit() }
                    }
                    if (entries.none { it.isDirectory }) MenuRow("Move to vault", R.drawable.ic_lock) { more = false; onVault() }
                    if (entries.singleOrNull()?.isDirectory == false) {
                        MenuRow("Open with another app", R.drawable.ic_android) { more = false; onOpenWith() }
                    }
                    MenuRow("Details", R.drawable.ic_info) { more = false; onDetails() }
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Action(icon: Int, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val color = LocalContentColor.current.copy(alpha = if (enabled) 1f else 0.4f)
    Column(
        Modifier.weight(1f).clickable(enabled = enabled, role = Role.Button, onClick = onClick).heightIn(min = 60.dp).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Symbol(icon, null, color)
        Text(label, style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1)
    }
}

@Composable
fun MenuRow(label: String, icon: Int, enabled: Boolean = true, onClick: () -> Unit) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.38f)
    DropdownMenuItem(
        text = { Text(label, style = MaterialTheme.typography.bodyLarge) },
        leadingIcon = { Symbol(icon, null, tint) },
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
fun PasteBar(clip: Clipboard, onCancel: () -> Unit, onPaste: () -> Unit) {
    BottomPanel {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${MainViewModel.items(clip.paths.size)} to ${if (clip.move) "move" else "copy"}", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Open the folder you want",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onCancel) { Text("Cancel") }
            Button(onPaste, shape = MaterialTheme.shapes.small) { Text("Paste") }
        }
    }
}

@Composable
fun OperationBar(op: RunningOp, onCancel: () -> Unit) {
    BottomPanel {
        Column {
            val fraction = op.fraction
            if (fraction == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth(), gapSize = 0.dp, drawStopIndicator = {})
            }
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val percent = if (fraction == null) "" else "  ·  ${(fraction * 100).toInt()}%"
                    Text(op.title + percent, style = MaterialTheme.typography.titleSmall)
                    Text(
                        op.progress.currentName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                }
                TextButton(onCancel) { Text("Cancel") }
            }
        }
    }
}
