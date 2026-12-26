package eu.kanade.domain.manga.interactor

import android.content.Context
import android.net.Uri
import app.yomeru.pdf.KindleBook
import app.yomeru.pdf.Page
import app.yomeru.pdf.pagesToEpub
import app.yomeru.pdf.pdfToEpub
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import mihon.core.archive.EpubReader
import mihon.core.archive.epubReader
import org.jsoup.nodes.Element
import tachiyomi.source.local.metadata.fillMetadata
import tachiyomi.source.local.metadata.series
import java.io.File
import java.io.IOException

/** Of everything that has to become an EPUB first. */
val BOOK_EXTENSION = Regex("(?i)\\.(pdf|x?html?|mhtml?|mht|txt|mobi|prc|azw3?)$")
private val KINDLE_EXTENSIONS = setOf("mobi", "prc", "azw", "azw3")
private val KINDLE_TYPES =
    setOf("application/x-mobipocket-ebook", "application/vnd.amazon.ebook", "application/vnd.amazon.mobi8-ebook")
private val WEB_PAGE_TYPES =
    setOf("text/html", "application/xhtml+xml", "multipart/related", "application/x-mimearchive")

/** What the file picker offers. The last type is what some phones say about a page saved by a browser. */
val BOOK_TYPES = arrayOf("application/pdf", "application/epub+zip", "text/plain") + WEB_PAGE_TYPES + KINDLE_TYPES +
    "message/rfc822"

class ParseEpubPreview {

    data class PreviewFile(
        val uri: Uri,
        val fileName: String,
        val title: String,
        val author: String? = null,
        val description: String? = null,
        val coverUri: Uri? = null,
        val collection: String? = null,
        val collectionPosition: Int? = null,
        val genres: String? = null,
        val tableOfContents: List<String> = emptyList(),
    )

    private data class CollectionMetadata(
        val collection: String?,
        val position: Int?,
    )

    data class TitleCandidate(
        val fileName: String,
        val title: String,
        val collection: String?,
    )

    data class Result(
        val files: List<PreviewFile>,
        val errors: List<String>,
    )

    /** Everything but an EPUB is only listed by its name here, because [convert] takes minutes for a big PDF. */
    fun parseSelected(context: Context, uris: List<Uri>): Result {
        val errors = mutableListOf<String>()
        val files = uris.mapNotNull { uri ->
            runCatching {
                val inputStream = context.contentResolver.openInputStream(uri) ?: return@mapNotNull null
                val fileName = getFileNameFromUri(context, uri) ?: "unknown.epub"

                val extension = fileName.substringAfterLast('.', "").lowercase()
                val type = context.contentResolver.getType(uri)
                val kind = when {
                    extension == "epub" -> null
                    extension == "pdf" || type == "application/pdf" -> "pdf"
                    extension == "txt" -> "txt"
                    extension in KINDLE_EXTENSIONS || type in KINDLE_TYPES -> "mobi"
                    BOOK_EXTENSION.containsMatchIn(fileName) || type in WEB_PAGE_TYPES -> "html"
                    type == "text/plain" -> "txt"
                    else -> null
                }
                val name = fileName.replace(BOOK_EXTENSION, "")
                if (kind == "mobi") {
                    val book = KindleBook.open(inputStream.use { it.readBytes() })
                        ?: throw IOException("It is a kind of Kindle file that only a Kindle can open.")
                    return@mapNotNull PreviewFile(
                        uri = uri,
                        fileName = "$name.$kind",
                        title = book.title.trim().ifEmpty { name },
                        author = book.author,
                    )
                }
                if (kind != null) {
                    inputStream.close()
                    return@mapNotNull PreviewFile(uri = uri, fileName = "$name.$kind", title = name)
                }
                if (extension != "epub") {
                    errors += "Skipped file that is no PDF, EPUB, Kindle, HTML or text file: $fileName"
                    inputStream.close()
                    return@mapNotNull null
                }

                val tempFile = File.createTempFile("epub_import_", ".epub", context.cacheDir)
                tempFile.outputStream().use { out -> inputStream.copyTo(out) }
                inputStream.close()

                parseEpub(context, tempFile, uri, fileName).also { tempFile.delete() }
            }.onFailure {
                errors += "${getFileNameFromUri(context, uri) ?: "The file"} can't be read. ${it.message.orEmpty()}"
            }.getOrNull()
        }

        return Result(files = files, errors = errors)
    }

    /**
     * Rebuilds a PDF, or the web pages and texts that make up one book, as an EPUB in the cache. [ImportEpub] deletes
     * it once it is in the library.
     */
    suspend fun convert(
        context: Context,
        files: List<ImportEpub.ImportFile>,
        title: String,
        onPage: (page: Int, pages: Int) -> Unit,
    ): PreviewFile {
        val caller = currentCoroutineContext()
        fun open(file: ImportEpub.ImportFile) =
            context.contentResolver.openInputStream(file.uri) ?: throw IOException("The file can't be opened.")

        val epub = if (files.first().fileName.endsWith(".pdf")) {
            open(files.first()).use {
                pdfToEpub(context, it, title) { page, pages ->
                    caller.ensureActive()
                    onPage(page, pages)
                }
            }
        } else {
            File.createTempFile("book_import_", ".epub", context.cacheDir).also { epub ->
                val pages = files.mapIndexed { i, file ->
                    Page(file.title, isText = file.fileName.endsWith(".txt")) {
                        caller.ensureActive()
                        onPage(i + 1, files.size)
                        open(file)
                    }
                }
                try {
                    pagesToEpub(epub.outputStream(), title, pages)
                } catch (e: Throwable) {
                    epub.delete()
                    throw e
                }
            }
        }
        return parseEpub(context, epub, Uri.fromFile(epub), "$title.epub")
    }

