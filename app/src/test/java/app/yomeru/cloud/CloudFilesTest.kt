package app.yomeru.cloud

import com.hippo.unifile.UniFile
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.time.Instant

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
    fun `Google Drive keeps files`() = FakeDrive().use { drive ->
        check { drive.connect() }
        assertEquals(1, drive.items.values.count { it.isFolder })
    }

    @Test
    fun `a long list and a key that ran out are no problem`() = FakeDrive().use { drive ->
        repeat(2500) { drive.items["$it"] = FakeDrive.Item("local/$it.cbz", false, ByteArray(1)) }
        // Two phones uploaded the same book. Only the later one counts.
        drive.items["0"]!!.name = "local/1.cbz"
        drive.items["0"]!!.modified = drive.items["1"]!!.modified.plusSeconds(1)
        drive.validToken = "second"
        val files = runBlocking { drive.connect().list() }
        assertEquals(2499, files.size)
        assertEquals("0", files.single { it.path == "local/1.cbz" }.id)
    }

    @Test
    fun `errors say what to do`() = FakeDrive().use { drive ->
        drive.validToken = "none"
        assertThrows<SignInNeededException> { runBlocking { drive.connect().list() } }
        drive.validToken = "first"
        drive.isFull = true
        val file = UniFile.fromFile(File(temp, "file").apply { writeText("text") })!!
        val error = assertThrows<IOException> { runBlocking { drive.connect().upload("a", file, null) } }
        assertEquals("Your Google Drive is full", error.message)
    }

    /** The few requests of the Drive API that Yomeru uses, as its description says they work. */
    private class FakeDrive : AutoCloseable {
        class Item(
            var name: String,
            val isFolder: Boolean,
            var content: ByteArray,
            var modified: Instant = Instant.now(),
        )

        val items = sortedMapOf<String, Item>()
        var validToken = "first"
        var isFull = false
        private var ids = 0
        private val server = HttpServer.create(InetSocketAddress("localhost", 0), 0)

        fun connect(): Files {
            val url = "http://localhost:${server.address.port}/".toHttpUrl()
            var token = "first"
            val files = DriveFiles(server = url) { rejected ->
                token.also {
                    if (rejected !=
                        null
                    ) {
                        token = "second"
                    }
                }.let { token }
            }
            return object : Files {
                override suspend fun list() = files.list()
                override suspend fun upload(
                    path: String,
                    content: UniFile,
                    old: CloudFile?,
                ) = files.upload(path, content, old)
                override suspend fun download(file: CloudFile, to: ByteArrayOutputStream) = files.download(file, to)
                override suspend fun delete(file: CloudFile) = files.delete(file)
            }
        }

        init {
            server.createContext("/") { request ->
                request.use { runCatching { answer(it) }.onFailure { e -> e.printStackTrace() } }
            }
            server.start()
        }

        override fun close() = server.stop(0)

        private fun HttpExchange.reply(code: Int, body: ByteArray = ByteArray(0)) {
            sendResponseHeaders(code, if (body.isEmpty()) -1 else body.size.toLong())
            if (body.isNotEmpty()) responseBody.write(body)
        }

        private fun answer(request: HttpExchange) {
            val query = request.requestURI.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }
                .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            val path = request.requestURI.path
            val body = request.requestBody.readBytes()
            val id = path.substringAfter("/files/", "")
            fun fail(code: Int, reason: String) = request.reply(
                code,
                """{"error":{"code":$code,"message":"$reason happened","errors":[{"reason":"$reason"}]}}"""
                    .toByteArray(),
            )
            if (request.requestHeaders.getFirst("Authorization") != "Bearer $validToken") return fail(401, "authError")
            when (request.requestMethod + " " + path.removeSuffix("/$id")) {
                "GET /drive/v3/files" -> when {
                    id.isEmpty() -> {
                        check(query["q"] == "trashed=false" && "nextPageToken" in query.getValue("fields"))
                        val start = query["pageToken"]?.toInt() ?: 0
                        val end = start + query.getValue("pageSize").toInt()
                        val page = buildJsonObject {
                            if (end < items.size) put("nextPageToken", "$end")
                            putJsonArray("files") {
                                items.entries.drop(start).take(end - start).forEach { (id, item) ->
                                    add(
                                        buildJsonObject {
                                            put("id", id)
                                            put("name", item.name)
                                            put("modifiedTime", item.modified.toString())
                                            put("mimeType", if (item.isFolder) FOLDER else "application/octet-stream")
                                            // A folder has none, and numbers this big come as text.
                                            if (!item.isFolder) put("size", item.content.size.toString())
                                        },
                                    )
                                }
                            }
                        }
                        request.reply(200, page.toString().toByteArray())
                    }
                    query["alt"] != "media" -> fail(400, "badRequest")
                    else -> items[id]?.let { request.reply(200, it.content) } ?: fail(404, "notFound")
                }
                "POST /drive/v3/files" -> {
                    val file = Json.parseToJsonElement(body.decodeToString()).jsonObject
                    check(file.getValue("mimeType").jsonPrimitive.content == FOLDER)
                    val new = "folder${ids++}"
                    items[new] = Item(file.getValue("name").jsonPrimitive.content, true, ByteArray(0))
                    request.reply(200, buildJsonObject { put("id", new) }.toString().toByteArray())
                }
                "POST /upload/drive/v3/files", "PATCH /upload/drive/v3/files" -> {
                    if (isFull) return fail(403, "storageQuotaExceeded")
                    check(query["uploadType"] == "resumable")
                    val session = if (id.isEmpty()) {
                        val file = Json.parseToJsonElement(body.decodeToString()).jsonObject
                        check(
                            items.getValue(file.getValue("parents").jsonArray.single().jsonPrimitive.content).isFolder,
                        )
                        // Invisible until its content is there.
                        "new${ids++}".also { pending[it] = file.getValue("name").jsonPrimitive.content }
                    } else {
                        id.also { check(it in items) }
                    }
                    request.responseHeaders.add(
                        "Location",
                        "http://localhost:${server.address.port}/session/files/$session",
                    )
                    request.reply(200)
                }
                "PUT /session/files" -> {
                    items[id] = Item(pending.remove(id) ?: items.getValue(id).name, false, body)
                    request.reply(200, """{"id":"$id"}""".toByteArray())
                }
                "DELETE /drive/v3/files" -> if (items.remove(id) != null) request.reply(204) else fail(404, "notFound")
                else -> fail(400, "badRequest")
            }
        }

        private val pending = mutableMapOf<String, String>()

        private companion object {
            const val FOLDER = "application/vnd.google-apps.folder"
        }
    }

    private companion object {
        const val FOLDER = "<d:resourcetype><d:collection/></d:resourcetype>"
    }
}
