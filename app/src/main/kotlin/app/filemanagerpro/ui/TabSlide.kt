package app.filemanagerpro.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import app.filemanagerpro.MainViewModel
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Moves the page sideways between tabs: it follows the finger, then slides on or springs back. */
class TabSlide(private val vm: MainViewModel, private val scope: CoroutineScope, private val haptics: HapticFeedback) {
    val shift = Animatable(0f)
    var width by mutableIntStateOf(1)
    private var moving: Job? = null

    fun drag(by: Float) {
        moving?.cancel()
        // Past the first or last tab the page only gives way a little.
        val next = shift.value + by
        val isEnd = vm.current + (if (next < 0) 1 else -1) !in vm.tabs.indices
        scope.launch { shift.snapTo(shift.value + if (isEnd) by * 0.25f else by) }
    }

    fun release(velocity: Float) {
        val step = if (shift.value < 0) 1 else -1
        val isFar = abs(shift.value) > width * 0.28f
        val isFlick = abs(velocity) > FLICK && velocity < 0 == shift.value < 0
        if ((isFar || isFlick) && vm.current + step in vm.tabs.indices) goTo(vm.current + step) else moving = scope.launch { settle() }
    }

    fun goTo(index: Int) {
        if (index != vm.current) slide(if (index > vm.current) 1 else -1) { vm.switchTo(index) }
    }

    /** The tab to the left takes over. */
    fun close() = slide(-1, vm::closeTab)

    private fun slide(direction: Int, change: () -> Unit) {
        moving?.cancel()
        moving = scope.launch {
            // A tap changes the tab even if the next touch interrupts the movement.
            var isChanged = false
            fun once() {
                if (!isChanged) change()
                isChanged = true
            }
            try {
                shift.animateTo(-direction * width.toFloat(), tween(OUT_MS, easing = FastOutLinearInEasing))
            } finally {
                once()
            }
            haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
            shift.snapTo(direction * width.toFloat())
            settle()
        }
    }

    private suspend fun settle() {
        shift.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow))
    }

    private companion object {
        const val FLICK = 900f
        const val OUT_MS = 110
    }
}

/** Names the tab that a swipe is about to reveal, in the space the page leaves free. */
@Composable
fun NextTabHint(slide: TabSlide, tabs: List<Pair<String, Int>>, current: Int) {
    val step by remember { derivedStateOf { if (slide.shift.value < 0) 1 else if (slide.shift.value > 0) -1 else 0 } }
    val (label, icon) = tabs.getOrNull(current + step)?.takeIf { step != 0 } ?: return
    Box(Modifier.fillMaxSize(), if (step > 0) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier.width(120.dp).graphicsLayer { alpha = (abs(slide.shift.value) / (slide.width * 0.28f)).coerceAtMost(1f) },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(painterResource(icon), null, Modifier.size(36.dp), MaterialTheme.colorScheme.primary)
            Text(label, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun rememberTabSlide(vm: MainViewModel): TabSlide {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    return remember(vm) { TabSlide(vm, scope, haptics) }
}

@Composable
fun Modifier.slidesWith(slide: TabSlide, enabled: Boolean): Modifier = this
    .onSizeChanged { slide.width = it.width.coerceAtLeast(1) }
    .draggable(rememberDraggableState(slide::drag), Orientation.Horizontal, enabled, onDragStopped = { slide.release(it) })
    .graphicsLayer { translationX = slide.shift.value }
