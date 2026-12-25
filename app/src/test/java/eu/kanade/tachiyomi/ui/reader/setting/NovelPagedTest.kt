package eu.kanade.tachiyomi.ui.reader.setting

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore

class NovelPagedTest {

    private val preferences = ReaderPreferences(InMemoryPreferenceStore())

    private fun state() = preferences.novelRenderingMode.get() to preferences.novelPagedMode.get()

    @Test
    fun `pages take the WebView along and scrolling gives it up again`() {
        preferences.setNovelPaged(true, keepRenderer = false)
        state() shouldBe ("webview" to true)
        preferences.setNovelPaged(false, keepRenderer = false)
        state() shouldBe ("default" to false)
    }

    @Test
    fun `an expert keeps the WebView for scrolling`() {
        preferences.setNovelPaged(true, keepRenderer = true)
        preferences.setNovelPaged(false, keepRenderer = true)
        state() shouldBe ("webview" to false)
    }

    @Test
    fun `choosing what is already chosen changes nothing`() {
        preferences.novelRenderingMode.set("webview")
        preferences.setNovelPaged(false, keepRenderer = false)
        state() shouldBe ("webview" to false)
    }

    @Test
    fun `pages also work if only the WebView was missing`() {
        preferences.novelPagedMode.set(true)
        preferences.setNovelPaged(true, keepRenderer = false)
        state() shouldBe ("webview" to true)
    }
}
