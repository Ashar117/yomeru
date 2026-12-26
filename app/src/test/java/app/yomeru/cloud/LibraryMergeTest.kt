package app.yomeru.cloud

import eu.kanade.tachiyomi.data.backup.models.BackupChapter
import eu.kanade.tachiyomi.data.backup.models.BackupHistory
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupReadingTime
import eu.kanade.tachiyomi.ui.reader.quote.Quote
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.serialization.protobuf.ProtoBuf
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LibraryMergeTest {

    private fun book(
        change: BackupManga.() -> Unit = {
        },
    ) = BackupManga(source = 5, url = "book", title = "Book").apply(change)

    private fun chapter(url: String, read: Boolean = false, progress: Long = 0, bookmark: Boolean = false) =
        BackupChapter(url = url, name = url, read = read, lastPageRead = progress, bookmark = bookmark)

    private fun quote(id: String, content: String = id) = Quote(
        id = id,
        chapterName = "1",
        content = content,
        timestamp = 1,
    )

    private fun mergeChapters(base: BackupChapter?, here: BackupChapter?, theirs: BackupChapter): BackupChapter? =
        mergeEntry(
            book { chapters = listOfNotNull(base) },
            book { chapters = listOfNotNull(here) },
            book { chapters = listOf(theirs) },
        )!!.chapters.singleOrNull()

    /** The merged time of every day that changes here. */
    private fun mergeTimes(base: BackupManga?, here: BackupManga, theirs: BackupManga): Map<Long, Long> =
        mergeEntry(base, here, theirs)!!.readingTime.associate { it.day to it.timeRead }

    private fun read(vararg times: Pair<Long, Long>) =
        book { readingTime = times.map { (day, time) -> BackupReadingTime(day, time) } }

    @Test
    fun `a new chapter moves the others on the second phone too`() {
        fun list(vararg urls: String) = book {
            chapters = urls.mapIndexed { place, url -> chapter(url).apply { sourceOrder = place.toLong() } }
        }
        fun places(base: BackupManga?, here: BackupManga, theirs: BackupManga) =
            mergeEntry(base, here, theirs)!!.chapters.associate { it.url to it.sourceOrder }

        assertEquals(
            mapOf("3" to 0L, "2" to 1L, "1" to 2L),
            places(list("2", "1"), list("2", "1"), list("3", "2", "1")),
        )
        // This phone has looked for new chapters itself since and knows better.
        assertEquals(emptyMap<String, Long>(), places(list("1"), list("3", "2", "1"), list("2", "1")))
    }

    @Test
    fun `highlights are part of a backup`() {
        val book = book {
            quotes = listOf(Quote("id", "Chapter 1", "Text", 12, 3, 45), quote("without place"))
            quotesSource = "Local novels"
        }
        val bytes = ProtoBuf.encodeToByteArray(BackupManga.serializer(), book)
        val restored = ProtoBuf.decodeFromByteArray(BackupManga.serializer(), bytes)
        assertEquals(book.quotes, restored.quotes)
        assertEquals("Local novels", restored.quotesSource)
    }

    @Test
    fun `the side that changed something wins, and this phone if both did`() {
        val base = book {
            notes = "old"
            author = "old"
            artist = "old"
        }
        val here = book {
            notes = "here"
            author = "old"
            artist = "here"
        }
        val theirs = book {
            notes = "old"
            author = "theirs"
            artist = "theirs"
        }
        val merged = mergeEntry(base, here, theirs)!!
        assertEquals(listOf("here", "theirs", "here"), listOf(merged.notes, merged.author, merged.artist))
    }

    @Test
    fun `chapters can become read and unread again`() {
        val merged = mergeChapters(chapter("1"), chapter("1"), chapter("1", read = true, progress = 100))
        assertEquals(true to 100L, merged!!.read to merged.lastPageRead)
        val undone = mergeChapters(chapter("1", true, 100), chapter("1", true, 100), chapter("1"))
        assertEquals(false to 0L, undone!!.read to undone.lastPageRead)
        // Nothing new there, so there is nothing to write.
        assertNull(mergeChapters(chapter("1"), chapter("1", true, 100), chapter("1")))
    }

    @Test
    fun `reading on in the same chapter keeps the farther place`() {
        assertEquals(
            60,
            mergeChapters(
                chapter("1", progress = 10),
                chapter("1", progress = 30),
                chapter("1", progress = 60),
            )!!.lastPageRead,
        )
        assertNull(mergeChapters(chapter("1", progress = 10), chapter("1", progress = 60), chapter("1", progress = 30)))
        // Going back to the start on one phone only is a change like any other.
        assertEquals(
            0,
            mergeChapters(chapter("1", progress = 10), chapter("1", progress = 10), chapter("1"))!!.lastPageRead,
        )
    }

    @Test
    fun `new chapters come along, but not those the source took back here`() {
        assertEquals("1", mergeChapters(null, null, chapter("1", read = true))!!.url)
        assertNull(mergeChapters(chapter("1"), null, chapter("1", read = true)))
    }

    @Test
    fun `an entry leaves the library on both sides, and comes back if it is added again`() {
        val inLibrary = { book() }
        val removed = { book { favorite = false } }
        // Removed there: still in the file because something in it was read, or not in the file any more.
        assertEquals(false, mergeEntry(inLibrary(), inLibrary(), removed())!!.favorite)
        assertEquals(false, mergeEntry(inLibrary(), inLibrary(), null)!!.favorite)
        // Removed here: the row can still be in the database or not.
        assertEquals(false, mergeEntry(inLibrary(), removed(), inLibrary())!!.favorite)
        assertNull(mergeEntry(inLibrary(), null, inLibrary()))
        // Added there, now or again.
        assertEquals(true, mergeEntry(null, null, inLibrary())!!.favorite)
        assertEquals(true, mergeEntry(removed(), null, inLibrary())!!.favorite)
        assertEquals(true, mergeEntry(removed(), removed(), inLibrary())!!.favorite)
        // Only here.
        assertNull(mergeEntry(null, inLibrary(), null))
    }

    @Test
    fun `categories, highlights and other lists are merged one by one`() {
        val base = book {
            categories = listOf(1, 2)
            quotes = listOf(quote("kept"), quote("removed here"), quote("removed there"), quote("edited", "old"))
            memo = """{"kept":1,"theirs":1}""".encodeToByteArray()
            history = listOf(BackupHistory("1", 10))
        }
        val here = book {
            categories = listOf(1, 2, 3)
            quotes = listOf(quote("kept"), quote("removed there"), quote("edited", "old"), quote("new here"))
            memo = """{"kept":1,"theirs":1,"here":1}""".encodeToByteArray()
        }
        val theirs = book {
            categories = listOf(2, 4)
            quotes = listOf(quote("kept"), quote("removed here"), quote("edited", "new"), quote("new there"))
            memo = """{"kept":1,"theirs":2}""".encodeToByteArray()
            history = listOf(BackupHistory("1", 10), BackupHistory("2", 20))
        }
        val merged = mergeEntry(base, here, theirs)!!
        assertEquals(setOf(2L, 3L, 4L), merged.categories.toSet())
        assertEquals(listOf("kept", "new", "new here", "new there"), merged.quotes.map { it.content })
        assertEquals("""{"kept":1,"theirs":2,"here":1}""", merged.memo.decodeToString())
        // Clearing the history here stays done.
        assertEquals(listOf(BackupHistory("2", 20)), merged.history)
    }

    @Test
    fun `without a last sync nothing gets lost on either side`() {
        val here = book {
            notes = "here"
            categories = listOf(1)
            quotes = listOf(quote("here"))
            chapters = listOf(chapter("1", read = true, progress = 100), chapter("2"), chapter("3", progress = 20))
        }
        val theirs = book {
            author = "theirs"
            categories = listOf(2)
            quotes = listOf(quote("theirs"))
            chapters = listOf(chapter("1"), chapter("2", bookmark = true), chapter("3", progress = 50), chapter("4"))
        }
        val merged = mergeEntry(null, here, theirs)!!
        assertEquals("here" to "theirs", merged.notes to merged.author)
        assertEquals(listOf(1L, 2L), merged.categories)
        assertEquals(listOf("here", "theirs"), merged.quotes.map { it.id })
        assertEquals(listOf("2", "3", "4"), merged.chapters.map { it.url })
        assertEquals(true, merged.chapters[0].bookmark)
        assertEquals(50, merged.chapters[1].lastPageRead)
    }

    @Test
    fun `what both phones read on a day adds up`() {
        // Day 1 is as it was, day 2 was read on both, day 3 only here and day 4 only there.
        val merged = mergeTimes(
            base = read(1L to 10, 2L to 20),
            here = read(1L to 10, 2L to 25, 3L to 5),
            theirs = read(1L to 10, 2L to 40, 4L to 7),
        )
        assertEquals(mapOf(2L to 45L, 4L to 7L), merged)
        // A merge that was cut off comes again, but what is here already doesn't count twice.
        assertEquals(emptyMap<Long, Long>(), mergeTimes(read(1L to 10), read(1L to 30), read(1L to 30)))
        // Clearing the history here stays done, and clearing it there doesn't take anything away here.
        assertEquals(mapOf(1L to 5L), mergeTimes(read(1L to 10), read(), read(1L to 15)))
        assertEquals(emptyMap<Long, Long>(), mergeTimes(read(1L to 10), read(1L to 10), read()))
    }

    @Test
    fun `without a last sync the longer time of a day counts`() {
        assertEquals(
            mapOf(2L to 30L, 3L to 5L),
            mergeTimes(null, read(1L to 20, 2L to 20), read(1L to 10, 2L to 30, 3L to 5)),
        )
        assertEquals(1, mergeEntry(null, null, read(1L to 10))!!.readingTime.size)
    }

    @Test
    fun `the time of a phone that isn't up to date yet comes from its history`() {
        fun chapter(url: String, day: Int, time: Long): BackupHistory {
            val noon = LocalDateTime(1970, 1, 1 + day, 12, 0).toInstant(TimeZone.currentSystemDefault())
            return BackupHistory(url, noon.toEpochMilliseconds(), time)
        }
        val base = book { history = listOf(chapter("1", day = 1, time = 10), chapter("2", day = 2, time = 20)) }
        val here = { read(1L to 10, 2L to 20) }
        // Both phones took the old time from their history, so only the rest is new.
        assertEquals(mapOf(2L to 25L), mergeTimes(base, here(), read(1L to 10, 2L to 25)))
        // The other phone went on in the first chapter, and what was read before stays on its day.
        val theirs = book { history = listOf(chapter("1", day = 3, time = 14), chapter("2", day = 2, time = 20)) }
        assertEquals(mapOf(3L to 4L), mergeTimes(base, here(), theirs))
    }
}
