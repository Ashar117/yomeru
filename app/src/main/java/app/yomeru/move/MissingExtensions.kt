package app.yomeru.move

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.util.system.isOnline
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import mihon.core.viewmodel.StateViewModel
import mihon.domain.extension.interactor.GetExtensionStores
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.domain.source.repository.SourceRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import tachiyomi.i18n.novel.TDMR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Duration.Companion.seconds

/**
 * The library comes with the account, but Android lets no app bring other apps along. So whoever logs in on a new phone
 * is offered the extensions their books come from, out of the stores that came with the account.
 */
class MissingExtensionsViewModel(
    private val extensionManager: ExtensionManager = Injekt.get(),
    private val sourceManager: SourceManager = Injekt.get(),
    private val sourceRepository: SourceRepository = Injekt.get(),
    private val getExtensionStores: GetExtensionStores = Injekt.get(),
    preferences: BasePreferences = Injekt.get(),
    private val context: Application = Injekt.get(),
) : StateViewModel<MissingExtensionsViewModel.State>(State()) {

    /** [done] is how many are installed, or null before the user wants them. [failed] shows after the last one. */
    @Immutable
    data class State(
        val missing: List<Extension.Available> = emptyList(),
        val done: Int? = null,
        val failed: List<Extension.Available> = emptyList(),
    )

    private val asked = preferences.askedForSources

    init {
        viewModelScope.launchIO {
            sourceManager.isInitialized.first { it }
            combine(
                sourceRepository.getSourcesWithFavoriteCount()
                    .map { all -> all.map { it.first }.filter { it.isStub }.map { it.id }.toSet() }
                    .distinctUntilChanged(),
                // After a login they come later than the books.
                getExtensionStores.subscribe().distinctUntilChanged(),
            ) { sources, _ -> sources }
                .debounce(2.seconds)
                .collectLatest(::look)
        }
    }

    private suspend fun look(sources: Set<Long>) {
        // Without a network it would only complain at every start.
        if (sources.any(::isNew) && context.isOnline()) extensionManager.findAvailableExtensions(forceRefresh = true)
        extensionManager.availableExtensionsFlow.collect { available ->
            mutableState.update {
                if (it.done != null || it.failed.isNotEmpty()) return@update it
                State(extensionsFor(sources.filter(::isNew).toSet(), available))
            }
        }
    }

    private fun isNew(source: Long) = source.toString() !in asked.get()

    fun dismiss() {
        rememberAnswer()
        mutableState.value = State()
    }

    /** Inside of the app, because Android would ask about every single one. */
    fun install() {
        val missing = state.value.missing
        mutableState.update { it.copy(done = 0) }
        rememberAnswer()
        viewModelScope.launchIO {
            val failed = missing.filter { extension ->
                val step = extensionManager.installExtension(extension, isPrivate = true).first { it.isCompleted() }
                mutableState.update { it.copy(done = it.done!! + 1) }
                step != InstallStep.Installed
            }
            mutableState.value = State(failed = failed)
        }
    }

    private fun rememberAnswer() {
        val sources = state.value.missing.flatMap { it.sources }.map { it.id.toString() }
        asked.set(asked.get() + sources)
    }
}

/** One extension for each of the [sources], and none twice if several stores or extensions have the same source. */
internal fun extensionsFor(sources: Set<Long>, available: List<Extension.Available>): List<Extension.Available> {
    val left = sources.toMutableSet()
    return available.filter { extension -> left.removeAll(extension.sources.map { it.id }.toSet()) }
}

@Composable
fun MissingExtensionsDialog() {
    val viewModel = viewModel<MissingExtensionsViewModel>()
    val state by viewModel.state.collectAsState()
    if (state.missing.isEmpty() && state.failed.isEmpty()) return
    val done = state.done
    AlertDialog(
        // Not by a tap next to it, because the question comes only once.
        onDismissRequest = {},
        title = { Text(stringResource(TDMR.strings.missing_extensions)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
            ) {
                if (state.failed.isEmpty()) {
                    Text(stringResource(TDMR.strings.missing_extensions_info, state.missing.joinToString { it.name }))
                } else {
                    Text(stringResource(TDMR.strings.missing_extensions_failed, state.failed.joinToString { it.name }))
                }
                if (done != null) {
                    LinearProgressIndicator(
                        progress = { done / state.missing.size.toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            if (state.failed.isEmpty()) {
                TextButton(onClick = viewModel::install, enabled = done == null) {
                    Text(stringResource(MR.strings.ext_install))
                }
            } else {
                TextButton(onClick = viewModel::dismiss) { Text(stringResource(MR.strings.action_ok)) }
            }
        },
        dismissButton = {
            if (state.failed.isEmpty() && done == null) {
                TextButton(onClick = viewModel::dismiss) { Text(stringResource(MR.strings.action_not_now)) }
            }
        },
    )
}
