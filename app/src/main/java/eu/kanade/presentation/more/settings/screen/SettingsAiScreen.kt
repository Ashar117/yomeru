package eu.kanade.presentation.more.settings.screen

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.yomeru.ai.AiAccess
import app.yomeru.ai.AiAccessService
import app.yomeru.ai.Change
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.util.relativeTimeSpanString
import eu.kanade.tachiyomi.util.system.copyToClipboard
import eu.kanade.tachiyomi.util.system.openInBrowser
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.i18n.MR
import tachiyomi.i18n.novel.TDMR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

object SettingsAiScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = TDMR.strings.ai_access

    @Composable
    override fun Content() {
        // A computer only gets the link while somebody looks at this page.
        val setup = remember { Injekt.get<AiAccess>().computerSetup }
        DisposableEffect(setup) {
            setup.open()
            onDispose { setup.close() }
        }
        super.Content()
    }

    @Composable
    override fun getPreferences(): List<Preference> {
        val ai = remember { Injekt.get<AiAccess>() }
        val isOn by ai.preferences.isOn.collectAsState()
        return listOf(getSwitch(ai)) +
            (if (isOn) listOf(getComputerGroup(ai), getAnywhereGroup(ai), getLinkGroup(ai)) else emptyList()) +
            listOfNotNull(getChangesGroup(ai))
    }

    @Composable
    private fun getSwitch(ai: AiAccess): Preference.PreferenceItem.SwitchPreference {
        val context = LocalContext.current
        return Preference.PreferenceItem.SwitchPreference(
            preference = ai.preferences.isOn,
            title = stringResource(TDMR.strings.ai_access),
            subtitle = stringResource(TDMR.strings.ai_access_summary),
            onValueChanged = { turnOn ->
                if (turnOn && ai.preferences.phoneKey.get().isEmpty()) ai.newLink()
                if (turnOn) AiAccessService.start(context) else AiAccessService.stop(context)
                true
            },
        )
    }

    @Composable
    private fun getComputerGroup(ai: AiAccess): Preference.PreferenceGroup {
        val address by ai.wifiAddress.collectAsState()
        val lastAsked by ai.preferences.lastAsked.collectAsState()
        val title = stringResource(TDMR.strings.ai_computer)
        return Preference.PreferenceGroup(
            title = title,
            preferenceItems = listOf(
                address?.let { Preference.PreferenceItem.CustomPreference(title) { ComputerSteps(ai, it) } }
                    ?: Preference.PreferenceItem.InfoPreference(stringResource(TDMR.strings.ai_no_wifi)),
                Preference.PreferenceItem.InfoPreference(
                    if (lastAsked == 0L) {
                        stringResource(TDMR.strings.ai_never_asked)
                    } else {
                        stringResource(TDMR.strings.ai_last_asked, relativeTimeSpanString(lastAsked))
                    },
                ),
            ),
        )
    }

    @Composable
    private fun ComputerSteps(ai: AiAccess, address: String) {
        val code by ai.computerSetup.code.collectAsState()
        Column(
            modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            Text(stringResource(TDMR.strings.ai_computer_open))
            SelectionContainer {
                Text(address, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleLarge)
            }
            Text(stringResource(TDMR.strings.ai_computer_code))
            code?.let {
                Text(
                    text = it.chunked(3).joinToString(" "),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.headlineMedium,
                )
            } ?: TextButton(onClick = ai.computerSetup::open) { Text(stringResource(TDMR.strings.ai_new_code)) }
            Text(stringResource(TDMR.strings.ai_computer_pick))
        }
    }

    @Composable
    private fun getAnywhereGroup(ai: AiAccess): Preference.PreferenceGroup {
        val context = LocalContext.current
        val phoneKey by ai.preferences.phoneKey.collectAsState()
        val relay by ai.preferences.relay.collectAsState()
        val relayState by ai.relayState.collectAsState()

        val link = AiAccess.relayUrl(relay).ifEmpty { null }?.let { it + AiAccess.path(phoneKey) }
        val address = Preference.PreferenceItem.EditTextPreference(
            preference = ai.preferences.relay,
            title = stringResource(TDMR.strings.ai_relay_address),
        )
        val items = if (link == null) {
            listOf(
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(TDMR.strings.ai_relay_get),
                    subtitle = stringResource(TDMR.strings.ai_relay_get_summary),
                    onClick = { context.openInBrowser(RELAY_HELP) },
                ),
                address,
            )
        } else {
            val state = when (relayState) {
                AiAccess.Relay.CONNECTING -> TDMR.strings.ai_relay_connecting
                AiAccess.Relay.CONNECTED -> TDMR.strings.ai_relay_connected
                AiAccess.Relay.FAILED -> TDMR.strings.ai_relay_failed
            }
            listOf(
                Preference.PreferenceItem.InfoPreference(stringResource(state)),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(TDMR.strings.ai_copy_link),
                    subtitle = link,
                    onClick = { copy(context, link) },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(TDMR.strings.ai_connector),
                    subtitle = stringResource(TDMR.strings.ai_connector_summary),
                    onClick = { context.openInBrowser(CONNECTORS) },
                ),
                address,
            )
        }
        return Preference.PreferenceGroup(title = stringResource(TDMR.strings.ai_anywhere), preferenceItems = items)
    }

    @Composable
    private fun getLinkGroup(ai: AiAccess): Preference.PreferenceGroup {
        val context = LocalContext.current
        val address by ai.wifiAddress.collectAsState()
        val phoneKey by ai.preferences.phoneKey.collectAsState()
        return Preference.PreferenceGroup(
            title = stringResource(TDMR.strings.ai_link),
            preferenceItems = listOfNotNull(
                address?.let { it + AiAccess.wifiPath(phoneKey) }?.let { link ->
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(TDMR.strings.ai_wifi),
                        subtitle = stringResource(TDMR.strings.ai_wifi_summary, link),
                        onClick = { copy(context, link) },
                    )
                },
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(TDMR.strings.ai_new_link),
                    subtitle = stringResource(TDMR.strings.ai_new_link_summary),
                    onClick = ai::newLink,
                ),
            ),
        )
    }

    private fun copy(context: Context, link: String) = context.copyToClipboard("Yomeru", link, isSecret = true)

    @Composable
    private fun getChangesGroup(ai: AiAccess): Preference.PreferenceGroup? {
        val scope = rememberCoroutineScope()
        val changes by ai.log.changes.collectAsState()
        var undoing by remember { mutableStateOf<Change?>(null) }

        undoing?.let { change ->
            AlertDialog(
                onDismissRequest = { undoing = null },
                title = { Text(stringResource(TDMR.strings.ai_undo_question)) },
                text = { Text(change.text) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            undoing = null
                            scope.launchIO { ai.undo(change) }
                        },
                    ) { Text(stringResource(MR.strings.action_undo)) }
                },
                dismissButton = {
                    TextButton(onClick = { undoing = null }) { Text(stringResource(MR.strings.action_cancel)) }
                },
            )
        }

        if (changes.isEmpty()) return null
        return Preference.PreferenceGroup(
            title = stringResource(TDMR.strings.ai_changes),
            preferenceItems = changes.map { change ->
                val state = if (change.isUndone) TDMR.strings.ai_undone else TDMR.strings.ai_undo
                Preference.PreferenceItem.TextPreference(
                    title = change.text,
                    subtitle = "${relativeTimeSpanString(change.time)} · ${stringResource(state)}",
                    onClick = { undoing = change.takeIf { !it.isUndone } },
                )
            },
        )
    }

    private const val RELAY_HELP = "https://github.com/Ashar117/yomeru#ai-access"
    private const val CONNECTORS = "https://claude.ai/customize/connectors"
}
