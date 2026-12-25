package app.yomeru.cloud

import android.app.Application
import android.os.Build
import com.hippo.unifile.UniFile
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.tachiyomi.jsplugin.JsPluginManager
import eu.kanade.tachiyomi.source.custom.CustomSourceManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.minusAssign
import tachiyomi.core.common.preference.plusAssign
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.interactor.GetMangaByUrlAndSourceId
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.source.local.LocalNovelSource
import tachiyomi.source.local.LocalSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.IOException

/** All of this is app state, so a backup never contains the way into the cloud. */
class CloudPreferences(store: PreferenceStore) {
    val storage = store.getString(Preference.appStateKey("cloud_storage"), "")
    val account = store.getString(Preference.appStateKey("cloud_account"), "")
    val address = store.getString(Preference.appStateKey("cloud_address"), "https://app.koofr.net/dav/Koofr")
    val user = store.getString(Preference.appStateKey("cloud_user"), "")
    val password = store.getString(Preference.appStateKey("cloud_password"), "")
    val lastSync = store.getLong(Preference.appStateKey("cloud_last_sync"), 0)
    val lastError = store.getString(Preference.appStateKey("cloud_last_error"), "")

    /** How many books and other files wait for Wi-Fi. */
    val waiting = store.getInt(Preference.appStateKey("cloud_waiting"), 0)

    /** Paths in the cloud of what the user deleted here. */
    val deleted = store.getStringSet(Preference.appStateKey("cloud_deleted"), emptySet())
}

/** Who is signed in where, and the sync between this phone and that cloud. */
class CloudAccount(private val context: Application, store: PreferenceStore) {

    val preferences = CloudPreferences(store)

    /** Every kind of account Yomeru offers. A new one only has to be added here. */
    val storages: List<CloudStorage> = listOf(GoogleDrive(context, preferences), WebDav(preferences))

    /** Where the user is signed in. */
    val storage get() = storages.find { it.id == preferences.storage.get() }

    private val _progress = MutableStateFlow<String?>(null)

    /** What the sync does right now, or null if there is none. */
    val progress: StateFlow<String?> = _progress.asStateFlow()

    private val dir = File(context.filesDir, "cloud")
    private val mutex = Mutex()

    /** Signing in to the same account again goes on where the last sync stopped. */
    suspend fun signIn(storage: CloudStorage, account: String) {
        mutex.withLock {
            if (storage.id != preferences.storage.get() || account != preferences.account.get()) forgetSync()
            preferences.lastError.delete()
            preferences.account.set(account)
            preferences.storage.set(storage.id)
        }
        CloudSyncJob.start(context)
    }

    /** The library stays on this phone and in the cloud. */
    suspend fun signOut() {
        CloudSyncJob.stop(context)
        val old = storage
        mutex.withLock {
            forgetSync()
            with(preferences) { listOf(storage, account, address, user, password, lastError) }.forEach { it.delete() }
        }
        old?.signOut()
    }

    private fun forgetSync() {
        dir.deleteRecursively()
        with(preferences) { listOf(lastSync, waiting, deleted) }.forEach { it.delete() }
    }

    /** What the user deletes here goes away in the cloud as well. Files that are just missing come back from there. */
    fun onDeleted(folder: String, name: String) {
        if (storage != null) preferences.deleted += "$folder/$name"
    }

    /**
     * The library itself is always synced, books and other files only with [canTransferFiles]. [onTransfer] is called
     * before each of them. Returns how many still wait.
     */
    suspend fun sync(canTransferFiles: Boolean, onTransfer: suspend (String) -> Unit): Int = mutex.withLock {
        val storage = storage ?: return 0
        try {
            _progress.value = ""
            // The library file names the sources, and they load after the app has started.
            Injekt.get<SourceManager>().isInitialized.first { it }
            val storageManager = Injekt.get<StorageManager>()
            val folders = mapOf(
                NOVELS to storageManager.getLocalNovelSourceDirectory(),
                MANGA to storageManager.getLocalSourceDirectory(),
                PLUGINS to storageManager.getLNReaderPluginsDirectory(),
                FONTS to storageManager.getFontsDirectory(),
                CUSTOM_SOURCES to UniFile.fromFile(File(context.filesDir, CUSTOM_SOURCES).apply { mkdirs() }),
            ).mapValues { it.value ?: throw noFolder() }

            // The highlights are in the storage folder and not in the database. In a new folder they are missing, but
            // nobody deleted them. Without its memory the sync only adds, so they come back.
            val quotes = storageManager.getQuotesDirectory() ?: throw noFolder()
            val library = File(dir, "library")
            if (quotes.findFile(SYNCED) == null) library.deleteRecursively()

            val cloud = storage.list()
            LibrarySync(storage, AppLibrary(context), library, Build.MODEL).sync(cloud)
            if (quotes.findFile(SYNCED) == null) quotes.createFile(SYNCED)

            val deleted = preferences.deleted.get()
            val changed = mutableSetOf<String>()
            val waiting = BookSync(storage, folders, File(dir, "files.json")).sync(
                cloud,
                deleted,
                canTransferFiles,
                onProgress = { path, done, total ->
                    val step = "${done + 1}/$total ${path.substringAfter('/')}"
                    _progress.value = step
                    onTransfer(step)
                },
                onDownloaded = { path, file ->
                    changed += path.substringBefore('/')
                    showCover(path, file)
                },
            )
            deleted.forEach { preferences.deleted -= it }
            if (PLUGINS in changed) Injekt.get<JsPluginManager>().loadInstalledPlugins()
            if (CUSTOM_SOURCES in changed) Injekt.get<CustomSourceManager>().loadAllSources()
            preferences.waiting.set(waiting)
            preferences.lastSync.set(System.currentTimeMillis())
            preferences.lastError.delete()
            waiting
        } finally {
            _progress.value = null
        }
    }

    private fun noFolder() = IOException(
        "Yomeru can't open its storage folder. Choose it again under Data and storage.",
    )

    /** The library file only says where the cover was on the old phone. */
    private suspend fun showCover(path: String, file: UniFile) {
        val (folder, book, name) = path.split('/').takeIf { it.size == 3 } ?: return
        val sourceId = mapOf(NOVELS to LocalNovelSource.ID, MANGA to LocalSource.ID)[folder] ?: return
        if (!name.startsWith("cover.", ignoreCase = true)) return
        val manga = Injekt.get<GetMangaByUrlAndSourceId>().await(book, sourceId) ?: return
        val cover = file.uri.toString()
        val now = System.currentTimeMillis()
        Injekt.get<UpdateManga>().await(MangaUpdate(id = manga.id, thumbnailUrl = cover, coverLastModified = now))
        Injekt.get<GetLibraryManga>().applyMangaDetailUpdate(manga.id) {
            it.copy(thumbnailUrl = cover, coverLastModified = now)
        }
    }

    companion object {
        // Folders in the cloud
        const val NOVELS = "localnovels"
        const val MANGA = "local"
        const val PLUGINS = "lnreader_plugins"
        const val FONTS = "fonts"
        const val CUSTOM_SOURCES = "custom_sources"

        private const val SYNCED = ".synced"
    }
}
