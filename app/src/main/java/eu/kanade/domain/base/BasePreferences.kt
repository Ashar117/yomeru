package eu.kanade.domain.base

import android.content.Context
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.util.system.GLUtil
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.i18n.MR

class BasePreferences(
    val context: Context,
    preferenceStore: PreferenceStore,
) {

    val downloadedOnly: Preference<Boolean> = preferenceStore.getBoolean(
        Preference.appStateKey("pref_downloaded_only"),
        false,
    )

    val incognitoMode: Preference<Boolean> = preferenceStore.getBoolean(Preference.appStateKey("incognito_mode"), false)

    val extensionInstaller: ExtensionInstallerPreference = ExtensionInstallerPreference(context, preferenceStore)

    val shownOnboardingFlow: Preference<Boolean> = preferenceStore.getBoolean(
        Preference.appStateKey("onboarding_complete"),
        false,
    )

    val askedForNotifications: Preference<Boolean> = preferenceStore.getBoolean(
        Preference.appStateKey("asked_for_notifications"),
        false,
    )

    /** Sources in the library whose extensions the user was offered already. */
    val askedForSources: Preference<Set<String>> = preferenceStore.getStringSet(
        Preference.appStateKey("asked_for_sources"),
        emptySet(),
    )

    /** The newest version that Yomeru told about, and when it may do that again. */
    val toldAppVersion: Preference<String> = preferenceStore.getString(Preference.appStateKey("told_app_version"), "")
    val nextAppUpdateMessage: Preference<Long> = preferenceStore.getLong(
        Preference.appStateKey("next_app_update_check"),
        0,
    )

    /** Without it Yomeru never looks for a new version by itself. */
    val appUpdateMessages: Preference<Boolean> = preferenceStore.getBoolean("pref_app_update_messages", true)

    val skippedAppVersion: Preference<String> = preferenceStore.getString(
        Preference.appStateKey("skipped_app_version"),
        "",
    )

    val hideMangaUi: Preference<Boolean> = preferenceStore.getBoolean(
        Preference.appStateKey("pref_hide_manga_ui"),
        false,
    )

    val expertOptions: Preference<Boolean> = preferenceStore.getBoolean("pref_expert_options", false)

    enum class ExtensionInstaller(val titleRes: StringResource, val requiresSystemPermission: Boolean) {
        LEGACY(MR.strings.ext_installer_legacy, true),
        PACKAGEINSTALLER(MR.strings.ext_installer_packageinstaller, true),
        SHIZUKU(MR.strings.ext_installer_shizuku, false),
        PRIVATE(MR.strings.ext_installer_private, false),
    }

    val displayProfile: Preference<String> = preferenceStore.getString("pref_display_profile_key", "")

    val hardwareBitmapThreshold: Preference<Int> = preferenceStore.getInt(
        "pref_hardware_bitmap_threshold",
        GLUtil.SAFE_TEXTURE_LIMIT,
    )

    val alwaysDecodeLongStripWithSSIV: Preference<Boolean> = preferenceStore.getBoolean(
        "pref_always_decode_long_strip_with_ssiv",
        false,
    )

    val installationId: Preference<String> = preferenceStore.getString(Preference.appStateKey("installation_id"), "")

    /**
     * When true, JS novel plugins parse HTML with the bundled real cheerio (native JS) instead of
     * the lightweight Jsoup-backed wrapper. Experimental — full API parity at the cost of slower,
     * interpreted parsing. Requires reopening a chapter to take effect (plugin runtime is recreated).
     */
    val jsPluginNativeCheerio: Preference<Boolean> = preferenceStore.getBoolean(
        "pref_js_plugin_native_cheerio",
        false,
    )
}
