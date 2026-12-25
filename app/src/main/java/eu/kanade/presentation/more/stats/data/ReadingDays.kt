package eu.kanade.presentation.more.stats.data

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

enum class StatsPeriod {
    WEEK,
    MONTH,
    YEAR,
    ;

    /** The first day of every bar in the chart. */
    fun starts(today: LocalDate): List<LocalDate> = when (this) {
        WEEK -> List(7) { today.minus(6 - it, DateTimeUnit.DAY) }
        MONTH -> List(30) { today.minus(29 - it, DateTimeUnit.DAY) }
        YEAR -> List(12) { LocalDate(today.year, today.month, 1).minus(11 - it, DateTimeUnit.MONTH) }
    }
}

/** The milliseconds of reading by epoch day, seen from [today]. */
data class ReadingDays(private val times: Map<Long, Long>, private val today: LocalDate) {

    private val lastDay = today.toEpochDays()

    /** So many days in a row. Not having read yet today doesn't break it. */
    val streak: Int
        get() = generateSequence(if (lastDay in times) lastDay else lastDay - 1) { it - 1 }
            .takeWhile { it in times }
            .count()

    fun last(days: Int) = sum(lastDay - days + 1, lastDay)

    /** Every bar with its first day and its time. */
    fun bars(period: StatsPeriod): List<Pair<LocalDate, Long>> {
        val starts = period.starts(today)
        val ends = starts.drop(1).map { it.toEpochDays() - 1 } + lastDay
        return starts.zip(ends) { start, end -> start to sum(start.toEpochDays(), end) }
    }

    private fun sum(from: Long, to: Long) = (from..to).sumOf { times[it] ?: 0L }
}
