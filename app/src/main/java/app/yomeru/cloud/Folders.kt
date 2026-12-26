package app.yomeru.cloud

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import app.yomeru.cloud.BookSync.Stamp
import app.yomeru.cloud.CloudAccount.Companion.CUSTOM_SOURCES
import app.yomeru.cloud.CloudAccount.Companion.FONTS
import app.yomeru.cloud.CloudAccount.Companion.MANGA
import app.yomeru.cloud.CloudAccount.Companion.NOVELS
import app.yomeru.cloud.CloudAccount.Companion.PLUGINS
import com.hippo.unifile.UniFile
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.tachiyomi.jsplugin.JsPluginManager
import eu.kanade.tachiyomi.source.custom.CustomSourceManager
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.interactor.GetMangaByUrlAndSourceId
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.source.local.LocalNovelSource
import tachiyomi.source.local.LocalSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** The folders with what isn't part of the library itself, by the name they have in the cloud. */
typealias Folders = Map<String, UniFile>

/** What the user put into the app. Downloads aren't in here, because they can be downloaded again. */
fun ownFolders(context: Context): Folders {
    val storage = Injekt.get<StorageManager>()
    return mapOf(
        NOVELS to storage.getLocalNovelSourceDirectory(),
        MANGA to storage.getLocalSourceDirectory(),
        PLUGINS to storage.getLNReaderPluginsDirectory(),
        FONTS to storage.getFontsDirectory(),
        CUSTOM_SOURCES to UniFile.fromFile(File(context.filesDir, CUSTOM_SOURCES).apply { mkdirs() }),
    ).orFail()
}

fun Map<String, UniFile?>.orFail(): Folders = mapValues { it.value ?: throw noFolder() }

fun noFolder() = IOException("Yomeru can't open its storage folder. Choose it again under Data and storage.")

/** Tells the app about a file that just came from another phone. */
suspend fun showNewFile(path: String, file: UniFile) {
    // The library only says where the cover was on the old phone.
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

/** The app reads some folders only when it starts. */
suspend fun loadNewFiles(folders: Set<String>) {
    if (PLUGINS in folders) Injekt.get<JsPluginManager>().loadInstalledPlugins()
    if (CUSTOM_SOURCES in folders) Injekt.get<CustomSourceManager>().loadAllSources()
}

class FolderEntry(val name: String, val file: UniFile, val isFolder: Boolean, val stamp: Stamp)

/** Every file in the folders by its path in the cloud. */
fun Folders.files(): Map<String, FolderEntry> = flatMap { (name, folder) -> folder.filesBelow(name) }.toMap()

/** Names like ".." would lead out of the folder, and nobody would find the others again on the phone. */
fun Folders.canHold(path: String) =
    path.substringBefore('/', "") in this && path.split('/').none(::isIgnored)

/** Android or the memory card doesn't take a file, mostly because of its name. */
class NoFileException(message: String) : IOException(message)

/** Lets [write] fill the file at [path], which then has to have that [size] if it is known. */
suspend fun Folders.save(path: String, size: Long? = null, write: suspend (OutputStream) -> Unit): UniFile {
    val parts = path.split('/')
    val folder = parts.subList(1, parts.lastIndex).fold(getValue(parts.first())) { parent, name ->
        parent.findFile(name)?.takeIf { it.isDirectory } ?: parent.createDirectory(name).orFail(name)
    }
    // Putting the file there would delete a whole book, and the sync would do the same on all other phones.
    if (folder.findFile(parts.last())?.isDirectory == true) throw NoFileException("There is a folder at $path")
    // Under its real name only once it is complete, because half a book would never be downloaded again.
    val temporary = parts.last() + PART
    folder.findFile(temporary)?.delete()
    val part = folder.createFile(temporary).orFail(temporary)
    try {
        part.openOutputStream().use { write(it) }
        if (size != null && part.length() != size) throw IOException("The download of ${parts.last()} was cut off")
    } catch (e: Exception) {
        part.delete()
        throw e
    }
    folder.findFile(parts.last())?.delete()
    if (!part.renameTo(parts.last())) throw IOException("Couldn't save ${parts.last()}")
    return folder.findFile(parts.last()).orFail(parts.last())
}

private fun UniFile?.orFail(name: String) =
    this ?: throw NoFileException("Couldn't create $name in the storage folder")

private const val PART = ".part"

private fun isIgnored(name: String) =
    name.isEmpty() || name.startsWith(".") || name.endsWith(PART) || name.endsWith(".tmp")

fun UniFile.stamp() = Stamp(length(), lastModified())

private fun UniFile.filesBelow(path: String): List<Pair<String, FolderEntry>> {
    val entries = if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
        query()
    } else {
        listFiles()?.map { FolderEntry(it.name.orEmpty(), it, it.isDirectory, it.stamp()) }
    }
    // It must not look empty, or everything would be downloaded again.
    if (entries == null) throw IOException("Couldn't read the folder $path")
    return entries.flatMap {
        val name = it.name
        when {
            isIgnored(name) -> emptyList()
            it.isFolder -> it.file.filesBelow("$path/$name")
            else -> listOf("$path/$name" to it)
        }
    }
}

/** What is in a folder from the system's picker. UniFile would ask Android three more times for every file. */
private fun UniFile.query(): List<FolderEntry>? {
    val context = Injekt.get<Application>()
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getDocumentId(uri))
    val columns = arrayOf(
        Document.COLUMN_DOCUMENT_ID,
        Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE,
        Document.COLUMN_LAST_MODIFIED,
    )
    return context.contentResolver.query(children, columns, null, null, null)?.use { row ->
        buildList {
            while (row.moveToNext()) {
                val file = DocumentsContract.buildDocumentUriUsingTree(uri, row.getString(0))
                add(
                    FolderEntry(
                        name = row.getString(1).orEmpty(),
                        file = UniFile.fromUri(context, file)!!,
                        isFolder = row.getString(2) == Document.MIME_TYPE_DIR,
                        stamp = Stamp(size = row.getLong(3), modified = row.getLong(4)),
                    ),
                )
            }
        }
    }
}
