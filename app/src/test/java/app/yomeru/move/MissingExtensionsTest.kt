package app.yomeru.move

import eu.kanade.tachiyomi.extension.model.Extension
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MissingExtensionsTest {

    private fun extension(vararg ids: Long) = mockk<Extension.Available> {
        every { sources } returns ids.map { Extension.Available.Source(it, "en", "Source $it", "") }
    }

    @Test
    fun `every missing source is offered once, whatever else its extension has`() {
        val several = extension(1, 2, 3)
        val sameAgain = extension(2)
        val other = extension(4)
        val notInTheLibrary = extension(5)
        assertEquals(
            listOf(several, other),
            extensionsFor(setOf(1, 2, 4, 99), listOf(several, sameAgain, other, notInTheLibrary)),
        )
        assertEquals(emptyList<Extension.Available>(), extensionsFor(emptySet(), listOf(several)))
    }
}
