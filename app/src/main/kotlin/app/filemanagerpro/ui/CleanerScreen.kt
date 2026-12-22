package app.filemanagerpro.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.filemanagerpro.MainViewModel
import app.filemanagerpro.R
import app.filemanagerpro.engine.FileEntry
import app.filemanagerpro.internalRoot

// One color per kind of junk, the same in the bar at the top and on each group.
private val TEMP = Color(0xFFF08A24)
private val EMPTY = Color(0xFF2B82F0)
private val APK = Color(0xFF22A06B)
private val BIN = Color(0xFFE5484D)

private class Group(val key: String, val title: String, @DrawableRes val icon: Int, val color: Color, val files: List<FileEntry>)

/** Looks for files that can go, shows them by kind, and removes only what stays ticked. */
@Composable
fun CleanerScreen(vm: MainViewModel, padding: PaddingValues) {
    val report = vm.junk
    Box(Modifier.fillMaxSize().padding(padding)) {
        if (report == null) Scanning(vm.scanFolders, vm.scanFound) else Results(vm)
    }
}

@Composable
private fun Scanning(folders: Int, found: Long) {
    val context = LocalContext.current
    val spin = rememberInfiniteTransition(label = "scan")
    val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "angle")
    val pulse by spin.animateFloat(0.92f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "pulse")
    val shown by animateFloatAsState(found.toFloat(), spring(stiffness = Spring.StiffnessLow), label = "found")
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(40.dp))
        Box(Modifier.size(220.dp), Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = 14.dp.toPx()
                drawCircle(colors.surfaceVariant, style = Stroke(stroke))
                rotate(angle) {
                    drawArc(
                        Brush.sweepGradient(listOf(Color.Transparent, TEMP, EMPTY, APK, BIN), center),
                        startAngle = 0f, sweepAngle = 300f, useCenter = false,
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = size.copy(size.width - stroke, size.height - stroke),
                        style = Stroke(stroke, cap = StrokeCap.Round),
                    )
                }
            }
            Box(Modifier.size(150.dp).graphicsScale(pulse).clip(CircleShape).background(colors.primaryContainer.copy(alpha = 0.55f)))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(context.bytes(shown.toLong()), style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold))
                Text("found", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(28.dp))
        Text("Scanning…", style = MaterialTheme.typography.titleMedium)
        Text(
            if (folders == 0) "Starting…" else "%,d folders checked".format(folders),
            Modifier.padding(top = 4.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun Results(vm: MainViewModel) {
    val context = LocalContext.current
    val report = vm.junk ?: return
    val bin = vm.binItems.orEmpty()
    val groups = remember(report) {
        listOf(
            Group("temp", "Temporary files", R.drawable.ic_description_fill, TEMP, report.temporary),
            Group("empty", "Empty folders", R.drawable.ic_folder_fill, EMPTY, report.emptyFolders),
            Group("apk", "APK files", R.drawable.ic_android, APK, report.installers),
        ).filter { it.files.isNotEmpty() }
    }
    // Temporary files and empty folders are ticked; installers someone may still want are not.
    val ticked = remember(report) { mutableStateMapOf<String, FileEntry>().apply { putAll((report.temporary + report.emptyFolders).associateBy { it.path }) } }
    var withBin by remember(report) { mutableStateOf(false) }
    var open by remember(report) { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf(false) }
    val total = groups.sumOf { g -> g.files.sumOf { it.size } } + (vm.binSize ?: 0)
    val size = ticked.values.sumOf { it.size } + if (withBin) vm.binSize ?: 0 else 0
    val count = ticked.size + if (withBin) bin.size else 0

    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            vm.freed?.let { freed -> item("freed") { Freed(context.bytes(freed)) { vm.freed = null } } }
            val shares = groups.map { g -> g.color to g.files.sumOf { it.size } } + (BIN to (vm.binSize ?: 0L))
            item("summary") { Summary(total, groups.isEmpty() && bin.isEmpty(), vm.scanFolders, shares) { vm.refresh() } }
            for (g in groups) {
                item(g.key) {
                    val chosen = g.files.count { it.path in ticked }
                    GroupCard(
                        g.title, g.icon, g.color,
                        "${MainViewModel.items(g.files.size)}  ·  ${context.bytes(g.files.sumOf { it.size })}",
                        when (chosen) { 0 -> ToggleableState.Off; g.files.size -> ToggleableState.On; else -> ToggleableState.Indeterminate },
                        open == g.key,
                        onTick = { if (chosen == g.files.size) g.files.forEach { ticked.remove(it.path) } else ticked.putAll(g.files.associateBy { it.path }) },
                        onOpen = { open = if (open == g.key) null else g.key },
                    ) {
                        Column(Modifier.heightIn(max = 360.dp)) {
                            LazyColumn {
                                items(g.files, key = { it.path }) { f ->
                                    FileTick(f, f.path in ticked) { if (ticked.remove(f.path) == null) ticked[f.path] = f }
                                }
                            }
                        }
                    }
                }
            }
            if (bin.isNotEmpty()) {
                item("bin") {
                    GroupCard(
                        "Recycle bin", R.drawable.ic_delete_fill, BIN,
                        "${MainViewModel.items(bin.size)}  ·  ${context.bytes(vm.binSize ?: 0)}",
                        if (withBin) ToggleableState.On else ToggleableState.Off, false,
                        onTick = { withBin = !withBin }, onOpen = null,
                    ) {}
                }
            }
        }
        if (groups.isNotEmpty() || bin.isNotEmpty()) {
            Button(
                { asking = true },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).height(52.dp),
                enabled = count > 0,
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(
                    if (count == 0) "Nothing selected" else "Clean ${context.bytes(size)}",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
    if (asking) {
        ConfirmDeleteDialog(count, { asking = false }) {
            asking = false
            vm.clean(ticked.values.toList(), withBin)
        }
    }
}

@Composable
private fun Summary(total: Long, clean: Boolean, folders: Int, shares: List<Pair<Color, Long>>, onScan: () -> Unit) {
    val context = LocalContext.current
    // Counts up once the scan is done, so the result arrives rather than appears.
    val shown = remember(total) { Animatable(0f) }
    LaunchedEffect(total) { shown.animateTo(total.toFloat(), tween(700)) }
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(20.dp), color = colors.primaryContainer) {
      Column(Modifier.padding(20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (clean) {
                    Text("All clean", style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold), color = colors.onPrimaryContainer)
                } else {
                    Text(context.bytes(shown.value.toLong()), style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold, fontSize = 32.sp), color = colors.onPrimaryContainer)
                    Text("can be freed", style = MaterialTheme.typography.bodyMedium, color = colors.onPrimaryContainer.copy(alpha = 0.8f))
                }
            }
            TextButton(onScan) { Text("Scan again") }
        }
        if (!clean && total > 0) {
            // How the total splits between the kinds below, in their colors.
            Row(Modifier.padding(top = 14.dp).fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(colors.surface.copy(alpha = 0.6f))) {
                for ((color, size) in shares) if (size > 0) Box(Modifier.weight(size.toFloat()).fillMaxHeight().background(color))
            }
        }
      }
    }
}

