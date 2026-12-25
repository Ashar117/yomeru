package app.yomeru.move

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import app.yomeru.cloud.AppLibrary
import app.yomeru.cloud.CloudAccount
import app.yomeru.cloud.FolderEntry
import app.yomeru.cloud.Folders
import app.yomeru.cloud.NoFileException
import app.yomeru.cloud.canHold
import app.yomeru.cloud.files
import app.yomeru.cloud.loadNewFiles
import app.yomeru.cloud.orFail
import app.yomeru.cloud.ownFolders
import app.yomeru.cloud.save
import app.yomeru.cloud.showNewFile
import eu.kanade.tachiyomi.data.backup.BackupNotifier
import eu.kanade.tachiyomi.data.backup.create.BackupCreator
import eu.kanade.tachiyomi.data.backup.create.BackupOptions
import eu.kanade.tachiyomi.data.backup.restore.BackupRestorer
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.util.ExtensionLoader
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.buffer
import okio.source
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** How far it is. [name] is what comes next. */
data class Progress(val done: Int, val total: Int, val name: String)

/**
 * Everything Yomeru has on this phone in one zip file: the library with its places, highlights and settings first, and
 * then the books and other files. With [isMove] it is for a new phone of the same person, which also gets what a backup
 * leaves out: downloads, extensions and logins.
 *
 * It is written and read from the beginning to the end, so it can go straight from one phone to the other, and a file
 * that was cut off still brings back what came before the cut.
 */
class Everything(private val context: Application, private val isMove: Boolean) {

    /** The first thing in the file. Only a move has the [login] for the cloud. */
    @Serializable
    private data class About(val phone: String, val files: Int, val login: Map<String, String> = emptyMap())

    private val account = Injekt.get<CloudAccount>()

    private val folders: Folders by lazy {
        val storage = Injekt.get<StorageManager>()
        ownFolders(context) + if (isMove) {
            mapOf(
                "downloads" to storage.getDownloadsDirectory(),
                "translations" to storage.getTranslationsDirectory(),
            ).orFail()
        } else {
            emptyMap()
        }
    }

    /** What is here already, apart from the library. */
    fun paths(): Set<String> = folders.files().keys

    /** Collects everything apart from the files at the paths in [have], and [block] can write it somewhere. */
    suspend fun collect(have: Set<String> = emptySet(), block: suspend (Contents) -> Unit) {
        Injekt.get<SourceManager>().isInitialized.first { it }
        withTemporaryFile { library ->
            BackupCreator(context, isAutoBackup = false)
                .backup(Uri.fromFile(library), BackupOptions(privateSettings = isMove))
            block(Contents(library, folders.files().filterKeys { it !in have }))
        }
    }

    inner class Contents(private val library: File, private val files: Map<String, FolderEntry>) {

        /** The same for as long as nothing changes. */
        suspend fun fingerprint() =
            AppLibrary(context).fingerprint(library) + files.mapValues { it.value.stamp }.hashCode()

        suspend fun write(to: OutputStream, onProgress: (Progress) -> Unit) {
            val all = mapOf(LIBRARY to library::inputStream) + files.mapValues { it.value.file::openInputStream } +
                if (isMove) extensions().mapValues { it.value::inputStream } else emptyMap()
            // Most of it is packed already.
            val zip = ZipOutputStream(to).apply { setLevel(Deflater.BEST_SPEED) }
            zip.putNextEntry(ZipEntry(ABOUT))
            val login = if (isMove) account.login() else emptyMap()
            zip.write(Json.encodeToString(About(Build.MODEL, all.size, login)).toByteArray())
            all.entries.forEachIndexed { index, (path, open) ->
                currentCoroutineContext().ensureActive()
                onProgress(Progress(index, all.size, path.substringAfterLast('/')))
                val content = try {
                    open()
                } catch (e: IOException) {
                    // Deleted a moment ago, or a file nobody can read.
                    return@forEachIndexed
                }
                content.use {
                    zip.putNextEntry(ZipEntry(path))
                    it.copyTo(zip)
                }
            }
            zip.finish()
            to.flush()
        }
    }

    /** What is here already stays as it is. Returns the files this phone couldn't take. */
    suspend fun read(from: InputStream, onProgress: (Progress) -> Unit): List<String> {
        Injekt.get<SourceManager>().isInitialized.first { it }
        val zip = ZipInputStream(from)
        val about = about(zip)
        val new = mutableSetOf<String>()
        val refused = mutableListOf<String>()
        account.mutex.withLock {
            val have = paths()
            generateSequence { zip.nextEntry }.map { it.name }.forEachIndexed { index, path ->
                currentCoroutineContext().ensureActive()
                onProgress(Progress(index, about.files, path.substringAfterLast('/')))
                when {
                    path == LIBRARY -> withTemporaryFile { library ->
                        library.outputStream().use { zip.copyTo(it) }
                        // A full backup may be from anybody.
                        BackupRestorer(context, BackupNotifier(context), isSync = isMove)
                            .restore(Uri.fromFile(library), RestoreOptions())
                    }
                    isMove && path.startsWith(EXTENSIONS) -> withTemporaryFile { extension ->
                        extension.outputStream().use { zip.copyTo(it) }
                        // It only runs if its store came along or the user trusts it, like every extension.
                        ExtensionLoader.installPrivateExtensionFile(context, extension)
                    }
                    path !in have && folders.canHold(path) -> try {
                        val file = folders.save(path) { zip.copyTo(it) }
                        showNewFile(path, file)
                        new += path.substringBefore('/')
                    } catch (e: NoFileException) {
                        refused += path
                    }
                }
            }
            loadNewFiles(new)
            Injekt.get<DownloadCache>().invalidateCache()
        }
        if (isMove) account.signIn(about.login)
        return refused
    }

    private fun about(zip: ZipInputStream): About {
        if (zip.nextEntry?.name != ABOUT) throw IOException("This is no full backup of Yomeru")
        val source = zip.source().buffer()
        if (source.request(MAX_ABOUT)) throw IOException("This backup is damaged")
        return Json { ignoreUnknownKeys = true }.decodeFromString(source.buffer.readUtf8())
    }

    private fun extensions() = Injekt.get<ExtensionManager>().installedExtensionsFlow.value.mapNotNull { extension ->
        ExtensionLoader.getExtensionPackageInfoFromPkgName(context, extension.pkgName)
            ?.applicationInfo?.sourceDir?.let { EXTENSIONS + extension.pkgName to File(it) }
    }.toMap()

    private inline fun withTemporaryFile(block: (File) -> Unit) {
        val file = File.createTempFile("everything", ".tachibk", context.cacheDir)
        try {
            block(file)
        } finally {
            file.delete()
        }
    }

    companion object {
        private const val ABOUT = "yomeru.json"
        private const val LIBRARY = "library.tachibk"
        private const val EXTENSIONS = "extensions/"
        private const val MAX_ABOUT = 10_000L

        /** Tells a file with everything from an ordinary backup. */
        fun isIn(context: Context, uri: Uri): Boolean = try {
            context.contentResolver.openInputStream(uri).use { ZipInputStream(it).nextEntry?.name == ABOUT }
        } catch (e: Exception) {
            false
        }
    }
}
