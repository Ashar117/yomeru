package app.yomeru.pdf

import kotlin.math.abs
import kotlin.math.roundToInt

/** One printed line. Positions are in points from the top left of the page. */
class Line(
    val page: Int,
    val left: Float,
    val right: Float,
    val y: Float,
    val size: Float,
    val pageHeight: Float,
    val text: String,
)

/** A chapter as XHTML blocks. */
class Chapter(var title: String, val html: MutableList<String> = mutableListOf())

private val DIGITS = Regex("\\d+")
private val WORD = Regex("[\\p{L}\\d]")
private val NOT_A_WORD = Regex("[^\\p{L}'-]+")
private val NOT_XML = Regex("[^\\t\\n\\r\\x20-\\uD7FF\\uE000-\\uFFFD\\x{10000}-\\x{10FFFF}]")
private val HEADING = Regex(
    "^(?=\\p{Lu})(?i)((chapter|volume|part|act|episode)\\s+" +
        "([\\divxlc]+|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)" +
        "|prologue|epilogue|interlude|intermission|afterword|side story)\\b.{0,80}$",
)
private const val HYPHENS = "-\u2010\u00AD"

/** Drops running headers, footers and page numbers: the same words at the same height one or two pages away. */
fun withoutHeaders(lines: List<Line>): List<Line> {
    fun inMargin(l: Line) = l.y < l.pageHeight * .12f || l.y > l.pageHeight * .88f
    fun key(l: Line) = DIGITS.replace(l.text, "#")
    val margins = lines.filter(::inMargin).groupBy(::key)
    return lines.filterNot { l ->
        inMargin(l) && margins.getValue(key(l)).any { abs(it.page - l.page) in 1..2 && abs(it.y - l.y) < 3 }
    }
}

/**
 * Rebuilds chapters and paragraphs from printed lines, since a PDF only stores letters at positions.
 * [pictures] are the pages that hold an illustration, in order.
 */
fun reflow(lines: List<Line>, pictures: List<Int>, bookTitle: String): List<Chapter> {
    val size = lines.mode { it.size }
    val body = lines.filter { abs(it.size - size) < .6f }
    // Odd and even pages are measured apart, because printed books mirror their margins.
    val sides = body.groupBy { it.page % 2 }
    val left = sides.mapValues { (_, side) -> side.smallestCommon { it.left } }
    val right = sides.mapValues { (_, side) -> side.map { it.right }.sorted()[side.size * 97 / 100] }
    val pitch = body.zipWithNext().filter { (a, b) -> a.page == b.page }.smallestCommon { (a, b) -> b.y - a.y }
    val indented = body.count { it.left - left.getValue(it.page % 2) in size * .7f..size * 4 } > body.size / 20
    // The book's own words decide whether a hyphen at a line end belongs there.
    val words = lines.flatMapTo(HashSet()) { it.text.lowercase().split(NOT_A_WORD) }
    val titled = lines.map { HEADING.matches(it.text) }
    val hyphenates = lines.count { it.text.endsWith('-') } > lines.size / 50

    val chapters = mutableListOf(Chapter(bookTitle))
    val paragraph = StringBuilder()
    val waiting = ArrayDeque(pictures)

    fun endParagraph(nextPage: Int) {
        val html = chapters.last().html
        if (paragraph.isNotEmpty()) html += "<p>${escape(paragraph.toString())}</p>"
        paragraph.clear()
        // An illustration waits for the paragraph it interrupts.
        while (waiting.isNotEmpty() && waiting.first() < nextPage) {
            html += "<p><img src=\"p${waiting.removeFirst()}.jpg\" alt=\"Illustration\"/></p>"
        }
    }

    var last: Line? = null
    var lastWasHeading = false
    for ((i, l) in lines.withIndex()) {
        val prev = last
        val gap = if (prev?.page == l.page) l.y - prev.y else Float.MAX_VALUE
        val rightEdge = right[l.page % 2] ?: l.right
        // Titles in a row are a table of contents.
        val listed = titled[i] && titled.getOrElse(i + 1) { false }
        val heading = !listed && l.text.length > 1 && WORD in l.text &&
            (l.size > size * 1.2f || (titled[i] && gap > pitch * 1.6f && l.right < rightEdge - size))
        if (heading) {
            endParagraph(l.page)
            val open = chapters.last()
            if (lastWasHeading && gap != Float.MAX_VALUE && open.title.length < 100) {
                open.title += " " + l.text
            } else {
                chapters += Chapter(l.text)
            }
        } else {
            val starts = prev == null || lastWasHeading || titled[i] || WORD !in l.text || WORD !in prev.text || when {
                prev.page == l.page && gap > pitch * 1.6f -> true
                indented -> l.left - (left[l.page % 2] ?: l.left) > size * .7f
                prev.page == l.page -> gap > pitch * 1.25f
                else -> prev.right < (right[prev.page % 2] ?: prev.right) - size * 4 && prev.text.last() in ".!?…\"”’)—"
            }
            if (starts) endParagraph(l.page)
            when {
                paragraph.isEmpty() -> paragraph.append(l.text)
                paragraph.last() in HYPHENS -> {
                    val half = paragraph.substring(paragraph.lastIndexOf(" ") + 1).dropLast(1)
                    fun joinedBy(hyphen: String) =
                        (half + hyphen + l.text.substringBefore(' ')).lowercase().trim { !it.isLetter() } in words
                    if (paragraph.last() != '-' || joinedBy("") || (hyphenates && !joinedBy("-"))) {
                        paragraph.setLength(paragraph.length - 1)
                    }
                    paragraph.append(l.text)
                }
                paragraph.last() == '—' || l.text.startsWith('—') -> paragraph.append(l.text)
                else -> paragraph.append(' ').append(l.text)
            }
        }
        last = l
        lastWasHeading = heading
    }
    endParagraph(Int.MAX_VALUE)
    if (chapters[0].html.isEmpty()) chapters.removeAt(0)
    return chapters.flatMap(::split)
}

/** A chapter this long means its headings were missed, and readers load a chapter as one page. */
private fun split(chapter: Chapter): List<Chapter> {
    val parts = mutableListOf(Chapter(chapter.title))
    var length = 0
    for (block in chapter.html) {
        if (length > 150_000) {
            parts += Chapter("${chapter.title} (${parts.size + 1})")
            length = 0
        }
        parts.last().html += block
        length += block.length
    }
    return parts
}

/** How often each value occurs, to the nearest half point. */
private fun <T> List<T>.counts(value: (T) -> Float) = groupingBy { (value(it) * 2).roundToInt() / 2f }.eachCount()

private fun <T> List<T>.mode(value: (T) -> Float) = counts(value).maxByOrNull { it.value }?.key ?: 0f

/** For margins and line spacing. The most common value is wrong in dialogue, where most lines are indented or stand alone. */
private fun <T> List<T>.smallestCommon(value: (T) -> Float) =
    counts(value).filterValues { it >= size / 10 }.keys.minOrNull() ?: mode(value)

/** PDFs can hold control characters that XML forbids, so those go too. */
fun escape(s: String): String =
    NOT_XML.replace(s, "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
