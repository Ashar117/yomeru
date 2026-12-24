package eu.kanade.tachiyomi.ui.reader

import tachiyomi.core.common.preference.Preference
import kotlin.math.ceil

/** Minutes until the end of the chapter and of the book. */
data class TimeLeft(val chapter: Int, val book: Int)

/**
 * Learns how fast the user reads, and from that how long the rest takes. It counts characters, because not every
 * language puts spaces between its words.
 *
 * @param sizes bytes of each chapter in the book file, in reading order, 0 where that isn't known.
 * @param speeds the last measured speeds in characters per minute.
 */
class ReadingTime(sizes: List<Long>, private val speeds: Preference<String>) {
    private val hasSizes = sizes.any { it > 0 }
    private val weights = run {
        val average = if (hasSizes) sizes.filter { it > 0 }.average() else 1.0
        sizes.map { if (it > 0) it.toDouble() else average }
    }

    /** Characters in the chapters seen so far, by their place in the book. */
    val lengths = mutableMapOf<Int, Int>()

    private var lastChapter = -1
    private var startPosition = 0
    private var startTime = 0L

    /** The length of the [chapter] has to be in [lengths]. */
    fun onProgress(chapter: Int, percent: Int, now: Long): TimeLeft {
        val length = lengths.getValue(chapter)
        val position = (length.toLong() * percent / 100).toInt()
        measure(chapter, position, now)
        val charsPerMinute = measured().sorted().let { it[it.size / 2] }
        val left = length - position
        fun minutes(chars: Double) = ceil(chars / charsPerMinute).toInt().coerceAtLeast(1)
        return TimeLeft(minutes(left.toDouble()), minutes(left + charsAfter(chapter)))
    }

    /** Takes a sample every minute. Pauses and skipped pages give odd ones, so the middle one of the last is used. */
    private fun measure(chapter: Int, position: Int, now: Long) {
        // Reading on into the next chapter: count from the start of that one.
        if (chapter == lastChapter + 1) startPosition -= lengths[lastChapter] ?: 0
        val moved = chapter != lastChapter && chapter != lastChapter + 1 || position < startPosition
        lastChapter = chapter
        if (!moved && now - startTime < SAMPLE_MS) return
        val speed = (position - startPosition) * SAMPLE_MS / (now - startTime).coerceAtLeast(1)
        if (!moved && speed > 0) speeds.set((measured() + speed).takeLast(SAMPLES).joinToString(","))
        startPosition = position
        startTime = now
    }

    private fun measured() = speeds.get().split(',').mapNotNull { it.toLongOrNull() }.ifEmpty { listOf(DEFAULT_SPEED) }

    private fun charsAfter(chapter: Int): Double {
        // A cover or a title page says little about the rest, so a guess for a typical book file counts as well.
        val guess = if (hasSizes) GUESSED_BYTES else 0.0
        val seenChars = lengths.values.sumOf { it.toLong() } + guess * CHARS_PER_BYTE
        val seenWeight = lengths.keys.sumOf { weights[it] } + guess
        return weights.drop(chapter + 1).sum() * seenChars / seenWeight
    }

    private companion object {
        const val SAMPLE_MS = 60_000L
        const val SAMPLES = 15
        const val DEFAULT_SPEED = 1_300L // about 230 English words
        const val GUESSED_BYTES = 20_000.0
        const val CHARS_PER_BYTE = 0.8
    }
}
