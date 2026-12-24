package com.example.nsfile.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt

private fun fraction(pos: Float, total: Int, visible: Float) =
    if (total <= visible) 0f else (pos / (total - visible)).coerceIn(0f, 1f)

@Composable
fun FastScroller(state: LazyListState, modifier: Modifier = Modifier) {
    val show by remember(state) { derivedStateOf { state.canScrollForward || state.canScrollBackward } }
    if (!show) return
    fun size() = state.layoutInfo.visibleItemsInfo.firstOrNull()?.size?.coerceAtLeast(1) ?: 1
    fun visible() = state.layoutInfo.run { viewportSize.height - beforeContentPadding - afterContentPadding } / size().toFloat()
    Thumb(modifier, {
        when {
            !state.canScrollBackward -> 0f
            !state.canScrollForward -> 1f
            else -> fraction(state.firstVisibleItemIndex + state.firstVisibleItemScrollOffset / size().toFloat(),
                state.layoutInfo.totalItemsCount, visible())
        }
    }) { f ->
        val total = state.layoutInfo.totalItemsCount
        val pos = (f * (total - visible())).coerceAtLeast(0f)
        if (f >= .999f) state.scrollToItem((total - 1).coerceAtLeast(0))
        else state.scrollToItem(pos.toInt(), ((pos % 1f) * size()).toInt())
    }
}

@Composable
fun FastScroller(state: LazyGridState, modifier: Modifier = Modifier) {
    val show by remember(state) { derivedStateOf { state.canScrollForward || state.canScrollBackward } }
    if (!show) return
    fun height() = state.layoutInfo.visibleItemsInfo.firstOrNull()?.size?.height?.coerceAtLeast(1) ?: 1
    fun columns() = state.layoutInfo.visibleItemsInfo.let { v -> v.count { it.offset.y == v.first().offset.y } }.coerceAtLeast(1)
    fun visible() = state.layoutInfo.run { viewportSize.height - beforeContentPadding - afterContentPadding } /
        height().toFloat() * columns()
    Thumb(modifier, {
        when {
            !state.canScrollBackward -> 0f
            !state.canScrollForward -> 1f
            else -> fraction(state.firstVisibleItemIndex + state.firstVisibleItemScrollOffset / height().toFloat() * columns(),
                state.layoutInfo.totalItemsCount, visible())
        }
    }) { f ->
        val total = state.layoutInfo.totalItemsCount
        val columns = columns()
        val row = (f * (total - visible())).coerceAtLeast(0f) / columns
        if (f >= .999f) state.scrollToItem((total - 1).coerceAtLeast(0))
        else state.scrollToItem(row.toInt() * columns, ((row % 1f) * height()).toInt())
    }
}

@Composable
fun FastScroller(state: ScrollState, modifier: Modifier = Modifier) {
    val show by remember(state) { derivedStateOf { state.maxValue > 0 && state.maxValue != Int.MAX_VALUE } }
    if (show) Thumb(modifier, { state.value / state.maxValue.coerceAtLeast(1).toFloat() }) {
        state.scrollTo((it * state.maxValue).toInt())
    }
}

/** Pegangan geser cepat di tepi kanan. Posisi dibaca saat penempatan, jadi tidak memicu rekomposisi. */
@Composable
private fun Thumb(modifier: Modifier, progress: () -> Float, seek: suspend (Float) -> Unit) {
    var track by remember { mutableIntStateOf(0) }
    var target by remember { mutableFloatStateOf(-1f) } // -1 = tidak sedang digeser
    val height = with(LocalDensity.current) { 56.dp.toPx() }
    val current by rememberUpdatedState(progress)
    val move by rememberUpdatedState(seek)
    LaunchedEffect(Unit) { snapshotFlow { target }.collect { if (it >= 0f) move(it) } }
    val drag = rememberDraggableState { delta ->
        val range = track - height
        if (range > 0 && target >= 0f) target = (target + delta / range).coerceIn(0f, 1f)
    }
    val active = target >= 0f
    val back = if (active) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .8f)
    val fore = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
    Box(modifier.fillMaxHeight().width(28.dp).onSizeChanged { track = it.height }) {
        Canvas(Modifier
            .offset {
                val at = if (target >= 0f) target else current()
                IntOffset(0, (at * (track - height).coerceAtLeast(0f)).roundToInt())
            }
            .size(28.dp, 56.dp)
            .systemGestureExclusion()
            .draggable(drag, Orientation.Vertical, startDragImmediately = true,
                onDragStarted = { target = current() }, onDragStopped = { target = -1f })
            .background(back, RoundedCornerShape(14.dp))) {
            val x = size.width / 2
            val arm = 5.dp.toPx()
            fun chevron(y: Float, dy: Float) {
                drawLine(fore, Offset(x - arm, y + dy), Offset(x, y), 2.dp.toPx(), StrokeCap.Round)
                drawLine(fore, Offset(x, y), Offset(x + arm, y + dy), 2.dp.toPx(), StrokeCap.Round)
            }
            chevron(size.height * .28f, arm)
            chevron(size.height * .72f, -arm)
        }
    }
}
