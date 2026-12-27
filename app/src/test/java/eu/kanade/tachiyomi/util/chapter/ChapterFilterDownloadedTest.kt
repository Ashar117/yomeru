package eu.kanade.tachiyomi.util.chapter

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.source.local.LocalNovelSource
import tachiyomi.source.local.LocalSource

class ChapterFilterDownloadedTest {

    @Test
    fun `chapters of the user's own books and comics are always there`() {
        val chapters = List(3) { Chapter.create().copy(id = it.toLong()) }

        listOf(LocalNovelSource.ID, LocalSource.ID).forEach { source ->
            chapters.filterDownloaded(Manga.create().copy(source = source)) shouldBe chapters
        }
    }
}
