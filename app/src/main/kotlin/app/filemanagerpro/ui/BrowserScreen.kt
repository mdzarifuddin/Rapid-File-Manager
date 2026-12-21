package app.filemanagerpro.ui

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import app.filemanagerpro.MainViewModel
import app.filemanagerpro.R
import app.filemanagerpro.RunningOp
import app.filemanagerpro.Screen
import app.filemanagerpro.engine.FileEntry
import app.filemanagerpro.engine.SortKey
import app.filemanagerpro.engine.SortOrder
import kotlinx.coroutines.delay

@Composable
fun BrowserScreen(vm: MainViewModel, padding: PaddingValues, openFile: (FileEntry) -> Unit) {
    Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
        val screen = vm.screen
        if (screen is Screen.Folder) {
            PathBar(screen.path, vm.home?.drives.orEmpty().map { it.path to it.name }, vm::jumpTo)
        }
        when (val content = vm.content) {
            Content.Loading -> SlowLoading()
            is Content.Failed -> Notice("This folder can't be opened", content.reason, "Try again", vm::refresh)
            is Content.Ready -> if (content.items.isEmpty()) {
                Notice(if (screen is Screen.Folder) "This folder is empty" else "Nothing here yet", null)
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = padding.calculateBottomPadding())) {
                    items(content.items, key = { it.path }, contentType = { it.isDirectory }) { entry ->
                        FileRow(
                            entry = entry,
                            detail = fileDetail(entry),
                            isSelected = vm.selected.containsKey(entry.path),
                            onClick = {
                                when {
                                    vm.selected.isNotEmpty() -> vm.toggle(entry)
                                    entry.isDirectory -> vm.open(Screen.Folder(entry.path))
                                    else -> openFile(entry)
                                }
                            },
                            onLongClick = { vm.toggle(entry) },
                        )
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
private fun PathBar(path: String, drives: List<Pair<String, String>>, jumpTo: (String) -> Unit) {
    val (root, rootName) = drives.filter { path == it.first || path.startsWith(it.first + "/") }.maxByOrNull { it.first.length }
        ?: ("/" to "Storage")
    val parts = path.removePrefix(root).split('/').filter { it.isNotEmpty() }
    val scroll = rememberScrollState()
    LaunchedEffect(path, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in -1..parts.lastIndex) {
            if (i >= 0) Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(18.dp), MaterialTheme.colorScheme.outline)
            val last = i == parts.lastIndex
            val target = root.trimEnd('/') + parts.take(i + 1).joinToString("") { "/$it" }
            Box(
                Modifier.clickable(enabled = !last, role = Role.Button) { jumpTo(target) }.heightIn(min = 44.dp).padding(horizontal = 8.dp),
                Alignment.Center,
            ) {
                Text(
                    if (i < 0) rootName else parts[i],
                    style = MaterialTheme.typography.labelLarge,
                    color = if (last) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                )
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
fun SortMenu(order: SortOrder, onSort: (SortKey) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        SymbolButton(R.drawable.ic_sort, "Sort") { open = true }
        DropdownMenu(open, { open = false }) {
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
                    onClick = { onSort(key); open = false },
                )
            }
        }
    }
}

@Composable
private fun BottomPanel(content: @Composable () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(Modifier.navigationBarsPadding()) { content() }
        }
    }
}

@Composable
fun SelectionBar(vm: MainViewModel, onRename: () -> Unit, onDetails: () -> Unit, onShare: () -> Unit) {
    val entries = vm.selected.values
    var more by remember { mutableStateOf(false) }
    BottomPanel {
        Row(Modifier.fillMaxWidth()) {
            Action(R.drawable.ic_content_copy, "Copy") { vm.toClipboard(move = false) }
            Action(R.drawable.ic_content_cut, "Cut") { vm.toClipboard(move = true) }
            Action(R.drawable.ic_delete, "Delete", onClick = vm::deleteSelected)
            Action(R.drawable.ic_edit, "Rename", enabled = entries.size == 1, onClick = onRename)
            Box(Modifier.weight(1f)) {
                Row { Action(R.drawable.ic_more_vert, "More") { more = true } }
                DropdownMenu(more, { more = false }) {
                    val allHidden = entries.isNotEmpty() && entries.all { it.isHidden }
                    MenuRow(if (allHidden) "Unhide" else "Hide", if (allHidden) R.drawable.ic_visibility else R.drawable.ic_visibility_off) {
                        more = false
                        vm.setHidden(entries.toList(), !allHidden)
                    }
                    MenuRow("Share", R.drawable.ic_share, enabled = entries.none { it.isDirectory }) { more = false; onShare() }
                    MenuRow("Details", R.drawable.ic_info) { more = false; onDetails() }
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Action(icon: Int, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f)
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
