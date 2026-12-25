package app.yomeru.cloud

import android.app.Application
import android.content.ContentResolver
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.hippo.unifile.UniFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.IOException

/**
 * Keeps the files that aren't part of the library itself in the cloud: imported books, plugins and fonts.
 *
 * [folders] are the folders on this phone by their name in the cloud, and [memory] is where it remembers what was on
 * both sides after the last sync.
 *
 * shortcut: every file is a transfer of its own, which is fine for books that are one EPUB each. Pack the small files
 * of a folder together if people sync books made of thousands of text files.
 */
class BookSync(
    private val storage: CloudStorage,
    private val folders: Map<String, UniFile>,
    private val memory: File,
) {

    /** What a file looked like. If neither changed, the file didn't either. */
    @Serializable
    data class Stamp(val size: Long, val modified: Long)

    @Serializable
    data class Known(val here: Stamp, val cloud: Stamp)

    enum class Step { UPLOAD, DOWNLOAD }

    private class Entry(val name: String, val file: UniFile, val isFolder: Boolean, val stamp: Stamp)

    /**
     * [cloud] is a fresh list of what is there. Files at or below one of the [deleted] paths go away in the cloud
     * first. With [canTransfer] false it only finds out how many files wait. Returns how many still do.
     */
    suspend fun sync(
        cloud: List<CloudFile>,
        deleted: Set<String>,
        canTransfer: Boolean,
        onProgress: suspend (path: String, done: Int, total: Int) -> Unit,
        onDownloaded: suspend (path: String, file: UniFile) -> Unit,
    ): Int {
        // An empty cloud was emptied by somebody or belongs to a new account, so every book has to go there again.
        if (cloud.isEmpty()) memory.delete()
        val known = remembered().toMutableMap()
        val here = folders.flatMap { (name, folder) -> folder.filesBelow(name) }.toMap()

        val (gone, remaining) = cloud.partition { file ->
            deleted.any { file.path == it || file.path.startsWith("$it/") }
        }
        gone.forEach { storage.delete(it) }
        known -= known.keys.filter { path -> deleted.any { path == it || path.startsWith("$it/") } }.toSet()

        // Names like ".." would lead out of the folder, and the sync wouldn't find the others again on the phone.
        val there = remaining.filter {
            it.path.substringBefore('/', "") in folders && it.path.split('/').none(::isIgnored)
        }.associateBy { it.path }
        val stamps = here.mapValues { it.value.stamp }
        val steps = plan(stamps, there.mapValues { it.value.stamp() }, known)
        if (!canTransfer) return steps.size

        val uploaded = mutableMapOf<String, Stamp>()
        try {
            steps.entries.forEachIndexed { index, (path, step) ->
                onProgress(path, index, steps.size)
                when (step) {
                    Step.UPLOAD -> {
                        val file = here.getValue(path).file
                        val stamp = file.stamp()
                        storage.upload(path, file, there[path])
                        uploaded[path] = stamp
                    }
                    Step.DOWNLOAD -> {
                        val file = there.getValue(path)
                        val copy = download(file)
                        known[path] = Known(copy.stamp(), file.stamp())
                        onDownloaded(path, copy)
                    }
                }
            }
        } finally {
            // Only the cloud knows when it got them. What isn't remembered is looked at again next time.
            val arrived = if (uploaded.isEmpty()) {
                emptyList()
            } else {
                runCatching {
                    storage.list()
                }.getOrDefault(emptyList())
            }
            arrived.forEach { file -> uploaded[file.path]?.let { known[file.path] = Known(it, file.stamp()) } }
            here.keys.intersect(there.keys).minus(steps.keys).forEach { path ->
                // As it was at the start, so that what changed in the meantime still goes up next time.
                known[path] = Known(stamps.getValue(path), there.getValue(path).stamp())
            }
            memory.parentFile?.mkdirs()
            memory.writeText(Json.encodeToString(known.toMap()))
        }
        return 0
    }

    private fun remembered(): Map<String, Known> =
        runCatching { Json.decodeFromString<Map<String, Known>>(memory.readText()) }.getOrDefault(emptyMap())

    private suspend fun download(file: CloudFile): UniFile {
        val parts = file.path.split('/')
        val folder = parts.subList(1, parts.lastIndex).fold(folders.getValue(parts.first())) { parent, name ->
            parent.findFile(name)?.takeIf { it.isDirectory } ?: parent.createDirectory(name).orFail(name)
        }
        // Under its real name only once it is complete, because half a book would never be downloaded again.
        val temporary = parts.last() + PART
        folder.findFile(temporary)?.delete()
        val part = folder.createFile(temporary).orFail(temporary)
        try {
            part.openOutputStream().use { storage.downloadTo(it, file) }
            if (part.length() != file.size) throw IOException("The download of ${parts.last()} was cut off")
        } catch (e: Exception) {
            part.delete()
            throw e
        }
        folder.findFile(parts.last())?.delete()
        if (!part.renameTo(parts.last())) throw IOException("Couldn't save ${parts.last()}")
        return folder.findFile(parts.last()).orFail(parts.last())
    }

    private fun UniFile?.orFail(name: String) = this ?: throw IOException("Couldn't create $name in the storage folder")

    companion object {
        private const val PART = ".part"

        private fun UniFile.stamp() = Stamp(length(), lastModified())
        private fun CloudFile.stamp() = Stamp(size, modified)

        private fun isIgnored(name: String) =
            name.isEmpty() || name.startsWith(".") || name.endsWith(PART) || name.endsWith(".tmp")

        private fun UniFile.filesBelow(path: String): List<Pair<String, Entry>> {
            val entries = if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
                query()
            } else {
                listFiles()?.map { Entry(it.name.orEmpty(), it, it.isDirectory, it.stamp()) }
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
        private fun UniFile.query(): List<Entry>? {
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
                            Entry(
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

        /**
         * A file missing here comes back, because deleting a book in Yomeru deletes it in the cloud first. A file
         * missing in the cloud that was there before was deleted by another phone. It stays here but doesn't go up
         * again.
         */
        fun plan(here: Map<String, Stamp>, cloud: Map<String, Stamp>, known: Map<String, Known>): Map<String, Step> {
            val steps = linkedMapOf<String, Step>()
            for (path in here.keys + cloud.keys) {
                val was = known[path]
                val isNewHere = here[path] != was?.here
                val step = when {
                    path !in here -> Step.DOWNLOAD
                    path !in cloud -> Step.UPLOAD.takeIf { isNewHere }
                    // Two files of the same name that never met: neither may replace the other.
                    was == null -> null
                    isNewHere -> Step.UPLOAD
                    cloud[path] != was.cloud -> Step.DOWNLOAD
                    else -> null
                }
                if (step != null) steps[path] = step
            }
            return steps
        }
    }
}
