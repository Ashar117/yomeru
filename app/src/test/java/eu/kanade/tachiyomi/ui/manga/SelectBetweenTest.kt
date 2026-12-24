package eu.kanade.tachiyomi.ui.manga

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SelectBetweenTest {

    private fun drag(before: Set<Long>, from: Long, to: Long, selected: Boolean = true) =
        selectBetween(ids = (1L..9L).toList(), before, from, to, selected)

    @Test
    fun `everything up to the finger is selected and earlier picks stay`() {
        assertEquals(setOf(1L, 4L, 5L, 6L), drag(before = setOf(1L), from = 4L, to = 6L))
    }

    @Test
    fun `moving back past the start frees what the finger left`() {
        assertEquals(setOf(1L, 3L, 4L), drag(before = setOf(1L), from = 4L, to = 3L))
    }

    @Test
    fun `starting on a selected chapter unselects`() {
        assertEquals(setOf(2L, 6L), drag(before = setOf(2L, 3L, 4L, 5L, 6L), from = 5L, to = 3L, selected = false))
    }

    @Test
    fun `a chapter that left the list changes nothing`() {
        assertEquals(setOf(1L), drag(before = setOf(1L), from = 4L, to = 99L))
    }
}
