package app.yomeru.cloud

import android.net.Uri
import android.text.TextUtils
import com.hippo.unifile.UniFile
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.io.OutputStream

class BookSyncTest {

    @TempDir
    lateinit var temp: File

    private val cloud = FakeCloud()

    private inner class Phone(name: String, private val storage: CloudStorage = cloud) {
        val dir = File(temp, "$name/localnovels").apply { mkdirs() }
        val memory = File(temp, "$name/files.json")
        val downloaded = mutableListOf<String>()

        fun sync(deleted: Set<String> = emptySet(), canTransfer: Boolean = true) = runBlocking {
            BookSync(storage, mapOf("localnovels" to UniFile.fromFile(dir)!!), memory)
                .sync(storage.list(), deleted, canTransfer, { _, _, _ -> }) { path, file ->
                    assertEquals(path.substringAfterLast('/'), file.name)
                    downloaded += path
                }
        }

        fun write(path: String, text: String) = File(dir, path).run {
            parentFile!!.mkdirs()
            // The file system's clock may be too coarse to tell two writes of a test apart.
            val modified = lastModified()
            writeText(text)
            if (modified != 0L) setLastModified(modified + 5000)
        }

        fun files() = dir.walk().filter { it.isFile }.associate { it.relativeTo(dir).path to it.readText() }
    }

    // UniFile asks Android whether a name is empty, and the sync what kind of folder it has.
    @BeforeEach
    fun mockAndroid() {
        mockkStatic(TextUtils::class, Uri::class)
        every { Uri.fromFile(any()) } returns mockk { every { scheme } returns "file" }
        every { TextUtils.isEmpty(any()) } answers { firstArg<CharSequence?>().isNullOrEmpty() }
    }

    @AfterEach
    fun unmockAndroid() = unmockkStatic(TextUtils::class, Uri::class)

    private fun cloudPaths() = cloud.files.values.map { it.first.path }.toSet()

    @Test
    fun `books come back on a new phone, and only once`() {
        val old = Phone("old")
        old.write("My Book/001 One & more.html", "one")
        old.write("My Book/cover.jpg", "cover")
        old.write("My Book/.nomedia", "")
        old.write("My Book/002.html.part", "half")
        old.sync()
        val new = Phone("new")
        assertEquals(2, new.sync(canTransfer = false))
        assertEquals(0, new.sync())
        assertEquals(mapOf("My Book/001 One & more.html" to "one", "My Book/cover.jpg" to "cover"), new.files())
        listOf(old, new).forEach { assertEquals(0, it.sync(canTransfer = false)) }
        assertEquals(
            listOf("localnovels/My Book/001 One & more.html", "localnovels/My Book/cover.jpg"),
            new.downloaded.sorted(),
        )
    }

    @Test
    fun `a changed file replaces the old one everywhere`() {
        val a = Phone("a").apply { write("Book/cover.jpg", "old") }
        val b = Phone("b")
        a.sync()
        b.sync()
        b.write("Book/cover.jpg", "new")
        b.sync()
        a.sync()
        assertEquals(mapOf("Book/cover.jpg" to "new"), a.files())
        assertEquals(1, cloud.files.size)
    }

    @Test
    fun `only deleting a book in the app deletes it in the cloud, and never on another phone`() {
        val a = Phone("a").apply {
            write("Lost/1.html", "1")
            write("Deleted/1.html", "1")
            write("Deleted 2/1.html", "1")
        }
        val b = Phone("b")
        a.sync()
        b.sync()
        File(a.dir, "Lost").deleteRecursively()
        File(a.dir, "Deleted").deleteRecursively()
        a.sync(deleted = setOf("localnovels/Deleted"))
        assertEquals(setOf("Lost/1.html", "Deleted 2/1.html"), a.files().keys)
        assertEquals(setOf("localnovels/Lost/1.html", "localnovels/Deleted 2/1.html"), cloudPaths())
        b.sync()
        assertEquals(3, b.files().size)
        assertEquals(2, cloud.files.size)
    }

