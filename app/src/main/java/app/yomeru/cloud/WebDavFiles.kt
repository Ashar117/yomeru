package app.yomeru.cloud

import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.network.await
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.Credentials
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger

/** The files in the folder Yomeru of any cloud or server that speaks WebDAV. */
class WebDavFiles(
    address: String,
    user: String,
    password: String,
    private val client: OkHttpClient = cloudClient,
) {

    private val root = (if ("://" in address) address.trim() else "https://${address.trim()}").toHttpUrlOrNull()
        ?.newBuilder()?.addPathSegment("Yomeru")?.build()
        ?: throw IOException("This is not a web address: $address")

    private val authorization = Credentials.basic(user, password, Charsets.UTF_8)

    private val folders = mutableSetOf<String>()

    /** Whether the password goes through the internet for everybody on the way to read. */
    fun isExposed() = !root.isHttps && InetAddress.getAllByName(root.host).none(::isAtHome)

    suspend fun list(): List<CloudFile> = coroutineScope {
        folders.clear()
        // Creating it also finds out whether the address and the password are right.
        createFolder("")
        val files = mutableListOf<CloudFile>()
        var open = listOf("")
        var depth = 0
        val seen = AtomicInteger()
        while (open.isNotEmpty()) {
            // A folder that is in itself would never end.
            if (++depth > MAX_DEPTH) throw IOException(TOO_MUCH)
            // Every book has a folder of its own, so one after the other would take long. OkHttp sends five at a time.
            val found = open.map { folder ->
                async {
                    val children = children(folder)
                    if (seen.addAndGet(children.size) > MAX_FILES) throw IOException(TOO_MUCH)
                    folder to children
                }
            }.awaitAll()
            open = found.flatMap { (folder, children) ->
                children.mapNotNull { (name, size, modified) ->
                    val path = if (folder.isEmpty()) name else "$folder/$name"
                    if (size != null && !name.endsWith(PART)) files += CloudFile(path, size, modified)
                    path.takeIf { size == null }
                }
            }
            folders += open
        }
        files
    }

    suspend fun upload(path: String, content: UniFile) {
        createFolder(path.substringBeforeLast('/', ""))
        // Under its real name only once it is complete, because some servers keep what they got of a broken upload.
        val part = path + PART
        try {
            send(address(part)) { put(content.asRequestBody()) }.close()
            send(address(part)) {
                method("MOVE", null).header("Destination", address(path).toString()).header("Overwrite", "T")
            }.close()
        } catch (e: IOException) {
            runCatching { delete(part) }
            throw e
        }
    }

    suspend fun download(path: String, to: OutputStream) {
        send(address(path)) { get() }.use { it.body.byteStream().copyTo(to) }
    }

    /**
     * shortcut: the empty folder of a deleted book stays, because deleting it could take along what another phone just
     * put there. Clean them up if anybody minds.
     */
    suspend fun delete(path: String) {
        send(address(path), accept = 404) { delete() }.close()
    }

    /** Name, size and time of what is in a folder. Folders have no size. */
    private suspend fun children(folder: String): List<Triple<String, Long?, Long>> {
        val url = address("$folder/")
        val document = send(url) { method("PROPFIND", PROPERTIES).header("Depth", "1") }.use {
            if (it.body.source().request(MAX_ANSWER)) throw IOException(TOO_MUCH)
            Jsoup.parse(it.body.string(), Parser.xmlParser())
        }
        val entries = document.select("*|response").map { entry ->
            val href = entry.selectFirst("*|href")?.text().orEmpty()
            // Every server writes its links its own way, so only the names in them count.
            val names = (url.resolve(href) ?: throw IOException("The cloud sent a broken link: $href"))
                .pathSegments.filter { it.isNotEmpty() }
            names to entry
        }
        // The answer includes the folder itself, which is one level above the rest. Without it, this is no WebDAV.
        val ownDepth = entries.minOfOrNull { it.first.size } ?: throw IOException(NO_FOLDER)
        // A name with a slash or a zero in it comes from no phone and would be the path of another file.
        return entries.filter { (names) ->
            names.size != ownDepth && names.last().none { it == '/' || it == '\u0000' }
        }.map { (names, entry) ->
            val isFolder = entry.selectFirst("*|resourcetype *|collection") != null
            val size = entry.selectFirst("*|getcontentlength")?.text()?.toLongOrNull() ?: 0
            val modified = entry.selectFirst("*|getlastmodified")?.text()
                ?.let { runCatching { headersOf("Date", it).getDate("Date")?.time }.getOrNull() } ?: 0
            Triple(names.last(), size.takeIf { !isFolder }, modified)
        }
    }

    private suspend fun createFolder(path: String) {
        if (path in folders) return
        if (path.isNotEmpty()) createFolder(path.substringBeforeLast('/', ""))
        // 405 means that it is there already.
        send(address("$path/"), accept = 405) { method("MKCOL", null) }.close()
        folders += path
    }

    /** With a slash at the end it is the address of a folder. */
    private fun address(path: String): HttpUrl = root.newBuilder().apply {
        path.trimStart('/').split('/').forEach { addPathSegment(it) }
    }.build()

    private suspend fun send(url: HttpUrl, accept: Int = 200, build: Request.Builder.() -> Unit): Response {
        val request = Request.Builder().url(url).apply(build).header("Authorization", authorization).build()
        val response = client.newCall(request).await()
        if (response.isSuccessful || response.code == accept) return response
        response.close()
        throw when (response.code) {
            401 -> SignInNeededException(
                "The cloud doesn't accept this login. Create a new app password there and sign in with that one. " +
                    "Don't try too often, or it locks you out for an hour.",
            )
            403 -> IOException("The cloud doesn't let you save files at this address")
            404, 405, 409, 501 -> IOException(NO_FOLDER)
            429 -> TooManyTriesException(
                "The cloud is locked for now, because there were too many wrong tries. " +
                    "Wait an hour, then try once more.",
            )
            507 -> IOException("Your cloud is full")
            else -> IOException("The cloud answered with error ${response.code} ${response.message}".trim())
        }
    }

    private companion object {
        const val PART = ".part"
        const val NO_FOLDER = "There is no WebDAV folder at this address"
        const val TOO_MUCH = "There is more in the folder Yomeru of your cloud than this phone can read"

        const val MAX_DEPTH = 50
        const val MAX_FILES = 500_000
        const val MAX_ANSWER = 32_000_000L

        val PROPERTIES = """<?xml version="1.0" encoding="utf-8"?>
            <propfind xmlns="DAV:"><prop><resourcetype/><getcontentlength/><getlastmodified/></prop></propfind>
        """.trimIndent().toRequestBody("application/xml; charset=utf-8".toMediaType())
    }
}
