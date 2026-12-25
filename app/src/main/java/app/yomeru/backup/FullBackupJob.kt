package app.yomeru.backup

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.net.toUri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.yomeru.move.Everything
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.notificationBuilder
import eu.kanade.tachiyomi.util.system.notify
import eu.kanade.tachiyomi.util.system.setForegroundSafely
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.backup.service.BackupPreferences
import tachiyomi.i18n.novel.TDMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Keeps one file with everything up to date where the user wants it, for example in their own Google Drive. No account
 * is needed in here, because Android's file picker lets Yomeru write to that one file.
 *
 * shortcut: a phone that dies halfway leaves a file that ends too early. The library comes first in it, and Google Drive
 * keeps the version before. Write to two files in turn if that isn't enough.
 */
class FullBackupJob(private val context: Context, workerParams: WorkerParameters) :
    CoroutineWorker(context, workerParams) {

    private val preferences = Injekt.get<BackupPreferences>()

    private val notification = context.notificationBuilder(Notifications.CHANNEL_BACKUP_RESTORE_PROGRESS) {
        setSmallIcon(R.drawable.ic_mihon)
        setContentTitle(context.stringResource(TDMR.strings.full_backup_running))
        setOngoing(true)
        setOnlyAlertOnce(true)
    }

    override suspend fun doWork(): Result {
        val uri = preferences.fullBackupUri.get().ifEmpty { return Result.success() }.toUri()
        setForegroundSafely()
        return try {
            Everything(Injekt.get<Application>(), isMove = false).collect { contents ->
                val fingerprint = contents.fingerprint()
                if (inputData.getBoolean(MANUAL, false) || fingerprint != preferences.fullBackupFingerprint.get()) {
                    save(contents, uri)
                }
                preferences.fullBackupFingerprint.set(fingerprint)
            }
            preferences.fullBackupTime.set(System.currentTimeMillis())
            preferences.fullBackupError.delete()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Couldn't save the full backup" }
            val message = e.message ?: e.toString()
            preferences.fullBackupError.set(message)
            // The next one has to be written, whatever is in the file now.
            preferences.fullBackupFingerprint.delete()
            context.notify(Notifications.ID_FULL_BACKUP_FAILED, Notifications.CHANNEL_BACKUP_RESTORE_COMPLETE) {
                setSmallIcon(R.drawable.ic_mihon)
                setContentTitle(context.stringResource(TDMR.strings.full_backup_failed))
                setContentText(message)
                setAutoCancel(true)
            }
            Result.failure()
        } finally {
            context.cancelNotification(Notifications.ID_FULL_BACKUP_PROGRESS)
        }
    }

    private suspend fun save(contents: Everything.Contents, uri: Uri) {
        if (context.contentResolver.persistedUriPermissions.none { it.uri == uri && it.isWritePermission }) {
            throw IOException(context.stringResource(TDMR.strings.full_backup_no_access))
        }
        val hidesNames = Injekt.get<SecurityPreferences>().hideNotificationContent.get()
        val output = UniFile.fromUri(context, uri)?.openOutputStream() ?: throw IOException("The file is gone")
        output.use {
            // An older and longer version would stick out at the end.
            (it as? FileOutputStream)?.channel?.truncate(0)
            val buffered = it.buffered()
            contents.write(buffered) { progress ->
                notification
                    .setProgress(progress.total, progress.done, false)
                    .setContentText(if (hidesNames) null else progress.name)
                context.notify(Notifications.ID_FULL_BACKUP_PROGRESS, notification.build())
            }
            buffered.flush()
        }
    }

    override suspend fun getForegroundInfo() = ForegroundInfo(
        Notifications.ID_FULL_BACKUP_PROGRESS,
        notification.build(),
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
    )

    companion object {
        private const val TAG = "FullBackup"
        private const val MANUAL = "manual"
        private const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        /** [uri] is from the file picker. False if Yomeru could only write there once. */
        fun turnOn(context: Context, uri: Uri): Boolean {
            turnOff(context)
            try {
                context.contentResolver.takePersistableUriPermission(uri, ACCESS)
            } catch (e: SecurityException) {
                return false
            }
            Injekt.get<BackupPreferences>().fullBackupUri.set(uri.toString())
            startNow(context)
            startDaily(context)
            return true
        }

        /** For every start of the app. A phone that died right after [turnOn] knows the place, but not the work. */
        fun check(context: Context) {
            val preferences = Injekt.get<BackupPreferences>()
            if (!preferences.fullBackupUri.isSet()) return
            if (!preferences.fullBackupTime.isSet() && !preferences.fullBackupError.isSet()) startNow(context)
            startDaily(context)
        }

        private fun startDaily(context: Context) {
            val request = PeriodicWorkRequestBuilder<FullBackupJob>(1, TimeUnit.DAYS)
                .setInitialDelay(1, TimeUnit.DAYS)
                .setConstraints(Constraints(NetworkType.UNMETERED, requiresBatteryNotLow = true))
                .build()
            context.workManager.enqueueUniquePeriodicWork(TAG, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** Like "Yomeru.zip · Drive" */
        fun nameOf(context: Context, uri: Uri): String {
            val app = uri.authority?.let { context.packageManager.resolveContentProvider(it, 0) }
                ?.loadLabel(context.packageManager)
            return listOfNotNull(UniFile.fromUri(context, uri)?.name, app).joinToString(" · ")
        }

        fun startNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<FullBackupJob>().setInputData(workDataOf(MANUAL to true)).build()
            context.workManager.enqueueUniqueWork("$TAG:$MANUAL", ExistingWorkPolicy.KEEP, request)
        }

        /** The file stays where it is. */
        fun turnOff(context: Context) {
            context.workManager.cancelUniqueWork(TAG)
            context.workManager.cancelUniqueWork("$TAG:$MANUAL")
            with(Injekt.get<BackupPreferences>()) {
                val old = fullBackupUri.get()
                if (old.isNotEmpty()) {
                    runCatching { context.contentResolver.releasePersistableUriPermission(old.toUri(), ACCESS) }
                }
                listOf(fullBackupUri, fullBackupTime, fullBackupError, fullBackupFingerprint).forEach { it.delete() }
            }
        }
    }
}
