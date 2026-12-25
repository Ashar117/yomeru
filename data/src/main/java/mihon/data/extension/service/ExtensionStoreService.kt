package mihon.data.extension.service

import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.okio.decodeFromBufferedSource
import kotlinx.serialization.protobuf.ProtoBuf
import logcat.LogPriority
import mihon.data.extension.model.NetworkExtensionStore
import mihon.data.extension.model.NetworkLegacyExtension
import mihon.data.extension.model.NetworkLegacyExtensionRepo
import mihon.data.extension.model.toAvailableExtensions
import mihon.domain.extension.model.ExtensionStore
import okhttp3.OkHttpClient
import okio.BufferedSource
import okio.buffer
import okio.gzip
import tachiyomi.core.common.util.system.logcat
import kotlin.coroutines.cancellation.CancellationException

/** No list of a store comes near it. Reading more could use up the memory of the phone. */
const val MAX_STORE_SIZE = 10L * 1024 * 1024

class ExtensionStoreService(
    /** Gives the client for the link of a store, and it is used for everything that this store names. */
    private val clientFor: (String) -> OkHttpClient,
    private val protoBuf: ProtoBuf,
) {
    // protobuf's canonical JSON mapping renders int64 fields (versionCode, source ids) as
    // quoted strings, so this needs isLenient to accept indexes published via json_format.
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        isLenient = true
    }

    suspend fun fetch(indexUrl: String): Result<ExtensionStore> = fetch(indexUrl, movedFrom = null)

    private suspend fun fetch(indexUrl: String, movedFrom: String?): Result<ExtensionStore> {
        var updatedIndexUrl: String = indexUrl
        return try {
            val client = clientFor(movedFrom ?: indexUrl)
            val response = client.newCall(GET(updatedIndexUrl)).awaitSuccess()
            val store = response.body.source().decompressIfGzipped().use { source ->
                val networkStore = when (source.peek().readByte()) {
                    // "[..."
                    0x5B.toByte() -> run {
                        updatedIndexUrl = indexUrl.substringBeforeLast('/') + "/repo.json"
                        client.newCall(GET(updatedIndexUrl)).awaitSuccess()
                            .body.source().decompressIfGzipped().use {
                                json.decodeFromBufferedSource<NetworkLegacyExtensionRepo>(it)
                            }
                    }
                    // "{..."
                    0x7B.toByte() -> try {
                        json.decodeFromBufferedSource<NetworkLegacyExtensionRepo>(source.peek())
                    } catch (_: IllegalArgumentException) {
                        json.decodeFromBufferedSource<NetworkExtensionStore>(source)
                    }
                    else -> protoBuf.decodeFromByteArray<NetworkExtensionStore>(source.readByteArray())
                }

                // Only once, because a store could send us around in circles
                if (networkStore is NetworkLegacyExtensionRepo && networkStore.indexV2 != null && movedFrom == null) {
                    return fetch(networkStore.indexV2, movedFrom = indexUrl)
                }

                networkStore.toExtensionStore(updatedIndexUrl)
                    .let { it.copy(name = it.name.asPlainText(), badgeLabel = it.badgeLabel.asPlainText()) }
            }
            Result.success(store)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) {
                "Failed to add extension store '$updatedIndexUrl'"
            }
            Result.failure(e)
        }
    }

    suspend fun getExtensions(store: ExtensionStore): Result<List<Extension.Available>> {
        return try {
            val client = clientFor(store.indexUrl)
            val extensions = if (store.extensionListUrl != null) {
                val response = client.newCall(GET(store.extensionListUrl!!)).awaitSuccess()
                response.body.source().decompressIfGzipped().use { source ->
                    when (source.peek().readByte()) {
                        // "{..."
                        0x7B.toByte() -> json.decodeFromBufferedSource<NetworkExtensionStore.ExtensionList>(source)
                        else -> protoBuf.decodeFromByteArray<NetworkExtensionStore.ExtensionList>(
                            source.readByteArray(),
                        )
                    }
                        .toAvailableExtensions(store)
                }
            } else if (!store.isLegacy) {
                val response = client.newCall(GET(store.indexUrl)).awaitSuccess()
                response.body.source().decompressIfGzipped().use { source ->
                    when (source.peek().readByte()) {
                        // "{..."
                        0x7B.toByte() -> json.decodeFromBufferedSource<NetworkExtensionStore>(source)
                        else -> protoBuf.decodeFromByteArray<NetworkExtensionStore>(source.readByteArray())
                    }
                        .extensionList!!
                        .toAvailableExtensions(store)
                }
            } else {
                val storeBaseUrl = store.indexUrl.removeSuffix("/repo.json")
                val response = client.newCall(GET("$storeBaseUrl/index.min.json")).awaitSuccess()
                response.body.source().decompressIfGzipped().use { source ->
                    json.decodeFromBufferedSource<List<NetworkLegacyExtension>>(source)
                        .map { it.toAvailableExtension(store, storeBaseUrl) }
                }
            }
            Result.success(extensions)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun BufferedSource.decompressIfGzipped(): BufferedSource {
        val isGzip = peek().use { peeked ->
            try {
                peeked.readShort().toInt() == 0x1f8b
            } catch (_: Exception) {
                false
            }
        }

        // A few bytes can unpack to more than the phone has memory
        return if (isGzip) gzip().buffer().also { require(!it.request(MAX_STORE_SIZE)) { "Too big" } } else this
    }

    /** Strangers choose the names, so there are no line breaks in them, no signs that turn the text around, and no end. */
    private fun String.asPlainText() = filterNot { it.isISOControl() || it.category in INVISIBLE }.trim().take(60)

    private companion object {
        val INVISIBLE = setOf(CharCategory.FORMAT, CharCategory.LINE_SEPARATOR, CharCategory.PARAGRAPH_SEPARATOR)
    }
}
