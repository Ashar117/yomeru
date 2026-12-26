package app.yomeru.story

import app.yomeru.cloud.isExposed
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.await
import eu.kanade.tachiyomi.network.interceptor.rateLimitExempt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import tachiyomi.core.common.util.lang.withIOContext
import java.io.IOException
import kotlin.time.Duration.Companion.minutes

/**
 * Who writes the story so far. They all understand the way OpenAI asks, so a new one only needs a line here.
 *
 * [model] is one that is cheap and reads a lot. The names change about once a year, so the user can type another one.
 */
enum class StoryAi(val title: String, val address: String, val model: String, val keyPage: String) {
    OFF("", "", "", ""),
    GEMINI(
        "Gemini",
        "https://generativelanguage.googleapis.com/v1beta/openai",
        "gemini-flash-latest",
        "https://aistudio.google.com/apikey",
    ),
    CLAUDE(
        "Claude",
        "https://api.anthropic.com/v1",
        "claude-haiku-5-5",
        "https://platform.claude.com/settings/keys",
    ),
    CHATGPT("ChatGPT", "https://api.openai.com/v1", "gpt-6-luna", "https://platform.openai.com/api-keys"),
    DEEPSEEK("DeepSeek", "https://api.deepseek.com/v1", "deepseek-flash", "https://platform.deepseek.com/api_keys"),

    /** Ollama, LM Studio or whatever else the user has an address for */
    OWN("", "", "", ""),
}

class StoryPreferences(private val store: PreferenceStore) {
    val ai = store.getEnum("story_ai", StoryAi.OFF)

    // Every AI has its own, so nobody ever gets the key for another one.
    fun key(ai: StoryAi) = store.getString(Preference.privateKey("story_key_$ai"), "")
    fun model(ai: StoryAi) = store.getString("story_model_$ai", "")
    val address = store.getString(Preference.privateKey("story_address"), "")

    /** Whether there is enough to ask [ai]. The AI on the own computer often has no key. */
    fun isReady(ai: StoryAi = this.ai.get()) = when (ai) {
        StoryAi.OFF -> false
        StoryAi.OWN -> address.get().isNotBlank() && model(ai).get().isNotBlank()
        else -> key(ai).get().isNotBlank()
    }
}

/** Asks one of the AIs a question. */
class StoryClient(
    private val address: String,
    private val key: String,
    private val model: String,
    client: OkHttpClient,
) {

    constructor(preferences: StoryPreferences, network: NetworkHelper, ai: StoryAi = preferences.ai.get()) : this(
        address = ai.address.ifEmpty { preferences.address.get() },
        key = preferences.key(ai).get(),
        model = preferences.model(ai).get().ifBlank { ai.model },
        client = network.client.rateLimitExempt(),
    )

    // It reads a whole pile of chapters before it says the first word.
    private val client = client.newBuilder().readTimeout(4.minutes).callTimeout(5.minutes).build()

    suspend fun ask(instructions: String, question: String): String {
        val url = "${address.trim().trimEnd('/').removeSuffix("/chat/completions")}/chat/completions".toHttpUrlOrNull()
            ?: throw IOException("This is no address of an AI: $address")
        if (withIOContext { url.isExposed() }) {
            throw IOException("Outside of your home the address of the AI must start with https.")
        }
        val body = buildJsonObject {
            put("model", model.trim())
            put("stream", false)
            put(
                "messages",
                buildJsonArray {
                    add(message("system", instructions))
                    add(message("user", question))
                },
            )
        }
        val request = Request.Builder().url(url).post(body.toString().toRequestBody("application/json".toMediaType()))
        if (key.isNotBlank()) request.header("Authorization", "Bearer ${key.trim()}")
        return client.newCall(request.build()).await().use { response ->
            val answer = runCatching { Json.parseToJsonElement(response.body.string()) }.getOrNull()
            if (!response.isSuccessful) throw IOException(explain(response.code, answer))
            answer?.text()?.ifEmpty { null } ?: throw IOException("The AI gave no answer. Try again.")
        }
    }

    private fun message(role: String, content: String) = buildJsonObject {
        put("role", role)
        put("content", content)
    }

    private fun JsonElement.text(): String? = runCatching {
        jsonObject["choices"]!!.jsonArray.first().jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content
            // Some AIs think aloud first, and nearly all of them like stars.
            .replace(Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("(?m)^#+ *|\\*\\*|__"), "")
            .trim()
    }.getOrNull()

    private fun explain(status: Int, answer: JsonElement?): String {
        // Google puts it into a list.
        val error = runCatching {
            (answer as? JsonObject ?: answer!!.jsonArray.first().jsonObject)["error"]
        }.getOrNull()
        val details = (error as? JsonObject)?.get("message") ?: error
        val problem = when (status) {
            401, 403 -> "The AI doesn't accept your key."
            402 -> "Your account with this AI has no money left."
            404 -> "The AI doesn't know the model “$model”. Type another one in the settings."
            413 -> "This was too much text for the AI."
            429 -> "The AI has had enough questions for now. Try again later."
            else -> "The AI answered with error $status."
        }
        return listOfNotNull(problem, (details as? JsonPrimitive)?.contentOrNull?.take(300)).joinToString("\n\n")
    }
}
