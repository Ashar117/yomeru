package eu.kanade.presentation.more.settings.screen.browse

import androidx.compose.runtime.Immutable
import androidx.lifecycle.viewModelScope
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import mihon.core.viewmodel.StateViewModel
import mihon.domain.extension.interactor.GetExtensionStores
import mihon.domain.extension.interactor.RemoveExtensionStore
import mihon.domain.extension.interactor.UpdateExtensionStores
import mihon.domain.extension.model.ExtensionStore
import tachiyomi.core.common.util.lang.launchIO
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class ExtensionStoresViewModel(
    private val getExtensionStores: GetExtensionStores = Injekt.get(),
    private val removeExtensionStore: RemoveExtensionStore = Injekt.get(),
    private val updateExtensionStores: UpdateExtensionStores = Injekt.get(),
    private val extensionManager: ExtensionManager = Injekt.get(),
    private val sourcePreferences: SourcePreferences = Injekt.get(),
) : StateViewModel<ExtensionStoreScreenState>(ExtensionStoreScreenState.Loading) {

    private inline fun updateSuccessState(
        func: (ExtensionStoreScreenState.Success) -> ExtensionStoreScreenState.Success,
    ) {
        mutableState.update {
            when (it) {
                ExtensionStoreScreenState.Loading -> it
                is ExtensionStoreScreenState.Success -> func(it)
            }
        }
    }

    init {
        viewModelScope.launchIO {
            combine(
                getExtensionStores.subscribe(isNovel = false),
                sourcePreferences.disabledExtensionRepos.changes(),
            ) { stores, disabled -> stores to disabled }
                .collectLatest { (stores, disabled) ->
                    mutableState.update {
                        when (it) {
                            ExtensionStoreScreenState.Loading ->
                                ExtensionStoreScreenState.Success(stores = stores, disabledRepos = disabled)
                            is ExtensionStoreScreenState.Success ->
                                it.copy(stores = stores, disabledRepos = disabled)
                        }
                    }
                }
        }
    }

    /**
     * Enable or disable an extension store (excludes it from extension fetching). Stored in the
     * shared disabledExtensionRepos preference (manga + novel kotlin repos use the same store system).
     */
    fun setRepoEnabled(indexUrl: String, enabled: Boolean) {
        sourcePreferences.disabledExtensionRepos.set(
            sourcePreferences.disabledExtensionRepos.get().let { disabled ->
                if (enabled) disabled - indexUrl else disabled + indexUrl
            },
        )
        viewModelScope.launchIO { extensionManager.findAvailableExtensions() }
    }

    /**
     * Refreshes information for each repository.
     */
    fun refreshRepos() {
        val status = state.value

        if (status is ExtensionStoreScreenState.Success) {
            viewModelScope.launchIO {
                updateExtensionStores()
            }
        }
    }

    /**
     * Deletes the given repo from the database
     */
    fun deleteRepo(baseUrl: String) {
        viewModelScope.launchIO {
            removeExtensionStore(baseUrl)
            // Drop the deleted store from the disabled set so re-adding it doesn't resurrect as disabled.
            sourcePreferences.disabledExtensionRepos.set(
                sourcePreferences.disabledExtensionRepos.get() - baseUrl,
            )
            extensionManager.findAvailableExtensions()
        }
    }

    fun showDialog(dialog: ExtensionStoreDialog) {
        updateSuccessState { state ->
            state.copy(dialog = dialog)
        }
    }

    fun dismissDialog() {
        updateSuccessState {
            it.copy(dialog = null)
        }
    }
}

sealed class ExtensionStoreDialog {
    data class Delete(val store: ExtensionStore) : ExtensionStoreDialog()
}

sealed class ExtensionStoreScreenState {

    @Immutable
    data object Loading : ExtensionStoreScreenState()

    @Immutable
    data class Success(
        val stores: List<ExtensionStore>,
        val disabledRepos: Set<String> = emptySet(),
        val dialog: ExtensionStoreDialog? = null,
    ) : ExtensionStoreScreenState() {

        val isEmpty: Boolean
            get() = stores.isEmpty()
    }
}
