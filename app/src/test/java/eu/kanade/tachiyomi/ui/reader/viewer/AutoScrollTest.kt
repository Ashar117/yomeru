package eu.kanade.tachiyomi.ui.reader.viewer

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

class AutoScrollTest {

    private fun steps(pixelsPerSecond: Float, vararg frames: Long): List<Int> = buildList {
        val clock = frames.runningFold(0L) { now, frame -> now + frame * 1_000_000 }.iterator()
        runCatching {
            runBlocking { autoScroll({ pixelsPerSecond }, nextFrame = { clock.next() }) { add(it) } }
        }
    }

    @Test
    fun `it moves with every frame and not in hops`() {
        steps(100f, 10, 10, 10, 10) shouldBe listOf(1, 1, 1, 1)
    }

    @Test
    fun `parts of a pixel add up`() {
        steps(50f, 10, 10, 10, 10) shouldBe listOf(1, 1)
        steps(150f, 10, 10, 10, 10) shouldBe listOf(1, 2, 1, 2)
    }

    @Test
    fun `a frame that took two seconds is no jump`() {
        steps(100f, 10, 2000, 10) shouldBe listOf(1, 5, 1)
    }
}
