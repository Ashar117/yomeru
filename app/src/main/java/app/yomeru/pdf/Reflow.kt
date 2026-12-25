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

/** An entry of the table of contents that the PDF file itself holds. It points to the height [y] on a page. */
class Mark(val title: String, val page: Int, val y: Float)

/** A chapter as XHTML blocks. */
class Chapter(var title: String, val html: MutableList<String> = mutableListOf())

private val DIGITS = Regex("\\d+")
private val WORD = Regex("[\\p{L}\\d]")
private val NOT_A_WORD = Regex("[^\\p{L}'-]+")
private val PUNCTUATION = Regex("[^\\p{L}\\d]+")
private val NOT_XML = Regex("[^\\t\\n\\r\\x20-\\uD7FF\\uE000-\\uFFFD\\x{10000}-\\x{10FFFF}]")
internal val HEADING = Regex(
    "^(?=\\p{Lu})(?i)((chapter|volume|book|part|act|episode)\\s+" +
        "([\\divxlc]+|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve" +
        "|(thir|four|fif|six|seven|eigh|nine)teen|(twen|thir|for|fif|six|seven|eigh|nine)ty)" +
        "|prologue|epilogue|interlude|intermission|afterword|side story|acknowledge?ments)\\b.{0,80}$",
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
 * [pictures] are the pages that hold an illustration, in order. [marks] are the file's own table of contents.
 */
fun reflow(lines: List<Line>, pictures: List<Int>, bookTitle: String, marks: List<Mark> = emptyList()): List<Chapter> {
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

    // Three titles in a row or more are a printed table of contents, whose last one is followed by the first chapter.
    // Only two are a volume and its first chapter.
    val titles = lines.indices.filter { titled[it] }
    fun inRow(n: Int) = n > 0 && n < titles.size && (titles[n] - titles[n - 1]).let {
        it == 1 || (it == 2 && lines[titles[n]].page == lines[titles[n - 1]].page)
    }
    val listed = titles.filterIndexedTo(HashSet()) { n, _ -> inRow(n + 1) && (inRow(n) || inRow(n + 2)) }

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

    fun gap(i: Int) = lines.getOrNull(i - 1)?.takeIf { it.page == lines[i].page }?.let { lines[i].y - it.y }

    fun isHeading(i: Int): Boolean {
        val l = lines[i]
        return i !in listed && l.text.length > 1 && WORD in l.text && (
            l.size > size * 1.2f ||
                (
                    titled[i] && (gap(i) ?: Float.MAX_VALUE) > pitch * 1.6f &&
                        l.right < (right[l.page % 2] ?: l.right) - size
                    )
            )
    }

    // The file's own table of contents beats guessing, unless it lists little more than the cover or the volumes.
    val guessed = lines.indices.count { isHeading(it) && !(gap(it) != null && isHeading(it - 1)) }
    val marked = marks.groupBy { lines.startOf(it) }.takeIf { it.size > 1 && it.size * 2 >= guessed }

    var markedPage = 0
    fun begin(mark: Mark) {
        endParagraph(mark.page)
        val open = chapters.last()
        // A volume and its first chapter often point to the same place.
        val sameSpot = mark.page == markedPage && open.html.isEmpty()
        if (sameSpot) open.title += " " + mark.title else chapters += Chapter(mark.title)
        markedPage = mark.page
    }

    // What is left of the title to find in print, or null in the text of a chapter.
    var title: String? = null
    for ((i, l) in lines.withIndex()) {
        val prev = lines.getOrNull(i - 1)
        val gap = gap(i) ?: Float.MAX_VALUE
        val heading = isHeading(i)
        val afterTitle = title != null
        if (marked != null) {
            marked[i]?.let {
                it.forEach(::begin)
                title = it.joinToString("") { mark -> key(mark.title) }
            }
        } else if (heading && !(afterTitle && gap != Float.MAX_VALUE && chapters.last().title.length < 100)) {
            endParagraph(l.page)
            chapters += Chapter(l.text)
            title = key(l.text)
        }
        val rest = title
        title = when {
            rest == null -> null
            l.begins(rest) -> rest.removePrefix(key(l.text))
            heading && rest.isEmpty() && chapters.last().title.length < 100 -> {
                chapters.last().title += " " + l.text
                rest
            }
            else -> null
        }
        if (title == null) {
            val starts = prev == null || afterTitle || titled[i] || WORD !in l.text || WORD !in prev.text || when {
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
    }
    marked?.get(lines.size)?.forEach(::begin)
    endParagraph(Int.MAX_VALUE)
    if (chapters[0].html.isEmpty()) chapters.removeAt(0)
    return chapters.flatMap(::split)
}

/** Titles are compared by letters and digits only. */
internal fun key(s: String) = PUNCTUATION.replace(s, "").lowercase()

/** Whether the [title] starts with this line. A single letter is the big first letter of the text. */
private fun Line.begins(title: String) =
    WORD in text && (text.length > 1 || text[0].isDigit()) && title.startsWith(key(text))

/** The line where a chapter starts: its printed title, else the first one below the height that [mark] points to. */
private fun List<Line>.startOf(mark: Mark): Int {
    fun after(isBefore: (Line) -> Boolean) = binarySearch { if (isBefore(it)) -1 else 1 }.inv()
    val page = after { it.page < mark.page } until after { it.page <= mark.page }
    val title = key(mark.title)
    return page.firstOrNull { this[it].begins(title) } ?: page.firstOrNull { this[it].y > mark.y } ?: (page.last + 1)
}

/** A chapter this long means its headings were missed, and readers load a chapter as one page. */
internal fun split(chapter: Chapter): List<Chapter> {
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
