package tachiyomi.source.local.metadata

import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EpubReaderExtensionsTest {

    @Test
    fun `a cover from the web is told apart from a file in the book`() {
        // The path cleanup of EpubReader turns "://" into ":/", which still loads.
        listOf("https://host/cover.png", "HTTP:/host/cover.png", "content://app/cover").forEach {
            assertTrue(isWebAddress(it), it)
        }
        listOf("OEBPS/images/cover.png", "http-pictures/cover.png", "images/part 1: cover.png").forEach {
            assertFalse(isWebAddress(it), it)
        }
    }

    @Test
    fun `a list of the best novels is no series`() {
        fun series(vararg collections: Pair<String, String?>) = collections.withIndex().joinToString("") { (i, it) ->
            val (name, type) = it
            """<meta id="c$i" property="belongs-to-collection">$name</meta>""" +
                type?.let { """<meta property="collection-type" refines="#c$i">$it</meta>""" }.orEmpty()
        }.let { Jsoup.parse("<metadata>$it</metadata>", "", Parser.xmlParser()).series()?.text() }

        assertEquals(null, series("The 100 Best Novels" to "set"))
        assertEquals("Oz", series("The 100 Best Novels" to "set", "Oz" to "series", "More" to "series"))
        assertEquals("Oz", series("Oz" to null))
        assertEquals(null, series())
    }
}
