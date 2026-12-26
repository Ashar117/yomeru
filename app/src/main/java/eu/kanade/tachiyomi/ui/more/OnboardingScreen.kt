package eu.kanade.tachiyomi.ui.more

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import app.yomeru.backup.GoogleBackup
import app.yomeru.move.NewPhoneScreen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.base.BasePreferences
import eu.kanade.presentation.more.onboarding.OnboardingScreen
import eu.kanade.presentation.more.settings.screen.SearchableSettings
import eu.kanade.presentation.more.settings.screen.SettingsDataScreen
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.data.backup.restore.BackupRestoreJob
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.ui.setting.SettingsScreen
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.text.DateFormat

class OnboardingScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val scope = rememberCoroutineScope()

        val basePreferences = remember { Injekt.get<BasePreferences>() }
        val shownOnboardingFlow by basePreferences.shownOnboardingFlow.collectAsState()

        // Whatever the answer is, everything goes on. Without notifications it is just silent.
        val askForNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

        val finishOnboarding: () -> Unit = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                askForNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                basePreferences.askedForNotifications.set(true)
            }
            basePreferences.shownOnboardingFlow.set(true)
            navigator.pop()
        }

        val restoreSettingKey = stringResource(SettingsDataScreen.restorePreferenceKeyString)

        BackHandler(enabled = !shownOnboardingFlow, onBack = finishOnboarding)

        val context = LocalContext.current
        val found = remember { GoogleBackup(context).found() }

        OnboardingScreen(
            onComplete = finishOnboarding,
            foundDate = found?.let { DateFormat.getDateInstance(DateFormat.LONG).format(GoogleBackup.timeOf(it)) },
            onRestoreFound = {
                BackupRestoreJob.start(context, Uri.fromFile(found), RestoreOptions())
                finishOnboarding()
            },
            onMove = {
                finishOnboarding()
                navigator.push(NewPhoneScreen())
            },
            onRestoreBackup = {
                finishOnboarding()
                SearchableSettings.highlightKey = restoreSettingKey
                navigator.push(SettingsScreen(SettingsScreen.Destination.DataAndStorage))
            },
            guides = guides(navigator, scope, leave = finishOnboarding),
        )
    }
}
