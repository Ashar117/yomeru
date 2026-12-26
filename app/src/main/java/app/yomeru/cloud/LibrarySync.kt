package app.yomeru.cloud

import com.hippo.unifile.UniFile
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.random.Random

/** What [LibrarySync] needs from the library on this phone. */
interface Library {

    suspend fun isEmpty(): Boolean

    /** Writes the whole library into [file]. */
    suspend fun write(file: File)

    /** Is the same for two files of this phone with the same content. */
    suspend fun fingerprint(file: File): String

    /** Turns an empty library into the one in [file], settings included. */
    suspend fun restore(file: File)

    /** Takes over what changed between [base] and [theirs]. Without a [base] it only adds. */
    suspend fun merge(base: File?, theirs: File)
}

/**
 * Keeps the library on this phone and the one in the cloud the same.
 *
 * Every change goes into a new file, and no phone ever writes over one. The name of a file says which files it was made
 * from. So a phone can always find the file that it and the newest one go back to, and the difference to that one is
 * what either side changed. This works like merging in git and needs neither a clock nor a server that knows about
 * Yomeru. If two phones upload at the same moment, the next one to sync brings both together.
 *
 * [dir] holds what this phone remembers. `base` is the file its library was last brought in line with, and `pending` is
 * an upload that may or may not have arrived.
 */
class LibrarySync(
    private val storage: CloudStorage,
    private val library: Library,
    private val dir: File,
    device: String,
) {

    private val device = device.replace(Regex("""[^\w.-]+"""), "_")

    private class Snapshot(val name: String, val number: Int, val id: String, val parents: List<String>)

    private val fingerprint = File(dir, "fingerprint")

    // The names start with the number, so the last one is the newest.
    private fun remembered(kind: String) = File(dir, kind).listFiles()?.maxByOrNull { it.name }

    private fun remember(kind: String, file: File): File {
        // The new file is in place before the old one goes, so there is always at least one.
        val old = File(dir, kind).listFiles().orEmpty().filter { it.name != file.name }
        val new = File(dir, "$kind/${file.name}").also { it.parentFile?.mkdirs() }
        if (!file.renameTo(new)) throw IOException("Couldn't write to ${new.parent}")
        old.forEach { it.delete() }
        return new
    }

    /** [cloud] is a fresh list of what is there. */
    suspend fun sync(cloud: List<CloudFile>) {
        val files = cloud.filter { it.path.startsWith(FOLDER) }.associateBy { it.path.removePrefix(FOLDER) }
        val snapshots = files.keys.mapNotNull(::parse).associateBy { it.id }
        val newest = snapshots.values.maxWithOrNull(compareBy({ it.number }, { it.id }))
        dir.mkdirs()

        suspend fun fetch(snapshot: Snapshot): File {
            val remote = files.getValue(snapshot.name)
            val file = File(dir, snapshot.name)
            if (remote.size > dir.usableSpace) throw IOException("There is no room on this phone for your library")
            try {
                file.outputStream().use { storage.downloadTo(it, remote) }
                if (file.length() != remote.size) throw IOException("The download of your library was cut off")
            } catch (e: Exception) {
                file.delete()
                throw e
            }
            return file
        }

        remembered("pending")?.let { if (it.name in files) settle(it) else it.delete() }
        val baseFile = remembered("base")
        val base = baseFile?.let { parse(it.name) }
        val own = File(dir, "own")

        if (base == null && library.isEmpty()) {
            if (newest == null) return
            val file = fetch(newest)
            library.restore(file)
            library.write(own)
            fingerprint.writeText(library.fingerprint(own))
            remember("base", file)
            return
        }

        val common = base?.let { newest?.let { newest -> findCommon(base, newest, snapshots) } }
        val theirs = newest?.takeIf { it.id != base?.id }?.let { fetch(it) }
        val before = if (theirs == null || common?.id == base?.id) baseFile else common?.let { fetch(it) }

        // shortcut: what changes here during the merge goes up with the next change and not with this sync. Compare the
        // library before and after the merge if merging ever takes longer than a moment.
        library.write(own)
        val isAhead = newest == null || base == null || common?.id != base.id || !fingerprint.exists() ||
            fingerprint.readText() != library.fingerprint(own)
        if (theirs != null) {
            library.merge(before, theirs)
            library.write(own)
            if (!isAhead) fingerprint.writeText(library.fingerprint(own))
            remember("base", theirs)
        }
        if (!isAhead) return

        val parents = listOfNotNull(newest, base)
        val number = (parents.maxOfOrNull { it.number } ?: 0) + 1
        // Nobody would read a name with more digits, but the clean-up below would take the real files along.
        if (number > MAX_NUMBER) throw IOException("Please delete ${newest?.name} in the folder Yomeru/library")
        // Not with the digits of Arabic or Persian, which no phone would read.
        val name = "%06d %s %08x %s.tachibk".format(
            Locale.ROOT,
            number,
            device,
            Random.nextInt(),
            parents.map { it.id }.distinct().joinToString("+").ifEmpty { "new" },
        )
        val pending = remember("pending", own.copyTo(File(dir, name), overwrite = true))
        storage.upload(FOLDER + name, UniFile.fromFile(pending)!!)
        settle(pending)
        snapshots.values.filter { it.number <= number - KEEP }.forEach {
            // Old versions that stay a bit longer don't hurt.
            runCatching { storage.delete(files.getValue(it.name)) }
        }
        dir.listFiles().orEmpty().filter { it.isFile && it != fingerprint }.forEach { it.delete() }
    }

    /** The upload arrived, so it is what this phone and the cloud agree on. */
    private suspend fun settle(pending: File) {
        fingerprint.writeText(library.fingerprint(pending))
        remember("base", pending)
    }

    /** The newest file that both go back to, or null if there is none. */
    private fun findCommon(base: Snapshot, newest: Snapshot, cloud: Map<String, Snapshot>): Snapshot? {
        val known = cloud + (base.id to base)
        fun lineage(id: String): Set<String> {
            val found = mutableSetOf<String>()
            var open = setOf(id)
            // Each file only once, or files that name each other as parents would go on forever.
            while (found.addAll(open)) open = open.flatMap { known[it]?.parents.orEmpty() }.toSet()
            return found
        }

        val common = (lineage(base.id) intersect lineage(newest.id)).mapNotNull { known[it] }.maxByOrNull { it.number }
        // shortcut: a phone that was away while all files it knew were cleaned up can't tell whether its last upload
        // was ever merged, so it assumes that. Raise KEEP if two phones upload in the same second often and then rest
        // for weeks.
        return common ?: base.takeIf { it.number < cloud.values.minOf { file -> file.number } - 1 }
    }

    companion object {
        const val FOLDER = "library/"

        /** So many of the newest versions stay in the cloud. */
        const val KEEP = 10

        private const val MAX_NUMBER = 999_999_999

        private val NAME = Regex("""(\d{1,9}) [^\s/]+ ([0-9a-f]{8}) (new|[0-9a-f]{8}(?:\+[0-9a-f]{8})?)\.tachibk""")

        private fun parse(name: String) = NAME.matchEntire(name)?.destructured?.let { (number, id, parents) ->
            Snapshot(name, number.toInt(), id, parents.split('+'))
        }
    }
}
