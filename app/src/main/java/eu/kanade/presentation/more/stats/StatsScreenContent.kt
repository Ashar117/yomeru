package eu.kanade.presentation.more.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.LocalLibrary
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.more.stats.components.ReadingTimeChart
import eu.kanade.presentation.more.stats.components.StatsBookItem
import eu.kanade.presentation.more.stats.components.StatsItem
import eu.kanade.presentation.more.stats.components.StatsOverviewItem
import eu.kanade.presentation.more.stats.components.readingTimeText
import eu.kanade.presentation.more.stats.data.ReadingDays
import eu.kanade.presentation.more.stats.data.StatsData
import eu.kanade.presentation.more.stats.data.StatsPeriod
import eu.kanade.presentation.util.toDurationString
import tachiyomi.domain.history.model.BookProgress
import tachiyomi.domain.history.model.BookState
import tachiyomi.i18n.MR
import tachiyomi.i18n.novel.TDMR
import tachiyomi.presentation.core.components.SectionCard
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import java.util.Locale
import kotlin.time.DurationUnit
import kotlin.time.toDuration

@Composable
fun StatsScreenContent(
    state: StatsScreenState.Success,
    paddingValues: PaddingValues,
    onClickBooks: (BookState) -> Unit,
    onClickBook: (mangaId: Long) -> Unit,
) {
    var period by rememberSaveable { mutableStateOf(StatsPeriod.WEEK) }
    val mostRead = state.reading.mostRead[period].orEmpty()
    LazyColumn(
        contentPadding = paddingValues,
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        item {
            ReadingTimeSection(state.reading.days, period, onPeriodChange = { period = it })
        }
        if (mostRead.isNotEmpty()) {
            item {
                MostReadSection(mostRead, onClickBook)
            }
        }
        item {
            BooksSection(state.books, onClickBooks)
        }
        item {
            OverviewSection(state.overview)
        }
        item {
            TitlesStats(state.titles)
        }
        item {
            ChapterStats(state.chapters)
        }
        item {
            TrackerStats(state.trackers)
        }
    }
}

@Composable
private fun LazyItemScope.ReadingTimeSection(
    days: ReadingDays,
    period: StatsPeriod,
    onPeriodChange: (StatsPeriod) -> Unit,
) {
    SectionCard(TDMR.strings.stats_reading_time) {
        Row {
            StatsItem(
                readingTimeText(days.last(1)),
                stringResource(MR.strings.relative_time_today),
            )
            StatsItem(
                readingTimeText(days.last(7)),
                stringResource(TDMR.strings.stats_last_7_days),
            )
            StatsItem(
                readingTimeText(days.last(30)),
                stringResource(TDMR.strings.stats_last_30_days),
            )
        }
        val streak = days.streak
        if (streak > 0) {
            Text(
                text = pluralStringResource(TDMR.plurals.stats_streak, streak, streak),
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = MaterialTheme.padding.medium),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = MaterialTheme.padding.medium),
        ) {
            StatsPeriod.entries.forEach {
                SegmentedButton(
                    selected = it == period,
                    onClick = { onPeriodChange(it) },
                    shape = SegmentedButtonDefaults.itemShape(it.ordinal, StatsPeriod.entries.size),
                ) {
                    Text(
                        stringResource(
                            when (it) {
                                StatsPeriod.WEEK -> TDMR.strings.stats_week
                                StatsPeriod.MONTH -> TDMR.strings.stats_month
                                StatsPeriod.YEAR -> TDMR.strings.stats_year
                            },
                        ),
                    )
                }
            }
        }
        ReadingTimeChart(days, period)
    }
}

@Composable
private fun LazyItemScope.MostReadSection(
    books: List<BookProgress>,
    onClickBook: (mangaId: Long) -> Unit,
) {
    SectionCard(TDMR.strings.stats_most_read) {
        books.forEach { book ->
            StatsBookItem(
                book = book,
                details = readingTimeText(book.timeRead),
                onClick = { onClickBook(book.coverData.mangaId) },
                contentPadding = PaddingValues(vertical = MaterialTheme.padding.small),
            )
        }
    }
}

