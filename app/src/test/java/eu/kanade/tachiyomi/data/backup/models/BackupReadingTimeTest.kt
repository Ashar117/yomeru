package eu.kanade.tachiyomi.data.backup.models

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.serialization.protobuf.ProtoBuf
import org.junit.jupiter.api.Test

class BackupReadingTimeTest {

    private fun book(change: BackupManga.() -> Unit) = BackupManga(source = 5, url = "book").apply(change)

    private fun at(time: String) =
        LocalDateTime.parse(time).toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()

    private fun restored(book: BackupManga) = ProtoBuf.decodeFromByteArray(
        BackupManga.serializer(),
        ProtoBuf.encodeToByteArray(BackupManga.serializer(), book),
    )

    @Test
    fun `the reading time is part of a backup`() {
        val book = book { readingTime = listOf(BackupReadingTime(20_000, 60_000), BackupReadingTime(20_001, 1)) }
        restored(book).readingTime shouldBe book.readingTime
    }

    @Test
    fun `an old backup only has the time per chapter`() {
        val old = restored(
            book {
                history = listOf(
                    BackupHistory("1", at("1970-01-02T00:00"), 10),
                    BackupHistory("2", at("1970-01-02T23:59"), 20),
                    BackupHistory("3", at("1970-01-03T00:00"), 40),
                    // Removed from the history, so nobody knows when it was.
                    BackupHistory("4", 0, 80),
                )
            },
        )
        old.readingTime.shouldBeEmpty()
        old.readingTimeFromHistory() shouldBe listOf(BackupReadingTime(1, 30), BackupReadingTime(2, 40))
    }
}
