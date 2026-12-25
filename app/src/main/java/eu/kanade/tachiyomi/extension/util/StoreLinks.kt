package eu.kanade.tachiyomi.extension.util

import app.yomeru.cloud.isAtHome
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor
import eu.kanade.tachiyomi.network.interceptor.rateLimitExempt
import mihon.data.extension.service.MAX_STORE_SIZE
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.InetAddress

private val LINK = """[a-zA-Z][\w+.-]*://\S+""".toRegex()

// Where the stores for Mihon and for LNReader keep their list
private val FILE_NAMES = listOf("index.min.json", "plugins.min.json", ".dist/plugins.min.json")

/**
 * Where the list of a store can be for whatever people paste: its link, the page of its repository on GitHub, or one of
 * the links that websites have behind their "Add" buttons. Empty if there is no link in the [text].
 */
fun findStoreLinks(text: String): List<HttpUrl> {
    val link = LINK.find(text)?.value ?: "https://${text.trim()}"
    val scheme = link.substringBefore("://").lowercase()
    // HttpUrl reads only links of websites
    val url = "https://${link.substringAfter("://")}".toHttpUrlOrNull() ?: return emptyList()

    // An "Add" button wraps the link of the list into one that opens an app
    val wrapped = url.queryParameterNames.mapNotNull(url::queryParameter).firstOrNull { "://" in it }
    if (wrapped != null) return findStoreLinks(wrapped)
    if (scheme != "http" && scheme != "https") return emptyList()

    val path = url.encodedPathSegments.filter { it.isNotEmpty() }
    if (url.host.removePrefix("www.") != "github.com" || path.size < 2) return listOf(url)
    val files = "https://raw.githubusercontent.com/${path[0]}/${path[1].removeSuffix(".git")}"
    val rest = path.drop(3).joinToString("/")
    return when (path.getOrNull(2)) {
        null -> listOf("repo", "HEAD").flatMap { branch -> FILE_NAMES.map { "$files/$branch/$it" } }
        "tree" -> FILE_NAMES.map { "$files/$rest/$it" }
        "blob", "raw" -> listOf("$files/$rest")
        else -> return listOf(url)
    }.map { it.toHttpUrl() }
}

/** Where the link of a store leads to is up to a stranger, who has no business in the network at home. */
class HomeNetworkException : IOException()

private fun isHome(address: InetAddress) = address.isAnyLocalAddress || isAtHome(address)

/** Names only show where they lead when [forStores] looks them up. */
fun HttpUrl.isForStores(): Boolean {
    val isAddress = ':' in host || host.none { it.isLetter() }
    return isHttps && !(isAddress && isHome(InetAddress.getByName(host)))
}

fun OkHttpClient.forStores(): OkHttpClient {
    val names = dns
    return newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        .dns(
            object : Dns {
                override fun lookup(hostname: String) =
                    names.lookup(hostname).filterNot(::isHome).ifEmpty { throw HomeNetworkException() }
            },
        )
        // It sees every stop on the way, because a redirect can lead anywhere
        .addNetworkInterceptor { chain ->
            if (!chain.request().url.isForStores()) throw HomeNetworkException()
            chain.proceed(chain.request())
        }
        .apply {
            // It opens the link in a hidden browser, where the page could go on to the network at home
            interceptors().removeAll { it is CloudflareInterceptor }
            // Before all the others, to see how much is left after unpacking
            interceptors().add(
                0,
                Interceptor { chain ->
                    chain.proceed(chain.request()).use {
                        it.newBuilder().body(it.peekBody(MAX_STORE_SIZE)).build()
                    }
                },
            )
        }
        .build()
}

/** The client for the list of a store and for all that this list names. */
class StoreClients(private val network: NetworkHelper) : (String) -> OkHttpClient {
    private val client by lazy { network.client.rateLimitExempt() }
    private val storeClient by lazy { client.forStores() }

    /** People could add any [store] before 1.1.3, so an old one with http or in the network at home goes on as before. */
    override fun invoke(store: String) = if (store.toHttpUrlOrNull()?.isForStores() == true) storeClient else client
}
