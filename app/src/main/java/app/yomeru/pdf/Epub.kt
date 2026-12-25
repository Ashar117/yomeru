package app.yomeru.pdf

import java.io.OutputStream
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private const val EPUB = "application/epub+zip"

/**
 * Writes an EPUB 3 book. The first of the [pictures], which are numbers, becomes the cover. [jpeg] makes them.
 *
 * Not [mihon.core.archive.EpubWriter], because that holds every picture in memory at once.
 */
fun writeEpub(
    out: OutputStream,
    title: String,
    author: String?,
    language: String,
    chapters: List<Chapter>,
    pictures: List<Int>,
    jpeg: (page: Int) -> ByteArray,
) = ZipOutputStream(out).use { zip ->
    // The format wants this entry first and uncompressed.
    val type = EPUB.toByteArray()
    zip.putNextEntry(
        ZipEntry("mimetype").apply {
            method = ZipEntry.STORED
            size = type.size.toLong()
            crc = CRC32().apply { update(type) }.value
        },
    )
    zip.write(type)

    fun put(name: String, data: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(data)
    }

    fun page(name: String, title: String, body: String) = put(
        "OEBPS/$name",
        """<?xml version="1.0" encoding="utf-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
<head><title>${escape(title)}</title></head>
<body>$body</body></html>""".toByteArray(),
    )

    put(
        "META-INF/container.xml",
        """<?xml version="1.0" encoding="utf-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles>
<rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
</rootfiles></container>""".toByteArray(),
    )
    // The library loses the title of a book that has neither an author nor a description.
    put(
        "OEBPS/content.opf",
        """<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:identifier id="id">urn:uuid:${UUID.randomUUID()}</dc:identifier>
<dc:title>${escape(title)}</dc:title>
<dc:language>${escape(language)}</dc:language>
<dc:description>Converted by Yomeru.</dc:description>
${author?.let { "<dc:creator>${escape(it)}</dc:creator>" }.orEmpty()}
<meta property="dcterms:modified">${Instant.now().truncatedTo(ChronoUnit.SECONDS)}</meta>
${pictures.firstOrNull()?.let { """<meta name="cover" content="p$it"/>""" }.orEmpty()}
</metadata>
<manifest>
<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
${chapters.indices.joinToString("\n") { """<item id="c$it" href="c$it.xhtml" media-type="application/xhtml+xml"/>""" }}
${pictures.joinToString("\n") {
            val isCover = it == pictures.first()
            """<item id="p$it" href="p$it.jpg" media-type="image/jpeg"${if (isCover) " properties=\"cover-image\"" else ""}/>"""
        }}
</manifest>
<spine>${chapters.indices.joinToString("") { """<itemref idref="c$it"/>""" }}</spine>
</package>""".toByteArray(),
    )
    page(
        "nav.xhtml",
        "Contents",
        // The EPUB reader finds the list by its id, not by its type.
        chapters.withIndex().joinToString("", "<nav epub:type=\"toc\" id=\"toc\"><ol>", "</ol></nav>") { (i, c) ->
            "<li><a href=\"c$i.xhtml\">${escape(c.title)}</a></li>"
        },
    )
    chapters.forEachIndexed { i, c ->
        page("c$i.xhtml", c.title, "<h1>${escape(c.title)}</h1>\n" + c.html.joinToString("\n"))
    }
    pictures.forEach { put("OEBPS/p$it.jpg", jpeg(it)) }
}
