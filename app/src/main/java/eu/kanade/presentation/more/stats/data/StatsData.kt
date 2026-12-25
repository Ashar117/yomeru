package eu.kanade.presentation.more.stats.data

import tachiyomi.domain.history.model.BookProgress
import tachiyomi.domain.history.model.BookState

sealed interface StatsData {

    data class Reading(
        val days: ReadingDays,
        val mostRead: Map<StatsPeriod, List<BookProgress>>,
    ) : StatsData

    data class Books(
        val counts: Map<BookState, Long>,
    ) : StatsData

    data class Overview(
        val libraryMangaCount: Int,
        val completedMangaCount: Int,
        val totalReadDuration: Long,
    ) : StatsData

    data class Titles(
        val globalUpdateItemCount: Int,
        val startedMangaCount: Int,
        val localMangaCount: Int,
    ) : StatsData

    data class Chapters(
        val totalChapterCount: Int,
        val readChapterCount: Int,
        val downloadCount: Int,
    ) : StatsData

    data class Trackers(
        val trackedTitleCount: Int,
        val meanScore: Double,
        val trackerCount: Int,
    ) : StatsData
}
