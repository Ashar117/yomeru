package eu.kanade.tachiyomi.ui.reader

import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore

class ReadingTimeTest {

    private val speeds = InMemoryPreferenceStore().getString("speeds", "")
    private var now = 1_000_000L

    private fun ReadingTime.at(chapter: Int, length: Int, percent: Int): TimeLeft {
        lengths[chapter] = length
        return onProgress(chapter, percent, now)
    }

    /** Reads a chapter of 2,000 characters in 4 minutes. */
    private fun ReadingTime.read(chapter: Int) = (0 until 100 step 5).forEach { percent ->
        at(chapter, 2_000, percent)
        now += 12_000
    }

    @Test
    fun `starts with a usual speed`() {
        ReadingTime(listOf(0, 0, 0), speeds).at(0, 13_000, 50) shouldBe TimeLeft(chapter = 5, book = 25)
    }

    @Test
    fun `learns the speed of the reader across chapters`() {
        val book = ReadingTime(List(10) { 0 }, speeds)
        repeat(3) { book.read(it) }
        speeds.get().split(',').drop(1).toSet() shouldBe setOf("500")
        book.at(3, 2_000, 50) shouldBe TimeLeft(chapter = 2, book = 26)
    }

    @Test
    fun `pauses and jumps don't change the speed`() {
        val book = ReadingTime(List(10) { 0 }, speeds)
        repeat(3) { book.read(it) }
        now += 7_200_000
        book.at(3, 2_000, 10)
        now += 61_000
        book.at(8, 2_000, 90)
        now += 61_000
        book.at(8, 2_000, 10)
        now += 61_000
        book.at(8, 2_000, 100)
        book.at(3, 2_000, 50) shouldBe TimeLeft(chapter = 2, book = 26)
    }

    @Test
    fun `the cover of a book file doesn't make the book look short`() {
        val book = ReadingTime(listOf(900, 50_000, 50_000), speeds)
        book.at(0, 5, 0).book shouldBeInRange 50..70
        book.at(2, 45_000, 100) shouldBe TimeLeft(chapter = 1, book = 1)
    }
}
