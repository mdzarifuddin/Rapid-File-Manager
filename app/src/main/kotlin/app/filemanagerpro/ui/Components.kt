package app.filemanagerpro.ui

import android.content.Context
import android.text.format.Formatter
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanagerpro.MainViewModel
import app.filemanagerpro.R
import app.filemanagerpro.Screen
import app.filemanagerpro.engine.FileEntry
import app.filemanagerpro.engine.FolderInfo
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

private val DayFormat = DateTimeFormatter.ofPattern("d MMM yyyy")
private val DayTimeFormat = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a")

fun day(millis: Long): String = DayFormat.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))
fun dayTime(millis: Long): String = DayTimeFormat.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))
fun Context.bytes(n: Long): String = Formatter.formatShortFileSize(this, n)

@Composable
fun Symbol(@DrawableRes id: Int, description: String?, tint: Color = MaterialTheme.colorScheme.onSurface, modifier: Modifier = Modifier) {
    Icon(painterResource(id), description, modifier.size(24.dp), tint)
}

@Composable
fun SymbolButton(@DrawableRes id: Int, description: String, onClick: () -> Unit) {
    // Follows the colour of the bar it sits in.
    IconButton(onClick) { Symbol(id, description, LocalContentColor.current) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileRow(
    entry: FileEntry,
    detail: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .background(if (isSelected) colors.primaryContainer else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClickLabel = "Select", onLongClick = onLongClick)
            .semantics { selected = isSelected }
            .heightIn(min = 60.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (isSelected) {
            Box(Modifier.size(44.dp), Alignment.Center) { Symbol(R.drawable.ic_check_circle_fill, null, colors.primary) }
        } else {
            FileMark(entry)
        }
        Column(Modifier.weight(1f)) {
            Text(
                entry.name,
                style = MaterialTheme.typography.bodyLarge,
                color = if (entry.isHidden) colors.onSurfaceVariant else colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileCell(entry: FileEntry, isSelected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit, detail: String? = null, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .fillMaxWidth()
            .background(if (isSelected) colors.primaryContainer else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClickLabel = "Select", onLongClick = onLongClick)
            .semantics { selected = isSelected }
            .padding(horizontal = 4.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            FileMark(entry, 60.dp)
            if (isSelected) {
                Box(Modifier.align(Alignment.TopEnd).background(colors.surfaceContainer, CircleShape)) {
                    Symbol(R.drawable.ic_check_circle_fill, null, colors.primary)
                }
            }
        }
        Text(
            entry.name,
            Modifier.padding(top = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = if (entry.isHidden) colors.onSurfaceVariant else colors.onSurface,
            minLines = if (detail == null) 2 else 1,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        if (detail != null) {
            Text(detail, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Shows files as a grid or, with a single column, as a list. */
@Composable
fun Files(grid: Boolean, modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(), content: LazyGridScope.() -> Unit) {
    LazyVerticalGrid(if (grid) GridCells.Adaptive(88.dp) else GridCells.Fixed(1), modifier.fillMaxSize(), contentPadding = padding, content = content)
}

/** Something as wide as the screen between the files, such as a heading. */
fun LazyGridScope.wide(key: Any? = null, content: @Composable () -> Unit) = item(key, { GridItemSpan(maxLineSpan) }) { content() }

/** One file in either view. [short] is the detail that fits under a grid cell. */
@Composable
fun FileItem(grid: Boolean, entry: FileEntry, detail: String, short: String?, isSelected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit = onClick) {
    if (grid) FileCell(entry, isSelected, onClick, onLongClick, short) else FileRow(entry, detail, isSelected, onClick, onLongClick)
}

@Composable
fun ViewButton(vm: MainViewModel) = SymbolButton(
    if (vm.gridView) R.drawable.ic_view_list else R.drawable.ic_grid_view,
    if (vm.gridView) "View as list" else "View as grid",
    vm::toggleView,
)

@Composable
fun fileDetail(entry: FileEntry): String {
    val context = LocalContext.current
    val info = folderInfo(entry)
    return remember(entry, info) {
        if (entry.isDirectory) {
            val count = info?.count?.let { if (it >= FolderInfo.MOST) "$it+ items" else MainViewModel.items(it) }
            listOfNotNull(count, day(entry.modified)).joinToString("  ·  ")
        } else "${context.bytes(entry.size)}  ·  ${day(entry.modified)}"
    }
}

/** Empty and error states. */
@Composable
fun Notice(title: String, text: String?, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        Modifier.fillMaxSize().padding(40.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (text != null) {
            Text(
                text,
                Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (action != null) TextButton(onAction, Modifier.padding(top = 8.dp)) { Text(action) }
    }
}

/** The search box inside the dark top bar. */
@Composable
fun SearchField(query: String, onChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // Coming back from a result keeps the keyboard down.
    LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }
    BasicTextField(
        value = query,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
        textStyle = MaterialTheme.typography.titleLarge.copy(color = Frame.text, fontWeight = FontWeight.Normal),
        singleLine = true,
        cursorBrush = SolidColor(Frame.text),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
        decorationBox = { field ->
            Box {
                if (query.isEmpty()) Text("Search files", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Normal, color = Frame.quiet)
                field()
            }
        },
    )
}

/** Open tabs: the current one as a labelled pill, the others as small symbols beside it. */
@Composable
fun TabStrip(ids: List<Int>, tabs: List<Pair<String, Int>>, current: Int, onSwitch: (Int) -> Unit, onClose: () -> Unit) {
    // Home (tab 0) stays put at the start; only the tabs after it scroll.
    val state = rememberLazyListState()
    LaunchedEffect(current, tabs.size) {
        if (current > 0) {
            state.animateScrollToItem((current - 2).coerceAtLeast(0))
            // Once more when the pill has grown to its full width, or its close button could stay cut off.
            delay(700)
            if (state.canScrollForward && current == tabs.lastIndex) state.animateScrollBy(10_000f)
        }
    }
    @Composable
    fun Tab(i: Int) {
        val (label, icon) = tabs[i]
        // The pill grows and shrinks as tabs change instead of jumping.
        Box(Modifier.animateContentSize(spring(stiffness = Spring.StiffnessMedium))) {
            if (i == current) {
                Pill(label, icon, if (i == 0) null else onClose)
            } else {
                IconButton({ onSwitch(i) }, Modifier.size(40.dp)) {
                    Icon(painterResource(icon), "Switch to $label", Modifier.size(20.dp), Frame.quiet)
                }
            }
        }
    }
    // Tabs that don't fit fade out at the edge instead of being cut off under the buttons beside them.
    val fade = 28.dp
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (tabs.isNotEmpty()) Tab(0)
        LazyRow(
            Modifier.weight(1f, fill = false).padding(end = 4.dp).graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
                drawContent()
                val edge = fade.toPx()
                if (state.canScrollBackward) {
                    drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, edge), blendMode = BlendMode.DstIn)
                }
                if (state.canScrollForward) {
                    drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - edge, size.width), blendMode = BlendMode.DstIn)
                }
            },
            state = state,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(tabs.size - 1, key = { ids[it + 1] }) { Box(Modifier.animateItem()) { Tab(it + 1) } }
        }
    }
}

@Composable
private fun Pill(label: String, icon: Int, onClose: (() -> Unit)?) {
    Row(
        Modifier.clip(CircleShape).background(Frame.pill).padding(start = 12.dp, end = if (onClose == null) 16.dp else 0.dp).height(40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), Frame.text)
        Text(
            label,
            Modifier.padding(start = 8.dp).widthIn(max = 116.dp),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = Frame.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (onClose != null) {
            IconButton(onClose, Modifier.size(40.dp)) { Icon(painterResource(R.drawable.ic_close), "Close tab", Modifier.size(18.dp), Frame.quiet) }
        }
    }
}

/** Everything you can do with the open folder. */
@Composable
fun FolderMenu(vm: MainViewModel, onNewFolder: () -> Unit, onNewFile: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    Box {
        SymbolButton(R.drawable.ic_more_vert, "More") { open = true }
        DropdownMenu(open, { open = false }) {
            if (vm.screen is Screen.Folder) {
                MenuRow("New folder", R.drawable.ic_create_new_folder) { open = false; onNewFolder() }
                MenuRow("New text file", R.drawable.ic_draft) { open = false; onNewFile() }
            }
            (vm.screen as? Screen.Folder)?.let { folder ->
                MenuRow(if (folder.path in vm.bookmarks) "Remove from favorites" else "Add to favorites", R.drawable.ic_star) {
                    open = false
                    vm.toggleBookmark(folder.path)
                }
            }
            MenuRow("Sort by", R.drawable.ic_sort) { open = false; sorting = true }
            MenuRow(
                if (vm.gridView) "View as list" else "View as grid",
                if (vm.gridView) R.drawable.ic_view_list else R.drawable.ic_grid_view,
            ) { open = false; vm.toggleView() }
            MenuRow("Refresh", R.drawable.ic_refresh) { open = false; vm.refresh() }
        }
        SortMenu(sorting, vm.order, { sorting = false }, vm::sortBy)
    }
}
