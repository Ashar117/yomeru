package app.yomeru.pdf

import app.yomeru.cloud.BookSync.Stamp
import app.yomeru.cloud.FolderEntry
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore

class ImportFolderTest {

    private fun file(size: Long) = FolderEntry("", mockk(), isFolder = false, stamp = Stamp(size, modified = 1))

    @Test
    fun `only books are taken, and one that has changed is new again`() {
        val before = booksIn(
            mapOf("import/a.EPUB" to file(1), "import/Series/b.pdf" to file(1), "import/Series/cover.jpg" to file(1)),
        )
        assertEquals(2, before.size)
        val after = booksIn(
            mapOf("import/a.EPUB" to file(1), "import/Series/b.pdf" to file(2), "import/c.azw3" to file(1)),
        )
        assertEquals(listOf("import/Series/b.pdf 2 1", "import/c.azw3 1 1"), (after - before.keys).keys.toList())
    }

    @Test
    fun `of the same book in several formats only the best one is taken`() {
        val names = listOf("1.mobi", "1.EPUB", "1.pdf", "2.pdf", "2.azw3", "3.html")
        val books = booksIn(names.associateWith { file(1) })
        assertEquals(listOf("1.EPUB", "2.azw3", "3.html"), books.keys.map { it.substringBefore(' ') })
    }

    @Test
    fun `a book that crashes the app gets a second try and no third one, and the rest still comes`() {
        val store = InMemoryPreferenceStore()
        val folder = setOf("done", "crashes", "waits")
        repeat(2) {
            val app = Tries(store)
            assertEquals(setOf("crashes", "waits"), app.next(folder) - "done")
            app.begin(listOf("done"))
            app.done(listOf("done"))
            app.begin(listOf("crashes"))
        }
        val app = Tries(store)
        assertEquals(setOf("waits"), app.next(folder))
        // Looking into it is no try, if the app survives that.
        app.begin(listOf("waits"))
        app.survived("waits")
        app.begin(listOf("waits"))
        assertEquals(setOf("waits"), Tries(store).next(folder))
    }
}
