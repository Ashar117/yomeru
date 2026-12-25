package tachiyomi.data.chapter

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.data.chapter.ChapterSanitizer.sanitize

class ChapterSanitizerTest {

    @Test
    fun `The title of the book goes away, but never the whole name`() {
        "The Lake - Chapter 1".sanitize("The Lake") shouldBe "Chapter 1"
        "The Lake ".sanitize("The Lake") shouldBe "The Lake"
    }
}
