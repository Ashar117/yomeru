package app.yomeru.backup

import android.content.Context
import android.net.Uri
import android.provider.Settings
import app.yomeru.cloud.AppLibrary
import tachiyomi.domain.backup.service.BackupPreferences
import tachiyomi.domain.storage.service.StorageManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

/**
 * A copy of the library in the one folder that Android saves in the user's own Google account, see
 * res/xml/backup_rules.xml. After a new install Android puts it back before Yomeru starts for the first time.
 */
class GoogleBackup(private val context: Context) {

    private val preferences = Injekt.get<BackupPreferences>()
    private val dir = File(context.filesDir, "google_backup")
    private val file = File(dir, "library.tachibk")

    /** The library that came back from Google, until this phone has made a copy of its own. */
    fun found(): File? = file.takeIf { it.isFile && !preferences.googleBackupIsOwn.get() }

    /** Takes over the automatic backup that was just made. */
    suspend fun update(backup: Uri) {
        if (!preferences.googleBackup.get()) return turnOff()
        // A new install must not replace the library in the account before anybody has brought it back.
        if (AppLibrary(context).isEmpty()) return
        found()?.let { old ->
            // Nobody wanted it, but it may be the only one of its kind.
            Injekt.get<StorageManager>().getAutomaticBackupsDirectory()?.createFile("from_google.tachibk")
                ?.openOutputStream()?.use { to -> old.inputStream().use { it.copyTo(to) } }
        }
        dir.mkdirs()
        val new = File(dir, "new")
        context.contentResolver.openInputStream(backup)!!.use { from -> new.outputStream().use { from.copyTo(it) } }
        // With more than that, Android would save nothing at all.
        if (new.length() > MAX_SIZE) new.delete() else new.renameTo(file)
        preferences.googleBackupIsOwn.set(true)
    }

    fun turnOff() {
        dir.deleteRecursively()
        dir.mkdirs()
        // Android only replaces what is in the account if there is something to replace it with.
        File(dir, "off").createNewFile()
        preferences.googleBackupIsOwn.set(true)
    }

    /** False if the user turned off the backup of the whole phone. If Android doesn't tell, it is probably on. */
    fun isAndroidSaving() = runCatching { Settings.Secure.getInt(context.contentResolver, "backup_enabled") }
        .getOrDefault(1) != 0

    companion object {
        private const val MAX_SIZE = 24_000_000L

        /** When [file] was made. Each time Android puts it back, it writes seconds where milliseconds belong. */
        fun timeOf(file: File) =
            generateSequence(file.lastModified()) { it * 1000 }.first { it == 0L || it >= 100_000_000_000 }
    }
}
