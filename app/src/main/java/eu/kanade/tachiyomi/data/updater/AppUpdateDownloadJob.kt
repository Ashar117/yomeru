package eu.kanade.tachiyomi.data.updater

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.notification.NotificationHandler
import eu.kanade.tachiyomi.data.notification.NotificationReceiver
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.extension.util.ExtensionInstaller
import eu.kanade.tachiyomi.extension.util.ExtensionLoader
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.ProgressListener
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.interceptor.rateLimitExempt
import eu.kanade.tachiyomi.network.newCachelessCallWithProgress
import eu.kanade.tachiyomi.util.storage.getUriCompat
import eu.kanade.tachiyomi.util.storage.saveTo
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.notificationBuilder
import eu.kanade.tachiyomi.util.system.notify
import eu.kanade.tachiyomi.util.system.setForegroundSafely
import eu.kanade.tachiyomi.util.system.toast
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import logcat.LogPriority
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.data.release.isDownloadFrom
import tachiyomi.i18n.MR
import tachiyomi.i18n.novel.TDMR
import uy.kohesive.injekt.injectLazy
import java.io.File
import java.io.IOException
import kotlin.time.Duration

class AppUpdateDownloadJob(private val context: Context, workerParams: WorkerParameters) :
    CoroutineWorker(context, workerParams) {

    private val network: NetworkHelper by injectLazy()

    private val progressNotification = context.notificationBuilder(Notifications.CHANNEL_APP_UPDATE) {
        setContentTitle(context.stringResource(MR.strings.update_check_notification_update_available))
        setContentText(context.stringResource(MR.strings.update_check_notification_download_in_progress))
        setSmallIcon(android.R.drawable.stat_sys_download)
        setOngoing(true)
        setOnlyAlertOnce(true)
        addAction(
            R.drawable.ic_close_24dp,
            context.stringResource(MR.strings.action_cancel),
            NotificationReceiver.cancelDownloadAppUpdatePendingBroadcast(context),
        )
    }

    override suspend fun doWork(): Result {
        val url = inputData.getString(EXTRA_DOWNLOAD_URL)

        if (url == null || !isDownloadFrom(GITHUB_REPO, url)) {
            return Result.failure()
        }

        setForegroundSafely()

        return try {
            withIOContext {
                downloadApk(url)
                if (!isOwnApp(updateApk(context))) throw IOException("The download is not Yomeru")
            }
            offerInstallation()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // To cancel the download is to interrupt it, which isn't an error
            currentCoroutineContext().ensureActive()
            logcat(LogPriority.ERROR, e)
            val message = context.stringResource(TDMR.strings.update_download_failed)
            // Not everybody allows notifications
            withUIContext { context.toast(message) }
            notifyDone(
                icon = R.drawable.ic_warning_white_24dp,
                text = context.stringResource(TDMR.strings.novel_inline_tap_to_retry, message),
                onClick = NotificationReceiver.downloadAppUpdatePendingBroadcast(context, url),
            )
            Result.failure()
        } finally {
            context.cancelNotification(Notifications.ID_APP_UPDATER)
        }
    }

    private fun offerInstallation() {
        val apk = updateApk(context).getUriCompat(context)
        notifyDone(
            icon = android.R.drawable.stat_sys_download_done,
            text = context.stringResource(TDMR.strings.update_tap_to_install),
            onClick = NotificationHandler.installApkPendingActivity(context, apk),
        )
        // Android opens it only while the app is on the screen, otherwise there is the notification
        context.startActivity(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apk, ExtensionInstaller.APK_MIME)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
            },
        )
    }

    private fun notifyDone(icon: Int, text: String, onClick: PendingIntent) {
        context.notify(Notifications.ID_APP_UPDATE_COMPLETE, Notifications.CHANNEL_APP_UPDATE) {
            setContentTitle(context.stringResource(MR.strings.update_check_notification_update_available))
            setContentText(text)
            setSmallIcon(icon)
            setContentIntent(onClick)
            setAutoCancel(true)
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        return ForegroundInfo(
            Notifications.ID_APP_UPDATER,
            progressNotification.build(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            },
        )
    }

    /** Android refuses an update with another key, but it would install an app with another name next to this one. */
    private fun isOwnApp(apk: File): Boolean {
        val new = context.packageManager.getPackageArchiveInfo(apk.path, ExtensionLoader.PACKAGE_FLAGS) ?: return false
        val own = context.packageManager.getPackageInfo(context.packageName, ExtensionLoader.PACKAGE_FLAGS)
        return new.packageName == own.packageName &&
            ExtensionLoader.getSignatures(new) == ExtensionLoader.getSignatures(own)
    }

    /**
     * Called to start downloading apk of new update
     *
     * @param url url location of file
     */
    private suspend fun downloadApk(url: String) {
        val progressListener = object : ProgressListener {
            // Progress of the download
            var savedProgress = 0

            // Keep track of the last notification sent to avoid posting too many.
            var lastTick = 0L

            override fun update(bytesRead: Long, contentLength: Long, done: Boolean) {
                val progress = (100 * (bytesRead.toFloat() / contentLength)).toInt()
                val currentTime = System.currentTimeMillis()
                if (progress > savedProgress && currentTime - 200 > lastTick) {
                    savedProgress = progress
                    lastTick = currentTime
                    context.notify(
                        Notifications.ID_APP_UPDATER,
                        progressNotification.setProgress(100, progress, false).build(),
                    )
                }
            }
        }

        val apkFile = updateApk(context)
        apkFile.delete()

        val response = network.client.rateLimitExempt().newBuilder()
            // The app is so big that the two minutes for a normal request are too short on a slow network
            .callTimeout(Duration.ZERO)
            // Doesn't go from https to http
            .followSslRedirects(false)
            .build()
            .newCachelessCallWithProgress(GET(url), progressListener)
            .awaitSuccess()

        runInterruptible { response.body.source().saveTo(apkFile) }
    }

    companion object {
        private const val TAG = "AppUpdateDownload"

        const val EXTRA_DOWNLOAD_URL = "DOWNLOAD_URL"

        // Before Android 11 other apps can write into the external cache
        private fun updateApk(context: Context): File = File(context.cacheDir, "update.apk")

        fun start(context: Context, url: String) {
            val constraints = Constraints(
                requiredNetworkType = NetworkType.CONNECTED,
            )

            val request = OneTimeWorkRequestBuilder<AppUpdateDownloadJob>()
                .setConstraints(constraints)
                .addTag(TAG)
                .setInputData(workDataOf(EXTRA_DOWNLOAD_URL to url))
                .build()

            context.workManager.enqueueUniqueWork(TAG, ExistingWorkPolicy.KEEP, request)
        }

        fun stop(context: Context) {
            context.workManager.cancelUniqueWork(TAG)
        }
    }
}
