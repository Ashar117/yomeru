package tachiyomi.source.local.metadata

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EpubReaderExtensionsTest {

    @Test
    fun `a cover from the web is told apart from a file in the book`() {
        // The path cleanup of EpubReader turns "://" into ":/", which still loads.
        listOf("https://host/cover.png", "HTTP:/host/cover.png", "content://app/cover").forEach {
            assertTrue(isWebAddress(it), it)
        }
        listOf("OEBPS/images/cover.png", "http-pictures/cover.png", "images/part 1: cover.png").forEach {
            assertFalse(isWebAddress(it), it)
        }
    }
}
