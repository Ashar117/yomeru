package eu.kanade.tachiyomi.data.backup.restore.restorers

import eu.kanade.tachiyomi.data.backup.create.BackupCreateJob
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import eu.kanade.tachiyomi.data.backup.models.BooleanPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.IntPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.library.LibraryUpdateJob
import eu.kanade.tachiyomi.source.sourcePreferences
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore

/** A backup may come from a stranger. */
class PreferenceRestorerTest {

    private val store = InMemoryPreferenceStore()
    private val restorer = PreferenceRestorer(mockk(), mockk(), store)

    @BeforeEach
    fun mockJobs() {
        mockkObject(LibraryUpdateJob.Companion, BackupCreateJob.Companion)
        every { LibraryUpdateJob.setupTask(any(), any()) } just runs
        every { BackupCreateJob.setupTask(any(), any()) } just runs
        mockkStatic("eu.kanade.tachiyomi.source.ConfigurableSourceKt")
        every { sourcePreferences(any()) } returns mockk(relaxed = true)
    }

    @AfterEach
    fun unmockJobs() = unmockkAll()

    private fun restore(vararg keys: String, isSync: Boolean = false): Set<String> {
        val preferences = keys.map { BackupPreference(it, StringPreferenceValue("theirs")) }
        runBlocking { restorer.restoreApp(preferences, null, isSync) }
        return store.getAll().filterValues { it == "theirs" }.keys
    }

    @Test
    fun `a backup can't sign the phone in to another cloud or trust an extension`() {
        val evil = arrayOf("__APP_STATE_cloud_address", "__APP_STATE_trusted_extensions", "__APP_STATE_ai_access")
        assertEquals(setOf("theme", "__PRIVATE_track_token_1"), restore(*evil, "theme", "__PRIVATE_track_token_1"))
        assertEquals(setOf("theme", "__PRIVATE_track_token_1"), restore(*evil, isSync = true))
    }

    @Test
    fun `only the own cloud brings the AI link`() {
        assertEquals(emptySet<String>(), restore("__PRIVATE_ai_phone_key", "ai_relay"))
        assertEquals(
            setOf("__PRIVATE_ai_phone_key", "ai_relay"),
            restore("__PRIVATE_ai_phone_key", "ai_relay", isSync = true),
        )
    }

    @Test
    fun `a backup can't open the app lock`() {
        val open = listOf(
            BackupPreference("use_biometric_lock", BooleanPreferenceValue(false)),
            BackupPreference("lock_app_after", IntPreferenceValue(-1)),
        )
        store.getBoolean("use_biometric_lock", false).set(true)
        runBlocking { restorer.restoreApp(open, null, isSync = true) }
        assertEquals(mapOf("use_biometric_lock" to true), store.getAll())
    }

    @Test
    fun `the settings of a source are never those of the app`() {
        val names = listOf("source_1", "source_-5", "app.yomeru_preferences", "source_1/../../x")
        runBlocking { restorer.restoreSource(names.map { BackupSourcePreferences(it, emptyList()) }) }
        verify(exactly = 1) { sourcePreferences("source_1") }
        verify(exactly = 1) { sourcePreferences("source_-5") }
        verify(exactly = 2) { sourcePreferences(any()) }
    }
}
