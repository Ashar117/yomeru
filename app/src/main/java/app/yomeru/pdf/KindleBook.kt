package app.yomeru.pdf

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.select.Selector
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.Charset

/** Where the first record says that something isn't in the file */
private const val NONE = -1

/** Letters and digits that count records in the addresses of pictures */
private const val DIGITS = 32

private val STYLE = Regex("([^{}]+)\\{([^{}]*)\\}")
private val ITALIC = Regex("font-style:\\s*(italic|oblique)")
private val BOLD = Regex("font-weight:\\s*(bold|[6-9]00)")
private val EMBEDDED = Regex("kindle:embed:([0-9A-V]+)")

/**
 * A book for the Kindle without copy protection: a MOBI, PRC, AZW or AZW3 file.
 *
 * Such a [file] is a list of records. The first one describes the book, the next ones are its text in packed pieces of
 * 4 KB, and then come tables and pictures. There are two kinds of text: the older one is a single web page, the newer
 * one (AZW3) was cut up for the Kindle and has to be put together again. Some files have both.
 */
internal class KindleBook private constructor(private val file: ByteArray) {

    private val whole = ByteBuffer.wrap(file)
    private val count = u16(76)
    private val info = record(0)
    private val more = moreInfo()

    /** Where the pictures start */
    private val firstPicture = info.getInt(108)
    private val charset: Charset = if (info.getInt(28) == 65001) Charsets.UTF_8 else charset("windows-1252")

    val title = more[503]?.toString(Charsets.UTF_8) ?: info.bytes(info.getInt(84), info.getInt(88)).toString(charset)
    val author = more[100]?.toString(Charsets.UTF_8)
    val language = more[524]?.toString(Charsets.UTF_8)
    val cover get() = more[201]?.let { readable { picture(ByteBuffer.wrap(it).getInt()) } }

    /** Whether [page] has a title of level 1 for every chapter, and no other titles of this level */
    val hasContents by lazy { readable { table(index(244)).entries.size > 1 } }

    init {
        if (info.getShort(12).toInt() != 0) throw IOException("It has a copy protection, so only a Kindle can open it.")
    }

    /**
     * The whole text. The chapters of its table of contents are the only titles of level 1. The pictures go to
     * [attached].
     */
    fun page(attached: MutableMap<String, ByteArray>): Document = readable { read(attached) }

    private fun read(attached: MutableMap<String, ByteArray>): Document {
        val raw = text()
        val isNew = info.getInt(36) == 8
        // The parts of the newer kind: first the text, then the styles
        val parts = if (isNew) index(192).takeIf { info.getInt(196) > 1 }?.let(::parts) else null
        val text = if (isNew) assemble(raw) else raw
        val end = parts?.firstOrNull()?.last?.plus(1) ?: text.size

        val page = StringBuilder()
        var from = 0
        contents(text).filter { it.first < end }.forEach { (position, title) ->
            page.append(String(text, from, position - from, charset)).append("<h1 id=\"yomeru\">${escape(title)}</h1>")
            from = position
        }
        val document = Jsoup.parse(page.append(String(text, from, end - from, charset)).toString())
        // Pieces of the newer kind have a head each.
        document.body().select("title").remove()
        document.select("h1, h2, h3, h4, h5").forEach {
            if (it.id() != "yomeru") it.tagName("h" + (it.normalName().drop(1).toInt() + 1))
        }

        parts?.drop(1)?.forEach { document.applyStyles(String(raw, it.first, it.last - it.first + 1, charset)) }
        document.select("img").forEach { img ->
            val number = img.attr("recindex").toIntOrNull()
                ?: EMBEDDED.find(img.attr("src"))?.let { it.groupValues[1].toIntOrNull(DIGITS) }
            number?.let { picture(it - 1) }?.let {
                img.attr("src", "$number")
                attached["$number"] = it
            }
        }
        return document
    }

    private fun picture(number: Int): ByteArray? {
        val index = firstPicture + number
        return if (index in 1 until count) record(index).let { it.bytes(0, it.limit()) } else null
    }

    // ---- The text

