package tachiyomi.domain.history.model

import tachiyomi.domain.manga.model.MangaCover

data class BookProgress(
    val title: String,
    val coverData: MangaCover,
    val totalChapters: Long,
    val readChapters: Long,
    val lastRead: Long,
    val timeRead: Long,
)

enum class BookState {
    READING,
    FINISHED,

    /** Started, but not read for 30 days. */
    SET_ASIDE,
    NEVER_OPENED,
}
