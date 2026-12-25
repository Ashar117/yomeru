package eu.kanade.tachiyomi.data.backup.create.creators

import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.Preference

class PreferenceBackupCreatorTest {

    @Test
    fun `keys and passwords are only in a backup that is meant to have them`() {
        val secrets = listOf(
            Preference.privateKey("track_token_1"),
            "translation_openai_api_key",
            "translation_custom_http_headers",
            "APIKEY",
            "Password",
            "server_pass",
            "session-cookie",
        )
        val settings = listOf("pref_theme_mode_key", "bypass_filter", "translation_custom_http_url", "passage_width")
        val store = InMemoryPreferenceStore()
        (secrets + settings + Preference.appStateKey("cloud_password")).forEach { store.getString(it, "").set("x") }

        fun keys(includePrivate: Boolean) =
            PreferenceBackupCreator(mockk(), store).createApp(includePrivate).map { it.key }.toSet()

        assertEquals(settings.toSet(), keys(includePrivate = false))
        assertEquals((secrets + settings).toSet(), keys(includePrivate = true))
    }
}
