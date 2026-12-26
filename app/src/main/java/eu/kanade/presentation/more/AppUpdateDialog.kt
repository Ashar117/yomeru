package eu.kanade.presentation.more

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.window.DialogProperties
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.data.updater.AppUpdateChecker
import eu.kanade.tachiyomi.data.updater.AppUpdateDownloadJob
import eu.kanade.tachiyomi.data.updater.GITHUB_REPO
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.toast
import tachiyomi.domain.release.model.Release
import tachiyomi.i18n.MR
import tachiyomi.i18n.novel.TDMR
import tachiyomi.presentation.core.components.LabeledCheckbox
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Composable
fun AppUpdateDialog(
    release: Release,
    onDismissRequest: () -> Unit,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val preferences = remember { Injekt.get<BasePreferences>() }
    val messages by preferences.appUpdateMessages.collectAsState()

    fun answer(save: AppUpdateChecker.() -> Unit) {
        AppUpdateChecker().save()
        // It says the same
        context.cancelNotification(Notifications.ID_APP_UPDATE_OUT)
        onDismissRequest()
    }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        // It can open right under a finger. Without an answer it comes back at the next start.
        properties = DialogProperties(dismissOnClickOutside = false),
        title = {
            Text(text = stringResource(TDMR.strings.update_is_out, release.version))
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(text = release.info)
                TextButton(onClick = { uriHandler.openUri("https://github.com/$GITHUB_REPO#if-android-blocks-it") }) {
                    Text(text = stringResource(TDMR.strings.update_blocked))
                }
                LabeledCheckbox(
                    label = stringResource(TDMR.strings.update_messages),
                    checked = messages,
                    onCheckedChange = preferences.appUpdateMessages::set,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    AppUpdateDownloadJob.start(context, release.downloadLink)
                    context.toast(MR.strings.update_check_notification_download_in_progress)
                    answer { remindLater(release.version) }
                },
            ) {
                Text(text = stringResource(MR.strings.ext_update))
            }
        },
        dismissButton = {
            TextButton(onClick = { answer { skip(release.version) } }) {
                Text(text = stringResource(TDMR.strings.update_skip))
            }
            TextButton(onClick = { answer { remindLater(release.version) } }) {
                Text(text = stringResource(TDMR.strings.update_later))
            }
        },
    )
}
