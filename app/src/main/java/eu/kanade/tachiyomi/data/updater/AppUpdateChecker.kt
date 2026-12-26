package eu.kanade.tachiyomi.data.updater

import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.util.system.isPreviewBuildType
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.domain.release.interactor.GetApplicationRelease
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Duration.Companion.days

class AppUpdateChecker(
    private val getApplicationRelease: GetApplicationRelease = Injekt.get(),
    private val preferences: BasePreferences = Injekt.get(),
) {

    /** [forceCheck] is for somebody who asks, and also finds a version they skipped. */
    suspend fun checkForUpdate(forceCheck: Boolean = false): GetApplicationRelease.Result {
        // Disable app update checks for older Android versions that we're going to drop support for
        // if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
        //     return GetApplicationRelease.Result.OsTooOld
        // }

        // A first start belongs to the onboarding
        val isWanted = preferences.appUpdateMessages.get() && preferences.shownOnboardingFlow.get()
        if (!forceCheck && !isWanted) return GetApplicationRelease.Result.NoNewUpdate

        val result = withIOContext {
            getApplicationRelease.await(GetApplicationRelease.Arguments(BuildConfig.VERSION_NAME, GITHUB_REPO))
        }

        val version = (result as? GetApplicationRelease.Result.NewUpdate)?.release?.version ?: return result
        val isTold = version == preferences.toldAppVersion.get() &&
            System.currentTimeMillis() < preferences.nextAppUpdateMessage.get()
        val isKnown = isTold || version == preferences.skippedAppVersion.get()
        return if (!forceCheck && isKnown) GetApplicationRelease.Result.NoNewUpdate else result
    }

    /** Three days of peace, for whoever answered the dialog or got the notification. That one says its version first. */
    fun remindLater(version: String = preferences.toldAppVersion.get()) {
        preferences.skippedAppVersion.delete()
        preferences.toldAppVersion.set(version)
        preferences.nextAppUpdateMessage.set(System.currentTimeMillis() + 3.days.inWholeMilliseconds)
    }

    fun skip(version: String) = preferences.skippedAppVersion.set(version)
}

const val GITHUB_REPO = "Ashar117/yomeru"

val RELEASE_TAG: String by lazy {
    if (isPreviewBuildType) {
        "r${BuildConfig.COMMIT_COUNT}"
    } else {
        "v${BuildConfig.VERSION_NAME}"
    }
}

val RELEASE_URL = "https://github.com/$GITHUB_REPO/releases/tag/$RELEASE_TAG"
