package eu.kanade.tachiyomi.data.updater

import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.util.system.isPreviewBuildType
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.domain.release.interactor.GetApplicationRelease
import uy.kohesive.injekt.injectLazy
import kotlin.time.Duration.Companion.days

class AppUpdateChecker {

    private val getApplicationRelease: GetApplicationRelease by injectLazy()
    private val preferences: BasePreferences by injectLazy()

    suspend fun checkForUpdate(forceCheck: Boolean = false): GetApplicationRelease.Result {
        // Disable app update checks for older Android versions that we're going to drop support for
        // if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
        //     return GetApplicationRelease.Result.OsTooOld
        // }

        if (!forceCheck && System.currentTimeMillis() < preferences.nextAppUpdateCheck.get()) {
            return GetApplicationRelease.Result.NoNewUpdate
        }

        val result = withIOContext {
            getApplicationRelease.await(GetApplicationRelease.Arguments(BuildConfig.VERSION_NAME, GITHUB_REPO))
        }

        // Whoever got the message about a new version has a few days of peace
        val pause = if (result is GetApplicationRelease.Result.NewUpdate) 3.days else 1.days
        preferences.nextAppUpdateCheck.set(System.currentTimeMillis() + pause.inWholeMilliseconds)
        return result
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
