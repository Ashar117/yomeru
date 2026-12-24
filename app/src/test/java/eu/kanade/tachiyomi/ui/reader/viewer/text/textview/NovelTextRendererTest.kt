package eu.kanade.tachiyomi.ui.reader.viewer.text.textview

import android.graphics.Paint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NovelTextRendererTest {

    @Test
    fun `drops source candidates and unwraps the picture element around the fallback img`() {
        val html = """
            <section><picture>
                <source srcset="https://cdn.example.com/cover.jxl" type="image/jxl">
                <source srcset="https://cdn.example.com/cover.avif" type="image/avif">
                <img src="https://cdn.example.com/cover.jpg" alt="Cover">
            </picture></section>
        """.trimIndent()
        val doc = org.jsoup.Jsoup.parse(html)
        NovelTextRenderer.unwrapPictureSources(doc)

        assertTrue(doc.select("picture").isEmpty(), "picture wrapper should be removed")
        assertTrue(doc.select("source").isEmpty(), "source candidates should be removed")
        val img = doc.selectFirst("img")
        assertEquals("https://cdn.example.com/cover.jpg", img?.attr("src"))
        assertEquals("section", img?.parent()?.tagName(), "img should be reparented to picture's own parent")
    }

    @Test
    fun `leaves html without a picture element untouched`() {
        val html = """<div><img src="https://cdn.example.com/plain.jpg"></div>"""
        val doc = org.jsoup.Jsoup.parse(html)
        NovelTextRenderer.unwrapPictureSources(doc)

        assertEquals("https://cdn.example.com/plain.jpg", doc.selectFirst("img")?.attr("src"))
    }

    @Test
    fun `handles multiple picture elements in the same document`() {
        val html = """
            <picture><source srcset="a.avif"><img src="a.jpg"></picture>
            <picture><source srcset="b.avif"><img src="b.jpg"></picture>
        """.trimIndent()
        val doc = org.jsoup.Jsoup.parse(html)
        NovelTextRenderer.unwrapPictureSources(doc)

        assertTrue(doc.select("picture, source").isEmpty())
        assertEquals(listOf("a.jpg", "b.jpg"), doc.select("img").map { it.attr("src") })
    }

    @Test
    fun `strips source elements out of video and audio tags without unwrapping them`() {
        val html = """
            <video controls><source src="a.mp4" type="video/mp4"></video>
            <audio controls><source src="a.mp3" type="audio/mpeg"></audio>
        """.trimIndent()
        val doc = org.jsoup.Jsoup.parse(html)
        NovelTextRenderer.unwrapPictureSources(doc)

        assertTrue(doc.select("source").isEmpty(), "source candidates should be removed")
        assertTrue(doc.select("video").isNotEmpty(), "video element itself should be kept")
        assertTrue(doc.select("audio").isNotEmpty(), "audio element itself should be kept")
    }

    @Test
    fun `carries a decodable source's srcset onto the fallback img for width selection`() {
        val html = """
            <picture>
                <source srcset="small.jpg 480w, large.jpg 1200w" type="image/jpeg">
                <img src="fallback.jpg">
            </picture>
        """.trimIndent()
        val doc = org.jsoup.Jsoup.parse(html)
        NovelTextRenderer.unwrapPictureSources(doc)

        val img = doc.selectFirst("img")
        assertEquals("small.jpg 480w, large.jpg 1200w", img?.attr("srcset"))
    }

    @Test
    fun `synthesizes an img from a decodable source when no fallback img exists`() {
        val html = """<picture><source srcset="only.jpg" type="image/jpeg"></picture>"""
        val doc = org.jsoup.Jsoup.parse(html)
        NovelTextRenderer.unwrapPictureSources(doc)

        assertTrue(doc.select("picture, source").isEmpty())
        assertEquals("only.jpg", doc.selectFirst("img")?.attr("srcset"))
    }

    @Test
    fun `does not synthesize an img when every source is an undecodable format`() {
        val html = """<picture><source srcset="only.avif" type="image/avif"></picture>"""
        val doc = org.jsoup.Jsoup.parse(html)
        NovelTextRenderer.unwrapPictureSources(doc)

        assertTrue(doc.select("picture, source, img").isEmpty())
    }

    @Test
    fun `the blank line between two paragraphs is as tall as the spacing`() {
        fun lineHeight(text: String, start: Int, end: Int): Int {
            val fm = Paint.FontMetricsInt().apply {
                ascent = -20
                descent = 5
            }
            ParagraphSpacingSpan(8).chooseHeight(text, start, end, 0, 0, fm)
            return fm.descent - fm.ascent
        }

        assertEquals(25, lineHeight("One\n\nTwo", 0, 4), "a line before a blank line stays as it is")
        assertEquals(8, lineHeight("One\n\nTwo", 4, 5), "a blank line")
        assertEquals(25, lineHeight("One\n\nTwo", 5, 8), "a line without a line break stays as it is")
        assertEquals(33, lineHeight("One\nTwo", 0, 4), "a single line break adds the spacing")
        assertEquals(0, lineHeight("\n\nTwo", 0, 1), "the line break left over from the chunk before")
    }
}
