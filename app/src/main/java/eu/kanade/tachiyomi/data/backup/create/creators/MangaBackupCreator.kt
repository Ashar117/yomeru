package eu.kanade.tachiyomi.data.backup.create.creators

import android.app.Application
import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.models.BackupHistory
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupReadingTime
import eu.kanade.tachiyomi.data.backup.models.backupChapterRawMemoMapper
import eu.kanade.tachiyomi.data.backup.models.backupTrackMapper
import eu.kanade.tachiyomi.ui.reader.quote.QuoteManager
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import tachiyomi.data.Database
import tachiyomi.data.MemoColumnAdapter
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.history.interactor.GetHistory
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class MangaBackupCreator(
    private val database: Database = Injekt.get(),
    private val getCategories: GetCategories = Injekt.get(),
    private val getHistory: GetHistory = Injekt.get(),
    private val sourceManager: SourceManager = Injekt.get(),
    private val quoteManager: QuoteManager = QuoteManager(Injekt.get<Application>()),
) {

    /**
     * Creates backup manga entries using a streaming approach.
     * This avoids loading all chapters into memory at once, which prevents OOM on large libraries.
     * Each manga is processed and emitted individually to allow streaming to output.
     */
    fun backupMangaStream(mangas: List<Manga>, options: BackupOptions): Flow<BackupManga> = flow {
        val withQuotes = filterWithQuotes(mangas)
        for (manga in mangas) {
            emit(backupManga(manga, options, withQuotes))
            // Yield between each manga to allow other coroutines to run
            // and prevent connection pool starvation
            kotlinx.coroutines.yield()
        }
    }

    /**
     * Legacy method that collects all manga at once - may OOM on very large libraries.
     * Use backupMangaStream() for streaming approach instead.
     */
    suspend operator fun invoke(mangas: List<Manga>, options: BackupOptions): List<BackupManga> {
        val withQuotes = filterWithQuotes(mangas)
        return mangas.map {
            backupManga(it, options, withQuotes)
        }
    }

    private fun Manga.sourceName() = sourceManager.getOrStub(source).toString()

    /** Asks once per source instead of once per entry, because every look into the storage folder is slow. */
    private fun filterWithQuotes(mangas: List<Manga>): Set<Long> {
        return mangas.groupBy { it.sourceName() }.flatMapTo(mutableSetOf()) { (source, entries) ->
            val titles = quoteManager.filterNovelsWithQuotes(source, entries.map { it.title })
            entries.filter { it.title in titles }.map { it.id }
        }
    }

    private suspend fun backupManga(manga: Manga, options: BackupOptions, withQuotes: Set<Long>): BackupManga {
        // Entry for this manga
        val mangaObject = manga.toBackupManga()

        if (manga.id in withQuotes) {
            mangaObject.quotesSource = manga.sourceName()
            mangaObject.quotes = quoteManager.getQuotes(mangaObject.quotesSource, manga.title)
        }

        mangaObject.excludedScanlators = database.excluded_scanlatorsQueries
            .getExcludedScanlatorsByMangaId(manga.id)
            .awaitAsList()

        if (options.chapters) {
            // Backup all the chapters. The raw-memo query returns memo as bytes (no per-chapter
            // JSON decode/re-encode), which was the main allocation hotspot on large libraries.
            val allChapters = database.chaptersQueries
                .getChaptersByMangaIdForBackup(
                    mangaId = manga.id,
                    mapper = backupChapterRawMemoMapper,
                )
                .awaitAsList()

            if (allChapters.isNotEmpty()) {
                mangaObject.chapters = allChapters
            }
        }

        if (options.categories) {
            // Backup categories for this manga
            val categoriesForManga = getCategories.await(manga.id)
            if (categoriesForManga.isNotEmpty()) {
                mangaObject.categories = categoriesForManga.map { it.order }
            }
        }

        if (options.tracking) {
            val tracks = database.manga_syncQueries
                .getTracksByMangaId(manga.id, backupTrackMapper)
                .awaitAsList()
            if (tracks.isNotEmpty()) {
                mangaObject.tracking = tracks
            }
        }

        if (options.history) {
            val historyByMangaId = getHistory.await(manga.id)
            if (historyByMangaId.isNotEmpty()) {
                val history = historyByMangaId.map { history ->
                    val chapter = database.chaptersQueries
                        .getChapterById(history.chapterId)
                        .awaitAsOne()
                    BackupHistory(chapter.url, history.readAt?.time ?: 0L, history.readDuration)
                }
                if (history.isNotEmpty()) {
                    mangaObject.history = history
                }
            }
            mangaObject.readingTime = database.reading_timeQueries
                .getByMangaId(manga.id, ::BackupReadingTime)
                .awaitAsList()
        }

        return mangaObject
    }
}

private fun Manga.toBackupManga() =
    BackupManga(
        url = this.url,
        title = this.title,
        artist = this.artist,
        author = this.author,
        description = this.description,
        genre = this.genre.orEmpty(),
        alternativeTitles = this.alternativeTitles,
        status = this.status.toInt(),
        thumbnailUrl = this.thumbnailUrl,
        favorite = this.favorite,
        source = this.source,
        dateAdded = this.dateAdded,
        viewer = (this.viewerFlags.toInt() and ReadingMode.MASK),
        viewer_flags = this.viewerFlags.toInt(),
        chapterFlags = this.chapterFlags.toInt(),
        updateStrategy = this.updateStrategy,
        lastModifiedAt = this.lastModifiedAt,
        favoriteModifiedAt = this.favoriteModifiedAt,
        version = this.version,
        notes = this.notes,
        initialized = this.initialized,
        isNovel = this.isNovel,
        memo = MemoColumnAdapter.encode(this.memo),
    )
