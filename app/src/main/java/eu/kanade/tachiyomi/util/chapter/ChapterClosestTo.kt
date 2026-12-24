package eu.kanade.tachiyomi.util.chapter

import tachiyomi.domain.chapter.model.Chapter
import kotlin.math.abs

/**
 * Finds the chapter with [number] in its name, or else the one closest to that place in the book.
 * The name counts first because imported books number by position, so a prologue shifts all of them.
 */
fun List<Chapter>.closestTo(number: Int): Chapter? {
    val afterChapter = Regex("\\bch[a-z]*\\W*0*$number(?!\\d)", RegexOption.IGNORE_CASE)
    val anywhere = Regex("(?<!\\d)0*$number(?!\\d)")
    return filter { afterChapter in it.name }
        .ifEmpty { filter { anywhere in it.name } }
        .ifEmpty { this }
        .minByOrNull { abs(it.chapterNumber - number) }
}
