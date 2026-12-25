package app.yomeru.pdf

import okhttp3.MultipartReader
import okio.BufferedSource
import okio.ByteString.Companion.encodeUtf8
import okio.buffer
import okio.source
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Entities
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.safety.Cleaner
import org.jsoup.safety.Safelist
import org.jsoup.select.QueryParser
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.util.Base64

/** A web page, a page that a browser saved into one file with its pictures (MHTML), a Kindle book or a plain text. */
class Page(val title: String, val isText: Boolean, val open: () -> InputStream)

/** A paragraph, title, list or table. The [level] of a title is 1 for h1, and 0 for everything that is none. */
internal class Block(val html: String, val text: String, val level: Int = 0)

private val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
private val BOXES = setOf(
    "p", "div", "section", "article", "main", "header", "aside", "center", "address", "details", "summary", "figure",
    "li", "dt", "dd", "caption", "thead", "tbody", "tfoot", "tr", "th", "td",
)
private val WHOLE = setOf("ul", "ol", "dl", "table", "pre", "blockquote", "hr")
private val INLINE = setOf(
    "br", "b", "strong", "i", "em", "u", "s", "strike", "del", "ins", "sub", "sup", "small", "q", "cite", "code",
    "ruby", "rb", "rt", "rp", "img",
)

// Parsed only once, because a book can have half a million elements.
private val HEADING_IN = QueryParser.parse(HEADINGS.joinToString())
private val BLOCK_IN = QueryParser.parse((HEADINGS + BOXES + WHOLE).joinToString())
private const val NOT_TEXT =
    "script, style, noscript, template, nav, footer, button, select, textarea, iframe, object, svg, audio, video"

/** Everything else, like links, colors and programs, goes away. Its text stays. */
private val KEPT = Safelist.none()
    .addTags(*(HEADINGS + BOXES + WHOLE + INLINE).toTypedArray())
    .addAttributes("img", "src", "alt")
    .addAttributes("td", "colspan", "rowspan")
    .addAttributes("th", "colspan", "rowspan")

private val BOUNDARY = Regex("(?is)content-type:\\s*multipart/related.{1,500}?boundary=\"?([^\"\\s;]+)")
private val PARAGRAPH = Regex("\n(?=\\s*\n|[ \t]{2})")
private val SPACE = Regex("\\s+")
private val QUOTED = Regex("=(\\r?\\n|[0-9A-Fa-f]{2})")
private val PICTURE = Regex("data:image/(jpe?g|png|gif|webp|bmp)[^,]{0,50};base64", RegexOption.IGNORE_CASE)

/** Makes one book out of [pages], which are its chapters or its volumes. */
fun pagesToEpub(out: OutputStream, title: String, pages: List<Page>) {
    // shortcut: a page and its pictures are in memory at once, write them to files when a book is too big for that
    val pictures = mutableListOf<ByteArray>()
    var author: String? = null
    var language: String? = null
    val chapters = pages.flatMap { page ->
        val blocks = mutableListOf<Block>()
        var hasContents = false
        page.open().use { file ->
            if (page.isText) {
                blocks += paragraphs(file.readBytes())
            } else {
                val attached = HashMap<String, ByteArray>()
                val source = file.source().buffer()
                val kindle = if (source.isKindleBook()) KindleBook.open(source.readByteArray()) else null
                if (kindle != null) {
                    author = author ?: kindle.author
                    language = language ?: kindle.language
                    hasContents = kindle.hasContents
                    kindle.cover?.takeIf { pictures.isEmpty() }?.let { pictures += it }
                }
                val document = kindle?.page(attached)
                    ?: source.readSavedPage(attached)
                    ?: Jsoup.parse(source.inputStream(), null, "")
                author = author ?: document.selectFirst("meta[name~=(?i)^(dc.)?(author|creator)$]")?.attr("content")
                language = language ?: document.selectFirst("html[lang]")?.attr("lang")
                val text = document.mainPart()
                text.takePictures(attached, pictures)
                text.flatten(blocks)
            }
        }
        if (hasContents) {
            cut(blocks, page.title, blocks.indices.filterTo(HashSet()) { blocks[it].level == 1 })
        } else {
            chapters(blocks, page.title)
        }
    }
    if (chapters.isEmpty()) throw IOException("There is no text in it.")
    writeEpub(
        out = out,
        title = title,
        author = author?.takeIf { it.isNotBlank() },
        language = language?.takeIf { it.isNotBlank() } ?: "en",
        chapters = chapters,
        pictures = List(pictures.size) { it + 1 },
        jpeg = { pictures[it - 1] },
    )
}

private fun BufferedSource.isKindleBook() = peek().run { request(68) && rangeEquals(60, "BOOKMOBI".encodeUtf8()) }

