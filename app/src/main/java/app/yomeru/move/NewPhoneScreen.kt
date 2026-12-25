package app.yomeru.move

import android.app.Application
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.app.ActivityCompat
import androidx.core.net.toUri
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.yomeru.cloud.CloudAccount
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import mihon.core.viewmodel.StateViewModel
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.i18n.novel.TDMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.EOFException
import java.io.IOException
import java.util.zip.ZipException

class NewPhoneViewModel : StateViewModel<NewPhoneViewModel.State>(State.Start) {

    @Immutable
    sealed interface State {
        data object Start : State

        /** Without [progress] it still connects, or the old phone looks through its files. */
        data class Running(val progress: Progress? = null) : State

        data class Failed(val message: String, val canTryAgain: Boolean) : State

        /** This phone couldn't take the files that were [refused]. The [account] is the one it syncs with now. */
        data class Done(val refused: List<String>, val account: String?) : State
    }

    private val context = Injekt.get<Application>()
    private var code: MoveCode? = null

    /** Gets everything from the phone that shows this code. */
    fun move(text: String) {
        code = MoveCode.parse(text)
        if (code == null) {
            mutableState.value = State.Failed(context.stringResource(TDMR.strings.move_wrong_code), canTryAgain = false)
        } else {
            move()
        }
    }

    /** What arrived already doesn't have to come again. */
    fun move() = run { onProgress ->
        val everything = Everything(context, isMove = true)
        var refused = emptyList<String>()
        code!!.receive(everything.paths(), context.localNetworks()) { refused = everything.read(it, onProgress) }
        refused
    }

    /** Gets everything from a full backup. */
    fun restore(backup: Uri) = run { onProgress ->
        val file = context.contentResolver.openInputStream(backup) ?: throw IOException("The file is gone")
        file.buffered().use { Everything(context, isMove = false).read(it, onProgress) }
    }

    private fun run(action: suspend (onProgress: (Progress) -> Unit) -> List<String>) {
        mutableState.value = State.Running()
        viewModelScope.launchIO {
            mutableState.value = try {
                val refused = action { mutableState.value = State.Running(it) }
                val account = Injekt.get<CloudAccount>()
                State.Done(refused, account.storage?.let { account.preferences.account.get() })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "It stopped halfway" }
                val message = when (e) {
                    is OldCodeException -> context.stringResource(TDMR.strings.move_old_code)
                    is UnreachableException -> context.stringResource(TDMR.strings.move_unreachable)
                    is EOFException, is ZipException -> context.stringResource(TDMR.strings.full_restore_damaged)
                    else -> context.stringResource(TDMR.strings.move_stopped, e.message ?: e.toString())
                }
                State.Failed(message, canTryAgain = e !is OldCodeException)
            }
        }
    }
}

/** Gets everything from the phone whose code the user scans, or from a full [backup]. */
class NewPhoneScreen(private val backup: String? = null) : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val activity = LocalActivity.current
        val viewModel = viewModel<NewPhoneViewModel>()
        val state by viewModel.state.collectAsState()
        var isPasting by rememberSaveable { mutableStateOf(false) }
        var isLeaving by rememberSaveable { mutableStateOf(false) }

        val scan = rememberLauncherForActivityResult(ScanContract()) { result ->
            result.contents?.let(viewModel::move)
        }
        val prompt = stringResource(TDMR.strings.move_scan_prompt)
        val onScan = {
            val options = ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setOrientationLocked(false)
                .setBeepEnabled(false)
                .setPrompt(prompt)
            scan.launch(options)
        }

        KeepScreenOn()
        BackHandler(enabled = state is NewPhoneViewModel.State.Running) { isLeaving = true }
        if (isLeaving) {
            AlertDialog(
                onDismissRequest = { isLeaving = false },
                title = { Text(stringResource(TDMR.strings.move_stop)) },
                text = { Text(stringResource(TDMR.strings.move_stop_summary)) },
                confirmButton = {
                    TextButton(onClick = navigator::pop) { Text(stringResource(TDMR.strings.move_stop_now)) }
                },
                dismissButton = {
                    TextButton(onClick = { isLeaving = false }) { Text(stringResource(MR.strings.action_cancel)) }
                },
            )
        }
        if (isPasting) {
            PasteDialog(
                onDismiss = { isPasting = false },
                onPaste = {
                    isPasting = false
                    viewModel.move(it)
                },
            )
        }

        Scaffold(
            topBar = {
                AppBar(
                    title = stringResource(
                        if (backup == null) TDMR.strings.move_new else MR.strings.pref_restore_backup,
                    ),
                    navigateUp = {
                        if (state is NewPhoneViewModel.State.Running) isLeaving = true else navigator.pop()
                    },
                )
            },
        ) { contentPadding ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(contentPadding)
                    .padding(MaterialTheme.padding.medium),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                when (val state = state) {
                    is NewPhoneViewModel.State.Running -> {
                        if (state.progress != null) {
                            MoveProgress(state.progress)
                        } else {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(stringResource(TDMR.strings.move_connecting), Modifier.fillMaxWidth())
                        }
                    }
                    is NewPhoneViewModel.State.Done -> {
                        Text(
                            text = stringResource(TDMR.strings.move_done),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (state.account != null) {
                            Text(stringResource(TDMR.strings.move_account, state.account))
                        }
                        if (state.refused.isNotEmpty()) {
                            Text(
                                text = stringResource(TDMR.strings.move_refused, state.refused.joinToString("\n")),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Button(
                            onClick = {
                                navigator.popUntilRoot()
                                // The colours and the language came along as well.
                                activity?.let(ActivityCompat::recreate)
                            },
                        ) { Text(stringResource(TDMR.strings.move_start_reading)) }
                    }
                    else -> {
                        if (state is NewPhoneViewModel.State.Failed) {
                            Text(state.message, Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.error)
                            if (state.canTryAgain && backup == null) {
                                Button(onClick = viewModel::move) { Text(stringResource(MR.strings.action_retry)) }
                            }
                        }
                        if (backup == null) {
                            Text(stringResource(TDMR.strings.move_scan_help), Modifier.fillMaxWidth())
                            Button(onClick = onScan) { Text(stringResource(TDMR.strings.move_scan)) }
                            TextButton(onClick = { isPasting = true }) { Text(stringResource(TDMR.strings.move_paste)) }
                        } else {
                            Text(stringResource(TDMR.strings.full_restore), Modifier.fillMaxWidth())
                            Text(stringResource(TDMR.strings.restore_only_own), Modifier.fillMaxWidth())
                            Button(onClick = { viewModel.restore(backup.toUri()) }) {
                                Text(stringResource(MR.strings.action_restore))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PasteDialog(onDismiss: () -> Unit, onPaste: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(TDMR.strings.move_paste)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                Text(stringResource(TDMR.strings.move_paste_help))
                OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = { onPaste(text) }) {
                Text(stringResource(MR.strings.action_ok))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) } },
    )
}
