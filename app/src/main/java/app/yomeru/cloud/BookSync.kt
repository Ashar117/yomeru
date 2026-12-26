package app.yomeru.cloud

import com.hippo.unifile.UniFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.io.File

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
    private val folders: Folders,
    private val memory: File,
) {

    /** What a file looked like. If neither changed, the file didn't either. */
    @Serializable
    data class Stamp(val size: Long, val modified: Long)

    @Serializable
    data class Known(val here: Stamp, val cloud: Stamp)

    enum class Step { UPLOAD, DOWNLOAD }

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
        val here = folders.files()

        val (gone, remaining) = cloud.partition { file ->
            deleted.any { file.path == it || file.path.startsWith("$it/") }
        }
        gone.forEach { storage.delete(it) }
        known -= known.keys.filter { path -> deleted.any { path == it || path.startsWith("$it/") } }.toSet()

        val there = remaining.filter { folders.canHold(it.path) }.associateBy { it.path }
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
                    Step.DOWNLOAD -> try {
                        val file = there.getValue(path)
                        val copy = folders.save(path, file.size) { storage.downloadTo(it, file) }
                        known[path] = Known(copy.stamp(), file.stamp())
                        onDownloaded(path, copy)
                    } catch (e: NoFileException) {
                        // One bad name must not hold up all the other files.
                        logcat(LogPriority.WARN, e) { "This phone can't take $path" }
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

    companion object {
        private fun CloudFile.stamp() = Stamp(size, modified)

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
