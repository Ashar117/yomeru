package app.yomeru.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.util.Base64

/**
 * Something an AI can do.
 *
 * [parameters] is a JSON schema. [call] gets the arguments and returns the texts for the AI. It throws a [ToolError] if
 * the AI can do better.
 */
class Tool(
    val name: String,
    val title: String,
    val description: String,
    val parameters: JsonObject,
    val isReadOnly: Boolean = true,
    val call: suspend (JsonObject) -> List<String>,
)

/** The message tells the AI what to do instead. */
class ToolError(message: String) : Exception(message)

/**
 * The Model Context Protocol (https://modelcontextprotocol.io) over HTTP, which Claude and most other AI apps speak.
 *
 * It serves clients of the current version, who say everything in every request, and the older ones that begin with
 * `initialize`. Neither needs anything to be remembered between two requests.
 */
class McpServer(private val version: String, private val instructions: String, private val tools: List<Tool>) {

    class Answer(val status: Int, val body: String? = null, val type: String = "application/json")

    private class Rejected(val status: Int, val code: Int, message: String, val data: JsonObject? = null) :
        Exception(message)

    /** The names of the [headers] are in lower case. */
    suspend fun handle(httpMethod: String, headers: Map<String, String>, body: String): Answer {
        // A web page has no business here, even if a browser takes this phone for its server.
        if (headers["origin"]?.let { it.substringAfter("://") != headers["host"] } == true) return Answer(403)
        if (httpMethod != "POST") return Answer(405)
        var id: JsonElement? = null
        return try {
            val message = parse(body)
            id = message["id"]?.takeIf { it is JsonPrimitive && it !is JsonNull }
            val method = message.text("method") ?: throw Rejected(400, INVALID_REQUEST, "The method is missing")
            // Without an id it is a notification, and nobody waits for an answer.
            if (id == null) return Answer(202)

            val params = message["params"] as? JsonObject ?: JsonObject(emptyMap())
            val meta = params["_meta"] as? JsonObject ?: JsonObject(emptyMap())
            val isCurrent = "$META/protocolVersion" in meta || headers["mcp-protocol-version"] == CURRENT
            if (isCurrent) validate(method, params, meta, headers)

            Answer(200, message(id, "result", result(method, params, isCurrent)))
        } catch (e: Rejected) {
            val error = buildJsonObject {
                put("code", e.code)
                put("message", e.message)
                e.data?.let { put("data", it) }
            }
            Answer(e.status, message(id, "error", error))
        }
    }

    /** What an AI app asks when it starts, for programs that answer it while the phone is away. */
    suspend fun known() = JsonObject(
        listOf("initialize", "server/discover", "tools/list")
            .associateWith { result(it, JsonObject(emptyMap()), isCurrent = true) },
    )

    private suspend fun result(method: String, params: JsonObject, isCurrent: Boolean): JsonObject {
        val result = run(method, params, isCurrent)
        if (!isCurrent) return result
        val current = mapOf(
            "resultType" to JsonPrimitive("complete"),
            "_meta" to buildJsonObject { put("$META/serverInfo", serverInfo) },
        )
        return JsonObject(result + current)
    }

    private val serverInfo = buildJsonObject {
        put("name", "yomeru")
        put("title", "Yomeru")
        put("version", version)
    }

    private val capabilities = buildJsonObject { putJsonObject("tools") {} }

    private suspend fun run(method: String, params: JsonObject, isCurrent: Boolean): JsonObject = when (method) {
        "initialize" -> buildJsonObject {
            put("protocolVersion", params.text("protocolVersion").takeIf { it in OLDER } ?: OLDER.first())
            put("capabilities", capabilities)
            put("serverInfo", serverInfo)
            put("instructions", instructions)
        }
        "server/discover" -> buildJsonObject {
            put("supportedVersions", supportedVersions)
            put("capabilities", capabilities)
            put("instructions", instructions)
            cacheFor(this)
        }
        "ping" -> JsonObject(emptyMap())
        "tools/list" -> buildJsonObject {
            put("tools", JsonArray(tools.map(::describe)))
            if (isCurrent) cacheFor(this)
        }
        "tools/call" -> call(params)
        // Older clients expect errors of the protocol in an ordinary answer.
        else -> throw Rejected(if (isCurrent) 404 else 200, METHOD_NOT_FOUND, "Unknown method: $method")
    }

    // The tools only change with an update of the app.
    private fun cacheFor(result: JsonObjectBuilder) {
        result.put("ttlMs", 3_600_000)
        result.put("cacheScope", "private")
    }

