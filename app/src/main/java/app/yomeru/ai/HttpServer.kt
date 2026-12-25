package app.yomeru.ai

import kotlinx.coroutines.runBlocking
import logcat.LogPriority
import okio.BufferedSource
import okio.buffer
import okio.sink
import okio.source
import tachiyomi.core.common.util.system.logcat
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Just enough of HTTP for the AI apps in the same Wi-Fi: one request per connection, and a limit on everything. */
class HttpServer(
    port: Int,
    private val onRequest: suspend (method: String, path: String, headers: Map<String, String>, body: String) ->
    McpServer.Answer,
) : Closeable {

    private class Refused(val status: Int) : Exception()

    private val server = ServerSocket(port)
    private val threads = ThreadPoolExecutor(0, MAX_CONNECTIONS, 30, TimeUnit.SECONDS, SynchronousQueue())

    val port get() = server.localPort

    fun start() = thread(name = "AI access") {
        while (!server.isClosed) {
            val client = try {
                server.accept()
            } catch (e: IOException) {
                continue
            }
            try {
                threads.execute { serve(client) }
            } catch (e: RejectedExecutionException) {
                client.close()
            }
        }
    }

    override fun close() {
        server.close()
        threads.shutdownNow()
    }

    private fun serve(client: Socket) {
        try {
            client.use {
                val address = client.inetAddress
                // Mobile networks can give the phone an address the whole internet can reach.
                if (!address.isSiteLocalAddress && !address.isLoopbackAddress && !address.isLinkLocalAddress) return
                client.soTimeout = TIMEOUT_MS
                val answer = try {
                    read(client)
                } catch (e: Refused) {
                    McpServer.Answer(e.status)
                }
                write(client, answer)
            }
        } catch (e: IOException) {
            logcat(LogPriority.DEBUG, e) { "An AI app hung up" }
        }
    }

    private fun read(client: Socket): McpServer.Answer {
        val input = client.source().buffer()
        val (method, target) = input.line().split(' ').takeIf { it.size == 3 } ?: throw Refused(400)
        val headers = generateSequence { input.line().ifEmpty { null } }.take(MAX_HEADERS)
            .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        if (headers["expect"].equals("100-continue", ignoreCase = true)) {
            client.outputStream.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray())
        }
        val body = if (headers["transfer-encoding"].equals("chunked", ignoreCase = true)) {
            buildString {
                while (true) {
                    val size = input.line().substringBefore(';').trim().toIntOrNull(16) ?: throw Refused(400)
                    if (size == 0) break
                    if (length + size > MAX_BODY) throw Refused(413)
                    // Every byte becomes one character for now, because a chunk may end in the middle of one.
                    append(input.readString(size.toLong(), Charsets.ISO_8859_1))
                    input.line()
                }
            }.toByteArray(Charsets.ISO_8859_1).decodeToString()
        } else {
            val size = headers["content-length"]?.let { it.toLongOrNull() ?: throw Refused(400) } ?: 0
            if (size !in 0..MAX_BODY) throw Refused(413)
            input.readUtf8(size)
        }
        return runBlocking { onRequest(method, target.substringBefore('?'), headers, body) }
    }

    private fun BufferedSource.line(): String = try {
        readUtf8LineStrict(MAX_LINE)
    } catch (e: EOFException) {
        throw Refused(400)
    }

    private fun write(client: Socket, answer: McpServer.Answer) {
        val body = answer.body.orEmpty().toByteArray()
        client.sink().buffer().apply {
            writeUtf8("HTTP/1.1 ${answer.status} ${if (answer.status < 300) "OK" else "Refused"}\r\n")
            if (body.isNotEmpty()) writeUtf8("Content-Type: application/json\r\n")
            if (answer.status == 405) writeUtf8("Allow: POST\r\n")
            writeUtf8("Content-Length: ${body.size}\r\nConnection: close\r\n\r\n")
            write(body)
            flush()
        }
    }

    private companion object {
        const val MAX_CONNECTIONS = 16
        const val MAX_LINE = 8_192L
        const val MAX_HEADERS = 100
        const val MAX_BODY = 1_000_000L
        const val TIMEOUT_MS = 15_000
    }
}
