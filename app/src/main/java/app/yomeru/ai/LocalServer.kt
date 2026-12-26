package app.yomeru.ai

import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Lets others in the same network connect, but only so many at once. [isOpenAt] gets the address of this phone that
 * somebody calls. [serve] has a thread of its own for every connection, which is closed when it returns.
 */
class LocalServer(
    private val server: ServerSocket,
    private val isOpenAt: (InetAddress) -> Boolean = { true },
    private val timeoutMs: Int = 15_000,
    private val serve: (Socket) -> Unit,
) : Closeable {

    private val threads = ThreadPoolExecutor(0, MAX_CONNECTIONS, 30, TimeUnit.SECONDS, SynchronousQueue())
    private val clients = ConcurrentHashMap.newKeySet<Socket>()

    val port get() = server.localPort

    fun start() = thread(name = "Local server") {
        while (!server.isClosed) {
            val client = try {
                server.accept()
            } catch (e: IOException) {
                continue
            }
            if (clients.count { it.inetAddress == client.inetAddress } >= MAX_PER_ADDRESS) {
                client.close()
                continue
            }
            clients += client
            try {
                threads.execute { handle(client) }
            } catch (e: RejectedExecutionException) {
                client.close()
                clients -= client
            }
        }
    }

    override fun close() {
        server.close()
        threads.shutdownNow()
        clients.forEach { it.close() }
    }

    private fun handle(client: Socket) {
        try {
            client.use {
                val address = client.inetAddress
                // Mobile networks can give the phone an address the whole internet can reach.
                if (!address.isSiteLocalAddress && !address.isLoopbackAddress && !address.isLinkLocalAddress) return
                if (!isOpenAt(client.localAddress)) return
                client.soTimeout = timeoutMs
                serve(client)
            }
        } catch (e: Exception) {
            // Not only an IOException, because whatever a stranger sends must not take the app down.
            logcat(LogPriority.DEBUG, e) { "Somebody hung up" }
        } finally {
            clients -= client
        }
    }

    private companion object {
        const val MAX_CONNECTIONS = 16

        /** So one device in the Wi-Fi can't keep out the others. */
        const val MAX_PER_ADDRESS = 8
    }
}