@Composable
private fun Freed(amount: String, onDismiss: () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    AnimatedVisibility(shown, enter = scaleIn(spring(dampingRatio = Spring.DampingRatioMediumBouncy)) + fadeIn()) {
        Surface(shape = RoundedCornerShape(20.dp), color = Color(0xFF1E9E61)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_check_circle_fill), null, Modifier.size(32.dp), Color.White)
                Text("$amount freed", Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.titleMedium, color = Color.White)
                IconButton(onDismiss) { Icon(painterResource(R.drawable.ic_close), "Dismiss", Modifier.size(20.dp), Color.White) }
            }
        }
    }
}

@Composable
private fun GroupCard(
    title: String,
    @DrawableRes icon: Int,
    tint: Color,
    detail: String,
    state: ToggleableState,
    expanded: Boolean,
    onTick: () -> Unit,
    onOpen: (() -> Unit)?,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(18.dp), color = colors.surfaceContainer) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onOpen ?: onTick).padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(icon), null, Modifier.size(28.dp), tint)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(detail, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                }
                if (onOpen != null) {
                    val turn by animateFloatAsState(if (expanded) -90f else 90f, label = "chevron")
                    Icon(painterResource(R.drawable.ic_chevron_right), if (expanded) "Hide files" else "Show files", Modifier.size(22.dp).rotate(turn), colors.onSurfaceVariant)
                }
                TriStateCheckbox(state, onTick)
            }
            AnimatedVisibility(expanded, enter = expandVertically() + fadeIn(), exit = shrinkVertically()) { content() }
        }
    }
}

@Composable
private fun FileTick(f: FileEntry, on: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val place = f.path.substringBeforeLast('/').removePrefix(internalRoot).trimStart('/').ifEmpty { "Internal storage" }
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        FileMark(f, 32.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(f.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(
                if (f.isDirectory) place else "${context.bytes(f.size)}  ·  $place",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Checkbox(on, { onClick() })
    }
}

private fun Modifier.graphicsScale(scale: Float) = graphicsLayer(scaleX = scale, scaleY = scale)
