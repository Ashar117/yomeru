package eu.kanade.tachiyomi.ui.reader.quote

import kotlin.math.abs

/** The two reading modes differ in spaces, line breaks and pictures, so only other characters count. Same in quotes.js. */
private fun Char.isVisible() = !isWhitespace() && this != '\uFFFC'

fun CharSequence.visibleCount(): Int = count { it.isVisible() }

/** Where the [quotes] are in this chapter text, by quote id. One that was edited in the list no longer matches. */
fun String.findHighlights(quotes: List<Quote>): Map<String, IntRange> {
    if (quotes.isEmpty()) return emptyMap()
    val places = indices.filter { this[it].isVisible() }
    val text = filter { it.isVisible() }
    return quotes.mapNotNull { quote ->
        val start = quote.start ?: return@mapNotNull null
        val content = quote.content.filter { it.isVisible() }.ifEmpty { return@mapNotNull null }
        generateSequence(text.indexOf(content)) { text.indexOf(content, it + 1) }
            .takeWhile { it >= 0 }
            .minByOrNull { abs(it - start) }
            ?.let { quote.id to places[it]..places[it + content.length - 1] }
    }.toMap()
}
