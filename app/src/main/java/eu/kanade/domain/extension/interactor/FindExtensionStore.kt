package eu.kanade.domain.extension.interactor

import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.extension.util.HomeNetworkException
import eu.kanade.tachiyomi.extension.util.findStoreLinks
import eu.kanade.tachiyomi.extension.util.isForStores
import eu.kanade.tachiyomi.jsplugin.JsPluginManager
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import mihon.data.extension.service.ExtensionStoreService
import mihon.domain.extension.interactor.GetExtensionStores
import okhttp3.HttpUrl
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.i18n.novel.TDMR

/** What is behind the [link] of a store. */
data class FoundStore(
    val link: String,
    val name: String,
    val count: Int,
    val isNovel: Boolean,
    /** Of LNReader. All others are for Mihon. */
    val isForPlugins: Boolean,
    val languages: Set<String>,
)

/** The [text] tells people what is wrong. */
class NoStoreException(val text: StringResource) : Exception()

/** Looks what is behind a link before anybody adds it. */
class FindExtensionStore(
    private val jsPluginManager: JsPluginManager,
    private val service: ExtensionStoreService,
    private val getExtensionStores: GetExtensionStores,
    private val isOnline: () -> Boolean,
) {

    /** @throws NoStoreException if there is nothing to add. */
    suspend fun await(text: String): FoundStore {
        val store = findStoreLinks(text).firstNotNullOfOrNull { look(it) }
            ?: throw NoStoreException(
                if (isOnline()) TDMR.strings.add_store_nothing else MR.strings.exception_offline,
            )
        val added = jsPluginManager.repositories.value.map { it.url } + getExtensionStores.get().map { it.indexUrl }
        if (store.link in added) throw NoStoreException(MR.strings.extensionStoresScreen_addStore_alreadyExists)
        return store
    }

    private suspend fun look(link: HttpUrl): FoundStore? = try {
        if (!link.isForStores()) throw HomeNetworkException()
        lookForPlugins(link) ?: lookForExtensions(link)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (generateSequence<Throwable>(e) { it.cause }.any { it is HomeNetworkException }) {
            throw NoStoreException(TDMR.strings.add_store_at_home)
        }
        logcat(LogPriority.INFO, e) { "No store at $link" }
        null
    }

    private suspend fun lookForPlugins(link: HttpUrl): FoundStore? {
        val plugins = jsPluginManager.fetchPluginList(link.toString()).ifEmpty { return null }
        return FoundStore(
            link = link.toString(),
            // The list has no name
            name = if (link.host == "raw.githubusercontent.com") {
                link.pathSegments.take(2).joinToString("/")
            } else {
                link.host
            },
            count = plugins.size,
            isNovel = true,
            isForPlugins = true,
            languages = plugins.map { it.langCode() }.toSet(),
        )
    }

    private suspend fun lookForExtensions(link: HttpUrl): FoundStore? {
        val store = service.fetch(link.toString()).getOrThrow()
        val extensions = service.getExtensions(store).getOrThrow()
            // Those for videos look the same, but only Aniyomi can use them
            .filterNot { it.pkgName.startsWith("eu.kanade.tachiyomi.animeextension") }
            .ifEmpty { return null }
        return FoundStore(
            link = store.indexUrl,
            name = store.name,
            count = extensions.size,
            isNovel = extensions.count { it.isNovel } > extensions.size / 2,
            isForPlugins = false,
            languages = extensions.flatMap { it.sources }.map { it.lang }.toSet(),
        )
    }
}