    private fun describe(tool: Tool) = buildJsonObject {
        put("name", tool.name)
        put("title", tool.title)
        put("description", tool.description)
        put("inputSchema", tool.parameters)
        putJsonObject("annotations") {
            put("title", tool.title)
            put("readOnlyHint", tool.isReadOnly)
            // Everything can be undone.
            put("destructiveHint", false)
            put("idempotentHint", true)
            put("openWorldHint", false)
        }
    }

    private suspend fun call(params: JsonObject): JsonObject {
        val name = params.text("name")
        val tool = tools.find { it.name == name }
            ?: throw Rejected(200, INVALID_PARAMS, "Unknown tool: $name. There are ${tools.joinToString { it.name }}.")
        val arguments = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())
        var isError = false
        val texts = try {
            val known = (tool.parameters["properties"] as? JsonObject)?.keys.orEmpty()
            val unknown = arguments.keys - known
            if (unknown.isNotEmpty()) {
                throw ToolError("$name has no parameter ${unknown.joinToString()}. It has: ${known.joinToString()}.")
            }
            tool.call(arguments).also { texts ->
                if (texts.sumOf { it.length } > MAX_ANSWER) throw ToolError("This is too much at once. Ask for less.")
            }
        } catch (e: ToolError) {
            isError = true
            listOf(e.message.orEmpty())
        } catch (e: Exception) {
            // Some sources throw this too when they take too long, and then the AI still waits for an answer.
            if (e is CancellationException) currentCoroutineContext().ensureActive()
            logcat(LogPriority.ERROR, e) { "$name failed" }
            isError = true
            listOf("Yomeru couldn't do that: ${e.message ?: e}")
        }
        return buildJsonObject {
            put(
                "content",
                JsonArray(
                    texts.map {
                        buildJsonObject {
                            put("type", "text")
                            put("text", it)
                        }
                    },
                ),
            )
            put("isError", isError)
        }
    }

    private fun parse(body: String): JsonObject {
        val json = try {
            Json.parseToJsonElement(body)
        } catch (e: SerializationException) {
            throw Rejected(400, PARSE_ERROR, "This is not JSON")
        } catch (e: StackOverflowError) {
            // A few thousand brackets inside each other are enough for it, and it would take the app down.
            throw Rejected(400, PARSE_ERROR, "This is nested too deeply")
        }
        return json as? JsonObject ?: throw Rejected(400, INVALID_REQUEST, "Send one JSON-RPC message per request")
    }

    /** What the headers say must be what the body says, so nobody on the way can be fooled. */
    private fun validate(method: String, params: JsonObject, meta: JsonObject, headers: Map<String, String>) {
        val version = meta.text("$META/protocolVersion")
        if (version == null || meta["$META/clientCapabilities"] !is JsonObject) {
            throw Rejected(400, INVALID_PARAMS, "_meta needs $META/protocolVersion and $META/clientCapabilities")
        }
        fun check(header: String, expected: String?) {
            val value = headers[header.lowercase()]
            if (value?.let(::decode) != expected) {
                throw Rejected(
                    400,
                    HEADER_MISMATCH,
                    "Header mismatch: $header is '$value', but the body says '$expected'",
                )
            }
        }
        check("MCP-Protocol-Version", version)
        if (version != CURRENT && version !in OLDER) {
            val data = buildJsonObject {
                put("supported", supportedVersions)
                put("requested", version)
            }
            throw Rejected(400, UNSUPPORTED_VERSION, "Unsupported protocol version", data)
        }
        check("Mcp-Method", method)
        if (method == "tools/call") check("Mcp-Name", params.text("name"))
    }

    private fun decode(header: String): String {
        val encoded = header.removeSurrounding("=?base64?", "?=")
        if (encoded == header) return header
        return runCatching { String(Base64.getDecoder().decode(encoded)) }.getOrDefault(header)
    }

    private fun message(id: JsonElement?, key: String, value: JsonObject) = buildJsonObject {
        put("jsonrpc", "2.0")
        id?.let { put("id", it) }
        put(key, value)
    }.toString()

    private companion object {
        const val META = "io.modelcontextprotocol"
        const val CURRENT = "2026-07-28"
        val OLDER = listOf("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05")
        val supportedVersions = buildJsonArray {
            add(CURRENT)
            OLDER.forEach { add(it) }
        }

        /** In characters. No AI can use that much. */
        const val MAX_ANSWER = 500_000

        const val PARSE_ERROR = -32700
        const val INVALID_REQUEST = -32600
        const val METHOD_NOT_FOUND = -32601
        const val INVALID_PARAMS = -32602
        const val HEADER_MISMATCH = -32020
        const val UNSUPPORTED_VERSION = -32022
    }
}

internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
