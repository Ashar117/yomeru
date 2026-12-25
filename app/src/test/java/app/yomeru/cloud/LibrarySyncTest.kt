package app.yomeru.cloud

import androidx.compose.runtime.Composable
import com.hippo.unifile.UniFile
import dev.icerock.moko.resources.StringResource
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.Duration
import kotlin.random.Random

/** A cloud in memory. The hooks can let something else happen while an upload is on its way, or break it. */
class FakeCloud : CloudStorage {
    override val id = "fake"
    override val title = StringResource(0)
    override val summary = StringResource(0)
    val files = linkedMapOf<String, Pair<CloudFile, ByteArray>>()
    var beforeUpload: suspend () -> Unit = {}
    var afterUpload: suspend () -> Unit = {}
    var modified = { uploads.toLong() }
    private var uploads = 0

    @Composable
    override fun SignIn(isNew: Boolean, onSignedIn: (String) -> Unit, onDismiss: () -> Unit) = Unit

    override suspend fun list() = files.values.map { it.first }

    override suspend fun upload(path: String, content: UniFile, old: CloudFile?) {
        val bytes = content.openInputStream().use { it.readBytes() }
        beforeUpload()
        old?.let { files.remove(it.id) }
        val id = "${++uploads}"
        files[id] = CloudFile(path, bytes.size.toLong(), modified(), id) to bytes
        afterUpload()
    }

    override suspend fun download(file: CloudFile, to: OutputStream) = to.write(files.getValue(file.id).second)

    override suspend fun delete(file: CloudFile) {
        files.remove(file.id)
    }
}

class LibrarySyncTest {

    @TempDir
    lateinit var temp: File

    private val cloud = FakeCloud()

    /** A phone whose library is a set of words. */
    private inner class Phone(val name: String) : Library {
        var words = setOf<String>()
        val sync = LibrarySync(cloud, this, File(temp, name), name)

        fun sync() = runBlocking { sync.sync(cloud.list()) }

        override suspend fun isEmpty() = words.isEmpty()
        override suspend fun write(file: File) = file.writeText(words.sorted().joinToString("\n"))
        override suspend fun fingerprint(file: File) = file.readText()
        override suspend fun restore(file: File) {
            words = read(file)
        }

        override suspend fun merge(base: File?, theirs: File) {
            val old = base?.let(::read).orEmpty()
            val new = read(theirs)
            words = words + (new - old) - (old - new)
        }

        private fun read(file: File) = file.readText().split("\n").filter { it.isNotEmpty() }.toSet()
    }

    @Test
    fun `everything is back after a reinstall`() {
        Phone("old").apply { words = setOf("a", "b") }.sync()
        val new = Phone("new")
        new.sync()
        assertEquals(setOf("a", "b"), new.words)
    }

    @Test
    fun `nothing goes up while nothing changes`() {
        val a = Phone("a").apply { words = setOf("a") }
        val b = Phone("b")
        repeat(3) {
            a.sync()
            b.sync()
        }
        assertEquals(1, cloud.files.size)
    }

    @Test
    fun `signing in on a phone that has books already keeps the books of both`() {
        Phone("a").apply { words = setOf("a") }.sync()
        val b = Phone("b").apply { words = setOf("b") }
        b.sync()
        assertEquals(setOf("a", "b"), b.words)
    }

    @Test
    fun `what a phone takes back stays gone, also if another phone had it by then`() {
        val a = Phone("a").apply { words = setOf("a") }
        val b = Phone("b")
        a.sync()
        b.sync()
        b.words += "new"
        b.sync()
        a.sync()
        assertEquals(setOf("a", "new"), a.words)
        b.words -= "new"
        b.sync()
        a.sync()
        assertEquals(setOf("a"), b.words)
        assertEquals(setOf("a"), a.words)
    }

    @Test
    fun `two phones that upload at the same moment don't lose anything`() {
        val a = Phone("a").apply { words = setOf("both") }
        val b = Phone("b")
        a.sync()
        b.sync()
        a.words = setOf("from a")
        b.words += "from b"
        cloud.beforeUpload = {
            cloud.beforeUpload = {}
            b.sync.sync(cloud.list())
        }
        a.sync()
        repeat(2) {
            b.sync()
            a.sync()
        }
        assertEquals(setOf("from a", "from b"), a.words)
        assertEquals(a.words, b.words)
    }

    @Test
    fun `an upload that breaks is made up for`() {
        val a = Phone("a").apply { words = setOf("a") }
        cloud.beforeUpload = { throw IOException("offline") }
        assertThrows<IOException> { a.sync() }
        cloud.beforeUpload = {}
        cloud.afterUpload = { throw IOException("arrived, but the phone never heard of it") }
        assertThrows<IOException> { a.sync() }
        cloud.afterUpload = {}
        a.sync()
        assertEquals(1, cloud.files.size)
        assertEquals(setOf("a"), Phone("new").apply { sync() }.words)
    }

