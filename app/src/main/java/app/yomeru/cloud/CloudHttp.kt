package app.yomeru.cloud

import com.hippo.unifile.UniFile
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/** The client the rest of the app uses gives up on a request after two minutes, which is too early for a big book. */
internal val cloudClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        // A cloud with https must not send the library through the network unencrypted.
        .followSslRedirects(false)
        .build()
}

/** A cloud that sends more than it announced could fill the phone, so it is cut off there. */
internal suspend fun CloudStorage.downloadTo(to: OutputStream, file: CloudFile) = download(
    file,
    object : FilterOutputStream(to) {
        private var left = file.size

        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

        override fun write(b: ByteArray, off: Int, len: Int) {
            left -= len
            if (left < 0) throw IOException("The cloud sent more than it announced")
            out.write(b, off, len)
        }
    },
)

/** Whether everybody on the way through the internet can read what goes there. */
internal fun HttpUrl.isExposed() = !isHttps && InetAddress.getAllByName(host).none(::isAtHome)

/** Whether nobody but the people in the same network can listen in. */
internal fun isAtHome(address: InetAddress): Boolean {
    val (first, second) = address.address.map { it.toInt() and 0xff }
    return address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress ||
        // The private addresses of IPv6, and those of a VPN like Tailscale
        if (address.address.size == 16) first and 0xfe == 0xfc else first == 100 && second in 64..127
}

internal fun UniFile.asRequestBody() = object : RequestBody() {
    override fun contentType() = "application/octet-stream".toMediaType()
    override fun contentLength() = length()
    override fun writeTo(sink: BufferedSink) {
        openInputStream().source().use { sink.writeAll(it) }
    }
}
