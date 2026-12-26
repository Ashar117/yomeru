package eu.kanade.tachiyomi.data.epub

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import eu.kanade.domain.manga.interactor.ImportEpub
import eu.kanade.domain.manga.interactor.ParseEpubPreview
import eu.kanade.tachiyomi.data.notification.NotificationReceiver
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.notificationBuilder
import eu.kanade.tachiyomi.util.system.notify
import eu.kanade.tachiyomi.util.system.setForegroundSafely
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Turns everything picked into EPUBs and adds it to the library, also after the import screen is gone. */
class EpubImportJob(private val context: Context, workerParams: WorkerParameters) :
    CoroutineWorker(context, workerParams) {

    data class Novel(val title: String, val files: List<ImportEpub.ImportFile>)

    /** Without a [total] nobody knows yet how long it takes. */
    data class Progress(val title: String, val step: String, val done: Int = 0, val total: Int = 0)

    private class Request(
        val novels: List<Novel>,
        val addToLibrary: Boolean,
        val categoryId: Long?,
        val errors: List<String>,
        val onStart: (Novel) -> Unit,
        val onDone: (Novel) -> Unit,
    )

    private val importEpub = ImportEpub()
    private val parser = ParseEpubPreview()

    private val openApp = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
        PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE)
    }

    private val progressNotification = context.notificationBuilder(Notifications.CHANNEL_MASS_IMPORT) {
        setSmallIcon(android.R.drawable.stat_sys_download)
        setContentTitle("Importing")
        setContentIntent(openApp)
        setOngoing(true)
        setOnlyAlertOnce(true)
        addAction(
            android.R.drawable.ic_menu_close_clear_cancel,
            context.stringResource(MR.strings.action_cancel),
            context.workManager.createCancelPendingIntent(id),
        )
    }
    private var notifiedAt = 0L

    override suspend fun doWork(): Result {
        val current = requests.remove(id)
        return try {
            // Also after a cut, because only then does Android take away the notification that it has put back
            setForegroundSafely()
            if (current == null) {
                // The files of the import that was cut off are still there
                context.cacheDir.listFiles { file ->
                    file.name.startsWith("book_import_") || file.name.startsWith("PDFBox")
                }?.forEach { it.delete() }
                notifyDone("Import stopped", "Android closed Yomeru before the import was done. Please start it again.")
                // A failure would take the imports with it that are waiting behind this one
                return Result.success()
            }
            val result = withContext(Dispatchers.IO) { import(current) }
            val title = when (result.successCount) {
                0 -> "Import failed"
                1 -> "Your book is ready"
                else -> "${result.successCount} books are ready"
            }
            notifyDone(
                title = title,
                text = result.errors.joinToString("\n").ifEmpty { current.novels.joinToString { it.title } },
                mangaId = result.mangaIds.singleOrNull(),
            )
            results.emit(result)
            Result.success()
        } catch (e: CancellationException) {
            // Android also stops an import that goes on in the background for long, and the rest needs another try.
            val isFromUser = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                stopReason == WorkInfo.STOP_REASON_CANCELLED_BY_APP
            if (isFromUser) current?.run { novels.forEach(onDone) }
            throw e
        } finally {
            progress.value = null
            context.cancelNotification(Notifications.ID_BOOK_IMPORT_PROGRESS)
            // Android keeps only 512 of these, and forgets the oldest first, which is the one for the folder of the app.
            current?.novels?.flatMap { it.files }?.forEach {
                runCatching { context.contentResolver.releasePersistableUriPermission(it.uri, ACCESS) }
            }
        }
    }

    private suspend fun import(request: Request): ImportEpub.Result {
        val errors = request.errors.toMutableList()
        val done = request.novels.mapNotNull { novel ->
            request.onStart(novel)
            val files = if (novel.files.all { it.fileName.endsWith(".html") || it.fileName.endsWith(".txt") }) {
                // Web pages are often chapters, and as files of their own each would count as a volume.
                listOfNotNull(convert(novel.files, novel.title, errors))
            } else {
                novel.files.mapNotNull { file ->
                    if (file.isEpub()) file else convert(listOf(file), file.title, errors)
                }
            }
            currentCoroutineContext().ensureActive()
            request.onDone(novel)
            if (files.isEmpty()) return@mapNotNull null

            show(Progress(novel.title, "Adding the book"), now = true)
            // This is quick, and stopping halfway would leave half a book in the library.
            withContext(NonCancellable) {
                try {
                    importEpub.execute(
                        context = context,
                        files = files,
                        customTitle = novel.title,
                        combineAsOne = files.size > 1,
                        autoAddToLibrary = request.addToLibrary,
                        categoryId = request.categoryId,
                        forceUniqueFolderName = true,
                        onProgress = { _, _, _ -> },
                    )
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Import of ${novel.title} failed" }
                    errors += "${novel.title}: ${e.message.orEmpty()}"
                    null
                }
            }
        }
        errors += done.flatMap { it.errors }
        return ImportEpub.Result(
            successCount = done.sumOf { it.successCount },
            errorCount = errors.size,
            errors = errors,
            importedUris = done.flatMap { it.importedUris }.distinct(),
            mangaIds = done.flatMap { it.mangaIds },
        )
    }

    private fun ImportEpub.ImportFile.isEpub() = fileName.endsWith(".epub", ignoreCase = true)

    private suspend fun convert(
        files: List<ImportEpub.ImportFile>,
        title: String,
        errors: MutableList<String>,
    ): ImportEpub.ImportFile? {
        val file = files.first()
        show(Progress(title, "Opening the file"), now = true)
        return try {
            val epub = parser.convert(context, files, title) { page, pages ->
                show(Progress(title, "Page %,d of %,d".format(page, pages), page, pages), now = page == pages)
            }
            file.copy(
                title = title,
                uri = epub.uri,
                fileName = epub.fileName,
                author = epub.author,
                description = epub.description,
                coverUri = epub.coverUri,
                genres = epub.genres,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e) { "Conversion of ${file.fileName} failed" }
            errors += "${file.fileName}: ${e.message}"
            null
        }
    }

    private fun show(current: Progress, now: Boolean = false) {
        progress.value = current
        if (!now && System.currentTimeMillis() - notifiedAt < PROGRESS_NOTIFY_INTERVAL_MS) return
        notifiedAt = System.currentTimeMillis()
        progressNotification
            .setContentTitle(current.title)
            .setContentText(current.step)
            .setProgress(current.total, current.done, current.total == 0)
        context.notify(Notifications.ID_BOOK_IMPORT_PROGRESS, progressNotification.build())
    }

    private fun notifyDone(title: String, text: String, mangaId: Long? = null) {
        context.notify(Notifications.ID_BOOK_IMPORT_COMPLETE, Notifications.CHANNEL_MASS_IMPORT) {
            setSmallIcon(android.R.drawable.stat_sys_download_done)
            setContentTitle(title)
            setContentText(text)
            setStyle(NotificationCompat.BigTextStyle().bigText(text))
            setContentIntent(mangaId?.let { NotificationReceiver.openEntryPendingActivity(context, it) } ?: openApp)
            setAutoCancel(true)
        }
    }

    override suspend fun getForegroundInfo() = ForegroundInfo(
        Notifications.ID_BOOK_IMPORT_PROGRESS,
        progressNotification.build(),
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        },
    )

    companion object {
        private const val TAG = "EpubImport"
        private const val PROGRESS_NOTIFY_INTERVAL_MS = 500L
        private const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        // Kept in memory only, so a PDF that crashes the app isn't tried again at every start.
        private val requests = ConcurrentHashMap<UUID, Request>()

        val progress = MutableStateFlow<Progress?>(null)

        /** Only reaches a screen that is open when the import ends. The notification tells everyone else. */
        val results = MutableSharedFlow<ImportEpub.Result>()

        /**
         * [errors] are what went wrong before, and show up in the result. [onStart] is called before a novel is opened,
         * and [onDone] for each one that doesn't need another try, so not when Android closes the app before.
         */
        fun start(
            context: Context,
            novels: List<Novel>,
            addToLibrary: Boolean = true,
            categoryId: Long? = null,
            errors: List<String> = emptyList(),
            onStart: (Novel) -> Unit = {},
            onDone: (Novel) -> Unit = {},
        ) {
            val work = OneTimeWorkRequestBuilder<EpubImportJob>().addTag(TAG).build()
            requests[work.id] = Request(novels, addToLibrary, categoryId, errors, onStart, onDone)
            progress.compareAndSet(null, Progress(novels.firstOrNull()?.title.orEmpty(), "Starting"))
            context.workManager.enqueueUniqueWork(TAG, ExistingWorkPolicy.APPEND_OR_REPLACE, work)
        }

        fun stop(context: Context) {
            requests.clear()
            context.workManager.cancelUniqueWork(TAG)
            progress.value = null
        }
    }
}