    @Test
    fun `a phone that comes back after a long time doesn't bring back what is gone`() {
        val a = Phone("a").apply { words = setOf("old", "gone") }
        val b = Phone("b")
        a.sync()
        b.sync()
        a.words -= "gone"
        repeat(LibrarySync.KEEP * 2) {
            a.words += "$it"
            a.sync()
        }
        assertEquals(LibrarySync.KEEP, cloud.files.size)
        b.words += "b"
        b.sync()
        a.sync()
        assertEquals(a.words, b.words)
        assertEquals(false, "gone" in a.words)
        assertEquals(true, "b" in a.words)
    }

    @Test
    fun `an emptied cloud gets the library again, and an emptied library stays empty`() {
        val a = Phone("a").apply { words = setOf("a") }
        a.sync()
        cloud.files.clear()
        a.sync()
        assertEquals(1, cloud.files.size)
        a.words = emptySet()
        a.sync()
        a.sync()
        assertEquals(emptySet<String>(), a.words)
    }

    private fun put(name: String, size: Long = 4) {
        cloud.files[name] = CloudFile(LibrarySync.FOLDER + name, size, 1, name) to "evil".toByteArray()
    }

    @Test
    fun `files that are each other's parents don't keep the sync busy forever`() {
        val a = Phone("a").apply { words = setOf("a") }
        a.sync()
        put("000002 evil 00000002 00000002.tachibk")
        put("000003 evil 00000003 00000002+00000004.tachibk")
        (4..60).forEach { n ->
            listOf(n, n + 100).forEach { put("%06d evil %08d %08d+%08d.tachibk".format(n, it, n - 1, n + 99)) }
        }
        assertTimeoutPreemptively(Duration.ofSeconds(10)) { a.sync() }
        assertEquals(setOf("a", "evil"), a.words)
    }

    @Test
    fun `a number that is too big can't push the library out of the cloud`() {
        val a = Phone("a").apply { words = setOf("a") }
        a.sync()
        val library = cloud.files.keys.single()
        put("99999999999999 evil 00000001 new.tachibk")
        put("2147483647 evil 00000002 new.tachibk")
        a.words += "b"
        a.sync()
        assertEquals(setOf("a", "b"), a.words)
        put("999999999 evil 00000003 new.tachibk")
        a.words += "c"
        assertThrows<IOException> { a.sync() }
        assertEquals(true, library in cloud.files)
    }

    @Test
    fun `half a library doesn't stay on the phone`() {
        put("000001 evil 00000001 new.tachibk", size = 2)
        put("000002 evil 00000002 new.tachibk", size = Long.MAX_VALUE)
        val a = Phone("a")
        repeat(2) {
            assertThrows<IOException> { a.sync() }
            assertEquals(0, File(temp, "a").walk().count { it.isFile })
            cloud.files.remove("000002 evil 00000002 new.tachibk")
        }
    }

    @Test
    fun `phones agree in the end, whatever happens in between`() {
        repeat(300) { seed ->
            val random = Random(seed)
            cloud.files.clear()
            // Whatever the server thinks the time is, it must not matter.
            cloud.modified = { random.nextLong(3) }
            File(temp, "$seed").mkdirs()
            val phones = List(3) { Phone("$seed/$it") }
            phones.forEachIndexed { i, phone -> if (random.nextBoolean()) phone.words = setOf("$i-start") }

            repeat(25) {
                val i = random.nextInt(phones.size)
                val phone = phones[i]
                when (random.nextInt(5)) {
                    // Only phone i ever touches the words that start with i, so its last word on them counts.
                    0, 1 -> phone.words += "$i-${random.nextInt(4)}"
                    2 -> phone.words -= phone.words.filter { it.startsWith("$i-") }.shuffled(random).take(1).toSet()
                    else -> {
                        val other = phones.random(random)
                        val broken = random.nextInt(4) == 0
                        cloud.beforeUpload = {
                            cloud.beforeUpload = {}
                            if (other !== phone && random.nextBoolean()) other.sync.sync(cloud.list())
                            if (broken && random.nextBoolean()) throw IOException("offline")
                            cloud.afterUpload = {
                                cloud.afterUpload = {}
                                if (broken) throw IOException("cut off")
                            }
                        }
                        runCatching { phone.sync() }.onFailure { if (it !is IOException) throw it }
                        cloud.beforeUpload = {}
                        cloud.afterUpload = {}
                    }
                }
            }
            val last = phones.flatMapIndexed { i, phone -> phone.words.filter { it.startsWith("$i-") } }.toSet()

            repeat(2) { phones.forEach { it.sync() } }
            phones.forEach { assertEquals(last, it.words, "seed $seed") }
        }
    }
}
