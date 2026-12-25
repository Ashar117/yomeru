package eu.kanade.presentation.more.stats.data

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.junit.jupiter.api.Test
import tachiyomi.domain.history.model.HistoryUpdate
import java.util.Date
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class ReadingDaysTest {

    private val today = LocalDate(2026, 3, 1)

    private fun days(vararg times: Pair<String, Long>) =
        ReadingDays(times.associate { (day, time) -> LocalDate.parse(day).toEpochDays() to time }, today)

    private fun session(end: String, duration: Duration, zone: String = "America/New_York"): Map<String, Long> {
        val timeZone = TimeZone.of(zone)
        val readAt = Date(LocalDateTime.parse(end).toInstant(timeZone).toEpochMilliseconds())
        return HistoryUpdate(chapterId = 1, readAt = readAt, sessionReadDuration = duration.inWholeMilliseconds)
            .timeByDay(timeZone)
            .mapKeys { (day, _) -> LocalDate.fromEpochDays(day).toString() }
    }

    private fun minutes(vararg times: Pair<String, Int>) = times.associate { (day, time) -> day to time * 60_000L }

    @Test
    fun `a session past midnight belongs to both days`() {
        session("2026-01-10T21:30:00", 45.minutes) shouldBe minutes("2026-01-10" to 45)
        session("2026-01-11T00:20:00", 45.minutes) shouldBe minutes("2026-01-11" to 20, "2026-01-10" to 25)
        session("2026-01-11T00:00:00", 45.minutes) shouldBe minutes("2026-01-10" to 45)
        // This day only has 23 hours.
        session("2026-03-09T00:10:00", 24.hours) shouldBe
            minutes("2026-03-09" to 10, "2026-03-08" to 23 * 60, "2026-03-07" to 50)
    }

    @Test
    fun `opening a chapter and a changed clock are no reading time`() {
        session("2026-01-10T21:30:00", Duration.ZERO).keys.shouldBeEmpty()
        session("2026-01-10T21:30:00", (-5).minutes).keys.shouldBeEmpty()
        session("2026-01-10T21:30:00", 25.hours).keys.shouldBeEmpty()
    }

    @Test
    fun `a day without reading ends the streak, but not if it is today`() {
        days().streak shouldBe 0
        days("2026-03-01" to 1).streak shouldBe 1
        days("2026-02-27" to 1, "2026-02-28" to 1, "2026-03-01" to 1).streak shouldBe 3
        days("2026-02-27" to 1, "2026-02-28" to 1).streak shouldBe 2
        days("2026-02-26" to 1, "2026-02-28" to 1, "2026-03-01" to 1).streak shouldBe 2
        days("2026-02-26" to 1, "2026-02-27" to 1).streak shouldBe 0
    }

    @Test
    fun `the last days include today`() {
        val days = days(
            "2026-01-30" to 1,
            "2026-01-31" to 10,
            "2026-02-22" to 100,
            "2026-02-23" to 1_000,
            "2026-03-01" to 10_000,
        )
        days.last(1) shouldBe 10_000
        days.last(7) shouldBe 11_000
        days.last(30) shouldBe 11_110
    }

    @Test
    fun `the bars show 7 days, 30 days or 12 months`() {
        val days = days(
            "2025-03-31" to 1,
            "2025-04-01" to 10,
            "2026-01-30" to 100,
            "2026-01-31" to 1_000,
            "2026-02-28" to 10_000,
            "2026-03-01" to 100_000,
            // From a trip to a place where it was already tomorrow
            "2026-03-02" to 1_000_000,
        )
        days.bars(StatsPeriod.WEEK).map { it.second } shouldBe listOf<Long>(0, 0, 0, 0, 0, 10_000, 100_000)
        days.bars(StatsPeriod.WEEK).first().first shouldBe LocalDate(2026, 2, 23)

        val month = days.bars(StatsPeriod.MONTH)
        month.size shouldBe 30
        month.first() shouldBe (LocalDate(2026, 1, 31) to 1_000L)
        month.sumOf { it.second } shouldBe 111_000

        val year = days.bars(StatsPeriod.YEAR)
        year.map { it.first.toString().take(7) } shouldBe
            (4..12).map { "2025-%02d".format(it) } + listOf("2026-01", "2026-02", "2026-03")
        year.filter { it.second > 0 }.map { it.second } shouldBe listOf<Long>(10, 1_100, 10_000, 100_000)
    }
}
