package eu.kanade.presentation.manga.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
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

/** Start of the list key of a chapter's row, followed by the id of the chapter. */
internal const val CHAPTER_KEY = "chapter-"

/**
 * Once the long press of a row has set [isHeld], [onChapterReached] gets every chapter the finger moves to.
 * Near the top and bottom edge the list scrolls along, faster the further the finger goes.
 */
@Composable
internal fun Modifier.dragToSelect(
    listState: LazyListState,
    topPadding: Dp,
    isHeld: MutableState<Boolean>,
    onChapterReached: (Long) -> Unit,
): Modifier {
    val currentOnChapterReached by rememberUpdatedState(onChapterReached)
    return pointerInput(listState, topPadding) {
        coroutineScope {
            awaitEachGesture {
                val startY = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position.y
                val drag = ChapterDrag(listState, startY, topPadding.toPx(), 80.dp.toPx()) {
                    currentOnChapterReached(it)
                }
                var scrolling: Job? = null
                isHeld.value = false
                do {
                    // In the initial pass, because the held row takes every move in the later ones
                    val changes = awaitPointerEvent(PointerEventPass.Initial).changes
                    if (isHeld.value) {
                        changes.fastForEach { it.consume() }
                        drag.fingerY = changes.first().position.y
                        drag.select()
                        if (scrolling == null && abs(drag.fingerY - startY) > viewConfiguration.touchSlop) {
                            scrolling = launch { drag.scrollNearEdges() }
                        }
                    }
                } while (changes.fastAny { it.pressed })
                scrolling?.cancel()
            }
        }
    }
}

private class ChapterDrag(
    private val listState: LazyListState,
    private val startY: Float,
    private val top: Float,
    private val edge: Float,
    private val onChapterReached: (Long) -> Unit,
) {
    var fingerY = startY
    private var reached = chapterAtFinger()
    private val bottom get() = listState.layoutInfo.run { viewportSize.height - afterContentPadding }.toFloat()

    fun select() {
        val chapter = chapterAtFinger()
        if (chapter == null || chapter == reached) return
        reached = chapter
        onChapterReached(chapter)
    }

    suspend fun scrollNearEdges() {
        var lastFrame = withFrameNanos { it }
        while (true) {
            val frame = withFrameNanos { it }
            // Counted from the start of the drag, or a chapter held next to an edge would scroll away
            val overEdge = maxOf(0f, fingerY - maxOf(startY, bottom - edge)) +
                minOf(0f, fingerY - minOf(startY, top + edge))
            if (overEdge != 0f) {
                listState.scrollBy(overEdge * 12 * (frame - lastFrame) / 1_000_000_000)
                select()
            }
            lastFrame = frame
        }
    }

    /** A row without a chapter, like the header, counts for the chapter next to it. */
    private fun chapterAtFinger(): Long? {
        val list = listState.layoutInfo
        val y = fingerY.coerceAtMost(bottom).coerceAtLeast(top) + list.viewportStartOffset
        val chapters = list.visibleItemsInfo.mapNotNull { row ->
            (row.key as? String)?.removePrefix(CHAPTER_KEY)?.toLongOrNull()?.let { row.offset to it }
        }
        return (chapters.lastOrNull { (offset) -> offset <= y } ?: chapters.firstOrNull())?.second
    }
}
