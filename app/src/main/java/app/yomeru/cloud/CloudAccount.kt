package app.yomeru.cloud

import android.app.Application
import android.os.Build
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
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

/** All of this is app state, so a backup never contains the way into the cloud. */
class CloudPreferences(store: PreferenceStore) {
    val storage = store.getString(Preference.appStateKey("cloud_storage"), "")
    val account = store.getString(Preference.appStateKey("cloud_account"), "")
    val address = store.getString(Preference.appStateKey("cloud_address"), "https://app.koofr.net/dav/Koofr")
    val user = store.getString(Preference.appStateKey("cloud_user"), "")
    val password = store.getString(Preference.appStateKey("cloud_password"), "")

    /** All that is needed to get into the cloud */
    val login = listOf(storage, account, address, user, password)

    val lastSync = store.getLong(Preference.appStateKey("cloud_last_sync"), 0)
    val lastError = store.getString(Preference.appStateKey("cloud_last_error"), "")

    /** Until when the app leaves the cloud alone, unless the user asks for a sync. */
    val pausedUntil = store.getLong(Preference.appStateKey("cloud_paused_until"), 0)

    val problem = listOf(lastError, pausedUntil)

    /** How many books and other files wait for Wi-Fi. */
    val waiting = store.getInt(Preference.appStateKey("cloud_waiting"), 0)

    /** Paths in the cloud of what the user deleted here. */
    val deleted = store.getStringSet(Preference.appStateKey("cloud_deleted"), emptySet())
}

/** Who is signed in where, and the sync between this phone and that cloud. */
class CloudAccount(private val context: Application, store: PreferenceStore) {

    val preferences = CloudPreferences(store)

    /** Every kind of account Yomeru offers. A new one only has to be added here. */
    val storages: List<CloudStorage> = listOf(WebDav(preferences))

    /** Where the user is signed in. */
    val storage get() = storages.find { it.id == preferences.storage.get() }

    private val _progress = MutableStateFlow<String?>(null)

    /** What the sync does right now, or null if there is none. */
    val progress: StateFlow<String?> = _progress.asStateFlow()

    /** After a refused password. No pause is longer than a day, unless the clock was wrong. */
    val isPaused get() =
        preferences.pausedUntil.get() - System.currentTimeMillis() in 1..1.days.inWholeMilliseconds

    fun pauseFor(time: Duration) = preferences.pausedUntil.set(System.currentTimeMillis() + time.inWholeMilliseconds)

    val isUnencrypted get() = preferences.address.get().startsWith("http:", ignoreCase = true)

    /** Whether files of the library may still be missing on this phone. */
    val isIncomplete get() = progress.value != null || preferences.waiting.get() > 0

    private val dir = File(context.filesDir, "cloud")

    /** Only one thing at a time may bring a library in from elsewhere. */
    val mutex = Mutex()

    /** Signing in to the same account again goes on where the last sync stopped. */
    suspend fun signIn(storage: CloudStorage, account: String) {
        mutex.withLock {
            if (storage.id != preferences.storage.get() || account != preferences.account.get()) forgetSync()
            preferences.problem.forEach { it.delete() }
            preferences.account.set(account)
            preferences.storage.set(storage.id)
        }
        CloudSyncJob.start(context)
    }

    /** The way into the cloud, only for a new phone of the same person. Empty if nobody is signed in. */
    fun login(): Map<String, String> =
        if (storage == null) emptyMap() else preferences.login.associate { it.key() to it.get() }

    /** Goes on with the [login] of the old phone, unless this phone has an account already. */
    suspend fun signIn(login: Map<String, String>) {
        val storage = storages.find { it.id == login[preferences.storage.key()] }
        if (storage == null || this.storage != null) return
        preferences.login.forEach { it.set(login[it.key()].orEmpty()) }
        signIn(storage, preferences.account.get())
    }

    /** The library stays on this phone and in the cloud. */
    suspend fun signOut() {
        CloudSyncJob.stop(context)
        val old = storage
        mutex.withLock {
            forgetSync()
            (preferences.login + preferences.problem).forEach { it.delete() }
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
            val folders = ownFolders(context)

            // The highlights are in the storage folder and not in the database. In a new folder they are missing, but
            // nobody deleted them. Without its memory the sync only adds, so they come back.
            val quotes = Injekt.get<StorageManager>().getQuotesDirectory() ?: throw noFolder()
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
                    showNewFile(path, file)
                },
            )
            deleted.forEach { preferences.deleted -= it }
            loadNewFiles(changed)
            preferences.waiting.set(waiting)
            preferences.lastSync.set(System.currentTimeMillis())
            preferences.problem.forEach { it.delete() }
            waiting
        } finally {
            _progress.value = null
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