/** Such a file is a mail with the page and everything that belongs to it. Returns null if this is none. */
private fun BufferedSource.readSavedPage(attached: MutableMap<String, ByteArray>): Document? {
    val start = peek().apply { request(4096) }.buffer.snapshot().utf8()
    val boundary = BOUNDARY.find(start)?.groupValues?.get(1) ?: return null
    var page: Document? = null
    val parts = MultipartReader(this, boundary)
    while (true) {
        val part = parts.nextPart() ?: break
        val raw = part.body.readByteArray()
        val type = part.headers["Content-Type"].orEmpty()
        val encoding = part.headers["Content-Transfer-Encoding"]?.lowercase()
        if (page == null && type.startsWith("text/html")) {
            val html = when (encoding) {
                "base64" -> Base64.getMimeDecoder().decode(raw)
                "quoted-printable" -> QUOTED.replace(String(raw, Charsets.ISO_8859_1)) {
                    it.groupValues[1].toIntOrNull(16)?.toChar()?.toString().orEmpty()
                }.toByteArray(Charsets.ISO_8859_1)
                else -> raw
            }
            page = Jsoup.parse(html.inputStream(), null, "")
        } else if (type.startsWith("image/")) {
            val picture = if (encoding == "base64") decodePicture(String(raw, Charsets.ISO_8859_1)) else raw
            if (picture != null) part.headers["Content-Location"]?.let { attached[it] = picture }
        }
    }
    return page
}

private fun decodePicture(base64: String) = runCatching { Base64.getMimeDecoder().decode(base64) }.getOrNull()

/** Websites have menus and comments around the text. */
private fun Document.mainPart(): Element {
    outputSettings()
        .syntax(Document.OutputSettings.Syntax.xml)
        .escapeMode(Entities.EscapeMode.xhtml)
        .prettyPrint(false)
    select(NOT_TEXT).remove()
    val length = body().text().length
    val main = select("main, article").filter { it.text().length > length / 2 }.minByOrNull { it.text().length }
    if (main != null) body().empty().appendChild(main)
    return Cleaner(KEPT).clean(this).body()
}

/** Moves the pictures that are inside the file to [pictures]. The others are only links to the web, so they go away. */
private fun Element.takePictures(attached: Map<String, ByteArray>, pictures: MutableList<ByteArray>) {
    val numbers = HashMap<String, Int>()
    select("img").forEach { img ->
        val number = numbers.getOrPut(img.attr("src")) {
            val address = img.attr("src")
            val picture = attached[address]
                ?: address.takeIf { PICTURE.matchesAt(it, 0) }?.let { decodePicture(it.substringAfter(',')) }
            // Smaller ones are icons, and placeholders for pictures that come later.
            if (picture != null && picture.size > 2000) {
                pictures += picture
                pictures.size
            } else {
                0
            }
        }
        // Readers look at the picture itself and not at its name.
        if (number > 0) img.attr("src", "p$number.jpg") else img.remove()
    }
}

/** Puts everything into [blocks], no matter how many boxes it is in. */
private fun Element.flatten(blocks: MutableList<Block>) {
    // Only what is in the document gets written as XML.
    val document = ownerDocument()!!
    val paragraph = document.appendElement("p")

    fun isBreak(node: Node?) = (node as? Element)?.nameIs("br") == true
    fun isBlank(node: Node?) = isBreak(node) || (node as? TextNode)?.isBlank == true

    fun endParagraph() {
        while (isBlank(paragraph.lastChild())) paragraph.lastChild()?.remove()
        if (paragraph.text().isNotBlank() || paragraph.selectFirst("img") != null) {
            blocks += Block(paragraph.outerHtml(), paragraph.text())
        }
        paragraph.empty()
    }

    for (node in childNodes()) {
        val last = paragraph.lastChild()
        when {
            node is TextNode && node.isBlank && (last == null || isBreak(last)) -> Unit
            isBreak(node) && last == null -> Unit
            // Many websites end their paragraphs with two breaks.
            isBreak(node) && isBreak(last) -> endParagraph()
            node !is Element || (node.normalName() in INLINE && node.selectFirst(BLOCK_IN) == null) ->
                paragraph.appendChild(node.clone())
            node.normalName() in HEADINGS && node.hasText() -> {
                endParagraph()
                blocks += Block(node.outerHtml(), node.text(), level = node.normalName().drop(1).toInt())
            }
            node.normalName() in WHOLE && node.selectFirst(HEADING_IN) == null -> {
                endParagraph()
                blocks += Block(node.outerHtml(), "")
            }
            else -> {
                endParagraph()
                node.flatten(blocks)
            }
        }
    }
    endParagraph()
    paragraph.remove()
}

