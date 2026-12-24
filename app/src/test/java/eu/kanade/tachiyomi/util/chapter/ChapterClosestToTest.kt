package eu.kanade.tachiyomi.util.chapter

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class ChapterClosestToTest {

    private fun book(vararg names: String) = names.mapIndexed { i, name ->
        Chapter.create().copy(id = i.toLong(), name = name, chapterNumber = i + 1.0)
    }

    @Test
    fun `finds the number in the name although a prologue shifts the positions`() {
        val book = book("Prologue", "Chapter 1", "Chapter 2: 3 Kings", "Chapter 3", "Chapter 13")

        book.closestTo(3)?.name shouldBe "Chapter 3"
        book.closestTo(1)?.name shouldBe "Chapter 1"
        book.reversed().closestTo(3)?.name shouldBe "Chapter 3"
    }

    @Test
    fun `reads other ways to write a chapter number`() {
        val book = book("Intro", "ch13", "Ch. 003 - Three", "4. The 13 Clans")

        book.closestTo(3)?.name shouldBe "Ch. 003 - Three"
        book.closestTo(13)?.name shouldBe "ch13"
        book.closestTo(4)?.name shouldBe "4. The 13 Clans"
    }

    @Test
    fun `is not misled by the volume number in front`() {
        val book = book("001 - One - Chapter 1", "001 - One - Chapter 2", "002 - Two - Chapter 3")

        book.closestTo(2)?.name shouldBe "001 - One - Chapter 2"
    }

    @Test
    fun `goes by position when no name has the number`() {
        val book = book("The Road", "The Inn", "The Sea")

        book.closestTo(2)?.name shouldBe "The Inn"
        book.closestTo(900)?.name shouldBe "The Sea"
        emptyList<Chapter>().closestTo(1) shouldBe null
    }
}
