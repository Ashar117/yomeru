package eu.kanade.presentation.more.settings.screen.browse

import androidx.compose.runtime.Immutable
import androidx.lifecycle.viewModelScope
import dev.icerock.moko.resources.StringResource
import eu.kanade.domain.extension.interactor.FindExtensionStore
import eu.kanade.domain.extension.interactor.FoundStore
import eu.kanade.domain.extension.interactor.NoStoreException
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.jsplugin.JsPluginManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mihon.core.viewmodel.StateViewModel
import mihon.domain.extension.interactor.AddExtensionStore
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.i18n.novel.TDMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Duration.Companion.seconds

class AddStoreViewModel(
    private val findExtensionStore: FindExtensionStore = Injekt.get(),
    private val addExtensionStore: AddExtensionStore = Injekt.get(),
    private val extensionManager: ExtensionManager = Injekt.get(),
    private val jsPluginManager: JsPluginManager = Injekt.get(),
    private val sourcePreferences: SourcePreferences = Injekt.get(),
) : StateViewModel<AddStoreState>(AddStoreState()) {

    private var job: Job? = null

    fun look(link: String) = work { AddStoreState(found = findExtensionStore.await(link)) }

    fun add(store: FoundStore) = work {
        if (store.isForPlugins) {
            // It loads the list in the background, which has nothing new if other stores have the same plugins
            jsPluginManager.addRepository(store.name, store.link)
            withTimeoutOrNull(10.seconds) {
                jsPluginManager.availablePlugins.first { all -> all.any { it.repositoryUrl == store.link } }
            }
        } else {
            addExtensionStore(store.link, store.isNovel)
                .getOrElse { throw NoStoreException(TDMR.strings.add_store_nothing) }
            extensionManager.findAvailableExtensions(forceRefresh = true)
        }

        // Without any of its languages the new store would look empty
        val languages = sourcePreferences.enabledLanguages.get()
        if (store.languages.none { it in languages }) {
            sourcePreferences.enabledLanguages.set(languages + store.languages)
        }
        AddStoreState(found = store, isAdded = true)
    }

    fun reset() {
        job?.cancel()
        mutableState.value = AddStoreState()
    }

    private fun work(block: suspend () -> AddStoreState) {
        job?.cancel()
        mutableState.update { it.copy(isWorking = true, error = null) }
        job = viewModelScope.launch {
            mutableState.value = try {
                withIOContext { block() }
            } catch (e: NoStoreException) {
                AddStoreState(error = e.text)
            }
        }
    }
}

@Immutable
data class AddStoreState(
    val isWorking: Boolean = false,
    val error: StringResource? = null,
    val found: FoundStore? = null,
    val isAdded: Boolean = false,
)
