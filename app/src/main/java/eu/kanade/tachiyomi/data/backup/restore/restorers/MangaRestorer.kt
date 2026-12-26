package eu.kanade.tachiyomi.data.backup.restore.restorers

import android.app.Application
import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupHistory
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupTracking
import eu.kanade.tachiyomi.data.backup.models.readingTimeFromHistory
import eu.kanade.tachiyomi.ui.reader.quote.QuoteManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import tachiyomi.data.AlternativeTitlesColumnAdapter
import tachiyomi.data.Database
import tachiyomi.data.MemoColumnAdapter
import tachiyomi.data.UpdateStrategyColumnAdapter
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.interactor.FetchInterval
import tachiyomi.domain.manga.interactor.GetMangaByUrlAndSourceId
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.model.JS_SOURCE_MARKER
import tachiyomi.domain.source.model.StubSource
import tachiyomi.domain.source.repository.StubSourceRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.interactor.InsertTrack
import tachiyomi.domain.track.model.Track
import tachiyomi.source.local.LocalNovelSource
import tachiyomi.source.local.LocalSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.Date
import kotlin.math.max
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

class MangaRestorer(
    private val database: Database = Injekt.get(),
    private val getCategories: GetCategories = Injekt.get(),
    private val getMangaByUrlAndSourceId: GetMangaByUrlAndSourceId = Injekt.get(),
    private val getChaptersByMangaId: GetChaptersByMangaId = Injekt.get(),
    private val updateManga: UpdateManga = Injekt.get(),
    private val getTracks: GetTracks = Injekt.get(),
    private val insertTrack: InsertTrack = Injekt.get(),
    private val sourceManager: SourceManager = Injekt.get(),
    private val stubSourceRepository: StubSourceRepository = Injekt.get(),
    private val quoteManager: QuoteManager = QuoteManager(Injekt.get<Application>()),
    fetchInterval: FetchInterval = Injekt.get(),
) {

    private val timeZone = TimeZone.currentSystemDefault()
    private val now = Clock.System.now().toLocalDateTime(timeZone)
    private val currentFetchWindow = fetchInterval.getWindow(now.date, timeZone)

    suspend fun sortByNew(backupMangas: List<BackupManga>): List<BackupManga> {
        val urlsBySource = database.mangasQueries
            .getAllMangaSourceAndUrl()
            .awaitAsList()
            .groupBy({ it.source }, { it.url })

        return backupMangas
            .sortedWith(
                compareBy<BackupManga> { it.url in urlsBySource[it.source].orEmpty() }
                    .then(compareByDescending { it.lastModifiedAt }),
            )
    }

    /**
     * @param isMerged whether [backupManga] already is what the entry should become. Otherwise it only adds to what is
     * here, and nothing that was read, bookmarked or in the library stops being so.
     */
    suspend fun restore(
        backupManga: BackupManga,
        backupCategories: List<BackupCategory>,
        isMerged: Boolean = false,
    ): Long {
        require(isSafe(backupManga)) { UNSAFE }
        val restoredManga = database.transactionWithResult {
            val dbManga = findExistingManga(backupManga)
            val manga = backupManga.getMangaImpl()
            val restoredManga = if (dbManga == null) {
                restoreNewManga(manga)
            } else if (isMerged) {
                updateManga(
                    manga.copy(
                        id = dbManga.id,
                        lastUpdate = dbManga.lastUpdate,
                        coverLastModified = dbManga.coverLastModified,
                    ),
                )
            } else {
                restoreExistingManga(manga, dbManga)
            }

            restoreMangaDetails(
                manga = restoredManga,
                chapters = backupManga.chapters,
                categories = backupManga.categories,
                backupCategories = backupCategories,
                history = backupManga.history,
                tracks = backupManga.tracking,
                excludedScanlators = backupManga.excludedScanlators,
                isMerged = isMerged,
            )
            restoreReadingTime(restoredManga, backupManga)
            restoredManga
        }
        restoreQuotes(restoredManga, backupManga, isMerged)
        return restoredManga.id
    }

    private suspend fun restoreQuotes(manga: Manga, backupManga: BackupManga, isMerged: Boolean) {
        if (backupManga.quotes.isEmpty() && !isMerged) return
        rememberSource(manga.source, backupManga.quotesSource)
        val sourceName = sourceManager.getOrStub(manga.source).toString()
        val existing = quoteManager.getQuotes(sourceName, manga.title)
        val quotes = if (isMerged) backupManga.quotes else (existing + backupManga.quotes).distinctBy { it.id }
        if (quotes != existing) quoteManager.saveQuotes(sourceName, manga.title, quotes)
    }

    /**
     * A phone without the extension knows only the number of a source, while the highlights are under its name. The next
     * backup wouldn't find them there, and the sync would take them for deleted on every phone.
     */
    private suspend fun rememberSource(id: Long, fullName: String) {
        if ((sourceManager.getOrStub(id) as? StubSource)?.isInvalid != true) return
        val name = fullName.removeSuffix(JS_SOURCE_MARKER)
        val lang = name.substringAfterLast(" (", "").removeSuffix(")").ifEmpty { return }
        stubSourceRepository.upsertStubSource(
            id = id,
            lang = lang.lowercase(),
            name = name.substringBeforeLast(" ("),
            isNovel = true,
            isJs = name != fullName,
        )
        // The source manager hears about it a moment later.
        withTimeoutOrNull(5.seconds) { while (sourceManager.getOrStub(id).toString() != fullName) delay(20) }
    }

    /**
     * Restore only chapters and history for an already-existing manga,
     * without overwriting its metadata (title, cover, description, etc.).
     */
    suspend fun restoreExistingChapters(
        existingManga: Manga,
        backupManga: BackupManga,
        backupCategories: List<BackupCategory>,
    ) {
        require(isSafe(backupManga)) { UNSAFE }
        database.transaction {
            // an existing row may be a non-favorite leftover (e.g. from browse/search)
            if (!existingManga.favorite && backupManga.favorite) {
                updateManga(existingManga.copy(favorite = true))
            }
            restoreChapters(existingManga, backupManga.chapters)
            restoreHistory(existingManga, backupManga.history)
            if (backupManga.categories.isNotEmpty()) {
                restoreCategories(existingManga, backupManga.categories, backupCategories)
            }
        }
    }

    private suspend fun findExistingManga(backupManga: BackupManga): Manga? {
        return getMangaByUrlAndSourceId.await(backupManga.url, backupManga.source)
    }

    private suspend fun restoreExistingManga(manga: Manga, dbManga: Manga): Manga {
        return if (manga.version > dbManga.version) {
            updateManga(dbManga.copyFrom(manga).copy(id = dbManga.id))
        } else {
            updateManga(manga.copyFrom(dbManga).copy(id = dbManga.id))
        }
    }

    private fun Manga.copyFrom(newer: Manga): Manga {
        return this.copy(
            favorite = this.favorite || newer.favorite,
            author = newer.author,
            artist = newer.artist,
            description = newer.description,
            genre = newer.genre,
            thumbnailUrl = newer.thumbnailUrl,
            status = newer.status,
            initialized = this.initialized || newer.initialized,
            version = newer.version,
        )
    }

    private suspend fun updateManga(manga: Manga): Manga {
        database.mangasQueries.update(
            source = manga.source,
            url = manga.url,
            artist = manga.artist,
            author = manga.author,
            description = manga.description,
            genre = manga.genre?.joinToString(separator = ", "),
            title = manga.title,
            status = manga.status,
            thumbnailUrl = manga.thumbnailUrl,
            favorite = manga.favorite,
            lastUpdate = manga.lastUpdate,
            nextUpdate = null,
            calculateInterval = null,
            initialized = manga.initialized,
            viewer = manga.viewerFlags,
            chapterFlags = manga.chapterFlags,
            coverLastModified = manga.coverLastModified,
            dateAdded = manga.dateAdded,
            mangaId = manga.id,
            updateStrategy = manga.updateStrategy.let(UpdateStrategyColumnAdapter::encode),
            version = manga.version,
            isSyncing = 1,
            notes = manga.notes,
            alternativeTitles = manga.alternativeTitles.takeIf {
                it.isNotEmpty()
            }?.let { AlternativeTitlesColumnAdapter.encode(it) },
            isNovel = manga.isNovel,
            memo = manga.memo.let(MemoColumnAdapter::encode),
        )
        return manga
    }

    private suspend fun restoreNewManga(
        manga: Manga,
    ): Manga {
        return manga.copy(
            id = insertManga(manga),
        )
    }

    private suspend fun restoreChapters(
        manga: Manga,
        backupChapters: List<BackupChapter>,
        isMerged: Boolean = false,
    ) {
        val dbChaptersByUrl = getChaptersByMangaId.await(manga.id)
            .associateBy { it.url }

        val (existingChapters, newChapters) = backupChapters
            .mapNotNull {
                val chapter = it.toChapterImpl().copy(mangaId = manga.id)

                val dbChapter = dbChaptersByUrl[chapter.url]
                    ?: // New chapter
                    return@mapNotNull chapter

                if (chapter.forComparison() == dbChapter.forComparison()) {
                    // Same state; skip
                    return@mapNotNull null
                }

                if (isMerged) return@mapNotNull chapter.copy(id = dbChapter.id)

                // Update to an existing chapter
                var updatedChapter = chapter
                    .copyFrom(dbChapter)
                    .copy(
                        id = dbChapter.id,
                        bookmark = chapter.bookmark || dbChapter.bookmark,
                    )
                if (dbChapter.read && !updatedChapter.read) {
                    updatedChapter = updatedChapter.copy(
                        read = true,
                        lastPageRead = dbChapter.lastPageRead,
                    )
                } else if (updatedChapter.lastPageRead == 0L && dbChapter.lastPageRead != 0L) {
                    updatedChapter = updatedChapter.copy(
                        lastPageRead = dbChapter.lastPageRead,
                    )
                }
                updatedChapter
            }
            .partition { it.id > 0 }

        insertNewChapters(newChapters)
        updateExistingChapters(existingChapters, isMerged)
    }

    private fun Chapter.forComparison() =
        this.copy(id = 0L, mangaId = 0L, dateFetch = 0L, dateUpload = 0L, lastModifiedAt = 0L, version = 0L)

    private suspend fun insertNewChapters(chapters: List<Chapter>) {
        database.transaction {
            chapters.forEach { chapter ->
                database.chaptersQueries.insert(
                    chapter.mangaId,
                    chapter.url,
                    chapter.name,
                    chapter.scanlator,
                    chapter.read,
                    chapter.bookmark,
                    chapter.lastPageRead,
                    chapter.chapterNumber,
                    chapter.sourceOrder,
                    chapter.dateFetch,
                    chapter.dateUpload,
                    chapter.version,
                    chapter.memo,
                )
            }
        }
    }

    private suspend fun updateExistingChapters(chapters: List<Chapter>, isMerged: Boolean) {
        database.transaction {
            chapters.forEach { chapter ->
                database.chaptersQueries.update(
                    mangaId = null,
                    url = null,
                    name = null,
                    scanlator = null,
                    read = chapter.read,
                    bookmark = chapter.bookmark,
                    lastPageRead = chapter.lastPageRead,
                    chapterNumber = null,
                    sourceOrder = chapter.sourceOrder.takeIf { isMerged },
                    dateFetch = null,
                    dateUpload = null,
                    chapterId = chapter.id,
                    version = chapter.version,
                    isSyncing = 0,
                    memo = chapter.memo.let(MemoColumnAdapter::encode),
                )
            }
        }
    }

    /**
     * Inserts manga and returns id
     *
     * @return id of [Manga], null if not found
     */
    private suspend fun insertManga(manga: Manga): Long {
        return database.mangasQueries.insertReturningId(
            source = manga.source,
            url = manga.url,
            artist = manga.artist,
            author = manga.author,
            description = manga.description,
            genre = manga.genre,
            title = manga.title,
            status = manga.status,
            thumbnailUrl = manga.thumbnailUrl,
            favorite = manga.favorite,
            lastUpdate = manga.lastUpdate,
            nextUpdate = 0L,
            calculateInterval = 0L,
            initialized = manga.initialized,
            viewerFlags = manga.viewerFlags,
            chapterFlags = manga.chapterFlags,
            coverLastModified = manga.coverLastModified,
            dateAdded = manga.dateAdded,
            updateStrategy = manga.updateStrategy,
            version = manga.version,
            notes = manga.notes,
            alternativeTitles = manga.alternativeTitles,
            isNovel = manga.isNovel,
            memo = manga.memo,
        )
            .awaitAsOne()
    }

    private suspend fun restoreMangaDetails(
        manga: Manga,
        chapters: List<BackupChapter>,
        categories: List<Long>,
        backupCategories: List<BackupCategory>,
        history: List<BackupHistory>,
        tracks: List<BackupTracking>,
        excludedScanlators: List<String>,
        isMerged: Boolean,
    ): Manga {
        restoreCategories(manga, categories, backupCategories, isMerged)
        restoreChapters(manga, chapters, isMerged)
        restoreTracking(manga, tracks)
        restoreHistory(manga, history)
        restoreExcludedScanlators(manga, excludedScanlators)
        updateManga.awaitUpdateFetchInterval(manga, timeZone, now, currentFetchWindow)
        return manga
    }

    /**
     * Restores the categories a manga is in.
     *
     * @param manga the manga whose categories have to be restored.
     * @param categories the categories to restore.
     */
    private suspend fun restoreCategories(
        manga: Manga,
        categories: List<Long>,
        backupCategories: List<BackupCategory>,
        isMerged: Boolean = false,
    ) {
        val dbCategories = getCategories.await()
        val dbCategoriesByName = dbCategories.groupBy { it.name }

        val backupCategoriesByOrder = backupCategories.associateBy { it.order }

        val mangaCategoriesToUpdate = categories.mapNotNull { backupCategoryOrder ->
            backupCategoriesByOrder[backupCategoryOrder]?.let { backupCategory ->
                val dbCategory = if (backupCategory.contentType !=
                    tachiyomi.domain.category.model.Category.CONTENT_TYPE_ALL
                ) {
                    dbCategoriesByName[backupCategory.name]?.firstOrNull {
                        it.contentType == backupCategory.contentType
                    }
                } else {
                    dbCategoriesByName[backupCategory.name]?.firstOrNull()
                }
                dbCategory?.let { Pair(manga.id, it.id) }
            }
        }

        if (mangaCategoriesToUpdate.isNotEmpty() || isMerged) {
            database.transaction {
                database.mangas_categoriesQueries.deleteMangaCategoryByMangaId(manga.id)
                mangaCategoriesToUpdate.forEach { (mangaId, categoryId) ->
                    database.mangas_categoriesQueries.insert(mangaId, categoryId)
                }
            }
        }
    }

    private suspend fun restoreHistory(manga: Manga, backupHistory: List<BackupHistory>) {
        if (backupHistory.isEmpty()) return

        val chaptersByUrl = getChaptersByMangaId.await(manga.id).associateBy { it.url }
        val existingHistory = database.historyQueries.getHistoryByMangaId(manga.id)
            .awaitAsList()
            .associateBy { it.chapter_id }

        val toUpdate = backupHistory.mapNotNull { history ->
            val chapter = chaptersByUrl[history.url] ?: return@mapNotNull null
            val item = history.getHistoryImpl()
            val dbHistory = existingHistory[chapter.id]

            if (dbHistory == null) {
                item.copy(chapterId = chapter.id)
            } else {
                item.copy(
                    id = dbHistory._id,
                    chapterId = dbHistory.chapter_id,
                    readAt = max(item.readAt?.time ?: 0L, dbHistory.last_read?.time ?: 0L)
                        .takeIf { it > 0L }
                        ?.let { Date(it) },
                    readDuration = max(item.readDuration, dbHistory.time_read) - dbHistory.time_read,
                )
            }
        }

        if (toUpdate.isEmpty()) return
        database.transaction {
            toUpdate.forEach {
                database.historyQueries.upsert(
                    it.chapterId,
                    it.readAt,
                    it.readDuration,
                )
            }
        }
    }

    private suspend fun restoreReadingTime(manga: Manga, backupManga: BackupManga) {
        val days = backupManga.readingTime.ifEmpty {
            // The days here are exact, and next to guessed ones the same time could count twice.
            if (database.reading_timeQueries.getByMangaId(manga.id).awaitAsList().isNotEmpty()) return
            backupManga.readingTimeFromHistory()
        }
        // Numbers that nobody can reach by reading would break the sums.
        days.filter { it.timeRead in 1..Int.MAX_VALUE }.forEach {
            database.reading_timeQueries.restore(manga.id, it.day, it.timeRead)
        }
    }

    private suspend fun restoreTracking(manga: Manga, backupTracks: List<BackupTracking>) {
        val dbTrackByTrackerId = getTracks.await(manga.id).associateBy { it.trackerId }

        val (existingTracks, newTracks) = backupTracks
            .mapNotNull {
                val track = it.getTrackImpl()
                val dbTrack = dbTrackByTrackerId[track.trackerId]
                    ?: // New track
                    return@mapNotNull track.copy(
                        id = 0, // Let DB assign new ID
                        mangaId = manga.id,
                    )

                if (track.forComparison() == dbTrack.forComparison()) {
                    // Same state; skip
                    return@mapNotNull null
                }

                // Update to an existing track
                dbTrack.copy(
                    remoteId = track.remoteId,
                    libraryId = track.libraryId,
                    lastChapterRead = max(dbTrack.lastChapterRead, track.lastChapterRead),
                )
            }
            .partition { it.id > 0 }

        if (newTracks.isNotEmpty()) {
            insertTrack.awaitAll(newTracks)
        }

        if (existingTracks.isEmpty()) return
        database.transaction {
            existingTracks.forEach { track ->
                database.manga_syncQueries.update(
                    track.mangaId,
                    track.trackerId,
                    track.remoteId,
                    track.libraryId,
                    track.title,
                    track.lastChapterRead,
                    track.totalChapters,
                    track.status,
                    track.score,
                    track.remoteUrl,
                    track.startDate,
                    track.finishDate,
                    track.private,
                    track.id,
                )
            }
        }
    }

    private fun Track.forComparison() = this.copy(id = 0L, mangaId = 0L)

    /**
     * Restores the excluded scanlators for the manga.
     *
     * @param manga the manga whose excluded scanlators have to be restored.
     * @param excludedScanlators the excluded scanlators to restore.
     */
    private suspend fun restoreExcludedScanlators(manga: Manga, excludedScanlators: List<String>) {
        if (excludedScanlators.isEmpty()) return
        val existingExcludedScanlators = database.excluded_scanlatorsQueries
            .getExcludedScanlatorsByMangaId(manga.id)
            .awaitAsList()
        val toInsert = excludedScanlators.filter { it !in existingExcludedScanlators }
        if (toInsert.isEmpty()) return
        toInsert.forEach { database.excluded_scanlatorsQueries.insert(manga.id, it) }
    }

    companion object {
        private const val UNSAFE = "The address leads out of the folder of your local books"

        /**
         * The address of a local book is where its files are, and deleting the book deletes them. One from a stranger
         * must not lead to other files or be the folder of all books.
         */
        fun isSafe(manga: BackupManga): Boolean {
            val isNovel = manga.source == LocalNovelSource.ID
            if (!isNovel && manga.source != LocalSource.ID) return true
            return LocalNovelSource.isInside(manga.url) && manga.chapters.all { chapter ->
                // In a novel the rest is the place in the file.
                LocalNovelSource.isInside(if (isNovel) chapter.url.substringBefore('#') else chapter.url)
            }
        }
    }
}
