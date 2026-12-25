package app.yomeru.story

import app.yomeru.story.StorySoFar.Companion.lastPart
import app.yomeru.story.StorySoFar.Companion.mentions
import app.yomeru.story.StorySoFar.Companion.upTo
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy

class StoryTest {

    @Test
    fun `nothing after the place gets out`() {
        val text = "0123456789".repeat(10)
        assertEquals(text.take(42), text.upTo(42))
        assertEquals("", text.upTo(0))
        assertEquals("", text.upTo(-1))
        assertEquals(text, text.upTo(100))
        assertEquals(text, text.upTo(250))
    }

    @Test
    fun `the latest part is told, and a missing chapter is left out`() = runBlocking {
        val texts = mapOf(1 to "a".repeat(50), 2 to "b".repeat(50), 3 to null, 4 to "d".repeat(50))
        val loaded = mutableListOf<Int>()
        val parts = lastPart(texts.keys.toList(), limit = 70) {
            loaded += it
            texts[it]
        }
        assertEquals(listOf(2 to "b".repeat(20), 4 to "d".repeat(50)), parts)
        assertEquals(listOf(4, 3, 2), loaded)
        assertEquals(emptyList<Any>(), lastPart(listOf(1), limit = 70) { " " })
    }

    @Test
    fun `the first and the last mentions of a name are found`() = runBlocking {
        val texts = (1..100).associateWith { "Linda waits.\n\nLin sees the ${it}th gate.\n\nNobody else is here." }
        val found = mentions(texts.keys.toList(), "Lin", limit = 150) { texts[it] }
        assertEquals("Lin sees the 1th gate.", found.first().second)
        assertEquals("Lin sees the 100th gate.", found.last().second)
        assertEquals(found.map { it.first }.sorted().distinct(), found.map { it.first })
        assertTrue(found.sumOf { it.second.length } <= 150, "$found")
        assertTrue(found.none { "Linda" in it.second || "Nobody" in it.second }, "$found")
        assertEquals(emptyList<Any>(), mentions(texts.keys.toList(), "Mara", limit = 150) { texts[it] })

        val japanese = mentions(listOf(1), "田中", limit = 150) { "昨日、田中は東京へ行った。" }
        assertEquals("昨日、田中は東京へ行った。", japanese.single().second)
    }

    @Test
    fun `asks in the way all AIs understand, and explains what goes wrong`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var status = 200
        val said = "<think>Hm.\\nWell.</think>\\n# So far\\n**Mara** left."
        var answer = """{"choices":[{"message":{"role":"assistant","content":"$said"}}]}"""
        var got = ""
        var key: String? = null
        server.createContext("/v1/chat/completions") {
            key = it.requestHeaders.getFirst("Authorization")
            got = it.requestBody.readBytes().decodeToString()
            val bytes = answer.toByteArray()
            it.sendResponseHeaders(status, bytes.size.toLong())
            it.responseBody.use { body -> body.write(bytes) }
        }
        server.start()
        try {
            val http = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()
            val address = "http://127.0.0.1:${server.address.port}/v1/"
            assertEquals("So far\nMara left.", StoryClient(address, " key ", "small", http).ask("Be nice.", "What?"))
            assertEquals("Bearer key", key)
            val request = Json.parseToJsonElement(got).jsonObject
            assertEquals("small", request["model"]!!.jsonPrimitive.content)
            val messages = request["messages"]!!.jsonArray.map {
                it.jsonObject.mapValues { (_, v) -> v.jsonPrimitive.content }
            }
            assertEquals(
                listOf(
                    mapOf("role" to "system", "content" to "Be nice."),
                    mapOf("role" to "user", "content" to "What?"),
                ),
                messages,
            )

            // The address as the makers of the AI write it works too, and without a key none is sent.
            StoryClient(address + "chat/completions", "", "small", http).ask("Be nice.", "What?")
            assertEquals(null, key)

            status = 429
            answer = """[{"error":{"code":429,"message":"Quota exceeded"}}]"""
            val full = assertThrows<IOException> { StoryClient(address, "key", "small", http).ask("", "") }
            assertTrue("later" in full.message!! && "Quota exceeded" in full.message!!, full.message)
            status = 404
            answer = "<html>nginx</html>"
            val unknown = assertThrows<IOException> { StoryClient(address, "key", "small", http).ask("", "") }
            assertTrue("small" in unknown.message!!, unknown.message)
            status = 200
            assertThrows<IOException> { StoryClient(address, "key", "small", http).ask("", "") }
            assertThrows<IOException> { StoryClient("my computer", "key", "small", http).ask("", "") }
        } finally {
            server.stop(0)
        }
    }
}
