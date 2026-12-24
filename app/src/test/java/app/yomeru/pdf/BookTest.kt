package app.yomeru.pdf

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

class BookTest {
    private fun line(page: Int, y: Int, text: String, left: Int, right: Int = 350, size: Float = 11f) =
        Line(page, left.toFloat(), right.toFloat(), y.toFloat(), size, 600f, text)

    // Odd pages start at 50 and even pages at 40, like a printed book. Page 3 is an illustration.
    private val lines = listOf(
        line(1, 100, "Chapter 1", 150, 250, 20f),
        line(1, 125, "The Gate", 150, 250, 20f),
        line(1, 200, "The morning came slowly, and the morn-", 65),
        line(1, 215, "ing after that came to the well-", 50),
        line(1, 230, "known town even slower, until it", 50),
        line(2, 100, "reached the hills & beyond.", 40, 200),
        line(2, 115, "“Who goes there?”", 55, 150),
        line(2, 130, "* * *", 180, 200),
        line(2, 145, "Nobody answered the guard, and the", 40),
        line(2, 160, "silence went\u0002 on.", 40, 120),
        line(2, 175, "Then the gate opened, and behind it", 55),
        line(4, 100, "stood a dragon.", 40, 120),
        line(5, 100, "Epilogue", 170, 230),
        line(5, 140, "They went to the well-known hills.", 65),
    )
    private val margins = (1..5).flatMap { listOf(line(it, 20, "My Novel", 150, 250), line(it, 580, "$it", 200, 210)) }
    private val chapters =
        reflow(withoutHeaders((lines + margins).sortedWith(compareBy({ it.page }, { it.y }))), listOf(3), "My Novel")

    @Test
    fun rebuildsChaptersAndParagraphs() {
        assertEquals(listOf("Chapter 1 The Gate", "Epilogue"), chapters.map { it.title })
        assertEquals(
            listOf(
                "<p>The morning came slowly, and the morning after that came to the well-known town even slower, " +
                    "until it reached the hills &amp; beyond.</p>",
                "<p>“Who goes there?”</p>",
                "<p>* * *</p>",
                "<p>Nobody answered the guard, and the silence went on.</p>",
                "<p>Then the gate opened, and behind it stood a dragon.</p>",
                "<p><img src=\"p3.jpg\" alt=\"Illustration\"/></p>",
            ),
            chapters[0].html,
        )
        assertEquals(listOf("<p>They went to the well-known hills.</p>"), chapters[1].html)
    }

    @Test
    fun readsDialogueAndContentsWithoutIndents() {
        val chapters = reflow(
            listOf(
                line(1, 100, "Contents", 50, 120, 20f),
                line(1, 130, "Chapter 1: The Gate 2", 50, 200),
                line(1, 145, "Chapter 2: The Hills 9", 50, 200),
                line(2, 100, "Chapter 1: The Gate", 50, 200),
                line(2, 125, "“Who goes there?”", 50, 150),
                line(2, 150, "“A friend.”", 50, 110),
                line(2, 175, "“Then come in, and shut the gate behind", 50),
                line(2, 190, "you.”", 50, 80),
                line(2, 215, "He did.", 50, 90),
                line(2, 260, "Chapter 2: The Hills", 50, 200),
                line(2, 285, "“Are we there?”", 50, 140),
                line(2, 310, "“No.”", 50, 80),
            ),
            emptyList(),
            "My Novel",
        )
        assertEquals(listOf("Contents", "Chapter 1: The Gate", "Chapter 2: The Hills"), chapters.map { it.title })
        assertEquals(listOf("<p>Chapter 1: The Gate 2</p>", "<p>Chapter 2: The Hills 9</p>"), chapters[0].html)
        assertEquals(
            listOf(
                "<p>“Who goes there?”</p>",
                "<p>“A friend.”</p>",
                "<p>“Then come in, and shut the gate behind you.”</p>",
                "<p>He did.</p>",
            ),
            chapters[1].html,
        )
    }

    @Test
    fun writesAnEpubThatHoldsTogether() {
        val out = ByteArrayOutputStream()
        writeEpub(out, "Cats & Dogs", null, "en", chapters, listOf(3)) { byteArrayOf(it.toByte()) }
        val files = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
            generateSequence { zip.nextEntry }.forEach {
                if (files.isEmpty()) assertEquals("mimetype" to ZipEntry.STORED, it.name to it.method)
                files[it.name] = zip.readBytes()
            }
        }
        val xml = files.filterKeys { it.endsWith("ml") || it.endsWith("opf") }
            .mapValues {
                DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(it.value))
            }
        val items = xml.getValue("OEBPS/content.opf").getElementsByTagName("item")
        val hrefs = (0 until items.length).map { "OEBPS/" + items.item(it).attributes.getNamedItem("href").nodeValue }
        assertEquals(files.keys - "mimetype" - "META-INF/container.xml" - "OEBPS/content.opf", hrefs.toSet())
        assertTrue("OEBPS/p1.jpg" in hrefs && "OEBPS/p3.jpg" in hrefs)
        val nav = xml.getValue("OEBPS/nav.xhtml")
        assertEquals("toc", nav.getElementsByTagName("nav").item(0).attributes.getNamedItem("id").nodeValue)
        assertEquals(2, nav.getElementsByTagName("a").length)
    }
}
