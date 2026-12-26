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
import kotlin.time.Duration.Companion.days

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

        // A first start belongs to the onboarding
        val isWanted = preferences.appUpdateMessages.get() && preferences.shownOnboardingFlow.get()
        if (!forceCheck && !isWanted) return GetApplicationRelease.Result.NoNewUpdate

        val result = withIOContext {
            getApplicationRelease.await(GetApplicationRelease.Arguments(BuildConfig.VERSION_NAME, GITHUB_REPO))
        }

        val version = (result as? GetApplicationRelease.Result.NewUpdate)?.release?.version ?: return result
        // The notification and the dialog share this, so only one of them tells about a new version.
        val isTold = version == preferences.toldAppVersion.get() &&
            System.currentTimeMillis() < preferences.nextAppUpdateMessage.get()
        val isKnown = isTold || version == preferences.skippedAppVersion.get()
        if (!forceCheck && isKnown) return GetApplicationRelease.Result.NoNewUpdate

        preferences.toldAppVersion.set(version)
        waitForPeace()
        result
    }

    fun remindLater() {
        preferences.skippedAppVersion.delete()
        waitForPeace()
    }

    fun skip(version: String) = preferences.skippedAppVersion.set(version)

    private fun waitForPeace() =
        preferences.nextAppUpdateMessage.set(System.currentTimeMillis() + 3.days.inWholeMilliseconds)

    private companion object {
        // At a start of the app the job can run at the same time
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
