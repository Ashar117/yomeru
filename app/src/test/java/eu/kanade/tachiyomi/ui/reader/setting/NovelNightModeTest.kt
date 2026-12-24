package eu.kanade.tachiyomi.ui.reader.setting

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore

class NovelNightModeTest {

    private val preferences = ReaderPreferences(InMemoryPreferenceStore())

    private fun toggle(appIsDark: Boolean = false): String {
        preferences.toggleNovelNightMode { it == "dark" || it == "black" || (it == "app" && appIsDark) }
        return preferences.novelTheme.get()
    }

    @Test
    fun `changes back to the themes that were in use`() {
        assertEquals("dark", toggle())
        assertEquals("app", toggle())
        preferences.novelTheme.set("sepia")
        assertEquals("dark", toggle())
        preferences.novelTheme.set("black")
        assertEquals("sepia", toggle())
        assertEquals("black", toggle())
    }

    @Test
    fun `lights up a page that is dark because the app is`() {
        assertEquals("light", toggle(appIsDark = true))
        assertEquals("app", toggle(appIsDark = true))
    }
}
