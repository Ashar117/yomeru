package app.yomeru.pdf

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64
import java.util.zip.ZipInputStream

class PageTest {

    private val picture = ByteArray(3000) { it.toByte() }
    private val encoded = Base64.getEncoder().encodeToString(picture)

    /** The titles and texts of the chapters. */
    private fun read(vararg files: Pair<String, ByteArray>): List<Pair<String, String>> {
        val entries = import(*files)
        return entries.filterKeys { Regex("OEBPS/c\\d+\\.xhtml").matches(it) }.values.map {
            val (title, text) = Regex("(?s)<body><h1>(.*?)</h1>\n(.*)</body>").find(String(it))!!.destructured
            title to text.replace("\n", "")
        }
    }

    private fun import(vararg files: Pair<String, ByteArray>): Map<String, ByteArray> {
        val out = ByteArrayOutputStream()
        val pages = files.map { (name, content) ->
            Page(name.substringBeforeLast('.'), name.endsWith(".txt")) { ByteArrayInputStream(content) }
        }
        pagesToEpub(out, "Book", pages)
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
            generateSequence { zip.nextEntry }.forEach { entries[it.name] = zip.readBytes() }
        }
        return entries
    }

    private fun page(body: String) =
        "<html lang=\"fr\"><head><title>x</title></head><body>$body</body></html>".toByteArray()

    @Test
    fun cutsAWebPageIntoChapters() {
        val html = page(
            """
            <nav><a href="#1">Chapter 1</a></nav><img src="data:image/png;base64,${encoded}AAAA">
            <main><h1>The Ferry</h1><div class="by">by <a href="https://example.com">Nobody</a></div>
            <p>Chapter 1</p><p>Chapter 2</p><p>Chapter 3</p>
            <h1>Volume 1</h1>
            <h2 onclick="x()">Chapter 1:<br>The Gate</h2>
            <div><div>It <span style="x">rained</span> on <b>the</b> day &amp; night.<br> <br>Nobody&nbsp;waved.<br></div>
            <script>alert(1)</script><p onclick="x()">He read <ruby>門<rt>gate</rt></ruby>.</p></div>
            <h3>Noon</h3><ul><li>one</li></ul>
            <h2>Chapter 2</h2><p>Chapter 2</p>
            <p>Chapter 3 was hard.</p>
            <img src="data:image/png;base64,$encoded" alt="Boat"><img src="https://example.com/spy.png">
            <p>&nbsp;</p><img src="data:image/gif;base64,R0lGODlhAQABAAAAACw="></main>
            <footer>Buy it</footer>
            """,
        )
        val chapters = read("ferry.html" to html)
        assertEquals(
            listOf(
                "The Ferry" to "<p>by Nobody</p><p>Chapter 1</p><p>Chapter 2</p><p>Chapter 3</p>",
                "Volume 1 Chapter 1: The Gate" to
                    "<p>It rained on <b>the</b> day &amp; night.</p><p>Nobody&#xa0;waved.</p>" +
                    "<p>He read <ruby>門<rt>gate</rt></ruby>.</p><h3>Noon</h3><ul><li>one</li></ul>",
                "Chapter 2" to "<p>Chapter 3 was hard.</p><p><img src=\"p1.jpg\" alt=\"Boat\" /></p>",
            ),
            chapters,
        )
        val files = import("ferry.html" to html)
        assertArrayEquals(picture, files["OEBPS/p1.jpg"])
        assertEquals(null, files["OEBPS/p2.jpg"])
        assertEquals(true, "<dc:language>fr</dc:language>" in String(files.getValue("OEBPS/content.opf")))
    }

    @Test
    fun findsTitlesThatAreNoHeadings() {
        val html = page(
            "<p>Contents</p><p>Prologue</p><p>Chapter One</p><p>Chapter Two</p>" +
                "<p><b>Prologue</b></p><p>A.</p><p>Chapter One</p><p>B.</p><div><b>Chapter Two</b></div>C.",
        )
        assertEquals(
            listOf("a", "Prologue", "Chapter One", "Chapter Two"),
            read("a.html" to html).map { it.first },
        )
        val parts = page(
            "<h2>Chapter 1</h2><h3>Part 1</h3><p>A.</p><h3>Part 2</h3><p>B.</p><h2>Chapter 2</h2><h3>Part 1</h3>C.",
        )
        assertEquals(listOf("Chapter 1", "Chapter 2"), read("a.html" to parts).map { it.first })
        val few = page("<h1>Tales</h1><h2>Prologue</h2><p>A.</p><h2>The Fox</h2><p>B.</p><h2>The Crow</h2><p>C.</p>")
        assertEquals(listOf("Tales Prologue", "The Fox", "The Crow"), read("a.html" to few).map { it.first })
        val named = page("<h1>Tales</h1><h2>The Fox</h2><p>A.</p><h2>The Crow</h2><h3>Dawn</h3><p>B.</p>")
        assertEquals(listOf("Tales The Fox", "The Crow"), read("a.html" to named).map { it.first })
    }

    @Test
    fun makesOneBookOfSeveralPages() {
        val chapters = read(
            "Novel 1.html" to page("<h1>Novel</h1><p>Login</p><h2>Chapter 1: Rain</h2><p>A.</p>"),
            "Novel 2.html" to page("<p>B.</p>"),
            "Novel 3.txt" to "Chapter 3\nC.\n".toByteArray(),
        )
        assertEquals(
            listOf(
                "Chapter 1: Rain" to "<h1>Novel</h1><p>Login</p><p>A.</p>",
                "Novel 2" to "<p>B.</p>",
                "Chapter 3" to "<p>C.</p>",
            ),
            chapters,
        )
        assertThrows<IOException> { read("empty.html" to page("<div id=\"app\"></div>")) }
    }

    @Test
    fun readsPagesThatABrowserSaved() {
        val boundary = "----MultipartBoundary--abc----"
        val file = """
            From: <Saved by Blink>
            Subject: Chapter 1
            MIME-Version: 1.0
            Content-Type: multipart/related;
            	type="text/html";
            	boundary="$boundary"


            --$boundary
            Content-Type: text/html
            Content-Transfer-Encoding: quoted-printable
            Content-Location: https://example.com/1

            <html><head><meta charset=3D"utf-8"></head><body><h1>Chapter 1</h1><p>Caf=C3=A9 =
            open.</p><img src=3D"https://example.com/a.png"><img src=3D"https://example.com/b.png"></body></html>

            --$boundary
            Content-Type: image/png
            Content-Transfer-Encoding: base64
            Content-Location: https://example.com/a.png

            $encoded

            --$boundary--
        """.trimIndent().replace("\n", "\r\n")
        val files = import("Chapter 1.html" to file.toByteArray())
        assertEquals(
            true,
            "<p>Café open.</p>\n<p><img src=\"p1.jpg\" /></p>" in String(files.getValue("OEBPS/c0.xhtml")),
        )
        assertArrayEquals(picture, files["OEBPS/p1.jpg"])
    }

    @Test
    fun readsPlainTexts() {
        val wrapped = "CHAPTER I.\n\nIt was a dark and stormy night, and the rain fell in torrents, except\n" +
            "at occasional intervals, when it was checked by a violent gust of wind\nthat swept up the streets.\n\n" +
            "“Who’s there?” <he> asked.\n\nCHAPTER II.\n\nNobody.\n"
        assertEquals(
            listOf(
                "CHAPTER I." to
                    "<p>It was a dark and stormy night, and the rain fell in torrents, except at occasional " +
                    "intervals, when it was checked by a violent gust of wind that swept up the streets.</p>" +
                    "<p>“Who’s there?” &lt;he&gt; asked.</p>",
                "CHAPTER II." to "<p>Nobody.</p>",
            ),
            read("a.txt" to wrapped.toByteArray()),
        )
        val text = "Café.\nThé."
        for (charset in listOf(Charsets.UTF_8, Charsets.UTF_16, charset("windows-1252"))) {
            assertEquals(listOf("a" to "<p>Café.</p><p>Thé.</p>"), read("a.txt" to text.toByteArray(charset)))
        }
    }
}
