package app.yomeru.ai

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.net.InetAddress
import java.net.Socket
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class McpServerTest {

    private val greet = Tool(
        name = "greet",
        title = "Greet",
        description = "Says hello",
        parameters = schema(
            "name" to string("Who"),
            "times" to integer("How often", 1, 5, 1),
            required = listOf("name"),
        ),
    ) { args ->
        val name = args.text("name") ?: throw ToolError("Whom?")
        listOf("Hello $name".repeat((args.number("times") ?: 1).toInt()))
    }

    private val server = McpServer("1.0", "Be nice", listOf(greet))

    private fun post(body: String, vararg headers: Pair<String, String>) =
        runBlocking { server.handle("POST", headers.toMap(), body) }

    private val McpServer.Answer.json get() = Json.parseToJsonElement(body!!).jsonObject
    private val McpServer.Answer.result get() = json["result"]!!.jsonObject
    private val McpServer.Answer.error get() = json["error"]!!.jsonObject

    private fun current(method: String, params: String = "", version: String = "2026-07-28") =
        """{"jsonrpc":"2.0","id":"a","method":"$method","params":{$params"_meta":{
            "io.modelcontextprotocol/protocolVersion":"$version",
            "io.modelcontextprotocol/clientCapabilities":{}}}}"""

    @Test
    fun `older clients say hello first`() {
        val hello = post("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18"}}""")
        hello.status shouldBe 200
        hello.json.text("id") shouldBe "1"
        hello.result.text("protocolVersion") shouldBe "2025-06-18"
        hello.result.text("instructions") shouldBe "Be nice"
        hello.result.containsKey("resultType") shouldBe false

        post("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"1999-01-01"}}""")
            .result.text("protocolVersion") shouldBe "2025-11-25"

        val done = post("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")
        done.status shouldBe 202
        done.body shouldBe null

        val tool = post(
            """{"jsonrpc":"2.0","id":2,"method":"tools/list"}""",
        ).result["tools"]!!.jsonArray.single().jsonObject
        tool.text("name") shouldBe "greet"
        tool["inputSchema"]!!.jsonObject["required"]!!.jsonArray.size shouldBe 1

        post("""{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"greet","arguments":{"name":"Rin"}}}""")
            .result["content"]!!.jsonArray.single().jsonObject.text("text") shouldBe "Hello Rin"

        val unknown = post("""{"jsonrpc":"2.0","id":4,"method":"resources/list"}""")
        unknown.status shouldBe 200
        unknown.error.text("code") shouldBe "-32601"
    }

    @Test
    fun `current clients say everything in every request`() {
        val found = post(
            current("server/discover"),
            "mcp-protocol-version" to "2026-07-28",
            "mcp-method" to "server/discover",
        )
        found.status shouldBe 200
        found.result.text("resultType") shouldBe "complete"
        found.result["supportedVersions"]!!.jsonArray.first().toString() shouldBe "\"2026-07-28\""

        val call = current("tools/call", """"name":"greet","arguments":{"name":"Rin"},""")
        val headers = arrayOf("mcp-protocol-version" to "2026-07-28", "mcp-method" to "tools/call")
        post(call, *headers, "mcp-name" to "greet").result.text("isError") shouldBe "false"
        val encoded = Base64.getEncoder().encodeToString("greet".toByteArray())
        post(call, *headers, "mcp-name" to "=?base64?$encoded?=").status shouldBe 200

        val mismatch = post(call, *headers, "mcp-name" to "delete")
        mismatch.status shouldBe 400
        mismatch.error.text("code") shouldBe "-32020"
        mismatch.json.text("id") shouldBe "a"
        post(call, *headers).error.text("code") shouldBe "-32020"

        val future = post(current("ping", version = "2030-01-01"), "mcp-protocol-version" to "2030-01-01")
        future.status shouldBe 400
        future.error.text("code") shouldBe "-32022"
        future.error["data"]!!.jsonObject["supported"]!!.jsonArray.size shouldBe 5

        val unknown = post(
            current("resources/list"),
            "mcp-protocol-version" to "2026-07-28",
            "mcp-method" to "resources/list",
        )
        unknown.status shouldBe 404
        unknown.error.text("code") shouldBe "-32601"

        val withoutMeta = post("""{"id":1,"method":"tools/list"}""", "mcp-protocol-version" to "2026-07-28")
        withoutMeta.status shouldBe 400
        withoutMeta.error.text("code") shouldBe "-32602"
    }

    @Test
    fun `mistakes come back with advice`() {
        fun call(name: String, arguments: String) =
            post("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$name","arguments":$arguments}}""")

        val missing = call("greet", "{}").result
        missing.text("isError") shouldBe "true"
        missing.toString() shouldContain "Whom?"
        call("greet", """{"nmae":"Rin"}""").result.toString() shouldContain "It has: name, times"
        call("greet", """{"name":"Rin","times":"two"}""").result.toString() shouldContain "whole number"
        // Small models put numbers in quotes.
        call("greet", """{"name":"Rin","times":"2"}""").result.toString() shouldContain "Hello RinHello Rin"
        call("delete", "{}").error.text("code") shouldBe "-32602"

        post("no json").error.text("code") shouldBe "-32700"
        post("[]").status shouldBe 400
        runBlocking { server.handle("GET", emptyMap(), "") }.status shouldBe 405
    }

    @Test
    fun `web pages are turned away`() {
        post(ping, "host" to "192.168.1.5:8787", "origin" to "https://evil.example").status shouldBe 403
        post(ping, "host" to "192.168.1.5:8787", "origin" to "null").status shouldBe 403
        post(ping, "host" to "192.168.1.5:8787", "origin" to "http://192.168.1.5:8787").status shouldBe 200
        post(ping, "host" to "192.168.1.5:8787").status shouldBe 200
    }

    /** Sends exactly this [request], which no proper client would, and returns the first line of the answer. */
    private fun HttpServer.raw(request: String) = Socket("127.0.0.1", port).use { socket ->
        socket.soTimeout = 5_000
        socket.getOutputStream().write(request.toByteArray())
        runCatching { socket.getInputStream().bufferedReader().readLine() }.getOrNull().orEmpty()
    }

    private val ping = """{"jsonrpc":"2.0","id":1,"method":"ping"}"""

    private fun request(vararg headers: String) =
        "POST / HTTP/1.1\r\nContent-Length: ${ping.length}\r\n${headers.joinToString("") { "$it\r\n" }}\r\n$ping"

    private fun open(timeoutMs: Long = 5_000, isOpenAt: (InetAddress) -> Boolean = { it.isLoopbackAddress }) =
        HttpServer(0, isOpenAt, timeoutMs) { method, _, headers, body -> server.handle(method, headers, body) }
            .apply { start() }

    @Test
    fun `strangers can't use up its memory or get in from elsewhere`() {
        open().use { http ->
            val chunks = "POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n"
            http.raw("$chunks-5\r\n") shouldContain "413"
            http.raw("${chunks}1\r\nx\r\n7fffffff\r\n") shouldContain "413"
            http.raw(request()) shouldContain "200"
        }
        // Over mobile data, for example
        open { false }.use { it.raw(request()) shouldBe "" }
    }

    @Test
    fun `slow connections don't keep the others out`() {
        open(timeoutMs = 300).use { http ->
            val slow = List(16) { Socket("127.0.0.1", http.port) }
            repeat(10) {
                slow.forEach { runCatching { it.getOutputStream().write('x'.code) } }
                Thread.sleep(50)
            }
            http.raw(request()) shouldContain "200"
            slow.forEach { it.close() }
        }
    }

    @Test
    fun `one device can't keep the others out`() {
        open().use { http ->
            val busy = List(20) { Socket("127.0.0.1", http.port) }
            Thread.sleep(200)
            Socket("127.0.0.1", http.port, InetAddress.getByName("127.0.0.2"), 0).use { other ->
                other.soTimeout = 2_000
                other.getOutputStream().write(request().toByteArray())
                other.getInputStream().bufferedReader().readLine() shouldContain "200"
            }
            busy.forEach { it.close() }
        }
    }

    @Test
    fun `a web page can't pass for the phone with a name of its own`() {
        open().use { http ->
            http.raw(request("Host: evil.example:8787", "Origin: http://evil.example:8787")) shouldContain "403"
            http.raw(request("Host: 192.168.1.5:8787", "Origin: http://192.168.1.5:8787")) shouldContain "200"
            http.raw(request("Host: localhost:8787")) shouldContain "200"
        }
    }

    @Test
    fun `nothing that goes wrong in an answer ends the app`() {
        val tools = listOf(
            Tool("slow", "", "", schema()) { withTimeout(1) { awaitCancellation() } },
            Tool("long", "", "", schema()) { listOf("x".repeat(500_001)) },
        )
        fun call(name: String) = runBlocking {
            val call = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$name"}}"""
            McpServer("1.0", "", tools).handle("POST", emptyMap(), call)
        }.result.text("isError") shouldBe "true"
        call("slow")
        call("long")
        post("[".repeat(100_000)).status shouldBe 400

        val before = Thread.getDefaultUncaughtExceptionHandler()
        val crash = CompletableFuture<Throwable>()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> crash.complete(e) }
        try {
            val isAsked = CountDownLatch(1)
            val http = HttpServer(0, { true }) { _, _, _, _ ->
                isAsked.countDown()
                awaitCancellation()
            }
            http.start()
            Socket("127.0.0.1", http.port).use {
                it.getOutputStream().write(request().toByteArray())
                isAsked.await()
                // The user turns AI access off.
                http.close()
            }
            assertThrows<TimeoutException> { crash.get(500, TimeUnit.MILLISECONDS) }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    @Test
    fun `lists come in pages`() {
        fun page(args: String) = page("items", (1..5).toList(), Json.parseToJsonElement(args).jsonObject, 2, 3) {
            json("n" to it)
        }
        fun JsonObject.items() = (this["items"] as JsonArray).map { it.jsonObject.text("n") }

        page("{}").items() shouldContainExactly listOf("1", "2")
        page("{}").text("next_offset") shouldBe "2"
        page("""{"offset":2,"limit":100}""").items() shouldContainExactly listOf("3", "4", "5")
        page("""{"offset":2,"limit":100}""").text("has_more") shouldBe "false"
        page("""{"offset":9}""").text("has_more") shouldBe "false"
        page("""{"offset":-4,"limit":0}""").items() shouldContainExactly listOf("1")
        assertThrows<ToolError> { page("""{"limit":"many"}""") }
    }

    @Test
    fun `a chapter becomes paragraphs`() {
        LibraryTools.paragraphs(
            "<h1>One</h1><p>First  <b>bold</b>\n line.</p><p>Second<br>after a break</p><script>x()</script>",
        ) shouldBe
            "One\n\nFirst bold line.\n\nSecond\n\nafter a break"
        LibraryTools.paragraphs("<div><p>In a box</p></div>loose text<ul><li>a</li><li>b</li></ul>") shouldBe
            "In a box\n\nloose text\n\na\n\nb"
        LibraryTools.paragraphs("Plain text\n\n\nin   lines & more") shouldBe "Plain text\n\nin   lines & more"
    }

    @Test
    fun `answers over the network`() {
        HttpServer(0, { it.isLoopbackAddress }) { method, path, headers, body ->
            if (path == "/mcp/secret") server.handle(method, headers, body) else McpServer.Answer(404)
        }.use { http ->
            http.start()
            val client = OkHttpClient()
            fun send(path: String, body: RequestBody?) = client.newCall(
                Request.Builder().url("http://127.0.0.1:${http.port}$path")
                    .apply { if (body != null) post(body) }.build(),
            ).execute().use { it.code to it.body.string() }

            val json = "application/json".toMediaType()
            val params = """{"name":"greet","arguments":{"name":"凛"}}"""
            val question = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":$params}"""
            send("/mcp/secret", question.toRequestBody(json)).let { (code, body) ->
                code shouldBe 200
                body shouldContain "Hello 凛"
            }
            // Without a length the client sends it in chunks, and here they end in the middle of a character.
            val chunked = object : RequestBody() {
                override fun contentType() = json
                override fun writeTo(
                    sink: BufferedSink,
                ) = question.toByteArray().forEach { sink.writeByte(it.toInt()).flush() }
            }
            send("/mcp/secret", chunked).second shouldContain "Hello 凛"

            send("/mcp/guess", question.toRequestBody(json)).first shouldBe 404
            send("/mcp/secret", null).first shouldBe 405
            send("/mcp/secret", ByteArray(1_000_001).toRequestBody(json)).first shouldBe 413
        }
    }
}