    private fun text(): ByteArray {
        val unpack: (ByteArray) -> ByteArray = when (val kind = info.getShort(0).toInt() and 0xffff) {
            1 -> { it -> it }
            2 -> ::unpackPalm
            17480 -> Huffman((0 until info.getInt(116)).map { record(info.getInt(112) + it) })::unpack
            else -> throw IOException("It is packed in an unknown way ($kind).")
        }
        // Every bit but the first one stands for something behind the text of each record that isn't part of it.
        val extras = if (info.getInt(20) >= 228) info.getShort(242).toInt() and 0xffff else 0
        val out = ByteArrayOutputStream(info.getInt(4).coerceIn(0, 64_000_000))
        for (i in 1..(info.getShort(8).toInt() and 0xffff)) {
            val record = record(i)
            var size = record.limit()
            repeat(Integer.bitCount(extras shr 1)) {
                var extra = 0
                for (p in maxOf(size - 4, 0) until size) {
                    val byte = record.get(p).toInt()
                    extra = (if (byte < 0) 0 else extra shl 7) or (byte and 0x7f)
                }
                size -= extra
            }
            // The rest of a letter that was cut in two
            if (extras and 1 == 1 && size > 0) size -= (record.get(size - 1).toInt() and 3) + 1
            if (size > 0) out.write(unpack(record.bytes(0, size)))
        }
        return out.toByteArray()
    }

    private fun unpackPalm(packed: ByteArray): ByteArray {
        var out = ByteArray(8192)
        var size = 0
        fun put(byte: Byte) {
            if (size == out.size) out = out.copyOf(size * 2)
            out[size++] = byte
        }
        var i = 0
        while (i < packed.size) {
            val c = packed[i++].toInt() and 0xff
            when (c) {
                in 1..8 -> repeat(c) { if (i < packed.size) put(packed[i++]) }
                in 0..0x7f -> put(c.toByte())
                in 0xc0..0xff -> {
                    put(' '.code.toByte())
                    put((c xor 0x80).toByte())
                }
                else -> if (i < packed.size) {
                    // The same letters as a bit before
                    val pair = (c shl 8) or (packed[i++].toInt() and 0xff)
                    val distance = (pair shr 3) and 0x7ff
                    if (distance !in 1..size) throw IOException("The file is damaged.")
                    repeat((pair and 7) + 3) { put(out[size - distance]) }
                }
            }
        }
        return out.copyOf(size)
    }

    /** Puts the pieces of the newer kind back where they were cut out. */
    private fun assemble(raw: ByteArray): ByteArray {
        val skeletons = table(index(252)).entries
        val pieces = table(index(248)).entries.iterator()
        val out = ByteArrayOutputStream(raw.size)
        for (skeleton in skeletons) {
            val (start, length) = skeleton.tags[6] ?: continue
            var file = raw.copyOfRange(start, start + length)
            var next = start + length
            repeat(skeleton.tags[1]?.first() ?: 0) {
                val piece = pieces.next()
                val size = piece.tags.getValue(6)[1]
                val at = piece.name.toInt() - start
                file = file.copyOfRange(0, at) + raw.copyOfRange(next, next + size) + file.copyOfRange(at, file.size)
                next += size
            }
            out.write(file)
        }
        return if (skeletons.isEmpty()) raw else out.toByteArray()
    }

    private fun parts(index: Int): List<IntRange> {
        val table = record(index)
        return (0 until table.getInt(8)).map { table.getInt(12 + 8 * it) until table.getInt(16 + 8 * it) }
    }

    /** Readers for the Kindle don't know the styles, but most of them have their italics from there. */
    private fun Document.applyStyles(css: String) {
        for (rule in STYLE.findAll(css)) {
            val (selector, style) = rule.destructured
            val tags = listOfNotNull("i".takeIf { ITALIC in style }, "b".takeIf { BOLD in style })
            if (tags.isEmpty()) continue
            val elements = try {
                select(selector.trim())
            } catch (e: Selector.SelectorParseException) {
                continue
            }
            for (element in elements) {
                if (element.normalName().startsWith("h")) continue
                tags.fold(element) { outer, tag -> Element(tag).also { outer.moveInto(it) } }
            }
        }
    }

    private fun Element.moveInto(other: Element) {
        other.appendChildren(childNodesCopy())
        empty().appendChild(other)
    }

