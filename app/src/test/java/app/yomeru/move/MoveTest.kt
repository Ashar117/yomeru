package app.yomeru.move

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.DataOutputStream
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.net.SocketFactory
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

class MoveTest {

    private val here = listOf(SocketFactory.getDefault())
    private val done = LinkedBlockingQueue<Boolean>()

    /** An old phone with these files. */
    private fun oldPhone(files: Map<String, ByteArray>, block: suspend (MoveCode) -> Unit) = MoveServer(
        send = { to, have ->
            val zip = ZipOutputStream(to)
            files.filterKeys { it !in have }.forEach { (path, content) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(content)
            }
            zip.finish()
        },
        onDone = done::put,
    ).use { runBlocking { withTimeout(30.seconds) { block(it.code(listOf("127.0.0.1"))) } } }

    private suspend fun MoveCode.files(have: Set<String> = emptySet()): Map<String, ByteArray> {
        val files = mutableMapOf<String, ByteArray>()
        receive(have, here) { input ->
            val zip = ZipInputStream(input)
            generateSequence { zip.nextEntry }.forEach { files[it.name] = zip.readBytes() }
        }
        return files
    }

    @Test
    fun `everything arrives, and only what is missing comes again`() {
        // So many files that their list at the end doesn't fit into the buffers of a connection.
        val files = (1..30_000).associate { "downloads/a long name for a book/$it.html" to byteArrayOf(it.toByte()) } +
            ("localnovels/big.epub" to Random.nextBytes(5_000_000))
        oldPhone(files) { code ->
            val arrived = MoveCode.parse(code.toString())!!.files()
            assertEquals(files.keys, arrived.keys)
            files.forEach { (path, content) -> assertArrayEquals(content, arrived[path]) }
            assertEquals(true, done.poll(5, TimeUnit.SECONDS))

            assertEquals(setOf("localnovels/big.epub"), code.files(have = files.keys - "localnovels/big.epub").keys)
        }
    }

    @Test
    fun `nobody gets in without the key, and nobody else can pretend to be the old phone`() {
        oldPhone(mapOf("secret" to byteArrayOf(1))) { code ->
            val stolen = runCatching { code.copy(key = "guess").files().keys }.getOrDefault(emptySet())
            assertEquals(emptySet<String>(), stolen)
            oldPhone(mapOf("trap" to byteArrayOf(1))) { other ->
                assertThrows<OldCodeException> { runBlocking { code.copy(port = other.port).files() } }
            }
            assertNull(done.poll())

            // Without TLS there isn't even a chance to try a key.
            here.first().createSocket("127.0.0.1", code.port).use { socket ->
                DataOutputStream(socket.outputStream).writeUTF(code.key)
                val answer = runCatching { socket.inputStream.readBytes() }.getOrDefault(ByteArray(0))
                assertEquals(0, answer.count { it == 1.toByte() })
            }
        }
    }

    @Test
    fun `of two phones with the same code only the last one gets everything`() {
        val isSending = CompletableDeferred<Unit>()
        var isFirst = true
        val old = MoveServer(
            send = { to, _ ->
                while (isFirst) {
                    to.write(ByteArray(10_000))
                    if (!isSending.isCompleted) {
                        isSending.complete(Unit)
                    }
                }
                ZipOutputStream(to).apply { putNextEntry(ZipEntry("all")) }.finish()
            },
            onDone = done::put,
        )
        old.use {
            runBlocking {
                val code = old.code(listOf("127.0.0.1"))
                val first = async(Dispatchers.IO) {
                    runCatching { code.receive(emptySet(), here) { it.readBytes() } }
                }
                withTimeout(10.seconds) { isSending.await() }
                isFirst = false
                assertEquals(setOf("all"), withTimeout(10.seconds) { code.files().keys })
                withTimeout(10.seconds) { first.await() }
            }
            assertEquals(true, done.poll(5, TimeUnit.SECONDS))
            assertNull(done.poll(300, TimeUnit.MILLISECONDS))
        }
    }

    @Test
    fun `the old phone knows when the new one gives up`() {
        val isSending = CompletableDeferred<Unit>()
        val old = MoveServer(
            send = { to, _ ->
                while (true) {
                    to.write(ByteArray(10_000))
                    isSending.complete(Unit)
                }
            },
            onDone = done::put,
        )
        old.use {
            runBlocking {
                val move = launch(Dispatchers.IO) {
                    old.code(listOf("127.0.0.1")).receive(emptySet(), here) { it.readBytes() }
                }
                withTimeout(10.seconds) { isSending.await() }
                withTimeout(10.seconds) { move.cancelAndJoin() }
            }
            assertEquals(false, done.poll(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun `a closed code and other codes lead nowhere`() {
        val closed = MoveServer({ _, _ -> }, {}).use { it.code(listOf("127.0.0.1")) }
        assertThrows<UnreachableException> { runBlocking { closed.files() } }
        val code = closed.copy(hosts = listOf("192.168.1.5", "10.0.0.2"))
        assertEquals(code, MoveCode.parse(" $code\n"))
        listOf(
            "",
            "https://example.org/a/b/c/d",
            code.toString().replace("yomeru-move-1", "yomeru-move-2"),
            // Never out into the internet
            code.copy(hosts = listOf("8.8.8.8")).toString(),
            code.copy(hosts = listOf("example.org")).toString(),
            code.copy(hosts = listOf("10.0.0.256")).toString(),
            code.copy(port = 70000).toString(),
        ).forEach { assertNull(MoveCode.parse(it), it) }
        assertEquals(
            listOf("10.0.0.2"),
            MoveCode.parse(code.copy(hosts = listOf("1.1.1.1", "10.0.0.2")).toString())?.hosts,
        )
    }

    @Test
    fun `an answer that breaks off is an error`() {
        MoveServer({ to, _ ->
            to.write(1)
            throw IOException("The file is gone")
        }, done::put).use { old ->
            val code = old.code(listOf("127.0.0.1"))
            assertThrows<IOException> {
                runBlocking {
                    code.receive(emptySet(), here) { if (it.readBytes().size < 100) throw IOException("cut off") }
                }
            }
            assertEquals(false, done.poll(5, TimeUnit.SECONDS))
        }
    }
}
