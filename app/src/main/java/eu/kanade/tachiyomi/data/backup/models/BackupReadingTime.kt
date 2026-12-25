package eu.kanade.tachiyomi.data.backup.models

import eu.kanade.tachiyomi.util.lang.toLocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@Serializable
data class BackupReadingTime(
    @ProtoNumber(1) val day: Long,
    @ProtoNumber(2) val timeRead: Long,
)

/**
 * Backups from before 1.1.3 only know the time per chapter, so all of it counts on the day the chapter was last read.
 * With [since] it is only what isn't in there yet.
 */
fun BackupManga.readingTimeFromHistory(since: BackupManga? = null): List<BackupReadingTime> {
    val before = since?.history.orEmpty().associate { it.url to it.readDuration }
    return history
        .filter { it.lastRead > 0 }
        .groupBy({ it.lastRead.toLocalDate().toEpochDays() }) {
            (it.readDuration - (before[it.url] ?: 0)).coerceAtLeast(0)
        }
        .map { (day, times) -> BackupReadingTime(day, times.sum()) }
}
