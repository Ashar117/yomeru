package app.yomeru.pdf

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.zip.ZipInputStream
import kotlin.random.Random

/** The files are the same tiny book in every kind there is. */
class KindleBookTest {

    private fun file(kind: String) = javaClass.getResource("/kindle/$kind.mobi")!!.readBytes()

    @Test
    fun readsEveryKind() {
        // The older kind, packed the way Amazon does it, the newer kind, and a file with both
        for (kind in listOf("old", "huff", "new", "both")) {
            val out = ByteArrayOutputStream()
            pagesToEpub(out, "Book", listOf(Page(kind, isText = false) { file(kind).inputStream() }))
            val entries = ZipInputStream(out.toByteArray().inputStream()).use { zip ->
                generateSequence { zip.nextEntry }.associate { it.name to String(zip.readBytes()) }
            }
            val noon = if (kind == "new") "<h3>Noon</h3>" else "<p><b>Noon</b></p>"
            val boat = if (kind == "new") " alt=\"Boat\"" else ""
            assertEquals(
                listOf(
                    "<h1>Rain</h1><p>Café “<i>rained</i>” out.</p>$noon<p>He read 門.</p>",
                    "<h1>Gate</h1><p>Nobody waved.</p><p><img src=\"p1.jpg\"$boat /></p>",
                ),
                (0..1).map {
                    entries.getValue("OEBPS/c$it.xhtml").substringAfter("<body>").substringBefore("</body>")
                        .replace("\n", "")
                },
                kind,
            )
            assertEquals(setOf("OEBPS/p1.jpg"), entries.keys.filterTo(HashSet()) { it.endsWith(".jpg") }, kind)
            val info = entries.getValue("OEBPS/content.opf")
            assertEquals(true, "A. Nobody" in info && "<dc:language>fr</dc:language>" in info, kind)
        }
        assertEquals("The Ferry", KindleBook.open(file("new"))?.title)
    }

    @Test
    fun saysWhyItCannotBeOpened() {
        val book = file("old")
        val info = ByteBuffer.wrap(book).getInt(78)
        ByteBuffer.wrap(book).putShort(info + 12, 2)
        assertThrows<IOException> { KindleBook.open(book) }
        assertNull(KindleBook.open("No book".toByteArray()))
    }

    @Test
    fun aDamagedBookIsOnlyAnError() {
        val random = Random(1)
        for (kind in listOf("old", "huff", "new")) {
            repeat(700) { i ->
                val book = file(kind)
                repeat(1 + i % 5) { book[random.nextInt(book.size)] = random.nextInt().toByte() }
                try {
                    KindleBook.open(book)?.page(HashMap())
                } catch (e: IOException) {
                    // That is how it should be.
                }
            }
        }
    }
}
