package eu.kanade.presentation.more.stats.components

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.more.stats.data.ReadingDays
import eu.kanade.presentation.more.stats.data.StatsPeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import tachiyomi.i18n.novel.TDMR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds

/** One bar is always selected, and its time is written above the chart. */
@Composable
fun ReadingTimeChart(
    days: ReadingDays,
    period: StatsPeriod,
) {
    val bars = remember(days, period) { days.bars(period) }
    val longest = bars.maxOf { (_, time) -> time }
    var selected by remember(period) { mutableIntStateOf(bars.lastIndex) }
    val dateFlags = when (period) {
        StatsPeriod.WEEK -> DateUtils.FORMAT_SHOW_WEEKDAY
        StatsPeriod.MONTH -> DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR
        StatsPeriod.YEAR -> DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_MONTH_DAY
    }
    val descriptions = bars.map { (date, time) ->
        stringResource(TDMR.strings.stats_bar, dateText(date, dateFlags), durationText(time))
    }

    Column {
        Text(
            text = descriptions[selected],
            modifier = Modifier.padding(bottom = MaterialTheme.padding.small),
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(
            modifier = Modifier.height(120.dp),
            horizontalArrangement = Arrangement.spacedBy(BarSpacing),
        ) {
            bars.forEachIndexed { index, (_, time) ->
                val isSelected = index == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(BarShape)
                        .background(
                            if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                        )
                        .selectable(selected = isSelected, onClick = { selected = index })
                        .semantics { contentDescription = descriptions[index] },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    if (time > 0) {
                        Box(
                            modifier = Modifier
                                .widthIn(max = 24.dp)
                                .fillMaxWidth()
                                .heightIn(min = 2.dp)
                                .fillMaxHeight(time.toFloat() / longest)
                                .background(MaterialTheme.colorScheme.primary, BarShape),
                        )
                    }
                }
            }
        }
        HorizontalDivider()

        // A label below every bar only fits for a week.
        val step = when (period) {
            StatsPeriod.WEEK -> 1
            StatsPeriod.MONTH -> 7
            StatsPeriod.YEAR -> 3
        }
        Row(
            modifier = Modifier
                .padding(top = MaterialTheme.padding.extraSmall)
                // Every bar already says its date.
                .clearAndSetSemantics { },
            horizontalArrangement = Arrangement.spacedBy(BarSpacing),
        ) {
            bars.forEachIndexed { index, (date, _) ->
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    if (index % step == step / 2) {
                        Text(
                            text = dateText(date, dateFlags or DateUtils.FORMAT_NO_YEAR or DateUtils.FORMAT_ABBREV_ALL),
                            modifier = Modifier.wrapContentWidth(unbounded = true),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

private val BarSpacing = 2.dp
private val BarShape = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)

@Composable
private fun dateText(date: LocalDate, flags: Int): String {
    val start = date.atStartOfDayIn(TimeZone.currentSystemDefault())
    return DateUtils.formatDateTime(LocalContext.current, start.toEpochMilliseconds(), flags)
}

/** "2 hours, 5 minutes" */
private fun durationText(time: Long): String = time.milliseconds.toComponents { hours, minutes, _, _ ->
    MeasureFormat.getInstance(Locale.getDefault(), MeasureFormat.FormatWidth.WIDE).formatMeasures(
        *listOfNotNull(
            Measure(hours, MeasureUnit.HOUR).takeIf { hours > 0 },
            Measure(minutes, MeasureUnit.MINUTE),
        ).toTypedArray(),
    )
}