    @Test
    fun `different files of the same name that never met stay as they are`() {
        val a = Phone("a").apply { write("Book/1.html", "from a") }
        val b = Phone("b").apply { write("Book/1.html", "from b, longer") }
        a.sync()
        b.sync()
        a.sync()
        assertEquals("from a", a.files()["Book/1.html"])
        assertEquals("from b, longer", b.files()["Book/1.html"])
    }

    @Test
    fun `a file with the name of a book deletes neither the book nor holds up the rest`() {
        val a = Phone("a").apply {
            write("Book", "a file")
            write("Other/1.html", "other")
        }
        val b = Phone("b").apply { write("Book/1.html", "book") }
        a.sync()
        b.sync()
        assertEquals(mapOf("Book/1.html" to "book", "Other/1.html" to "other"), b.files())
    }

    @Test
    fun `an emptied cloud gets all books again`() {
        val a = Phone("a").apply { write("Book/1.html", "1") }
        a.sync()
        cloud.files.clear()
        a.sync()
        assertEquals(setOf("localnovels/Book/1.html"), cloudPaths())
    }

    @Test
    fun `a transfer that breaks leaves no half book and goes on where it stopped`() {
        Phone("old").apply {
            write("Book/1.html", "chapter 1")
            write("Book/2.html", "chapter 2")
        }.sync()
        var transfers = 0
        val breaking = object : CloudStorage by cloud {
            override suspend fun download(file: CloudFile, to: OutputStream) {
                if (++transfers == 2) {
                    to.write(1)
                    throw IOException("offline")
                }
                cloud.download(file, to)
            }
        }
        val new = Phone("new", breaking)
        assertThrows<IOException> { new.sync() }
        assertEquals(1, new.files().filterKeys { it.endsWith(".html") }.size)
        assertEquals(1, new.downloaded.size)
        new.sync()
        assertEquals(2, new.downloaded.size)
        assertEquals(mapOf("Book/1.html" to "chapter 1", "Book/2.html" to "chapter 2"), new.files())
    }

    @Test
    fun `a file that changes during a sync goes up with the next one`() {
        lateinit var phone: Phone
        val storage = object : CloudStorage by cloud {
            override suspend fun upload(path: String, content: UniFile, old: CloudFile?) {
                cloud.upload(path, content, old)
                if (path.endsWith("2.html")) phone.write("Book/1.html", "changed")
            }
        }
        phone = Phone("a", storage).apply { write("Book/1.html", "1") }
        phone.sync()
        phone.write("Book/2.html", "2")
        phone.sync()
        assertEquals(1, phone.sync(canTransfer = false))
    }

    @Test
    fun `nothing in the cloud can get out of the book folder`() {
        val evil =
            listOf("localnovels/../../evil.html", "localnovels//evil.html", "localnovels/evil.part", "localnovels")
        (evil + "localnovels/Book/1.html").forEach { cloud.files[it] = CloudFile(it, 1, 1, it) to byteArrayOf(1) }
        val phone = Phone("a").apply { sync() }
        assertEquals(false, File(temp, "evil.html").exists())
        assertEquals(setOf("Book/1.html"), phone.files().keys)
        assertEquals(0, phone.sync(canTransfer = false))
    }

    @Test
    fun `a cloud that sends more than it announced doesn't fill the phone`() {
        cloud.files["1"] = CloudFile("localnovels/Book/1.html", 10, 1, "1") to ByteArray(0)
        var sent = 0
        val endless = object : CloudStorage by cloud {
            override suspend fun download(file: CloudFile, to: OutputStream) = repeat(1000) {
                to.write(ByteArray(1000))
                sent++
            }
        }
        val phone = Phone("a", endless)
        assertThrows<IOException> { phone.sync() }
        assertEquals(0, sent)
        assertEquals(emptyMap<String, String>(), phone.files())
    }
}
