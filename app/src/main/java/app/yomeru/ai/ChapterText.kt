package app.yomeru.ai

import android.content.Context
import eu.kanade.tachiyomi.data.download.ChapterContentReader
import eu.kanade.tachiyomi.source.model.Page
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.model.StubSource
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.source.local.isLocal
import tachiyomi.source.local.isLocalNovel
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** Gets the text of novels, from this phone or from the internet. */
class ChapterText(context: Context) {

    private val sourceManager: SourceManager = Injekt.get()
    private val contentReader = ChapterContentReader(context, Injekt.get())

    /** As the source has it, or null if it isn't on this phone and [mayLoad] is false. */
    suspend fun load(manga: Manga, chapter: Chapter, mayLoad: Boolean): String? {
        val source = sourceManager.getOrStub(manga.source)
        if (source.isLocal() || manga.isLocalNovel()) return source.fetchPageText(Page(0, chapter.url))
        return contentReader.readDownloadedContent(manga, chapter, source)?.ifBlank { null }
            ?: when {
                !mayLoad -> null
                source is StubSource -> throw ToolError(
                    "This chapter isn't downloaded, and the extension its book comes from isn't installed.",
                )
                else -> source.fetchPageText(Page(0, chapter.url, chapter.url))
            }
    }
}
