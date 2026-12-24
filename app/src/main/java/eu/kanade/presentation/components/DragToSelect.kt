package eu.kanade.presentation.components

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastAny
import androidx.compose.ui.util.fastForEach
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Once the long press of a row has set [isHeld], [onReached] gets the id of every row the finger moves to.
 * Near the top and bottom edge the list scrolls along, faster the further the finger goes.
 * A row without an id, like a header, counts for the row next to it.
 */
@Composable
internal fun Modifier.dragToSelect(
    listState: LazyListState,
    topPadding: Dp,
    isHeld: MutableState<Boolean>,
    idOf: (LazyListItemInfo) -> Long?,
    onReached: (Long) -> Unit,
): Modifier = dragToSelect(
    state = listState,
    topPadding = topPadding,
    isHeld = isHeld,
    bottom = { listState.layoutInfo.run { viewportSize.height - afterContentPadding } },
    idAt = { finger ->
        val y = finger.y + listState.layoutInfo.viewportStartOffset
        val rows = listState.layoutInfo.visibleItemsInfo.filter { idOf(it) != null }
        (rows.lastOrNull { it.offset <= y } ?: rows.firstOrNull())?.let(idOf)
    },
    onReached = onReached,
)

@Composable
internal fun Modifier.dragToSelect(
    gridState: LazyGridState,
    topPadding: Dp,
    isHeld: MutableState<Boolean>,
    idOf: (LazyGridItemInfo) -> Long?,
    onReached: (Long) -> Unit,
): Modifier = dragToSelect(
    state = gridState,
    topPadding = topPadding,
    isHeld = isHeld,
    bottom = { gridState.layoutInfo.run { viewportSize.height - afterContentPadding } },
    idAt = { finger ->
        val y = finger.y + gridState.layoutInfo.viewportStartOffset
        val items = gridState.layoutInfo.visibleItemsInfo.filter { idOf(it) != null }
        val row = (items.lastOrNull { it.offset.y <= y } ?: items.firstOrNull())?.offset?.y
        items.filter { it.offset.y == row }.minByOrNull { abs(it.offset.x + it.size.width / 2 - finger.x) }?.let(idOf)
    },
    onReached = onReached,
)

@Composable
private fun Modifier.dragToSelect(
    state: ScrollableState,
    topPadding: Dp,
    isHeld: MutableState<Boolean>,
    bottom: () -> Int,
    idAt: (Offset) -> Long?,
    onReached: (Long) -> Unit,
): Modifier {
    val currentIdAt by rememberUpdatedState(idAt)
    val currentOnReached by rememberUpdatedState(onReached)
    return pointerInput(state, topPadding) {
        coroutineScope {
            awaitEachGesture {
                val start = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position
                val drag = SelectionDrag(
                    state = state,
                    start = start,
                    top = topPadding.toPx(),
                    bottom = bottom,
                    edge = 80.dp.toPx(),
                    idAt = { currentIdAt(it) },
                    onReached = { currentOnReached(it) },
                )
                var scrolling: Job? = null
                isHeld.value = false
                do {
                    // In the initial pass, because the held row takes every move in the later ones
                    val changes = awaitPointerEvent(PointerEventPass.Initial).changes
                    if (isHeld.value) {
                        changes.fastForEach { it.consume() }
                        drag.finger = changes.first().position
                        drag.select()
                        if (scrolling == null && abs(drag.finger.y - start.y) > viewConfiguration.touchSlop) {
                            scrolling = launch { drag.scrollNearEdges() }
                        }
                    }
                } while (changes.fastAny { it.pressed })
                scrolling?.cancel()
            }
        }
    }
}

private class SelectionDrag(
    private val state: ScrollableState,
    private val start: Offset,
    private val top: Float,
    private val bottom: () -> Int,
    private val edge: Float,
    private val idAt: (Offset) -> Long?,
    private val onReached: (Long) -> Unit,
) {
    var finger = start
    private var reached = idAtFinger()

    fun select() {
        val id = idAtFinger()
        if (id == null || id == reached) return
        reached = id
        onReached(id)
    }

    suspend fun scrollNearEdges() {
        var lastFrame = withFrameNanos { it }
        while (true) {
            val frame = withFrameNanos { it }
            // Counted from the start of the drag, or a row held next to an edge would scroll away
            val overEdge = maxOf(0f, finger.y - maxOf(start.y, bottom() - edge)) +
                minOf(0f, finger.y - minOf(start.y, top + edge))
            if (overEdge != 0f) {
                state.scrollBy(overEdge * 12 * (frame - lastFrame) / 1_000_000_000)
                select()
            }
            lastFrame = frame
        }
    }

    private fun idAtFinger() = idAt(finger.copy(y = finger.y.coerceAtMost(bottom().toFloat()).coerceAtLeast(top)))
}
