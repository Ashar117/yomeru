package eu.kanade.tachiyomi.ui.reader.viewer

import kotlinx.coroutines.android.awaitFrame

/**
 * Moves a little with every frame of the screen, until it's cancelled. After a frame that took long it goes on from where
 * it is, because catching up would be a jump.
 */
suspend fun autoScroll(
    pixelsPerSecond: () -> Float,
    nextFrame: suspend () -> Long = { awaitFrame() },
    scrollBy: (Int) -> Unit,
) {
    var rest = 0f
    var last = nextFrame()
    while (true) {
        val now = nextFrame()
        rest += pixelsPerSecond() * minOf(now - last, LONG_FRAME) / 1_000_000_000
        last = now
        val step = rest.toInt()
        if (step > 0) scrollBy(step)
        rest -= step
    }
}

private const val LONG_FRAME = 50_000_000L