/** Older texts break their lines after 70 letters or so and have an empty line or an indent between two paragraphs. */
private fun paragraphs(file: ByteArray): List<Block> {
    val lines = decode(file).trim().lines()
    val isWrapped = lines.any { it.isBlank() } && lines.count { it.length > 100 } <= lines.size / 100
    return (if (isWrapped) lines.joinToString("\n").split(PARAGRAPH) else lines)
        .map { it.replace(SPACE, " ").trim() }
        .filter { it.isNotEmpty() }
        .map { Block("<p>${escape(it)}</p>", it) }
}

private fun decode(file: ByteArray): String {
    val start = file.take(2).map { it.toInt() and 0xff }
    if (start == listOf(0xff, 0xfe) || start == listOf(0xfe, 0xff)) return String(file, Charsets.UTF_16)
    return try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(file)).toString().removePrefix("\uFEFF")
    } catch (e: CharacterCodingException) {
        // shortcut: old Chinese, Japanese and Russian texts turn into garbage, find out their encoding if one comes up
        String(file, charset("windows-1252"))
    }
}

/** Cuts a page at its titles. Without any it is one chapter with the [name] of the file. */
internal fun chapters(blocks: List<Block>, name: String): List<Chapter> {
    if (blocks.isEmpty()) return emptyList()
    // Many pages repeat a title right below it.
    val said = blocks.indices.filter {
        blocks[it].saysChapter() && key(blocks[it].text) != blocks.getOrNull(it - 1)?.let { above -> key(above.text) }
    }

    // More parts than chapters are only sections of them.
    fun count(word: String) = said.count { blocks[it].text.startsWith(word, ignoreCase = true) }
    val hasSections = count("chapter") in 1 until count("part")
    val named = said.filterNot { hasSections && blocks[it].text.startsWith("part", ignoreCase = true) }

    // Three in a row or more are a printed table of contents, whose last one is followed by the first chapter.
    fun inRow(n: Int) = n > 0 && n < named.size && named[n] == named[n - 1] + 1 &&
        blocks[named[n]].level == blocks[named[n - 1]].level
    // So are titles that come again later, with only a few words between this one and the next.
    val last = HashMap<String, Int>()
    named.forEachIndexed { n, i -> last[key(blocks[i].text)] = n }
    val listed = named.filterIndexedTo(HashSet()) { n, i ->
        val isFollowed = inRow(n + 1) && (inRow(n) || inRow(n + 2))
        val isShort = blocks.subList(i + 1, named.getOrNull(n + 1) ?: blocks.size).sumOf { it.html.length } < 300
        isFollowed || (last[key(blocks[i].text)] != n && (isShort || (inRow(n) && inRow(n - 1))))
    }

    val titled = named - listed
    val count = IntArray(7)
    titled.forEach { count[blocks[it].level]++ }
    val best = (1..6).maxBy { count[it] }
    fun upTo(level: Int) = blocks.indices.filter { blocks[it].level in 1..level && it !in listed }

    // Without a "Chapter 3" anywhere it is the biggest titles that leave no endless chapters.
    val length = blocks.sumOf { it.html.length }
    val levels = (1..6).map(::upTo).filter { it.size > 1 }
    val biggest = levels.find { length / it.size < 60_000 } ?: levels.lastOrNull().orEmpty()

    val only = titled.singleOrNull()?.let { blocks[it].level }
    val titles = when {
        // A page with one chapter, where the other titles are the name of the book or things of the website
        only != null && (only == 0 || blocks.count { it.level == only } == 1) -> titled
        count[best] > 0 && count[best] * 2 >= count[0] -> upTo(best)
        count[0] > biggest.size -> titled
        else -> biggest
    }.toSet()
    return cut(blocks, name, titles)
}

/** Every one of the [titles], which are numbers of [blocks], begins a chapter. */
private fun cut(blocks: List<Block>, name: String, titles: Set<Int>): List<Chapter> {
    if (blocks.isEmpty()) return emptyList()
    val single = titles.singleOrNull()
    val chapters = mutableListOf(Chapter(if (single != null) blocks[single].text else name))
    blocks.forEachIndexed { i, block ->
        val open = chapters.last()
        when {
            i == single || (open.html.isEmpty() && key(block.text) == key(open.title)) -> Unit
            i !in titles -> open.html += block.html
            // A volume and right below it its first chapter
            chapters.size > 1 && open.html.isEmpty() && open.title.length < 100 -> open.title += " " + block.text
            else -> chapters += Chapter(block.text)
        }
    }
    if (chapters[0].html.isEmpty() && chapters.size > 1) chapters.removeAt(0)
    return chapters.flatMap(::split)
}

/** In "Chapter 3 was hard." it is no title. */
private fun Block.saysChapter(): Boolean {
    val number = HEADING.find(text)?.groups?.get(1) ?: return false
    return text.drop(number.range.last + 1).trimStart().firstOrNull()?.isLowerCase() != true
}
