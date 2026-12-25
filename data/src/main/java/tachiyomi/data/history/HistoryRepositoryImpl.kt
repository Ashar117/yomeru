package tachiyomi.data.history

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import kotlinx.coroutines.flow.Flow
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.data.Database
import tachiyomi.data.subscribeToList
import tachiyomi.domain.history.model.BookProgress
import tachiyomi.domain.history.model.BookState
import tachiyomi.domain.history.model.History
import tachiyomi.domain.history.model.HistoryUpdate
import tachiyomi.domain.history.model.HistoryWithRelations
import tachiyomi.domain.history.repository.HistoryRepository
import tachiyomi.domain.manga.model.MangaCover
import java.util.Date
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

class HistoryRepositoryImpl(
    private val database: Database,
) : HistoryRepository {

    /**
     * Maps direct JOIN query columns to HistoryWithRelations.
     */
    private fun mapHistoryWithRelations(
        id: Long,
        mangaId: Long,
        chapterId: Long,
        title: String,
        thumbnailUrl: String?,
        source: Long,
        favorite: Boolean,
        coverLastModified: Long,
        chapterNumber: Double,
        readAt: Long,
        readDuration: Long,
        chapterRead: Boolean,
        lastPageRead: Long,
        isNovel: Boolean,
    ): HistoryWithRelations = HistoryWithRelations(
        id = id,
        chapterId = chapterId,
        mangaId = mangaId,
        title = title,
        chapterNumber = chapterNumber,
        readAt = if (readAt > 0) Date(readAt) else null,
        readDuration = readDuration,
        chapterRead = chapterRead,
        lastPageRead = lastPageRead,
        isNovel = isNovel,
        coverData = MangaCover(
            mangaId = mangaId,
            sourceId = source,
            isMangaFavorite = favorite,
            url = thumbnailUrl,
            lastModified = coverLastModified,
        ),
    )

    override fun getHistory(query: String, limit: Long): Flow<List<HistoryWithRelations>> {
        return database.historyQueries.getHistoryWithRelations(
            query,
            limit,
            ::mapHistoryWithRelations,
        ).subscribeToList()
    }

    override fun getHistoryGrouped(query: String, limit: Long): Flow<List<HistoryWithRelations>> {
        return database.historyQueries.getHistoryWithRelationsGrouped(
            query,
            limit,
            ::mapHistoryWithRelations,
        ).subscribeToList()
    }

    override suspend fun getLastHistory(): HistoryWithRelations? {
        return database.historyQueries.getLatestHistory(::mapHistoryWithRelations).awaitAsOneOrNull()
    }

    override suspend fun getTotalReadDuration(): Long {
        return database.historyQueries.getReadDuration().awaitAsOne()
    }

    override suspend fun getTimeByDay(): Map<Long, Long> {
        return database.reading_timeQueries.getByDay(::Pair).awaitAsList().toMap()
    }

    override suspend fun getMostReadBooks(since: Long): List<BookProgress> {
        return database.reading_timeQueries.getMostReadBooks(since, ::mapBookProgress).awaitAsList()
    }

    override suspend fun countBooks(): Map<BookState, Long> {
        return database.reading_timeQueries.countBooks(setAsideBefore()) { state, count ->
            BookState.valueOf(state) to count
        }.awaitAsList().toMap()
    }

    override fun getBooks(state: BookState): Flow<List<BookProgress>> {
        return database.reading_timeQueries.getBooks(state.name, setAsideBefore(), ::mapBookProgress).subscribeToList()
    }

    private fun setAsideBefore() = (Clock.System.now() - 30.days).toEpochMilliseconds()

    private fun mapBookProgress(
        mangaId: Long,
        title: String,
        source: Long,
        favorite: Boolean,
        thumbnailUrl: String?,
        coverLastModified: Long,
        totalChapters: Long,
        readChapters: Long,
        lastRead: Long,
        timeRead: Long,
    ): BookProgress = BookProgress(
        title = title,
        coverData = MangaCover(
            mangaId = mangaId,
            sourceId = source,
            isMangaFavorite = favorite,
            url = thumbnailUrl,
            lastModified = coverLastModified,
        ),
        totalChapters = totalChapters,
        readChapters = readChapters,
        lastRead = lastRead,
        timeRead = timeRead,
    )

    override suspend fun getHistoryByMangaId(mangaId: Long): List<History> {
        return database.historyQueries.getHistoryByMangaId(mangaId, HistoryMapper::mapHistory).awaitAsList()
    }

    override suspend fun resetHistory(historyId: Long) {
        try {
            database.historyQueries.resetHistoryById(historyId)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, throwable = e)
        }
    }

    override suspend fun resetHistoryByMangaId(mangaId: Long) {
        try {
            database.historyQueries.resetHistoryByMangaId(mangaId)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, throwable = e)
        }
    }

    override suspend fun deleteAllHistory(): Boolean {
        return try {
            database.transaction {
                database.historyQueries.removeAllHistory()
                database.reading_timeQueries.removeAll()
            }
            true
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, throwable = e)
            false
        }
    }

    override suspend fun upsertHistory(historyUpdate: HistoryUpdate) {
        try {
            database.transaction {
                database.historyQueries.upsert(
                    historyUpdate.chapterId,
                    historyUpdate.readAt,
                    historyUpdate.sessionReadDuration,
                )
                addReadingTime(historyUpdate)
            }
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, throwable = e)
        }
    }

    override suspend fun upsertHistoryTimeRead(historyUpdate: HistoryUpdate) {
        try {
            database.transaction {
                database.historyQueries.upsertTimeRead(
                    historyUpdate.chapterId,
                    historyUpdate.readAt,
                    historyUpdate.sessionReadDuration,
                )
                addReadingTime(historyUpdate)
            }
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, throwable = e)
        }
    }

    private suspend fun addReadingTime(historyUpdate: HistoryUpdate) {
        historyUpdate.timeByDay().forEach { (day, time) ->
            database.reading_timeQueries.add(historyUpdate.chapterId, day, time)
        }
    }
}
