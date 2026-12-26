package eu.kanade.domain.manga.interactor

import android.content.Context
import android.net.Uri
import com.hippo.unifile.UniFile
import eu.kanade.domain.chapter.interactor.SyncChaptersWithSource
import eu.kanade.domain.manga.model.toSManga
import eu.kanade.tachiyomi.util.storage.DiskUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mihon.domain.manga.model.toDomainManga
import tachiyomi.domain.category.interactor.SetMangaCategories
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.interactor.GetMangaByUrlAndSourceId
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.util.UUID

class ImportEpub(
    private val storageManager: StorageManager = Injekt.get(),
    private val networkToLocalManga: NetworkToLocalManga = Injekt.get(),
    private val getMangaByUrlAndSourceId: GetMangaByUrlAndSourceId = Injekt.get(),
    private val getLibraryManga: GetLibraryManga = Injekt.get(),
    private val mangaRepository: MangaRepository = Injekt.get(),
    private val setMangaCategories: SetMangaCategories = Injekt.get(),
    private val sourceManager: SourceManager = Injekt.get(),
    private val updateManga: UpdateManga = Injekt.get(),
    private val syncChaptersWithSource: SyncChaptersWithSource = Injekt.get(),
) {
    private companion object {
        const val LOCAL_NOVEL_SOURCE_ID = 1L
    }

    data class ImportFile(
        val uri: Uri,
        val fileName: String,
        val title: String,
        val author: String?,
        val description: String?,
        val coverUri: Uri?,
        val genres: String?,
    )

    data class Result(
        val successCount: Int,
        val errorCount: Int,
        val errors: List<String>,
        val importedUris: List<Uri>,
        val mangaIds: List<Long> = emptyList(),
    )

    suspend fun execute(
        context: Context,
        files: List<ImportFile>,
        customTitle: String?,
        combineAsOne: Boolean,
        autoAddToLibrary: Boolean,
        categoryId: Long?,
        forceUniqueFolderName: Boolean = false,
        onProgress: (current: Int, total: Int, fileName: String) -> Unit,
    ): Result = withContext(Dispatchers.IO) {
        val errors = mutableListOf<String>()
        var successCount = 0
        val importedNovelUrls = mutableListOf<String>()
        val importedUris = mutableListOf<Uri>()

        val localNovelsDir = storageManager.getLocalNovelSourceDirectory()
            ?: return@withContext Result(
                successCount = 0,
                errorCount = files.size,
                errors = listOf("Local novels directory not found"),
                importedUris = emptyList(),
            )

        if (combineAsOne && files.size > 1) {
            onProgress(1, 1, customTitle ?: files.first().title)
            try {
                val novelTitle = customTitle ?: files.first().fileName.substringBeforeLast('.', files.first().fileName)
                val sanitizedTitle = sanitizeFileName(novelTitle)
                val novelFolderName = if (forceUniqueFolderName) {
                    folderNameFor(localNovelsDir, sanitizedTitle)
                } else {
                    sanitizedTitle
                }
                val novelDir = localNovelsDir.createDirectory(novelFolderName)

                if (novelDir == null) {
                    errors.add("Failed to create directory for: $novelTitle")
                } else {
                    var copiedCount = 0

                    files.forEachIndexed { index, file ->
                        val chapterFileName = buildVolumeFileName(file, index)
                        val copied = copyImportFileToDirectory(
                            context = context,
                            sourceFile = file,
                            novelDir = novelDir,
                            destinationFileName = chapterFileName,
                            createFileErrorLabel = chapterFileName,
                            errors = errors,
                        )

                        if (copied) {
                            copiedCount++
                            if (!deleteConverted(context, file.uri)) importedUris += file.uri
                        }
                    }

                    if (copiedCount > 0) {
                        importedNovelUrls.add(novelFolderName)
                    }

                    files.firstNotNullOfOrNull { it.coverUri }?.let {
                        copyCoverToNovelDir(context, novelDir, it)
                    }

                    val combinedDescription = buildCombinedDescription(files)
                    val combinedGenres = mergeGenres(files)
                    val combinedAuthor = mergeAuthors(files)

                    writeDetailsJson(
                        novelDir = novelDir,
                        title = novelTitle,
                        author = combinedAuthor,
                        description = combinedDescription,
                        genres = combinedGenres,
                    )

                    if (copiedCount > 0) {
                        successCount = 1
                    }
                }
            } catch (e: Exception) {
                errors.add("Failed to combine files: ${e.message}")
            }
        } else {
            files.forEachIndexed { index, file ->
                onProgress(index + 1, files.size, file.fileName)
                try {
                    val novelTitle = if (files.size == 1 && customTitle != null) customTitle else file.title
                    val sanitizedTitle = sanitizeFileName(novelTitle)
                    val novelFolderName = if (forceUniqueFolderName) {
                        folderNameFor(localNovelsDir, sanitizedTitle)
                    } else {
                        sanitizedTitle
                    }
                    var novelDir = if (forceUniqueFolderName) {
                        localNovelsDir.createDirectory(novelFolderName)
                    } else {
                        localNovelsDir.findFile(novelFolderName) ?: localNovelsDir.createDirectory(novelFolderName)
                    }

                    if (novelDir == null) {
                        errors.add("Failed to create directory for: ${file.fileName}")
                    } else {
                        val targetFileName = buildVolumeFileName(file)
                        val copied = copyImportFileToDirectory(
                            context = context,
                            sourceFile = file,
                            novelDir = novelDir,
                            destinationFileName = targetFileName,
                            createFileErrorLabel = file.fileName,
                            errors = errors,
                        )

                        if (copied) {
                            importedNovelUrls.add(novelFolderName)
                            if (!deleteConverted(context, file.uri)) importedUris += file.uri

                            file.coverUri?.let {
                                copyCoverToNovelDir(context, novelDir, it)
                            }

                            val genres = file.genres
                                ?.let(::splitGenres)
                                .orEmpty()

                            writeDetailsJson(
                                novelDir = novelDir,
                                title = novelTitle,
                                author = file.author,
                                description = file.description,
                                genres = genres,
                            )

                            successCount++
                        }
                    }
                } catch (e: Exception) {
                    errors.add("${file.fileName}: ${e.message}")
                }
            }
        }

        val mangaIds = mutableListOf<Long>()
        if (autoAddToLibrary) {
            errors += registerImportedLocalNovels(importedNovelUrls.distinct(), categoryId, mangaIds)
        }

        Result(
            successCount = successCount,
            errorCount = errors.size,
            errors = errors,
            importedUris = importedUris.distinct(),
            mangaIds = mangaIds,
        )
    }

    /** All but EPUBs arrive as one made in our cache, so it is ours to clear and no original to offer for deletion. */
    private fun deleteConverted(context: Context, uri: Uri): Boolean {
        val file = File(uri.path.orEmpty())
        return uri.scheme == "file" && file.parentFile == context.cacheDir && file.delete()
    }

    private suspend fun registerImportedLocalNovels(
        importedNovelUrls: List<String>,
        categoryId: Long?,
        mangaIds: MutableList<Long>,
    ): List<String> {
        if (importedNovelUrls.isEmpty()) return emptyList()

        val source = sourceManager.get(LOCAL_NOVEL_SOURCE_ID) ?: return listOf("Local novel source not found")
        val errors = mutableListOf<String>()

        importedNovelUrls.forEach { localUrl ->
            try {
                val existing = getMangaByUrlAndSourceId.await(localUrl, LOCAL_NOVEL_SOURCE_ID)
                val manga = existing ?: run {
                    val placeholder = eu.kanade.tachiyomi.source.model.SManga.create().apply {
                        title = localUrl
                        url = localUrl
                    }
                    networkToLocalManga(
                        placeholder.toDomainManga(LOCAL_NOVEL_SOURCE_ID, isNovel = true)
                            .copy(chapterFlags = Manga.CHAPTER_SORT_ASC),
                    )
                }

                val update = source.getMangaUpdate(
                    manga.toSManga(),
                    emptyList(),
                    fetchDetails = true,
                    fetchChapters = true,
                )
                updateManga.awaitUpdateFromSource(manga, update.manga, manualFetch = true)
                syncChaptersWithSource.await(update.chapters, manga, source, manualFetch = true)

                mangaRepository.update(
                    MangaUpdate(
                        id = manga.id,
                        favorite = true,
                        // Chapters get dates up to this, and later ones than the book count as updates
                        dateAdded = System.currentTimeMillis() + update.chapters.size,
                        isNovel = true,
                    ),
                )

                val updatedManga = mangaRepository.getMangaById(manga.id)
                getLibraryManga.addToLibrary(updatedManga.id)
                getLibraryManga.applyMangaDetailUpdate(updatedManga.id) { updatedManga }

                if (categoryId != null && categoryId != 0L) {
                    setMangaCategories.await(manga.id, listOf(categoryId))
                }
                mangaIds += manga.id
            } catch (e: Exception) {
                errors.add("$localUrl: ${e.message}")
            }
        }

        return errors
    }

    private suspend fun folderNameFor(localNovelsDir: UniFile, baseName: String): String {
        val safeBase = sanitizeFileName(baseName).ifBlank { "Imported EPUB" }
        val suffix = "-" + UUID.randomUUID().toString().substring(0, 8)
        // Android counts bytes, and a Japanese letter has three of them.
        val trimmedBase = DiskUtil.truncateToLength(safeBase, 200 - suffix.length).trimEnd(' ', '.', '_')
        val inLibrary = mangaRepository.getFavoriteSourceAndUrl()
            .mapNotNull { (source, url) -> url.takeIf { source == LOCAL_NOVEL_SOURCE_ID } }
        return lostFolder(trimmedBase, inLibrary) { localNovelsDir.findFile(it) != null } ?: "$trimmedBase$suffix"
    }

    private fun buildVolumeFileName(file: ImportFile, orderIndex: Int? = null): String {
        val rawExtension = file.fileName.substringAfterLast('.', "epub")
        val extension = rawExtension
            .lowercase()
            .replace(Regex("[^a-z0-9]"), "")
            .ifBlank { "epub" }

        val rawTitle = file.title.ifBlank {
            file.fileName.substringBeforeLast('.', file.fileName)
        }
        val sanitizedTitle = sanitizeFileName(rawTitle).ifBlank { "Volume" }

        val orderedTitle = if (orderIndex != null) {
            "${(orderIndex + 1).toString().padStart(3, '0')} - $sanitizedTitle"
        } else {
            sanitizedTitle
        }

        val maxStemLength = (200 - extension.length - 1).coerceAtLeast(1)
        val stem = orderedTitle.take(maxStemLength).trimEnd(' ', '.', '_').ifBlank { "Volume" }

        return "$stem.$extension"
    }

    private fun copyCoverToNovelDir(context: Context, novelDir: UniFile, coverUri: Uri) {
        val coverDestFile = novelDir.createFile("cover.png") ?: return
        context.contentResolver.openInputStream(coverUri)?.use { input ->
            coverDestFile.openOutputStream().use { output -> input.copyTo(output) }
        }
    }

    private fun splitGenres(rawGenres: String): List<String> {
        return rawGenres
            .split(',', ';')
            .map { it.trim() }
            .filter { it.isNotBlank() }
    }

    private fun mergeGenres(files: List<ImportFile>): List<String> {
        val mergedGenres = linkedMapOf<String, String>()
        files
            .mapNotNull { it.genres }
            .flatMap(::splitGenres)
            .forEach { genre ->
                mergedGenres.putIfAbsent(genre.lowercase(), genre)
            }
        return mergedGenres.values.toList()
    }

    private fun mergeAuthors(files: List<ImportFile>): String? {
        val mergedAuthors = linkedMapOf<String, String>()
        files
            .mapNotNull { it.author?.trim()?.takeIf { author -> author.isNotBlank() } }
            .forEach { author ->
                mergedAuthors.putIfAbsent(author.lowercase(), author)
            }
        return mergedAuthors.values.joinToString(", ").takeIf { it.isNotBlank() }
    }

    private fun buildCombinedDescription(files: List<ImportFile>): String? {
        val combinedEntries = files.mapIndexedNotNull { index, file ->
            val description = file.description
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: return@mapIndexedNotNull null

            val volumeTitle = file.title
                .trim()
                .ifBlank { file.fileName.substringBeforeLast('.', file.fileName).trim() }
                .ifBlank { "Volume ${index + 1}" }

            "(${index + 1})($volumeTitle): $description"
        }

        return combinedEntries.joinToString("\n\n").takeIf { it.isNotBlank() }
    }

    private fun writeDetailsJson(
        novelDir: UniFile,
        title: String,
        author: String?,
        description: String?,
        genres: List<String>,
    ) {
        if (author.isNullOrBlank() && description.isNullOrBlank() && genres.isEmpty()) return

        val detailsFile = novelDir.createFile("details.json") ?: return
        val payload = detailsJson(title, author, description, genres)
        detailsFile.openOutputStream().use { it.write(payload.toByteArray()) }
    }

    private fun copyImportFileToDirectory(
        context: Context,
        sourceFile: ImportFile,
        novelDir: UniFile,
        destinationFileName: String,
        createFileErrorLabel: String,
        errors: MutableList<String>,
    ): Boolean {
        val destinationFile = novelDir.createFile(destinationFileName)
        if (destinationFile == null) {
            errors.add("Failed to create file: $createFileErrorLabel")
            return false
        }

        val inputStream = context.contentResolver.openInputStream(sourceFile.uri)
        if (inputStream == null) {
            errors.add("Failed to read file: ${sourceFile.fileName}")
            return false
        }

        inputStream.use { input ->
            destinationFile.openOutputStream().use { output -> input.copyTo(output) }
        }

        return true
    }
}

/** Only dots would mean the folder around all books. */
internal fun sanitizeFileName(name: String): String =
    name.replace(Regex("^\\.+\$|[\\\\/:*?\"<>|]"), "_").take(200)

internal fun detailsJson(title: String, author: String?, description: String?, genres: List<String>) = buildJsonObject {
    put("title", title)
    if (!author.isNullOrBlank()) put("author", author)
    if (!description.isNullOrBlank()) put("description", description)
    if (genres.isNotEmpty()) put("genre", JsonArray(genres.map(::JsonPrimitive)))
}.toString()

/**
 * The folder of a book in the library whose file is gone, for example because the library came back from the user's
 * Google account. A book that is imported again goes there, and so it keeps its read marks and places.
 *
 * shortcut: goes by the title alone, compare the chapters if people mix up different books of the same name.
 */
internal fun lostFolder(baseName: String, inLibrary: List<String>, exists: (String) -> Boolean): String? {
    val name = Regex(Regex.escape(baseName) + "(-[0-9a-f]{8})?")
    // With several of the same name, nobody knows which one it is.
    return inLibrary.filter { name.matches(it) && !exists(it) }.singleOrNull()
}
