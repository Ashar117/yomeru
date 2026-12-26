package app.yomeru.cloud

import com.hippo.unifile.UniFile
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.junit.jupiter.api.io.TempDir
import tachiyomi.i18n.novel.TDMR
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress

/** What the sync relies on has to be true for every kind of account. */
class CloudFilesTest {

    @TempDir
    lateinit var temp: File

    private interface Files {
        suspend fun list(): List<CloudFile>
        suspend fun upload(path: String, content: UniFile, old: CloudFile?)
        suspend fun download(file: CloudFile, to: ByteArrayOutputStream)
        suspend fun delete(file: CloudFile)
    }

    private fun check(connect: () -> Files) = runBlocking {
        val cloud = connect()
        cloud.list().forEach { cloud.delete(it) }
        assertEquals(emptyList<CloudFile>(), cloud.list())

        suspend fun upload(path: String, content: ByteArray) {
            val file = File(temp, "file").apply { writeBytes(content) }
            cloud.upload(path, UniFile.fromFile(file)!!, cloud.list().find { it.path == path })
        }
        suspend fun read(file: CloudFile) = ByteArrayOutputStream().also { cloud.download(file, it) }.toByteArray()

        val big = ByteArray(3_000_000) { (it * 31).toByte() }
        val contents = mapOf(
            "library/000001 Pixel_7 0a1b2c3d new.tachibk" to big,
            "localnovels/Größe & \"Ruhm\" #1 100% +ü; 東京's/a b.epub" to "one".toByteArray(),
            "localnovels/Größe & \"Ruhm\" #1 100% +ü; 東京's/cover.jpg" to "two".toByteArray(),
            "local/Series [x] (y)/Chapter 1/001.png" to "three".toByteArray(),
            "local/Series [x] (y)/%41 = A!.cbz" to ByteArray(0),
        )
        contents.forEach { (path, content) -> upload(path, content) }

        // Another phone sees the same.
        val files = connect().list().associateBy { it.path }
        assertEquals(contents.mapValues { it.value.size.toLong() }, files.mapValues { it.value.size })
        contents.forEach { (path, content) -> assertArrayEquals(content, read(files.getValue(path)), path) }
        files.values.forEach { assertEquals(true, it.modified > 1_700_000_000_000, "$it") }

        upload("local/Series [x] (y)/Chapter 1/001.png", "new and longer".toByteArray())
        val replaced = cloud.list().single { it.path.endsWith("001.png") }
        assertEquals("new and longer", read(replaced).decodeToString())

        cloud.delete(replaced)
        cloud.delete(replaced)
        assertEquals(contents.keys.filter { !it.endsWith("001.png") }.toSet(), cloud.list().map { it.path }.toSet())
    }

    /** Needs a real server, for example `wsgidav --port 8080 --root /tmp/dav --auth anonymous`. */
    @Test
    @EnabledIfEnvironmentVariable(named = "WEBDAV", matches = "http.*")
    fun `a WebDAV server keeps files`() = check {
        val files = WebDavFiles(System.getenv("WEBDAV")!!, "user", "pass wörd")
        object : Files {
            override suspend fun list() = files.list()
            override suspend fun upload(path: String, content: UniFile, old: CloudFile?) = files.upload(path, content)
            override suspend fun download(file: CloudFile, to: ByteArrayOutputStream) = files.download(file.path, to)
            override suspend fun delete(file: CloudFile) = files.delete(file.path)
        }
    }

    @Test
    fun `a website that likes everything is no cloud`() {
        val website = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        website.createContext("/") {
            val answer = "<html><body>Hello</body></html>".toByteArray()
            it.sendResponseHeaders(200, answer.size.toLong())
            it.responseBody.use { body -> body.write(answer) }
        }
        website.start()
        try {
            assertThrows<IOException> {
                runBlocking { WebDavFiles("http://localhost:${website.address.port}", "me", "secret").list() }
            }
        } finally {
            website.stop(0)
        }
    }

    /** What a server has that sends [content] for every folder it is asked for. */
    private fun list(content: (folder: String) -> String): List<String> {
        val server = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        server.createContext("/") {
            val folder = it.requestURI.rawPath
            val answer = "<d:multistatus xmlns:d=\"DAV:\">${entry(folder, FOLDER)}${content(folder)}</d:multistatus>"
            it.sendResponseHeaders(207, 0)
            it.responseBody.use { body -> body.write(answer.toByteArray()) }
        }
        server.start()
        try {
            val files = WebDavFiles("http://localhost:${server.address.port}", "me", "secret")
            return runBlocking { withTimeout(20_000) { files.list() } }.map { it.path }
        } finally {
            server.stop(0)
        }
    }

    private fun entry(path: String, properties: String) =
        "<d:response><d:href>$path</d:href><d:propstat><d:prop>$properties</d:prop></d:propstat></d:response>"

    @Test
    fun `names that are paths and dates that are none do no harm`() {
        val names = listOf("..%2F..%2Fevil.epub", "a%2Fb.epub", "%00.epub", "good.epub")
        val date = "<d:getlastmodified>yesterday \u00e4\u0001</d:getlastmodified>"
        assertEquals(listOf("good.epub"), list { folder -> names.joinToString("") { entry(folder + it, date) } })
    }

    @Test
    fun `a cloud without an end is given up`() {
        assertThrows<IOException> { list { folder -> entry("${folder}again/", FOLDER) } }
        assertThrows<IOException> { list { "<a>".repeat(11_000_000) } }
    }

    @Test
    fun `only a server at home can do without https`() {
        fun isExposed(address: String) = WebDavFiles(address, "me", "secret").isExposed()
        listOf("192.168.1.2:8080", "10.0.0.2", "127.0.0.1", "100.100.1.2", "[fd00::1]", "[fe80::1]").forEach {
            assertEquals(false, isExposed("http://$it/dav"), it)
        }
        listOf("93.184.215.14", "100.128.0.1", "[2606:2800:21f::1]").forEach {
            assertEquals(true, isExposed("HTTP://$it/dav"), it)
            assertEquals(false, isExposed("https://$it/dav"), it)
            assertEquals(false, isExposed("$it/dav"), it)
        }
        assertEquals(false, cloudClient.followSslRedirects)
    }

    @Test
    fun `a refused login is not tried twice`() {
        for ((code, error) in mapOf(401 to SignInNeededException::class, 429 to TooManyTriesException::class)) {
            var tries = 0
            val server = HttpServer.create(InetSocketAddress("localhost", 0), 0)
            server.createContext("/") {
                tries++
                it.sendResponseHeaders(code, -1)
                it.close()
            }
            server.start()
            try {
                val files = WebDavFiles("http://localhost:${server.address.port}", "me", "secret")
                assertEquals(error, assertThrows<IOException> { runBlocking { files.list() } }::class)
                assertEquals(1, tries)
            } finally {
                server.stop(0)
            }
        }
    }

    @Test
    fun `Koofr is not asked with a login it refuses for sure`() {
        assertEquals(TDMR.strings.cloud_koofr_no_email, koofrMistake("me", "abcd1234efgh5678"))
        assertEquals(TDMR.strings.cloud_koofr_no_app_password, koofrMistake("me@example.com", "my own password"))
        assertEquals(null, koofrMistake("me@example.com", "abcd1234efgh5678"))
    }

    private companion object {
        const val FOLDER = "<d:resourcetype><d:collection/></d:resourcetype>"
    }
}
