package app.yomeru.ai

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Brings the link to a computer in the same Wi-Fi, so nobody has to type it. The computer opens the address of this
 * phone in its browser, and gets the link and a file for Claude in return for the code that the phone shows.
 *
 * [asset] reads a file in the folder `ai` of the assets. [known] has the answers that an AI app needs when it starts.
 */
class ComputerSetup(
    private val version: String,
    private val asset: (name: String) -> String,
    private val known: suspend () -> JsonObject,
) {

    /** What the phone shows, or null while nobody gets in. */
    val code = MutableStateFlow<String?>(null)
    private var wrongGuesses = 0

    @Synchronized
    fun open() {
        wrongGuesses = 0
        code.value = "%06d".format(Locale.ROOT, SecureRandom().nextInt(1_000_000))
    }

    @Synchronized
    fun close() {
        code.value = null
    }

    /** [linkPath] is where the AIs find the library. */
    suspend fun answer(
        method: String,
        path: String,
        headers: Map<String, String>,
        body: String,
        linkPath: String,
    ): McpServer.Answer = when {
        code.value == null -> McpServer.Answer(404)
        method == "GET" && path == "/" -> McpServer.Answer(200, asset("setup.html"), "text/html; charset=utf-8")
        method != "POST" || path != "/setup" -> McpServer.Answer(404)
        // Another web page in that browser could use up the guesses.
        headers["origin"] != "http://${headers["host"]}" || !isRight(body) -> McpServer.Answer(403)
        else -> {
            val link = "http://${headers["host"]}$linkPath"
            val answer = buildJsonObject {
                put("link", link)
                put("bundle", Base64.getEncoder().encodeToString(bundle(link)))
            }
            McpServer.Answer(200, answer.toString())
        }
    }

    @Synchronized
    private fun isRight(guess: String): Boolean {
        val code = code.value ?: return false
        if (MessageDigest.isEqual(guess.toByteArray(), code.toByteArray())) return true
        // A million codes and five guesses. For more of them somebody has to ask the phone for a new code.
        if (++wrongGuesses == MAX_WRONG_GUESSES) close()
        return false
    }

    /** Installs itself in Claude's computer app, see https://github.com/modelcontextprotocol/mcpb. */
    private suspend fun bundle(link: String): ByteArray {
        val manifest = buildJsonObject {
            put("manifest_version", "0.3")
            put("name", "yomeru")
            put("display_name", "Yomeru")
            put("version", version)
            put("description", "Sees and sorts your library in Yomeru, on your phone in the same Wi-Fi")
            putJsonObject("author") { put("name", "Yomeru") }
            put("homepage", "https://github.com/Ashar117/yomeru")
            putJsonObject("server") {
                put("type", "node")
                put("entry_point", "bridge.js")
                putJsonObject("mcp_config") {
                    put("command", "node")
                    put("args", buildJsonArray { add(JsonPrimitive("\${__dirname}/bridge.js")) })
                }
            }
            put("tools_generated", true)
        }
        val files = mapOf(
            "manifest.json" to manifest.toString(),
            "bridge.js" to asset("bridge.js"),
            "link.json" to JsonPrimitive(link).toString(),
            "known.json" to known().toString(),
        )
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            files.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
            }
        }
        return bytes.toByteArray()
    }

    private companion object {
        const val MAX_WRONG_GUESSES = 5
    }
}