    private fun parseEpub(context: Context, file: File, uri: Uri, fileName: String): PreviewFile {
        val uniFile = UniFile.fromFile(file)
        val epubReader = uniFile!!.epubReader(context)

        val manga = SManga.create()
        val chapter = SChapter.create()
        epubReader.fillMetadata(manga, chapter)

        val metadataTitle = runCatching { manga.title }.getOrNull()?.takeIf { it.isNotBlank() }
        // The metadata title is the one of the series, which is for several volumes together.
        val title = runCatching { chapter.name }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: metadataTitle
            ?: fileName.removeSuffix(".epub")

        val collectionMetadata = extractCollectionMetadata(epubReader)

        val coverUri = extractCoverUri(context, epubReader, manga)
        val tableOfContents = runCatching {
            epubReader.getNormalizedTableOfContents()
                .map { it.title.trim() }
                .filter { it.isNotEmpty() }
        }.getOrDefault(emptyList())

        epubReader.close()

        return PreviewFile(
            uri = uri,
            fileName = fileName,
            title = title,
            author = manga.author,
            description = manga.description,
            coverUri = coverUri,
            collection = collectionMetadata.collection ?: metadataTitle,
            collectionPosition = collectionMetadata.position,
            genres = manga.genre,
            tableOfContents = tableOfContents,
        )
    }

    fun defaultCustomTitle(files: List<PreviewFile>): String {
        return defaultCustomTitleFromCandidates(
            files.map {
                TitleCandidate(
                    fileName = it.fileName,
                    title = it.title,
                    collection = it.collection,
                )
            },
        )
    }

    private fun extractCollectionMetadata(epubReader: EpubReader): CollectionMetadata {
        return runCatching {
            val packageHref = epubReader.getPackageHref()
            val packageDoc = epubReader.getPackageDocument(packageHref)
            val metadata = packageDoc.selectFirst("metadata") ?: return CollectionMetadata(null, null)

            val collectionMeta = metadata.series() ?: metadata.selectFirst("meta[name=calibre:series]")
                ?: return CollectionMetadata(null, null)

            val collection = collectionMeta.attr("content").takeIf { it.isNotBlank() }
                ?: collectionMeta.text().trim().takeIf { it.isNotBlank() }

            val refinedPosition = collectionMeta.id()
                .takeIf { it.isNotBlank() }
                ?.let { collectionId ->
                    metadata.selectFirst(
                        "meta[refines='#$collectionId'][property=group-position], " +
                            "meta[refines='#$collectionId'][name=calibre:series_index]",
                    )
                }

            val fallbackPosition = metadata.selectFirst(
                "meta[property=group-position], meta[name=calibre:series_index]",
            )
            val position = parseCollectionPosition(refinedPosition) ?: parseCollectionPosition(fallbackPosition)

            CollectionMetadata(collection, position)
        }.getOrElse { CollectionMetadata(null, null) }
    }

    private fun parseCollectionPosition(element: Element?): Int? {
        if (element == null) return null

        val raw = element.attr("content").takeIf { it.isNotBlank() }
            ?: element.text().trim()

        return raw.toDoubleOrNull()?.toInt()
    }

    fun defaultCustomTitleFromCandidates(candidates: List<TitleCandidate>): String {
        if (candidates.isEmpty()) return ""
        if (candidates.size == 1) {
            val first = candidates.first()
            return first.title.trim().ifBlank {
                first.fileName.substringBeforeLast('.', first.fileName)
            }
        }

        val commonCollection = candidates
            .mapNotNull { it.collection?.trim()?.takeIf { collection -> collection.isNotEmpty() } }
            .distinct()
        if (commonCollection.size == 1) return commonCollection.first()

        val first = candidates.first()
        return first.fileName.substringBeforeLast('.', first.fileName)
    }

    private fun extractCoverUri(context: Context, epubReader: EpubReader, manga: SManga): Uri? {
        return runCatching {
            val coverHref = manga.thumbnail_url
            val coverExt = coverHref
                ?.substringBefore('?')
                ?.substringAfterLast('.', "png")
                ?.takeIf { it.length <= 4 }
                ?: "png"

            val coverStream = if (!coverHref.isNullOrBlank()) {
                epubReader.getInputStream(coverHref)
            } else {
                val commonNames = listOf(
                    "cover.jpg", "cover.jpeg", "cover.png",
                    "OEBPS/cover.jpg", "OEBPS/cover.jpeg", "OEBPS/cover.png",
                    "Images/cover.jpg", "Images/cover.jpeg", "Images/cover.png",
                )
                commonNames.firstNotNullOfOrNull { name -> epubReader.getInputStream(name) }
            }

            coverStream?.use { stream ->
                val coverFile = File.createTempFile("epub_cover_", ".$coverExt", context.cacheDir)
                coverFile.outputStream().use { out -> stream.copyTo(out) }
                UniFile.fromFile(coverFile)?.uri
            }
        }.getOrNull()
    }

    private fun getFileNameFromUri(context: Context, uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        return context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (cursor.moveToFirst() && nameIndex >= 0) cursor.getString(nameIndex) else null
        }
    }
}
