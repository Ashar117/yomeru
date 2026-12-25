package app.yomeru.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitWidthDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.math.max
import kotlin.math.roundToInt

private val SPACES = Regex("[\\s\\u00A0]+")
private val PAGE_NUMBER = Regex("(?i)page \\d+")

/** Rebuilds a PDF as an EPUB in the cache, which the caller has to delete. */
fun pdfToEpub(context: Context, pdf: InputStream, title: String, onPage: (page: Int, pages: Int) -> Unit): File {
    PDFBoxResourceLoader.init(context)
    val source = File.createTempFile("book_import_", ".pdf", context.cacheDir)
    val epub = File.createTempFile("book_import_", ".epub", context.cacheDir)
    try {
        source.outputStream().use { pdf.copyTo(it) }
        PDDocument.load(source, MemoryUsageSetting.setupMixed(32L shl 20).setTempDir(context.cacheDir)).use { doc ->
            val pageCount = doc.numberOfPages
            val reader = LineReader { onPage(it, pageCount) }
            reader.getText(doc)
            val lines = withoutHeaders(reader.lines)
            if (lines.sumOf { it.text.length } < pageCount * 50) {
                throw IOException("It has almost no text, so it is probably a scan. Scans aren't supported.")
            }
            val lettersOn = lines.groupingBy { it.page }.fold(0) { sum, line -> sum + line.text.length }
            // shortcut: a picture that shares its page with real text is dropped, place it inline when a book needs that
            val pictures = (1..pageCount).filter { (lettersOn[it] ?: 0) < 200 && doc.getPage(it - 1).hasPicture() }
            val marks = try {
                doc.marks()
            } catch (e: Exception) {
                doc.logcat(LogPriority.WARN, e) { "The PDF's table of contents is broken" }
                emptyList()
            }
            val chapters = reflow(lines, pictures, title, marks)
            val author = doc.documentInformation.author?.takeIf { it.isNotBlank() }
            val language = doc.documentCatalog.language?.takeIf { it.isNotBlank() } ?: "en"
            PdfRenderer(ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)).use { pages ->
                val withCover = (pictures + 1).distinct().sorted()
                writeEpub(epub.outputStream(), title, author, language, chapters, withCover, pages::jpeg)
            }
        }
        return epub
    } catch (e: Throwable) {
        epub.delete()
        throw e
    } finally {
        source.delete()
    }
}

/** Collects every printed line of a PDF with its position. */
internal class LineReader(private val onPage: (Int) -> Unit) : PDFTextStripper() {
    val lines = mutableListOf<Line>()
    private val text = StringBuilder()
    private val letters = mutableListOf<TextPosition>()

    init {
        sortByPosition = true
    }

    override fun writeString(word: String, positions: MutableList<TextPosition>) {
        text.append(word)
        letters += positions
    }

    override fun writeWordSeparator() {
        text.append(' ')
    }

    override fun writeLineSeparator() = endLine()

    override fun endPage(page: PDPage) {
        endLine()
        onPage(currentPageNo)
    }

    private fun endLine() {
        if (text.isNotBlank() && letters.isNotEmpty()) {
            val first = letters.first()
            val last = letters.last()
            lines += Line(
                page = currentPageNo,
                left = first.xDirAdj,
                right = last.xDirAdj + last.widthDirAdj,
                y = first.yDirAdj,
                size = letters.map { it.fontSizeInPt }.sorted()[letters.size / 2],
                pageHeight = first.pageHeight,
                text = SPACES.replace(text, " ").trim(),
            )
        }
        text.clear()
        letters.clear()
    }
}

/** The table of contents that most e-book PDFs hold and PDF readers show at the side. */
private fun PDDocument.marks(): List<Mark> {
    val outline = documentCatalog.documentOutline ?: return emptyList()
    val numbers = pages.withIndex().associate { (i, page) -> page.cosObject to i + 1 }
    val marks = mutableListOf<Mark>()
    val seen = HashSet<COSDictionary>()
    val todo = ArrayDeque(listOfNotNull(outline.firstChild))
    while (todo.isNotEmpty()) {
        val item = todo.removeLast()
        // A broken file can lead in circles.
        if (!seen.add(item.cosObject)) continue
        todo += listOfNotNull(item.nextSibling, item.firstChild)
        var goal = item.destination ?: (item.action as? PDActionGoTo)?.destination
        if (goal is PDNamedDestination) goal = documentCatalog.findNamedDestinationPage(goal)
        if (goal !is PDPageDestination) continue
        val page = numbers[goal.page?.cosObject] ?: (goal.pageNumber + 1)
        val title = SPACES.replace(item.title.orEmpty(), " ").trim()
        if (page !in 1..numberOfPages || title.isEmpty() || PAGE_NUMBER.matches(title)) continue
        val top = (goal as? PDPageXYZDestination)?.top ?: (goal as? PDPageFitWidthDestination)?.top ?: 0
        marks += Mark(title, page, if (top > 0) getPage(page - 1).cropBox.upperRightY - top else 0f)
    }
    return marks
}

/** Small images are logos and ornaments, not illustrations. */
private fun PDPage.hasPicture(): Boolean {
    val objects = resources?.cosObject?.getDictionaryObject(COSName.XOBJECT) as? COSDictionary ?: return false
    return objects.keySet().mapNotNull { objects.getDictionaryObject(it) as? COSDictionary }.any {
        it.getCOSName(COSName.SUBTYPE) == COSName.IMAGE && it.getInt(COSName.WIDTH) >= 300 &&
            it.getInt(COSName.HEIGHT) >= 300
    }
}

private fun PdfRenderer.jpeg(page: Int): ByteArray = openPage(page - 1).use {
    val scale = 1600f / max(it.width, it.height)
    val bitmap = Bitmap.createBitmap(
        (it.width * scale).roundToInt().coerceAtLeast(1),
        (it.height * scale).roundToInt().coerceAtLeast(1),
        Bitmap.Config.ARGB_8888,
    )
    bitmap.eraseColor(Color.WHITE)
    it.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
    val out = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
    bitmap.recycle()
    out.toByteArray()
}