    // ---- The table of contents

    /** Where every chapter begins in the [text], and its title */
    private fun contents(text: ByteArray): List<Pair<Int, String>> {
        val table = table(index(244))
        val pieces by lazy { table(index(248)).entries }
        return table.entries.mapNotNull { entry ->
            val title = table.texts[entry.tags[3]?.first()].orEmpty().trim()
            val piece = entry.tags[6]?.let { pieces.getOrNull(it[0]) }
            val place = if (piece != null) piece.name.toInt() + entry.tags.getValue(6)[1] else entry.tags[1]?.first()
            if (title.isEmpty() || place !in text.indices) return@mapNotNull null
            // Some of them point into the middle of a tag.
            var start = place!!
            while (start > 0 && text[start] != '<'.code.toByte() && text[start - 1] != '>'.code.toByte()) start--
            start to title
        }.sortedBy { it.first }
    }

    private class Entry(val name: String, val tags: Map<Int, List<Int>>)
    private class Table(val entries: List<Entry>, val texts: Map<Int, String>)

    /** A table of the Kindle is a record with its columns, some with its rows, and some with the longer texts in it. */
    private fun table(index: Int): Table {
        if (index !in 1 until count) return Table(emptyList(), emptyMap())
        val head = record(index)
        val rows = head.getInt(24)
        val texts = HashMap<Int, String>()
        repeat(head.getInt(52)) { i ->
            val record = record(index + rows + 1 + i)
            while (record.hasRemaining() && record.get(record.position()) != 0.toByte()) {
                val position = record.position()
                val size = record.number()
                if (size > record.remaining()) break
                texts[(i shl 16) + position] = record.bytes(record.position(), size).toString(charset)
                record.position(record.position() + size)
            }
        }

        val columnsAt = head.getInt(4)
        val control = head.getInt(columnsAt + 8)
        // A number for the kind, how many values belong together, the bits that say how many there are, and an end mark
        val columns = (12 until head.getInt(columnsAt + 4) step 4)
            .map { at -> List(4) { head.get(columnsAt + at + it).toInt() and 0xff } }
        val entries = (1..rows).flatMap { i ->
            val record = record(index + i)
            val list = record.getInt(20)
            (0 until record.getInt(24)).map {
                record.position(record.getShort(list + 4 + 2 * it).toInt() and 0xffff)
                val name = ByteArray(record.get().toInt() and 0xff).also(record::get)
                Entry(String(name, charset), record.values(columns, control))
            }
        }
        return Table(entries, texts)
    }

    private fun ByteBuffer.values(columns: List<List<Int>>, control: Int): Map<Int, List<Int>> {
        var bits = position()
        position(bits + control)
        // First how many there are of every kind, then all of them
        val counts = columns.mapNotNull { (tag, together, mask, end) ->
            if (end == 1) {
                bits++
                return@mapNotNull null
            }
            val value = get(bits).toInt() and mask
            when {
                value == 0 -> null
                value == mask && Integer.bitCount(mask) > 1 -> Triple(tag, 0, number())
                else -> Triple(tag, (value shr Integer.numberOfTrailingZeros(mask)) * together, 0)
            }
        }
        return counts.associate { (tag, count, size) ->
            val end = position() + size
            val values = MutableList(count) { number() }
            while (position() < end) values += number()
            tag to values
        }
    }

    /** Seven bits in every byte, and the last one has the eighth. */
    private fun ByteBuffer.number(): Int {
        var number = 0
        while (true) {
            val byte = get().toInt()
            number = (number shl 7) or (byte and 0x7f)
            if (byte < 0) return number
        }
    }

    // ---- The file

    private fun u16(at: Int) = whole.getShort(at).toInt() and 0xffff

    private fun record(index: Int): ByteBuffer {
        if (index !in 0 until count) throw IOException("The file is damaged.")
        val start = whole.getInt(78 + 8 * index)
        val end = if (index + 1 < count) whole.getInt(86 + 8 * index) else file.size
        if (start !in 0..end || end > file.size) throw IOException("The file is damaged.")
        return ByteBuffer.wrap(file, start, end - start).slice()
    }

