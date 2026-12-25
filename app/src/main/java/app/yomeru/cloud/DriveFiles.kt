package app.yomeru.cloud

import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.network.await
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.OutputStream
import java.time.Instant

/**
 * The files of Yomeru in a Google Drive. All of them are in one folder, and their name there is their whole path.
 *
 * [token] returns the key for the requests, a new one if it gets the last one back because Google didn't take it.
 */
class DriveFiles(
    private val client: OkHttpClient = cloudClient,
    private val server: HttpUrl = "https://www.googleapis.com/".toHttpUrl(),
    private val token: suspend (rejected: String?) -> String,
) {

    @Serializable
    private data class Item(
        val id: String,
        val name: String = "",
        val mimeType: String = "",
        val size: Long = 0,
        val modifiedTime: String = "",
    )

    @Serializable
    private data class Page(val files: List<Item> = emptyList(), val nextPageToken: String? = null)

    @Serializable
    private data class About(val user: User)

    @Serializable
    private data class User(val emailAddress: String)

    @Serializable
    private data class Failure(val error: Error) {
        @Serializable
        data class Error(val message: String = "", val errors: List<Reason> = emptyList())

        @Serializable
        data class Reason(val reason: String = "")
    }

    private var folder: String? = null

    suspend fun account(): String =
        send(url("drive/v3/about", "fields" to "user(emailAddress)")) { get() }.parse<About>().user.emailAddress

    /** Google shows Yomeru only what Yomeru created, so this needs no search, even if somebody moved the folder. */
    suspend fun list(): List<CloudFile> {
        val items = mutableListOf<Item>()
        var page: String? = null
        do {
            val url = url(
                "drive/v3/files",
                "q" to "trashed=false",
                "fields" to "nextPageToken,files(id,name,mimeType,size,modifiedTime)",
                "pageSize" to "1000",
            ).newBuilder().apply { page?.let { addQueryParameter("pageToken", it) } }.build()
            val result = send(url) { get() }.parse<Page>()
            items += result.files
            page = result.nextPageToken
        } while (page != null)

        val (folders, files) = items.partition { it.mimeType == FOLDER }
        // Two phones may have created one each. All of them have to choose the same.
        folder = folders.minOfOrNull { it.id }
        // Two phones may also have uploaded the same book. The later one counts.
        return files.map { CloudFile(it.name, it.size, Instant.parse(it.modifiedTime).toEpochMilli(), it.id) }
            .sortedByDescending { it.modified }
            .distinctBy { it.path }
    }

    suspend fun upload(path: String, content: UniFile, old: CloudFile?) {
        val address = url("upload/drive/v3/files", "uploadType" to "resumable", "fields" to "id")
        // The first request announces the file and returns the address for its content.
        val session = if (old == null) {
            val parent = folder ?: createFolder().also { folder = it }
            send(address) { post(json("name" to path, "parents" to parent)) }
        } else {
            send(address.newBuilder().addPathSegment(old.id).build()) { patch(json()) }
        }
        val target = session.use { it.header("Location") } ?: throw IOException("Google Drive didn't take the file")
        send(target.toHttpUrl()) { put(content.asRequestBody()) }.close()
    }

    suspend fun download(file: CloudFile, to: OutputStream) {
        send(url("drive/v3/files/${file.id}", "alt" to "media")) { get() }.use { it.body.byteStream().copyTo(to) }
    }

    suspend fun delete(file: CloudFile) {
        send(url("drive/v3/files/${file.id}"), accept = 404) { delete() }.close()
    }

    private suspend fun createFolder(): String =
        send(url("drive/v3/files", "fields" to "id")) { post(json("name" to "Yomeru", "mimeType" to FOLDER)) }
            .parse<Item>().id

    private fun url(path: String, vararg query: Pair<String, String>) =
        server.newBuilder().addPathSegments(path).apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()

    private fun json(vararg fields: Pair<String, String>) = buildJsonObject {
        fields.forEach { (key, value) ->
            if (key == "parents") put(key, JsonArray(listOf(JsonPrimitive(value)))) else put(key, value)
        }
    }.toString().toRequestBody("application/json; charset=utf-8".toMediaType())

    private suspend fun send(url: HttpUrl, accept: Int = 200, build: Request.Builder.() -> Unit): Response {
        suspend fun attempt(token: String) = client.newCall(
            Request.Builder().url(url).apply(build).header("Authorization", "Bearer $token").build(),
        ).await()

        val token = token(null)
        var response = attempt(token)
        if (response.code == 401) {
            response.close()
            response = attempt(token(token))
        }
        if (response.isSuccessful || response.code == accept) return response

        val error = response.use {
            runCatching { format.decodeFromString<Failure>(it.body.string()).error }.getOrNull()
        }
        throw when {
            response.code == 401 -> SignInNeededException("Google wants you to sign in again")
            error?.errors.orEmpty().any {
                it.reason == "storageQuotaExceeded"
            } -> IOException("Your Google Drive is full")
            else -> IOException(error?.message?.ifEmpty { null } ?: "Google Drive answered with error ${response.code}")
        }
    }

    private inline fun <reified T> Response.parse(): T = use { format.decodeFromString(it.body.string()) }

    private companion object {
        const val FOLDER = "application/vnd.google-apps.folder"
        val format = Json { ignoreUnknownKeys = true }
    }
}
