package app.yomeru.cloud

import com.hippo.unifile.UniFile
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import java.util.concurrent.TimeUnit

/** The client the rest of the app uses gives up on a request after two minutes, which is too early for a big book. */
internal val cloudClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .build()
}

internal fun UniFile.asRequestBody() = object : RequestBody() {
    override fun contentType() = "application/octet-stream".toMediaType()
    override fun contentLength() = length()
    override fun writeTo(sink: BufferedSink) {
        openInputStream().source().use { sink.writeAll(it) }
    }
}