    private fun ByteBuffer.bytes(start: Int, length: Int): ByteArray {
        if (length > limit() - start) throw IOException("The file is damaged.")
        val copy = duplicate()
        copy.position(start)
        return ByteArray(length).also(copy::get)
    }

    /** The number of a record that the first one names */
    private fun index(at: Int) = if (info.getInt(20) + 16 >= at + 4) info.getInt(at) else NONE

    /** Author, cover and so on, by their number */
    private fun moreInfo(): Map<Int, ByteArray> {
        val start = 16 + info.getInt(20)
        if (info.getInt(128) and 0x40 == 0 || info.getInt(start) != 0x45585448) return emptyMap()
        var at = start + 12
        val entries = HashMap<Int, ByteArray>()
        repeat(info.getInt(start + 8)) {
            val length = info.getInt(at + 4)
            entries.putIfAbsent(info.getInt(at), info.bytes(at + 8, length - 8))
            at += length
        }
        return entries
    }

    companion object {
        /** Returns null if the [file] is no such book. */
        fun open(file: ByteArray): KindleBook? {
            val isBook = file.size > 68 && String(file, 60, 8, Charsets.ISO_8859_1) == "BOOKMOBI"
            return if (isBook) readable { KindleBook(file) } else null
        }

        /** All numbers come from the file, so a damaged one can lead anywhere. */
        private inline fun <T> readable(read: () -> T): T = try {
            read()
        } catch (e: RuntimeException) {
            throw IOException("The file is damaged.", e)
        }
    }
}

/** The better way of packing, which Amazon uses: words and parts of them get short numbers. */
private class Huffman(records: List<ByteBuffer>) {

    private class Word(val bytes: ByteArray, val isPlain: Boolean)

    private val first = IntArray(256)
    private val lowest = LongArray(33)
    private val highest = LongArray(33)
    private val words = ArrayList<Word?>()

    init {
        val codes = records[0]
        val starts = codes.getInt(8)
        val lengths = codes.getInt(12)
        for (i in 0 until 256) first[i] = codes.getInt(starts + 4 * i)
        for (i in 1..32) {
            lowest[i] = (codes.getInt(lengths + 8 * (i - 1)).toLong() and 0xffffffffL) shl (32 - i)
            highest[i] = (((codes.getInt(lengths + 8 * (i - 1) + 4).toLong() and 0xffffffffL) + 1) shl (32 - i)) - 1
        }
        for (record in records.drop(1)) {
            val count = minOf(1 shl record.getInt(12), record.getInt(8) - words.size)
            repeat(count) {
                val at = 16 + (record.getShort(16 + 2 * it).toInt() and 0xffff)
                val size = record.getShort(at).toInt()
                val word = ByteArray(size and 0x7fff)
                record.position(at + 2)
                record.get(word)
                words += Word(word, isPlain = size < 0)
            }
        }
    }

    fun unpack(packed: ByteArray): ByteArray = unpack(packed, 0)

    private fun unpack(packed: ByteArray, depth: Int): ByteArray {
        if (depth > 32) throw IOException("The file is damaged.")
        val out = ByteArrayOutputStream()
        var bit = 0
        while (true) {
            // The next 32 bits
            var code = 0L
            for (i in 0..4) code = (code shl 8) or (packed.getOrElse(bit / 8 + i) { 0 }.toLong() and 0xff)
            code = (code shr (8 - bit % 8)) and 0xffffffffL

            val entry = first[(code shr 24).toInt()]
            var length = entry and 0x1f
            var highestCode = ((((entry ushr 8).toLong() + 1) shl (32 - length)) - 1)
            if (entry and 0x80 == 0) {
                while (length < 32 && code < lowest[length]) length++
                highestCode = highest[length]
            }
            bit += length
            if (length == 0 || bit > packed.size * 8) return out.toByteArray()

            val number = ((highestCode - code) shr (32 - length)).toInt()
            val word = words.getOrNull(number) ?: throw IOException("The file is damaged.")
            if (!word.isPlain) {
                // Until it is done, nothing may need it, or it would never end.
                words[number] = null
                words[number] = Word(unpack(word.bytes, depth + 1), isPlain = true)
            }
            out.write(words[number]!!.bytes)
        }
    }
}
