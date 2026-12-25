package app.yomeru.cloud

import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import kotlinx.serialization.json.JsonObject
import tachiyomi.data.MemoColumnAdapter
import tachiyomi.source.local.LocalNovelSource
import tachiyomi.source.local.LocalSource

/** Takes what the other phone changed since [base], unless this phone changed the same thing. */
internal fun <T> pick(base: T, here: T, theirs: T): T = if (here == base) theirs else here

/** Decides for every key on its own, so what one side added is there and what it removed is gone. */
internal fun <K, V : Any> pickByKey(base: Map<K, V>, here: Map<K, V>, theirs: Map<K, V>): Map<K, V> =
    (here.keys + theirs.keys).mapNotNull { key -> pick(base[key], here[key], theirs[key])?.let { key to it } }.toMap()

/**
 * What an entry on this phone has to become, or null if it stays as it is.
 *
 * [base] is the entry after the last sync, null in the first one. [here] is null if this phone doesn't know the entry,
 * and [theirs] if the other phone's file has nothing on it. All three have to number the categories the same way. The
 * result holds only the chapters, the history and the tracking that need a change.
 */
internal fun mergeEntry(base: BackupManga?, here: BackupManga?, theirs: BackupManga?): BackupManga? {
    val old = base ?: BackupManga(source = 0, url = "", favorite = false)
    if (here == null) {
        // It was deleted here, unless it is new or was put into the library there since.
        return theirs?.takeIf { base == null || (it.favorite && !old.favorite) }
    }
    if (theirs == null) {
        // Files leave out what is neither in the library nor read, so it was removed there.
        if (!here.favorite || !old.favorite) return null
        return here.apply {
            favorite = false
            chapters = emptyList()
            history = emptyList()
            tracking = emptyList()
        }
    }

    val oldChapters = old.chapters.associateBy { it.url }
    val ownChapters = here.chapters.associateBy { it.url }
    return here.apply {
        favorite = pick(old.favorite, favorite, theirs.favorite)
        title = pick(old.title, title, theirs.title)
        alternativeTitles = pick(old.alternativeTitles, alternativeTitles, theirs.alternativeTitles)
        artist = pick(old.artist, artist, theirs.artist)
        author = pick(old.author, author, theirs.author)
        description = pick(old.description, description, theirs.description)
        genre = pick(old.genre, genre, theirs.genre)
        status = pick(old.status, status, theirs.status)
        notes = pick(old.notes, notes, theirs.notes)
        dateAdded = pick(old.dateAdded, dateAdded, theirs.dateAdded)
        chapterFlags = pick(old.chapterFlags, chapterFlags, theirs.chapterFlags)
        viewer_flags = pick(old.viewer_flags ?: 0, viewer_flags ?: 0, theirs.viewer_flags ?: 0)
        updateStrategy = pick(old.updateStrategy, updateStrategy, theirs.updateStrategy)
        // Covers of imported books are files on the phone, and every phone has its own.
        if (thumbnailUrl == null || (source != LocalSource.ID && source != LocalNovelSource.ID)) {
            thumbnailUrl = pick(old.thumbnailUrl, thumbnailUrl, theirs.thumbnailUrl)
        }
        memo = MemoColumnAdapter.encode(
            JsonObject(
                pickByKey(
                    MemoColumnAdapter.decode(old.memo),
                    MemoColumnAdapter.decode(memo),
                    MemoColumnAdapter.decode(theirs.memo),
                ),
            ),
        )
        initialized = initialized || theirs.initialized
        version = maxOf(version, theirs.version)
        categories = pickAll(old.categories, categories, theirs.categories)
        quotes = pickByKey(
            old.quotes.associateBy { it.id },
            quotes.associateBy { it.id },
            theirs.quotes.associateBy { it.id },
        ).values.toList()
        quotesSource = quotesSource.ifEmpty { theirs.quotesSource }
        chapters = theirs.chapters.mapNotNull { mergeChapter(oldChapters[it.url], ownChapters[it.url], it) }
        // shortcut: these only grow, so history cleared on one phone stays on the other until it is cleared there too
        history = theirs.history - old.history.toSet()
        tracking = theirs.tracking - old.tracking.toSet()
        excludedScanlators = theirs.excludedScanlators - old.excludedScanlators.toSet()
    }
}

internal fun <T : Any> pickAll(base: List<T>, here: List<T>, theirs: List<T>): List<T> =
    pickByKey(base.associateWith { it }, here.associateWith { it }, theirs.associateWith { it }).keys.toList()

private fun mergeChapter(base: BackupChapter?, here: BackupChapter?, theirs: BackupChapter): BackupChapter? {
    // If both phones had it once, the source took it back here.
    if (here == null) return theirs.takeIf { base == null }
    val progress = listOf(base?.lastPageRead ?: 0, here.lastPageRead, theirs.lastPageRead)
    val read = pick(base?.read ?: false, here.read, theirs.read)
    val bookmark = pick(base?.bookmark ?: false, here.bookmark, theirs.bookmark)
    val lastPageRead = when {
        // Both read on in the same chapter.
        progress.distinct().size == 3 -> maxOf(here.lastPageRead, theirs.lastPageRead)
        else -> pick(progress[0], progress[1], progress[2])
    }
    if (read == here.read && bookmark == here.bookmark && lastPageRead == here.lastPageRead) return null
    return here.apply {
        this.read = read
        this.bookmark = bookmark
        this.lastPageRead = lastPageRead
        version = maxOf(version, theirs.version)
    }
}
