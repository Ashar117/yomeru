package app.yomeru.move

import android.content.Context
import android.net.NetworkCapabilities
import eu.kanade.tachiyomi.util.system.connectivityManager
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okio.blackholeSink
import okio.buffer
import okio.source
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.security.cert.CertificateException
import javax.net.SocketFactory
import javax.net.ssl.SSLSocket

/** The old phone shows another code by now. */
class OldCodeException : IOException()

/** The old phone doesn't answer. */
class UnreachableException : IOException()

/**
 * Gets everything from the phone that shows this code, apart from the files in [have]. There is one of the [factories]
 * for every network that could lead to it.
 */
suspend fun MoveCode.receive(
    have: Set<String>,
    factories: List<SocketFactory>,
    read: suspend (InputStream) -> Unit,
) = coroutineScope {
    val socket = connect(factories)
    // Nothing else wakes a thread that waits for the other phone.
    val closer = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            socket.close()
        }
    }
    try {
        val input = socket.inputStream.buffered()
        val output = DataOutputStream(socket.outputStream.buffered())
        output.writeUTF(key)
        output.writeInt(have.size)
        have.forEach(output::writeUTF)
        output.flush()
        // It has to look through all of its files first.
        socket.soTimeout = PATIENCE_MS
        read(input)
        ensureActive()
        output.writeBoolean(true)
        output.flush()
        // A zip file ends with a list of its files, and the old phone isn't done before somebody has taken that.
        runCatching { input.source().buffer().readAll(blackholeSink()) }
    } finally {
        closer.cancel()
    }
}

private fun MoveCode.connect(factories: List<SocketFactory>): Socket {
    for (host in hosts) {
        for (factory in factories) {
            var socket: Socket? = null
            try {
                socket = factory.createSocket()
                socket.connect(InetSocketAddress(host, port), CONNECT_MS)
                socket.soTimeout = CONNECT_MS
                val encrypted = OwnCertificate.socketFactory(certificate).createSocket(socket, host, port, true)
                (encrypted as SSLSocket).startHandshake()
                return encrypted
            } catch (e: IOException) {
                socket?.close()
                if (generateSequence<Throwable>(e) { it.cause }.any { it is CertificateException }) {
                    throw OldCodeException()
                }
            }
        }
    }
    throw UnreachableException()
}

private const val CONNECT_MS = 5_000
private const val PATIENCE_MS = 300_000

/** Every network that isn't the internet, because the phone may prefer mobile data to a Wi-Fi without internet. */
fun Context.localNetworks(): List<SocketFactory> {
    @Suppress("DEPRECATION")
    val networks = connectivityManager.allNetworks.filter { network ->
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return@filter false
        !capabilities.isFarAway()
    }
    return networks.map { it.socketFactory } + SocketFactory.getDefault()
}

/** The addresses of this phone in its Wi-Fi, or in the hotspot it has opened for others. */
fun Context.localAddresses(): List<String> {
    @Suppress("DEPRECATION")
    val farAway = connectivityManager.allNetworks
        .filter { connectivityManager.getNetworkCapabilities(it)?.isFarAway() == true }
        .flatMap { connectivityManager.getLinkProperties(it)?.linkAddresses.orEmpty() }
        .map { it.address }
    return NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .filter { it is Inet4Address && it.isSiteLocalAddress && it !in farAway }
        .mapNotNull { it.hostAddress }
}

private fun NetworkCapabilities.isFarAway() =
    hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) || hasTransport(NetworkCapabilities.TRANSPORT_VPN)
