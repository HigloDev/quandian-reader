package app.quandian.ui.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.quandian.ui.theme.LocalPaper
import kotlin.math.roundToInt

/** Handle gestures stay in window coordinates while both the text and the handles move underneath. */
@Composable
internal fun SelectionHandles(state: ProseState, scroll: ScrollState, modifier: Modifier = Modifier) {
    var viewport by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Box(modifier.onGloballyPositioned { viewport = it }) {
        viewport?.let { view ->
            SelectionHandle(true, state, scroll, view)
            SelectionHandle(false, state, scroll, view)
        }
    }
}

@Composable
private fun SelectionHandle(start: Boolean, state: ProseState, scroll: ScrollState, view: LayoutCoordinates) {
    val ink = LocalPaper.current.focus
    val density = LocalDensity.current
    val side = with(density) { 48.dp.toPx() }
    var handle by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var finger by remember { mutableStateOf<Offset?>(null) }
    var correction by remember { mutableStateOf(Offset.Zero) }
    if (!view.isAttached) return
    // Layout, scrolling and selection can independently move the tip.
    state.version
    scroll.value
    val tip = state.handleInWindow(start)?.let(view::windowToLocal) ?: return
    if (finger == null && tip.y !in 0f..view.size.height.toFloat()) return
    LaunchedEffect(finger != null) {
        while (finger != null) {
            withFrameMillis { }
            val point = finger ?: break
            if (!view.isAttached) break
            val y = view.windowToLocal(point).y
            val distance = when {
                y < side -> y - side
                y > view.size.height - side -> y - (view.size.height - side)
                else -> 0f
            }
            if (distance != 0f && scroll.scrollBy(distance.coerceIn(-side, side) * 0.22f) != 0f)
                state.moveHandle(start, point + correction)
        }
    }
    Canvas(Modifier
        .offset { IntOffset((tip.x - if (start) side else 0f).roundToInt(), tip.y.roundToInt()) }
        .size(48.dp)
        .onGloballyPositioned { handle = it }
        .semantics { contentDescription = if (start) "选区起点" else "选区终点" }
        .pointerInput(state, start) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val touch = handle?.takeIf { it.isAttached }?.localToWindow(down.position) ?: return@awaitEachGesture
                val caret = state.handleInWindow(start) ?: return@awaitEachGesture
                correction = caret - touch - Offset(0f, 2.dp.toPx())
                finger = touch
                down.consume()
                try {
                    drag(down.id) { change ->
                        change.consume()
                        handle?.takeIf { it.isAttached }?.localToWindow(change.position)?.let { point ->
                            finger = point
                            state.moveHandle(start, point + correction)
                        }
                    }
                } finally { finger = null }
            }
        },
    ) {
        val x = if (start) size.width else 0f
        val radius = 6.dp.toPx()
        drawLine(ink, Offset(x, 0f), Offset(x, radius), 2.dp.toPx())
        drawCircle(ink, radius, Offset(x + if (start) -radius else radius, radius))
    }
}
