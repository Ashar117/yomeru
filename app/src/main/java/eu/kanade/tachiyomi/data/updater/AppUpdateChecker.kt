package eu.kanade.tachiyomi.data.updater

import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.util.system.isPreviewBuildType
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.domain.release.interactor.GetApplicationRelease
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

class AppUpdateChecker(
    private val getApplicationRelease: GetApplicationRelease = Injekt.get(),
    private val preferences: BasePreferences = Injekt.get(),
) {

    /** [forceCheck] is for somebody who asks, and also finds a version they skipped. */
    suspend fun checkForUpdate(forceCheck: Boolean = false): GetApplicationRelease.Result = mutex.withLock {
        // Disable app update checks for older Android versions that we're going to drop support for
        // if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
        //     return GetApplicationRelease.Result.OsTooOld
        // }

        if (!forceCheck && !isDue()) return GetApplicationRelease.Result.NoNewUpdate

        val result = withIOContext {
            getApplicationRelease.await(GetApplicationRelease.Arguments(BuildConfig.VERSION_NAME, GITHUB_REPO))
        }

        val version = (result as? GetApplicationRelease.Result.NewUpdate)?.release?.version
        val isSkipped = !forceCheck && version == preferences.skippedAppVersion.get()
        // Less than a day, so that the last check of the daily job doesn't hold up its next one
        waitFor(if (version != null && !isSkipped) PEACE else 20.hours)
        if (isSkipped) GetApplicationRelease.Result.NoNewUpdate else result
    }

    /** The notification and the dialog share the time, so only one of them tells about a new version. */
    private fun isDue() = preferences.appUpdateMessages.get() &&
        // A first start belongs to the onboarding
        preferences.shownOnboardingFlow.get() &&
        System.currentTimeMillis() >= preferences.nextAppUpdateCheck.get()

    fun remindLater() {
        preferences.skippedAppVersion.delete()
        waitFor(PEACE)
    }

    fun skip(version: String) = preferences.skippedAppVersion.set(version)

    private fun waitFor(time: Duration) =
        preferences.nextAppUpdateCheck.set(System.currentTimeMillis() + time.inWholeMilliseconds)

    private companion object {
        val PEACE = 3.days

        // At a start of the app the daily job can run at the same time
        val mutex = Mutex()
    }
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
