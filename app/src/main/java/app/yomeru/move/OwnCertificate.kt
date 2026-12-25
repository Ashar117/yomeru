package app.yomeru.move

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.net.ServerSocket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.Date
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/** A certificate that exists only as long as this object. Nobody vouches for it, but its [fingerprint] is enough. */
internal class OwnCertificate {

    private val keys = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    }

    private val certificate: X509Certificate = run {
        val name = X500Name("CN=Yomeru")
        // The other phone doesn't look at the dates, because a new phone may not know what day it is.
        val builder = JcaX509v3CertificateBuilder(name, BigInteger.ONE, Date(0), Date(FAR), name, keys.public)
        JcaX509CertificateConverter()
            .getCertificate(builder.build(JcaContentSignerBuilder("SHA256withECDSA").build(keys.private)))
    }

    val fingerprint = certificate.fingerprint()

    fun serverSocket(): ServerSocket {
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("yomeru", keys.private, charArrayOf(), arrayOf(certificate))
        }
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            .apply { init(store, charArrayOf()) }.keyManagers
        val context = SSLContext.getInstance("TLS").apply { init(managers, null, null) }
        val server = context.serverSocketFactory.createServerSocket(0) as SSLServerSocket
        // Android still speaks the old ones with whoever asks for them
        server.enabledProtocols = server.supportedProtocols.filter { it in MODERN }.toTypedArray()
        return server
    }

    companion object {
        private const val FAR = 4_000_000_000_000 // In the year 2096
        private val MODERN = setOf("TLSv1.2", "TLSv1.3")

        /** For connections to the one who has the certificate with this [fingerprint], and to nobody else. */
        fun socketFactory(fingerprint: String): SSLSocketFactory {
            val onlyThis = object : X509TrustManager {
                override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
                    if (chain.first().fingerprint() != fingerprint) throw CertificateException("Another certificate")
                }

                override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) =
                    throw CertificateException("No client has one")

                override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            }
            return SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(onlyThis), null) }
                .socketFactory
        }

        private fun X509Certificate.fingerprint(): String = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(encoded))
    }
}
