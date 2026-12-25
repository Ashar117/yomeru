package eu.kanade.tachiyomi.data.backup.restore.restorers

import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import tachiyomi.source.local.LocalNovelSource
import tachiyomi.source.local.LocalSource

class MangaRestorerTest {

    private fun isSafe(source: Long, url: String, chapter: String = "Book/1.epub") =
        MangaRestorer.isSafe(BackupManga(source, url, chapters = listOf(BackupChapter(chapter, "1"))))

    @Test
    fun `a local book from a backup can't be another folder`() {
        for (source in listOf(LocalSource.ID, LocalNovelSource.ID)) {
            listOf("", "/", ".", "..", "a/..", "../databases", "a/../../b").forEach {
                assertEquals(false, isSafe(source, it), it)
            }
            listOf("Book", "/novels/Book/", "What.. next", "...", "C# in Depth").forEach {
                assertEquals(true, isSafe(source, it), it)
            }
            assertEquals(false, isSafe(source, "Book", "Book/../../shared_prefs/x.xml"))
            assertEquals(true, isSafe(source, "Book", "Book/OEBPS/../Text/1.html"))
        }
        assertEquals(true, isSafe(LocalNovelSource.ID, "Book", "Book/1.epub#../../Text/1.html"))
        assertEquals(false, isSafe(LocalSource.ID, "Book", "Book#/../../x"))
        assertEquals(true, isSafe(5, "/../novel", "../chapter"))
    }
}
