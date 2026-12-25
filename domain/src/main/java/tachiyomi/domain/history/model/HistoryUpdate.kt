package tachiyomi.domain.history.model

import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import java.util.Date
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

data class HistoryUpdate(
    val chapterId: Long,
    val readAt: Date,
    val sessionReadDuration: Long,
) {
    /** The time of this session by epoch day, because one can read on past midnight. */
    fun timeByDay(timeZone: TimeZone = TimeZone.currentSystemDefault()): Map<Long, Long> = buildMap {
        // The clock was changed while reading, so nobody knows how long it was.
        if (sessionReadDuration !in 0..1.days.inWholeMilliseconds) return@buildMap
        val start = readAt.time - sessionReadDuration
        var end = readAt.time
        while (end > start) {
            val date = Instant.fromEpochMilliseconds(end - 1).toLocalDateTime(timeZone).date
            val from = maxOf(start, date.atStartOfDayIn(timeZone).toEpochMilliseconds())
            put(date.toEpochDays(), end - from)
            end = from
        }
    }
}
