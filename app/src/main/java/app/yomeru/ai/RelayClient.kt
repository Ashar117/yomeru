package app.yomeru.ai

import app.yomeru.cloud.isExposed
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import tachiyomi.core.common.util.system.logcat
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Keeps a line open to the relay in the folder `server`, because nobody can call a phone directly. The relay sends the
 * requests of the AI apps down this line.
 */
class RelayClient(
    private val onRequest: suspend (method: String, headers: Map<String, String>, body: String) -> McpServer.Answer,
) {

    @Serializable
    private class Question(val id: String, val method: String, val headers: Map<String, String>, val body: String)

    @Serializable
    private class Reply(val id: String, val status: Int, val body: String?)

    /** As many at once as over the Wi-Fi, the others wait. */
    private val places = Semaphore(16)

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        // Cloudflare hangs up after 100 seconds of silence.
        .pingInterval(60, TimeUnit.SECONDS)
        .build()

    /**
     * Stays connected and tries again whenever the line breaks. Returns when another phone with the same key has taken
     * over.
     */
    suspend fun run(address: String, phoneKey: String, onState: (AiAccess.Relay) -> Unit) {
        var pause = MIN_PAUSE
        while (true) {
            onState(AiAccess.Relay.CONNECTING)
            val code = connect(address, phoneKey) {
                pause = MIN_PAUSE
                onState(AiAccess.Relay.CONNECTED)
            }
            if (code == REPLACED) return
            onState(AiAccess.Relay.FAILED)
            delay(pause)
            pause = minOf(pause * 2, MAX_PAUSE)
        }
    }

    private suspend fun connect(address: String, phoneKey: String, onOpen: () -> Unit): Int = coroutineScope {
        val end = CompletableDeferred<Int>()
        val request = try {
            Request.Builder().url("$address/phone").header("Authorization", "Bearer $phoneKey").build()
        } catch (e: IllegalArgumentException) {
            return@coroutineScope 0
        }
        if (runCatching { request.url.isExposed() }.getOrDefault(true)) return@coroutineScope 0
        val socket = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) = onOpen()

                override fun onMessage(webSocket: WebSocket, text: String) {
                    launch {
                        // Whatever is behind that address, it must not take the app down.
                        val question =
                            runCatching { format.decodeFromString<Question>(text) }.getOrNull() ?: return@launch
                        val answer = places.withPermit { onRequest(question.method, question.headers, question.body) }
                        webSocket.send(Json.encodeToString(Reply(question.id, answer.status, answer.body)))
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                    end.complete(code)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    logcat(LogPriority.WARN, t) { "No line to the relay, answer: ${response?.code}" }
                    end.complete(0)
                }
            },
        )
        try {
            end.await()
        } finally {
            socket.cancel()
            coroutineContext.cancelChildren()
        }
    }

    private companion object {
        /** The relay says this to a phone when another one takes its place. */
        const val REPLACED = 4000
        val format = Json { ignoreUnknownKeys = true }
        val MIN_PAUSE = 1.seconds
        val MAX_PAUSE = 5.minutes
    }
}
