package app.yomeru.cloud

import android.app.PendingIntent
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.connectivityManager
import eu.kanade.tachiyomi.util.system.notificationBuilder
import eu.kanade.tachiyomi.util.system.notify
import eu.kanade.tachiyomi.util.system.setForegroundSafely
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

/** Syncs when the app is opened, when it is left, and when somebody asks for it. */
class CloudSyncJob(private val context: Context, workerParams: WorkerParameters) :
    CoroutineWorker(context, workerParams) {

    private val account = Injekt.get<CloudAccount>()

    private val openApp = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
        PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE)
    }

    private val notification = context.notificationBuilder(Notifications.CHANNEL_BACKUP_RESTORE_PROGRESS) {
        setSmallIcon(R.drawable.ic_mihon)
        setContentTitle("Syncing with your cloud")
        setContentIntent(openApp)
        setOngoing(true)
        setOnlyAlertOnce(true)
    }

    override suspend fun doWork(): Result {
        val isManual = inputData.getBoolean(MANUAL, false)
        // It may have waited since before the pause.
        if (!isManual && account.isPaused) return Result.success()
        var isForeground = false
        return try {
            // On mobile data only if somebody asks for it, because books and manga can be big.
            val waiting = account.sync(isManual || !context.connectivityManager.isActiveNetworkMetered) { step ->
                // It is the number of the file and then its name.
                val hidesNames = Injekt.get<SecurityPreferences>().hideNotificationContent.get()
                notification.setContentText(if (hidesNames) step.substringBefore(' ') else step)
                // Only this takes long enough to tell about it and to keep Android from stopping it.
                if (isForeground) {
                    context.notify(Notifications.ID_CLOUD_SYNC_PROGRESS, notification.build())
                } else {
                    isForeground = true
                    setForegroundSafely()
                }
            }
            if (waiting > 0) start(context, NetworkType.UNMETERED)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Whatever is in the cloud, it must not take the app down every time it starts.
            logcat(LogPriority.ERROR, e) { "Sync failed" }
            // Each opening of the app would be another wrong try, and they lock the account for all phones.
            val pause = when (e) {
                is SignInNeededException -> 1.days
                is TooManyTriesException -> 1.hours
                else -> Duration.ZERO
            }
            if (pause > Duration.ZERO) account.pauseFor(pause)
            val canPass = e is IOException && pause == Duration.ZERO
            if (canPass && !isManual && runAttemptCount < MAX_RETRIES) return Result.retry()
            val message = when (e) {
                is SocketTimeoutException -> "The cloud took too long to answer"
                else -> e.message ?: e.toString()
            }
            // Once is enough, because the next syncs will run into the same.
            if (account.preferences.lastError.get() != message) notifyFailed(message)
            account.preferences.lastError.set(message)
            // As a failure it would take the sync that waits behind it down as well.
            Result.success()
        } finally {
            context.cancelNotification(Notifications.ID_CLOUD_SYNC_PROGRESS)
        }
    }

    private fun notifyFailed(message: String) {
        context.notify(Notifications.ID_CLOUD_SYNC_FAILED, Notifications.CHANNEL_BACKUP_RESTORE_COMPLETE) {
            setSmallIcon(R.drawable.ic_mihon)
            setContentTitle("Yomeru couldn't sync")
            setContentText(message)
            setContentIntent(openApp)
            setAutoCancel(true)
        }
    }

    override suspend fun getForegroundInfo() = ForegroundInfo(
        Notifications.ID_CLOUD_SYNC_PROGRESS,
        notification.build(),
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
    )

    /** Opening the app gets the news from other phones, and leaving it brings the own ones up. */
    class WithApp(private val context: Context) : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) = sync(owner)
        override fun onStop(owner: LifecycleOwner) = sync(owner)

        private fun sync(owner: LifecycleOwner) {
            owner.lifecycleScope.launchIO { start(context, delaySeconds = 2) }
        }
    }

    companion object {
        private const val TAG = "CloudSync"
        private const val MANUAL = "manual"
        private const val MAX_RETRIES = 3

        fun start(
            context: Context,
            network: NetworkType = NetworkType.CONNECTED,
            isManual: Boolean = false,
            delaySeconds: Long = 0,
        ) {
            val account = Injekt.get<CloudAccount>()
            if (account.storage == null) return
            // At the same address in another Wi-Fi somebody else could be waiting for the password.
            if (!isManual && (account.isPaused || account.isUnencrypted)) return
            // Files that wait for Wi-Fi must not hold up the library.
            val name = "$TAG $network"
            val states = context.workManager.getWorkInfosForUniqueWork(name).get().map { it.state }
            val policy = when {
                WorkInfo.State.RUNNING !in states -> ExistingWorkPolicy.REPLACE
                // The sync that runs may miss the latest changes, but the one that waits behind it won't.
                WorkInfo.State.BLOCKED in states && !isManual -> return
                else -> ExistingWorkPolicy.APPEND_OR_REPLACE
            }
            val request = OneTimeWorkRequestBuilder<CloudSyncJob>()
                .addTag(TAG)
                .setInputData(workDataOf(MANUAL to isManual))
                .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                .setConstraints(Constraints(requiredNetworkType = network))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            context.workManager.enqueueUniqueWork(name, policy, request)
        }

        fun stop(context: Context) {
            context.workManager.cancelAllWorkByTag(TAG)
        }
    }
}
