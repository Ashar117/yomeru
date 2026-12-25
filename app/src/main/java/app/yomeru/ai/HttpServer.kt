package app.yomeru.ai

import kotlinx.coroutines.runBlocking
import okio.BufferedSource
import okio.buffer
import okio.sink
import okio.source
import java.io.Closeable
import java.io.EOFException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.TimeUnit

/**
 * Just enough of HTTP for the AI apps in the same Wi-Fi: one request per connection, and a limit on everything.
 *
 * [isOpenAt] gets the address of this phone that somebody calls. A request must be there within [timeoutMs].
 */
class HttpServer(
    port: Int,
    isOpenAt: (InetAddress) -> Boolean,
    private val timeoutMs: Long = 15_000,
    private val onRequest: suspend (method: String, path: String, headers: Map<String, String>, body: String) ->
    McpServer.Answer,
) : Closeable {

    private class Refused(val status: Int) : Exception()

    private val server = LocalServer(ServerSocket(port), isOpenAt, serve = ::serve)

    val port get() = server.port

    fun start() = server.start()

    override fun close() = server.close()

    private fun serve(client: Socket) {
        val answer = try {
            read(client)
        } catch (e: Refused) {
            McpServer.Answer(e.status)
        }
        write(client, answer)
    }

    private fun read(client: Socket): McpServer.Answer {
        // For the whole request, or a few connections that send a letter now and then would keep everybody else out.
        val input = client.source().apply { timeout().deadline(timeoutMs, TimeUnit.MILLISECONDS) }.buffer()
        val (method, target) = input.line().split(' ').takeIf { it.size == 3 } ?: throw Refused(400)
        val headers = generateSequence { input.line().ifEmpty { null } }.take(MAX_HEADERS)
            .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        // A web page can point a name of its own to this phone and then pass for its server. The links have a number.
        if ("origin" in headers && headers["host"].orEmpty().any { it.isLetter() }) throw Refused(403)
        if (headers["expect"].equals("100-continue", ignoreCase = true)) {
            client.outputStream.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray())
        }
        val body = if (headers["transfer-encoding"].equals("chunked", ignoreCase = true)) {
            buildString {
                while (true) {
                    val size = input.line().substringBefore(';').trim().toIntOrNull(16) ?: throw Refused(400)
                    if (size == 0) break
                    if (size !in 0..MAX_BODY - length) throw Refused(413)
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
        client.sink().apply { timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS) }.buffer().apply {
            writeUtf8("HTTP/1.1 ${answer.status} ${if (answer.status < 300) "OK" else "Refused"}\r\n")
            if (body.isNotEmpty()) writeUtf8("Content-Type: ${answer.type}\r\n")
            if (answer.status == 405) writeUtf8("Allow: POST\r\n")
            writeUtf8("Content-Length: ${body.size}\r\nConnection: close\r\n\r\n")
            write(body)
            flush()
        }
    }

    private companion object {
        const val MAX_LINE = 8_192L
        const val MAX_HEADERS = 100
        const val MAX_BODY = 1_000_000L
    }
}