@Composable
private fun LazyItemScope.BooksSection(
    data: StatsData.Books,
    onClickBooks: (BookState) -> Unit,
) {
    SectionCard(TDMR.strings.stats_books) {
        Row {
            BookState.entries.forEach { state ->
                StatsItem(
                    (data.counts[state] ?: 0L).toString(),
                    stringResource(state.titleRes),
                    onClick = { onClickBooks(state) },
                )
            }
        }
    }
}

val BookState.titleRes: StringResource
    get() = when (this) {
        BookState.READING -> MR.strings.reading
        BookState.FINISHED -> TDMR.strings.stats_finished
        BookState.SET_ASIDE -> TDMR.strings.stats_set_aside
        BookState.NEVER_OPENED -> TDMR.strings.stats_never_opened
    }

@Composable
private fun LazyItemScope.OverviewSection(
    data: StatsData.Overview,
) {
    val none = stringResource(MR.strings.none)
    val context = LocalContext.current
    val readDurationString = remember(data.totalReadDuration) {
        data.totalReadDuration
            .toDuration(DurationUnit.MILLISECONDS)
            .toDurationString(context, fallback = none)
    }
    SectionCard(MR.strings.label_overview_section) {
        Row(
            modifier = Modifier.height(IntrinsicSize.Min),
        ) {
            StatsOverviewItem(
                title = data.libraryMangaCount.toString(),
                subtitle = stringResource(MR.strings.in_library),
                icon = Icons.Outlined.CollectionsBookmark,
            )
            StatsOverviewItem(
                title = readDurationString,
                subtitle = stringResource(MR.strings.label_read_duration),
                icon = Icons.Outlined.Schedule,
            )
            StatsOverviewItem(
                title = data.completedMangaCount.toString(),
                subtitle = stringResource(MR.strings.label_completed_titles),
                icon = Icons.Outlined.LocalLibrary,
            )
        }
    }
}

@Composable
private fun LazyItemScope.TitlesStats(
    data: StatsData.Titles,
) {
    SectionCard(MR.strings.label_titles_section) {
        Row {
            StatsItem(
                data.globalUpdateItemCount.toString(),
                stringResource(MR.strings.label_titles_in_global_update),
            )
            StatsItem(
                data.startedMangaCount.toString(),
                stringResource(MR.strings.label_started),
            )
            StatsItem(
                data.localMangaCount.toString(),
                stringResource(MR.strings.label_local),
            )
        }
    }
}

@Composable
private fun LazyItemScope.ChapterStats(
    data: StatsData.Chapters,
) {
    SectionCard(MR.strings.chapters) {
        Row {
            StatsItem(
                data.totalChapterCount.toString(),
                stringResource(MR.strings.label_total_chapters),
            )
            StatsItem(
                data.readChapterCount.toString(),
                stringResource(MR.strings.label_read_chapters),
            )
            StatsItem(
                data.downloadCount.toString(),
                stringResource(MR.strings.label_downloaded),
            )
        }
    }
}

@Composable
private fun LazyItemScope.TrackerStats(
    data: StatsData.Trackers,
) {
    val notApplicable = stringResource(MR.strings.not_applicable)
    val meanScoreStr = remember(data.trackedTitleCount, data.meanScore) {
        if (data.trackedTitleCount > 0 && !data.meanScore.isNaN()) {
            // All other numbers are localized in English
            "%.2f ★".format(Locale.ENGLISH, data.meanScore)
        } else {
            notApplicable
        }
    }
    SectionCard(MR.strings.label_tracker_section) {
        Row {
            StatsItem(
                data.trackedTitleCount.toString(),
                stringResource(MR.strings.label_tracked_titles),
            )
            StatsItem(
                meanScoreStr,
                stringResource(MR.strings.label_mean_score),
            )
            StatsItem(
                data.trackerCount.toString(),
                stringResource(MR.strings.label_used),
            )
        }
    }
}
