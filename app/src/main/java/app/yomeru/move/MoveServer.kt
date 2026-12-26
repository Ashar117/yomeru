package app.yomeru.move

import app.yomeru.ai.LocalServer
import java.io.Closeable
import java.io.DataInputStream
import java.io.OutputStream
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference

/**
 * The old phone for as long as it shows the code.
 *
 * Everything goes through TLS. The code has the fingerprint of a certificate that was made for this one move, so the new
 * phone knows that it talks to this one. And it has a key, so this phone knows that the new one has seen the code.
 *
 * [send] writes everything apart from the files the new phone already has. [onDone] tells whether all of it arrived.
 */
class MoveServer(
    private val send: (to: OutputStream, have: Set<String>) -> Unit,
    private val onDone: (hasArrived: Boolean) -> Unit,
) : Closeable {

    private val certificate = OwnCertificate()
    private val key = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(ByteArray(16).also(SecureRandom()::nextBytes))

    /** Two phones with the same code would mean that somebody else has seen it, and then neither gets a silent copy. */
    private val current = AtomicReference<Socket>()
    private val server = LocalServer(certificate.serverSocket(), serve = ::serve).apply { start() }

    fun code(hosts: List<String>) = MoveCode(hosts, server.port, certificate.fingerprint, key)

    override fun close() = server.close()

    private fun serve(client: Socket) {
        val input = DataInputStream(client.inputStream.buffered())
        if (!MessageDigest.isEqual(input.readUTF().toByteArray(), key.toByteArray())) return
        current.getAndSet(client)?.close()
        // From here on it is the own new phone, which may be busy with its library for minutes.
        client.soTimeout = 0
        var hasArrived = false
        try {
            val have = List(input.readInt()) { input.readUTF() }.toSet()
            client.outputStream.buffered().let { output ->
                send(output, have)
                output.flush()
            }
            hasArrived = input.readBoolean()
        } finally {
            if (current.compareAndSet(client, null)) onDone(hasArrived)
        }
    }
}
