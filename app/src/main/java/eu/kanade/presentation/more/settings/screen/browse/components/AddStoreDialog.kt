package eu.kanade.presentation.more.settings.screen.browse.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.viewmodel.compose.viewModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.more.settings.screen.browse.AddStoreState
import eu.kanade.presentation.more.settings.screen.browse.AddStoreViewModel
import eu.kanade.tachiyomi.ui.home.HomeScreen
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.i18n.novel.TDMR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

/** Takes the link of any store, shows what is behind it, and leads to its extensions after it is added. */
@Composable
fun AddStoreDialog(
    onDismissRequest: () -> Unit,
    link: String = "",
) {
    val navigator = LocalNavigator.currentOrThrow
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val viewModel = viewModel<AddStoreViewModel>()
    val state by viewModel.state.collectAsState()
    var text by rememberSaveable { mutableStateOf(link) }

    fun close() {
        viewModel.reset()
        onDismissRequest()
    }

    LaunchedEffect(Unit) {
        // Filled in by a website
        if (link.isNotEmpty() && state == AddStoreState()) viewModel.look(link)
    }

    val found = state.found
    LaunchedEffect(state.isAdded) {
        if (found == null || !state.isAdded) return@LaunchedEffect
        generateSequence(navigator) { it.parent }.last().popUntilRoot()
        HomeScreen.openTab(HomeScreen.Tab.Browse(toExtensions = true, isNovel = found.isNovel))
        close()
    }

    AlertDialog(
        onDismissRequest = ::close,
        title = { Text(text = stringResource(TDMR.strings.add_store)) },
        text = {
            // A website can fill this in, and another app on top of it could hide what the user agrees to.
            val view = LocalView.current
            SideEffect { view.rootView.filterTouchesWhenObscured = true }
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        viewModel.reset()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(text = stringResource(TDMR.strings.add_store_link)) },
                    supportingText = { Text(text = stringResource(state.error ?: TDMR.strings.add_store_hint)) },
                    isError = state.error != null,
                    trailingIcon = {
                        TextButton(
                            onClick = {
                                scope.launch {
                                    val clip = clipboard.getClipEntry()?.clipData ?: return@launch
                                    text = clip.getItemAt(0).coerceToText(context).trim().take(MAX_LENGTH).toString()
                                    viewModel.look(text)
                                }
                            },
                        ) {
                            Text(text = stringResource(TDMR.strings.mass_import_cd_paste))
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { viewModel.look(text) }),
                )
                if (found != null) {
                    Text(
                        text = found.name,
                        style = MaterialTheme.typography.titleMedium,
                        overflow = TextOverflow.Ellipsis,
                        maxLines = 1,
                    )
                    val count = if (found.isNovel) TDMR.strings.add_store_novels else TDMR.strings.add_store_manga
                    Text(text = stringResource(count, found.count))
                    Text(text = stringResource(TDMR.strings.add_store_warning))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (found != null) viewModel.add(found) else viewModel.look(text) },
                enabled = text.isNotBlank() && !state.isWorking,
            ) {
                Text(
                    text = stringResource(
                        when {
                            state.isWorking -> MR.strings.extensionStoresScreen_addStore_processing
                            found != null -> MR.strings.action_add
                            else -> TDMR.strings.add_store_check
                        },
                    ),
                )
            }
        },
        dismissButton = {
            TextButton(onClick = ::close) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
    )
}

private const val MAX_LENGTH = 2000
