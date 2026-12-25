package app.yomeru.story

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.screen.SearchableSettings
import eu.kanade.tachiyomi.util.system.openInBrowser
import kotlinx.coroutines.CancellationException
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.i18n.novel.TDMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

object StorySettingsScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = TDMR.strings.story_so_far

    @Composable
    override fun getPreferences(): List<Preference> {
        val preferences = remember { StoryPreferences(Injekt.get()) }
        val ai by preferences.ai.collectAsState()
        val choice = Preference.PreferenceItem.ListPreference(
            preference = preferences.ai,
            entries = StoryAi.entries.associateWith {
                when (it) {
                    StoryAi.OFF -> stringResource(TDMR.strings.story_off)
                    StoryAi.GEMINI -> stringResource(TDMR.strings.story_gemini)
                    StoryAi.OWN -> stringResource(TDMR.strings.story_own)
                    else -> it.title
                }
            },
            title = stringResource(TDMR.strings.story_ai),
        )
        return listOf(Preference.PreferenceItem.InfoPreference(stringResource(TDMR.strings.story_info)), choice) +
            if (ai == StoryAi.OFF) emptyList() else getAccess(preferences, ai)
    }

    @Composable
    private fun getAccess(preferences: StoryPreferences, ai: StoryAi): List<Preference> {
        val context = LocalContext.current
        val key by remember(ai) { preferences.key(ai) }.collectAsState()
        val model by remember(ai) { preferences.model(ai) }.collectAsState()
        val address by preferences.address.collectAsState()
        val isOwn = ai == StoryAi.OWN
        return listOfNotNull(
            Preference.PreferenceItem.TextPreference(
                title = stringResource(TDMR.strings.story_get_key),
                subtitle = ai.keyPage.removePrefix("https://"),
                onClick = { context.openInBrowser(ai.keyPage) },
            ).takeIf { !isOwn },
            Preference.PreferenceItem.EditTextPreference(
                preference = preferences.address,
                title = stringResource(TDMR.strings.story_address),
                subtitle = address.ifBlank { "http://192.168.1.10:11434/v1" },
            ).takeIf { isOwn },
            Preference.PreferenceItem.EditTextPreference(
                preference = preferences.key(ai),
                title = stringResource(if (isOwn) TDMR.strings.story_key_if_any else TDMR.strings.story_key),
                subtitle = "•".repeat(key.length.coerceAtMost(12)).ifEmpty { null },
            ),
            Preference.PreferenceItem.EditTextPreference(
                preference = preferences.model(ai),
                title = stringResource(TDMR.strings.story_model),
                subtitle = model.ifBlank { ai.model },
                isExpert = !isOwn,
            ),
            getTest(preferences, ai),
            Preference.PreferenceItem.InfoPreference(stringResource(TDMR.strings.story_own_info)).takeIf { isOwn },
            Preference.PreferenceItem.InfoPreference(stringResource(TDMR.strings.story_privacy)),
        )
    }

    @Composable
    private fun getTest(preferences: StoryPreferences, ai: StoryAi): Preference.PreferenceItem.TextPreference {
        val scope = rememberCoroutineScope()
        val works = stringResource(TDMR.strings.story_works)
        val asking = stringResource(TDMR.strings.story_asking)
        var result by remember(ai) { mutableStateOf<String?>(null) }
        return Preference.PreferenceItem.TextPreference(
            title = stringResource(TDMR.strings.story_try),
            subtitle = result,
            enabled = preferences.isReady(ai),
            onClick = click@{
                if (result == asking) return@click
                result = asking
                scope.launchIO {
                    result = try {
                        StoryClient(preferences, Injekt.get(), ai).ask("Answer in one word.", "Are you there?")
                        works
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        e.message ?: e.toString()
                    }
                }
            },
        )
    }
}
