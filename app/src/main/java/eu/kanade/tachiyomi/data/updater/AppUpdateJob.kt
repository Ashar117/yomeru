package eu.kanade.tachiyomi.data.updater

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkerParameters
import eu.kanade.tachiyomi.util.system.updaterEnabled
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.release.interactor.GetApplicationRelease
import java.util.concurrent.TimeUnit

/** Tells about a new version when nobody opens Yomeru. It never downloads one. */
class AppUpdateJob(private val context: Context, workerParams: WorkerParameters) :
    CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val notifier = AppUpdateNotifier(context)
        // A check would use up the turn of the dialog in the app
        if (!notifier.isAllowed()) return Result.success()

        try {
            val result = AppUpdateChecker().checkForUpdate()
            if (result is GetApplicationRelease.Result.NewUpdate) notifier.show(result.release)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Tomorrow is soon enough for the next try
            logcat(LogPriority.ERROR, e)
        }
        return Result.success()
    }

    companion object {
        private const val TAG = "AppUpdate"

        fun setupTask(context: Context) {
            if (!updaterEnabled) return

            val request = PeriodicWorkRequestBuilder<AppUpdateJob>(
                1,
                TimeUnit.DAYS,
                10,
                TimeUnit.MINUTES,
            )
                .addTag(TAG)
                .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
                .build()

            context.workManager.enqueueUniquePeriodicWork(TAG, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
