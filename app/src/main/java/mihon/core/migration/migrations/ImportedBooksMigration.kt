package mihon.core.migration.migrations

import kotlinx.coroutines.flow.first
import mihon.core.migration.Migration
import mihon.core.migration.MigrationContext
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.source.local.LocalNovelSource

/** Books imported before 1.0.2 list their last chapter first, and all their chapters as updates. */
class ImportedBooksMigration : Migration {
    override val version: Float = 27f

    override suspend fun invoke(migrationContext: MigrationContext): Boolean = withIOContext {
        val mangaRepository = migrationContext.get<MangaRepository>() ?: return@withIOContext false
        val chapterRepository = migrationContext.get<ChapterRepository>() ?: return@withIOContext false
        mangaRepository.updateAll(
            mangaRepository.getFavoritesBySourceId(LocalNovelSource.ID).first().map { book ->
                val chapters = chapterRepository.getChapterByMangaId(book.id)
                MangaUpdate(
                    id = book.id,
                    chapterFlags = book.chapterFlags or Manga.CHAPTER_SORT_ASC,
                    dateAdded = maxOf(book.dateAdded, chapters.maxOfOrNull { it.dateFetch } ?: 0),
                )
            },
        )
    }
}
