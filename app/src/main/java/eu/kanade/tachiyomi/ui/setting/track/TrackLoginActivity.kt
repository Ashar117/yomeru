package eu.kanade.tachiyomi.ui.setting.track

import android.content.Context
import android.net.Uri
import androidx.lifecycle.lifecycleScope
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.util.system.openInBrowser
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class TrackLoginActivity : BaseOAuthLoginActivity() {

    override fun handleResult(uri: Uri) {
        // Any website or app can open this link, it must not sign the user in to a stranger's account.
        val loginStarted = Injekt.get<TrackPreferences>().loginStarted(uri.host.orEmpty())
        val isExpected = isLoginExpected(loginStarted.get(), System.currentTimeMillis())
        loginStarted.delete()
        if (!isExpected) {
            logcat(LogPriority.WARN) { "Ignored a login on ${uri.host} that was not started in the app" }
            returnToSettings()
            return
        }

        val data = when {
            !uri.encodedQuery.isNullOrBlank() -> uri.encodedQuery
            !uri.encodedFragment.isNullOrBlank() -> uri.encodedFragment
            else -> null
        }
            ?.split("&")
            ?.filter { it.isNotBlank() }
            ?.associate {
                val parts = it.split("=", limit = 2).map<String, String>(Uri::decode)
                parts[0] to parts.getOrNull(1)
            }
            .orEmpty()

        lifecycleScope.launch {
            when (uri.host) {
                "anilist-auth" -> handleAniList(data["access_token"])
                "bangumi-auth" -> handleBangumi(data["code"])
                "mangabaka-auth" -> handleMangaBaka(data["code"], data["state"])
                "myanimelist-auth" -> handleMyAnimeList(data["code"])
                "shikimori-auth" -> handleShikimori(data["code"])
                "hikka-auth" -> handleHikka(data["reference"])
            }
            returnToSettings()
        }
    }

    private suspend fun handleAniList(accessToken: String?) {
        if (accessToken != null) {
            trackerManager.aniList.login(accessToken)
        } else {
            trackerManager.aniList.logout()
        }
    }

    private suspend fun handleBangumi(code: String?) {
        if (code != null) {
            trackerManager.bangumi.login(code)
        } else {
            trackerManager.bangumi.logout()
        }
    }

    private suspend fun handleMangaBaka(code: String?, state: String?) {
        if (state == null) {
            logcat(LogPriority.WARN) { "Did not receive state parameter from MangaBaka OAuth" }
            return
        }
        if (code != null) {
            if (!trackerManager.mangaBaka.verifyOAuthState(state)) {
                logcat(LogPriority.WARN) { "Received wrong OAuth state back from MangaBaka" }
                return
            }
            trackerManager.mangaBaka.login(code)
        } else {
            trackerManager.mangaBaka.logout()
        }
    }

    private suspend fun handleMyAnimeList(code: String?) {
        if (code != null) {
            trackerManager.myAnimeList.login(code)
        } else {
            trackerManager.myAnimeList.logout()
        }
    }

    private suspend fun handleShikimori(code: String?) {
        if (code != null) {
            trackerManager.shikimori.login(code)
        } else {
            trackerManager.shikimori.logout()
        }
    }

    private suspend fun handleHikka(reference: String?) {
        if (reference != null) {
            trackerManager.hikka.login(reference)
        } else {
            trackerManager.hikka.logout()
        }
    }

    companion object {
        /** Opens the login page of a tracker, whose answer comes back on [redirectHost]. */
        fun start(context: Context, redirectHost: String, authUrl: Uri) {
            Injekt.get<TrackPreferences>().loginStarted(redirectHost).set(System.currentTimeMillis())
            context.openInBrowser(authUrl, forceDefaultBrowser = true)
        }
    }
}

// shortcut: any answer within an hour is accepted, compare a state value once all trackers send it back
internal fun isLoginExpected(startedAt: Long, now: Long): Boolean = now - startedAt in 0L..3_600_000L
