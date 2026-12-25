package eu.kanade.tachiyomi.ui.reader.quote

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldBeEmpty
import org.junit.jupiter.api.Test

class QuoteHighlightsTest {

    private val chapter = "Chapter 1\n\uFFFC\n“Run!” he said.\n\n“Run!” he said again."

    private fun highlighted(content: String, start: Int?, text: String = chapter) =
        text.findHighlights(listOf(Quote(chapterName = "Chapter 1", content = content, start = start)))
            .values.map { text.substring(it) }

    private fun startOf(place: Int) = chapter.take(place).visibleCount()

    @Test
    fun `marks the place that was selected when the same words come twice`() {
        val first = chapter.indexOf("“Run!”")
        val second = chapter.lastIndexOf("“Run!”")

        listOf(first, second).forEach { place ->
            val quote = Quote(chapterName = "Chapter 1", content = "“Run!” he", start = startOf(place))
            chapter.findHighlights(listOf(quote)).values shouldContainExactly
                listOf(place..place + "“Run!” he".length - 1)
        }
    }

    @Test
    fun `finds text that the other reading mode saved with other spaces and line breaks`() {
        highlighted("he said.“Run!”  he said", startOf(chapter.indexOf("he said."))) shouldContainExactly
            listOf("he said.\n\n“Run!” he said")
    }

    @Test
    fun `still finds the text after the chapter got longer in front of it`() {
        highlighted(
            "he said again",
            startOf(chapter.indexOf("he said again")),
            "A new line.\n$chapter",
        ) shouldContainExactly
            listOf("he said again")
    }

    @Test
    fun `still finds the text after the quote was edited in the list`() {
        val quote = Quote(chapterName = "Chapter 1", content = "My favorite", start = 0, marked = "he said again")
        chapter.findHighlights(listOf(quote)).values.map { chapter.substring(it) } shouldContainExactly
            listOf("he said again")
    }

    @Test
    fun `leaves out quotes that are not in the text or have no place`() {
        chapter.findHighlights(
            listOf(
                Quote(chapterName = "Chapter 1", content = "Something else", start = 3),
                Quote(chapterName = "Chapter 1", content = "he said", start = null),
                Quote(chapterName = "Chapter 1", content = " \n", start = 3),
            ),
        ).shouldBeEmpty()
    }
}
