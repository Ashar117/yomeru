package app.yomeru

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.roundToInt

private val PDF_EXTENSION = Regex("(?i)\\.pdf$")
private val SPACES = Regex("[\\s\\u00A0]+")

/** Turns a PDF into an EPUB in Downloads and returns it. Takes as long as the book needs, so not for the main thread. */
fun Context.convertToEpub(pdf: Uri, onProgress: (done: Int, total: Int) -> Unit): Uri {
    PDFBoxResourceLoader.init(this)
    val name = contentResolver.query(pdf, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Book"
    val title = PDF_EXTENSION.replace(name, "")
    val file = File.createTempFile("book", ".pdf", cacheDir)
    try {
        val input = contentResolver.openInputStream(pdf) ?: throw IOException(getString(R.string.unreadable))
        input.use { from -> file.outputStream().use { from.copyTo(it) } }
        PDDocument.load(file, MemoryUsageSetting.setupMixed(32L shl 20).setTempDir(cacheDir)).use { doc ->
            val pageCount = doc.numberOfPages
            val reader = LineReader { onProgress(it, pageCount) }
            reader.getText(doc)
            val lines = withoutHeaders(reader.lines)
            if (lines.sumOf { it.text.length } < pageCount * 50) throw IOException(getString(R.string.scan))
            val lettersOn = lines.groupingBy { it.page }.fold(0) { sum, line -> sum + line.text.length }
            // shortcut: a picture that shares its page with real text is dropped, place it inline when a book needs that
            val pictures = (1..pageCount).filter { (lettersOn[it] ?: 0) < 200 && doc.getPage(it - 1).hasPicture() }
            val chapters = reflow(lines, pictures, title)
            PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { pages ->
                return saveToDownloads("$title.epub") { out ->
                    val author = doc.documentInformation.author?.takeIf { it.isNotBlank() }
                    val language = doc.documentCatalog.language?.takeIf { it.isNotBlank() } ?: "en"
                    writeEpub(out, title, author, language, chapters, pictures, pages::jpeg)
                }
            }
        }
    } finally {
        file.delete()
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

/** Small images are logos and ornaments, not illustrations. */
private fun PDPage.hasPicture(): Boolean {
    val objects = resources?.cosObject?.getDictionaryObject(COSName.XOBJECT) as? COSDictionary ?: return false
    return objects.keySet().mapNotNull { objects.getDictionaryObject(it) as? COSDictionary }.any {
        it.getCOSName(COSName.SUBTYPE) == COSName.IMAGE && it.getInt(COSName.WIDTH) >= 300 && it.getInt(COSName.HEIGHT) >= 300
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

/** The file stays hidden until it is whole, and is removed if writing fails. */
private fun Context.saveToDownloads(name: String, write: (OutputStream) -> Unit): Uri {
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, EPUB)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val saved = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
    val out = saved?.let(contentResolver::openOutputStream) ?: throw IOException("Can't write to Downloads.")
    try {
        out.use(write)
        contentResolver.update(saved, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    } catch (e: Throwable) {
        contentResolver.delete(saved, null, null)
        throw e
    }
    return saved
}
