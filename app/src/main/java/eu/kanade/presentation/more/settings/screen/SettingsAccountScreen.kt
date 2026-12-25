package eu.kanade.presentation.more.settings.screen

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.yomeru.ai.AiAccess
import app.yomeru.ai.AiAccessService
import app.yomeru.ai.Change
import app.yomeru.cloud.CloudAccount
import app.yomeru.cloud.CloudSyncJob
import app.yomeru.cloud.WebDav
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.util.relativeTimeSpanString
import eu.kanade.tachiyomi.util.system.copyToClipboard
import eu.kanade.tachiyomi.util.system.isOnline
import eu.kanade.tachiyomi.util.system.openInBrowser
import eu.kanade.tachiyomi.util.system.toast
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.i18n.MR
import tachiyomi.i18n.novel.TDMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

object SettingsAccountScreen : SearchableSettings {

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = TDMR.strings.pref_category_account

    @Composable
    override fun getPreferences(): List<Preference> = listOfNotNull(
        getAccountGroup(),
        getAiGroup(),
        getAiChangesGroup(),
    )

    @Composable
    private fun getAccountGroup(): Preference.PreferenceGroup {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val cloud = remember { Injekt.get<CloudAccount>() }
        val storage by cloud.preferences.storage.collectAsState()
        val account by cloud.preferences.account.collectAsState()
        val address by cloud.preferences.address.collectAsState()
        val lastSync by cloud.preferences.lastSync.collectAsState()
        val lastError by cloud.preferences.lastError.collectAsState()
        val waiting by cloud.preferences.waiting.collectAsState()
        val progress by cloud.progress.collectAsState()
        var signingIn by rememberSaveable { mutableStateOf<String?>(null) }

        cloud.storages.find { it.id == signingIn }?.let {
            it.SignIn(
                onSignedIn = { account ->
                    signingIn = null
                    scope.launchIO { cloud.signIn(it, account) }
                },
                onDismiss = { signingIn = null },
            )
        }

        val current = cloud.storages.find { it.id == storage }
        val items = if (current == null) {
            listOf(Preference.PreferenceItem.InfoPreference(stringResource(TDMR.strings.cloud_info))) +
                cloud.storages.map {
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(it.title),
                        subtitle = stringResource(it.summary),
                        onClick = { signingIn = it.id },
                    )
                }
        } else {
            listOfNotNull(
                Preference.PreferenceItem.TextPreference(
                    title = account,
                    subtitle = listOfNotNull(
                        when {
                            progress != null -> stringResource(TDMR.strings.cloud_syncing, progress.orEmpty()).trim()
                            else -> stringResource(TDMR.strings.cloud_last_sync, relativeTimeSpanString(lastSync))
                        },
                        lastError.takeIf { it.isNotEmpty() && progress == null },
                        stringResource(TDMR.strings.cloud_waiting, waiting).takeIf { waiting > 0 && progress == null },
                    ).joinToString("\n"),
                ),
                Preference.PreferenceItem.InfoPreference(stringResource(TDMR.strings.cloud_webdav_http))
                    .takeIf { current is WebDav && address.startsWith("http://", ignoreCase = true) },
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(TDMR.strings.cloud_sync_now),
                    subtitle = stringResource(TDMR.strings.cloud_sync_now_summary),
                    onClick = {
                        if (context.isOnline()) {
                            scope.launchIO { CloudSyncJob.start(context, isManual = true) }
                        } else {
                            context.toast(MR.strings.exception_offline)
                        }
                    },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(TDMR.strings.cloud_sign_in_again),
                    onClick = {
                        // The sync that runs must not get the new password halfway.
                        CloudSyncJob.stop(context)
                        signingIn = current.id
                    },
                ).takeIf { lastError.isNotEmpty() },
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(MR.strings.logout),
                    subtitle = stringResource(TDMR.strings.cloud_sign_out_summary),
                    onClick = { scope.launchIO { cloud.signOut() } },
                ),
            )
        }
        return Preference.PreferenceGroup(title = stringResource(TDMR.strings.cloud_account), preferenceItems = items)
    }

    @Composable
    private fun getAiGroup(): Preference.PreferenceGroup {
        val context = LocalContext.current
        val ai = remember { Injekt.get<AiAccess>() }
        val isOn by ai.preferences.isOn.collectAsState()
        val phoneKey by ai.preferences.phoneKey.collectAsState()
        val relay by ai.preferences.relay.collectAsState()
        val relayState by ai.relayState.collectAsState()
        val wifiAddress by ai.wifiAddress.collectAsState()

        val switch = Preference.PreferenceItem.SwitchPreference(
            preference = ai.preferences.isOn,
            title = stringResource(TDMR.strings.ai_access),
            subtitle = stringResource(TDMR.strings.ai_access_summary),
            onValueChanged = { turnOn ->
                if (turnOn && phoneKey.isEmpty()) ai.newLink()
                if (turnOn) AiAccessService.start(context) else AiAccessService.stop(context)
                true
            },
        )
        val path = remember(phoneKey) { AiAccess.path(phoneKey) }
        val wifiLink = wifiAddress?.let { it + path }
        val relayLink = AiAccess.relayUrl(relay).ifEmpty { null }?.let { it + path }
        fun copy(link: String) = context.copyToClipboard("Yomeru", link, isSecret = true)

        val items = if (!isOn) {
            listOf(switch)
        } else {
            listOf(
                switch,
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(TDMR.strings.ai_wifi),
                    subtitle = wifiLink?.let { stringResource(TDMR.strings.ai_wifi_summary, it) }
                        ?: stringResource(TDMR.strings.ai_no_wifi),
                    onClick = { wifiLink?.let(::copy) },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(TDMR.strings.ai_anywhere),
                    subtitle = if (relayLink == null) {
                        stringResource(TDMR.strings.ai_anywhere_setup)
                    } else {
                        val state = when (relayState) {
                            AiAccess.Relay.CONNECTING -> TDMR.strings.ai_relay_connecting
                            AiAccess.Relay.CONNECTED -> TDMR.strings.ai_relay_connected
                            AiAccess.Relay.FAILED -> TDMR.strings.ai_relay_failed
                        }
                        stringResource(TDMR.strings.ai_anywhere_summary, relayLink, stringResource(state))
                    },
                    onClick = { if (relayLink == null) context.openInBrowser(RELAY_HELP) else copy(relayLink) },
                ),
                Preference.PreferenceItem.EditTextPreference(
                    preference = ai.preferences.relay,
                    title = stringResource(TDMR.strings.ai_relay_address),
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(TDMR.strings.ai_new_link),
                    subtitle = stringResource(TDMR.strings.ai_new_link_summary),
                    onClick = ai::newLink,
                ),
            )
        }
        return Preference.PreferenceGroup(title = stringResource(TDMR.strings.ai_access), preferenceItems = items)
    }

    @Composable
    private fun getAiChangesGroup(): Preference.PreferenceGroup? {
        val scope = rememberCoroutineScope()
        val ai = remember { Injekt.get<AiAccess>() }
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
}
