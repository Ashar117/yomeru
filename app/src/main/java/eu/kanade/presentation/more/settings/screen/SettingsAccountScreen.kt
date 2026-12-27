package eu.kanade.presentation.more.settings.screen

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.core.net.toUri
import app.yomeru.ai.AiAccess
import app.yomeru.backup.FullBackupJob
import app.yomeru.backup.GoogleBackup
import app.yomeru.cloud.CloudAccount
import app.yomeru.cloud.CloudSyncJob
import app.yomeru.cloud.WebDav
import app.yomeru.move.NewPhoneScreen
import app.yomeru.move.OldPhoneScreen
import app.yomeru.story.StorySettingsScreen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.more.onboarding.SignInRows
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.util.relativeTimeSpanString
import eu.kanade.tachiyomi.util.system.isOnline
import eu.kanade.tachiyomi.util.system.toast
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.domain.backup.service.BackupPreferences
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
    override fun getPreferences(): List<Preference> = listOf(
        getNewPhoneGroup(),
        getBackupGroup(),
        getAccountGroup(),
        getAiGroup(),
    )

    @Composable
    private fun getNewPhoneGroup(): Preference.PreferenceGroup {
        val navigator = LocalNavigator.currentOrThrow
        return Preference.PreferenceGroup(
            title = stringResource(TDMR.strings.move_title),
            preferenceItems = listOf(
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(TDMR.strings.move_old),
                    subtitle = stringResource(TDMR.strings.move_old_summary),
                    onClick = { navigator.push(OldPhoneScreen()) },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(TDMR.strings.move_new),
                    subtitle = stringResource(TDMR.strings.move_new_summary),
                    onClick = { navigator.push(NewPhoneScreen()) },
                ),
            ),
        )
    }

    @Composable
    private fun getBackupGroup(): Preference.PreferenceGroup {
        val context = LocalContext.current
        val preferences = remember { Injekt.get<BackupPreferences>() }
        val google = remember { GoogleBackup(context) }
        val interval by preferences.backupInterval.collectAsState()
        val isGoogleOn by preferences.googleBackup.collectAsState()
        val place by preferences.fullBackupUri.collectAsState()
        val time by preferences.fullBackupTime.collectAsState()
        val error by preferences.fullBackupError.collectAsState()
        var isAsking by rememberSaveable { mutableStateOf(false) }

        val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
            if (it != null && !FullBackupJob.turnOn(context, it)) context.toast(TDMR.strings.full_backup_no_access)
        }
        val choosePlace = {
            try {
                picker.launch("Yomeru.zip")
            } catch (e: ActivityNotFoundException) {
                context.toast(MR.strings.file_picker_error)
            }
        }
        val placeName = remember(place) { if (place.isEmpty()) "" else FullBackupJob.nameOf(context, place.toUri()) }

        if (isAsking) {
            AlertDialog(
                onDismissRequest = { isAsking = false },
                title = { Text(placeName) },
                text = { Text(stringResource(TDMR.strings.full_backup_stop_info)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            isAsking = false
                            FullBackupJob.startNow(context)
                        },
                    ) { Text(stringResource(TDMR.strings.full_backup_now)) }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            isAsking = false
                            FullBackupJob.turnOff(context)
                        },
                    ) { Text(stringResource(TDMR.strings.full_backup_stop)) }
                    TextButton(
                        onClick = {
                            isAsking = false
                            choosePlace()
                        },
                    ) { Text(stringResource(TDMR.strings.full_backup_move)) }
                },
            )
        }

        return Preference.PreferenceGroup(
            title = stringResource(MR.strings.label_backup),
            preferenceItems = listOfNotNull(
                Preference.PreferenceItem.SwitchPreference(
                    preference = preferences.googleBackup,
                    title = stringResource(TDMR.strings.google_backup),
                    subtitle = stringResource(
                        if (interval > 0) TDMR.strings.google_backup_summary else TDMR.strings.google_backup_needs,
                    ),
                    enabled = interval > 0,
                    onValueChanged = { turnOn ->
                        if (!turnOn) google.turnOff()
                        true
                    },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(TDMR.strings.google_backup_off),
                    subtitle = stringResource(TDMR.strings.google_backup_off_summary),
                    onClick = {
                        try {
                            context.startActivity(Intent("android.settings.BACKUP_AND_RESET_SETTINGS"))
                        } catch (e: Exception) {
                            // Not every maker has this page, or lets others open it.
                            context.startActivity(Intent(Settings.ACTION_SETTINGS))
                        }
                    },
                ).takeIf { interval > 0 && isGoogleOn && !google.isAndroidSaving() },
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(TDMR.strings.full_backup),
                    subtitle = when {
                        place.isEmpty() -> stringResource(TDMR.strings.full_backup_summary)
                        error.isNotEmpty() -> stringResource(TDMR.strings.full_backup_failed) + ": $error\n$placeName"
                        time == 0L -> stringResource(TDMR.strings.full_backup_first, placeName)
                        else -> stringResource(
                            TDMR.strings.full_backup_saved,
                            placeName,
                            relativeTimeSpanString(time),
                        )
                    },
                    onClick = { if (place.isEmpty()) choosePlace() else isAsking = true },
                ),
            ),
        )
    }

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
                isNew = false,
                onSignedIn = { account ->
                    signingIn = null
                    scope.launchIO { cloud.signIn(it, account) }
                },
                onDismiss = { signingIn = null },
            )
        }

        val current = cloud.storages.find { it.id == storage }
        val isUnencrypted = current is WebDav && address.startsWith("http://", ignoreCase = true)
        val items = if (current == null) {
            listOf(
                Preference.PreferenceItem.InfoPreference(stringResource(TDMR.strings.cloud_info)),
                Preference.PreferenceItem.CustomPreference(stringResource(TDMR.strings.cloud_sign_up)) { SignInRows() },
            )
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
                    .takeIf { isUnencrypted },
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(TDMR.strings.cloud_sync_now),
                    subtitle = stringResource(TDMR.strings.cloud_sync_now_summary).takeUnless { isUnencrypted },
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
        val navigator = LocalNavigator.currentOrThrow
        val isOn by remember { Injekt.get<AiAccess>() }.preferences.isOn.collectAsState()
        return Preference.PreferenceGroup(
            title = stringResource(TDMR.strings.ai_access),
            preferenceItems = listOf(
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(TDMR.strings.guide_ai),
                    subtitle = stringResource(if (isOn) TDMR.strings.ai_is_on else TDMR.strings.ai_access_summary),
                    onClick = { navigator.push(SettingsAiScreen) },
                ),
                Preference.PreferenceItem.TextPreference(
                    title = stringResource(TDMR.strings.story_so_far),
                    subtitle = stringResource(TDMR.strings.story_summary),
                    onClick = { navigator.push(StorySettingsScreen) },
                ),
            ),
        )
    }
}
