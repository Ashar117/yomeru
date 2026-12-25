package tachiyomi.domain.backup.service

import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

class BackupPreferences(
    preferenceStore: PreferenceStore,
) {

    val backupInterval: Preference<Int> = preferenceStore.getInt("backup_interval", 12)

    val lastAutoBackupTimestamp: Preference<Long> = preferenceStore.getLong(
        Preference.appStateKey("last_auto_backup_timestamp"),
        0L,
    )

    /** Lets Android keep a copy of the library in the user's own Google account. */
    val googleBackup: Preference<Boolean> = preferenceStore.getBoolean("google_backup", true)

    /** False until that copy is from this phone. */
    val googleBackupIsOwn: Preference<Boolean> =
        preferenceStore.getBoolean(Preference.appStateKey("google_backup_is_own"), false)

    /** The file that always has everything, or empty. */
    val fullBackupUri: Preference<String> = preferenceStore.getString(Preference.appStateKey("full_backup_uri"), "")
    val fullBackupTime: Preference<Long> = preferenceStore.getLong(Preference.appStateKey("full_backup_time"), 0L)
    val fullBackupError: Preference<String> = preferenceStore.getString(Preference.appStateKey("full_backup_error"), "")
    val fullBackupFingerprint: Preference<String> =
        preferenceStore.getString(Preference.appStateKey("full_backup_fingerprint"), "")
}
