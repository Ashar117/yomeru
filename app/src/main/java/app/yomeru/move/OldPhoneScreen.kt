package app.yomeru.move

import android.app.Application
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.util.system.AuthenticatorUtil.authenticate
import eu.kanade.tachiyomi.util.system.copyToClipboard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import logcat.LogPriority
import mihon.core.viewmodel.StateViewModel
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.novel.TDMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.OutputStream
import kotlin.math.floor
import kotlin.time.Duration.Companion.seconds

/** Lets the new phone in for as long as the page is open, or until everything has arrived there. */
class OldPhoneViewModel : StateViewModel<OldPhoneViewModel.State>(State()) {

    /** Without a [code] the phone is in no network. */
    @Immutable
    data class State(
        val code: String? = null,
        val progress: Progress? = null,
        val hasArrived: Boolean? = null,
        val error: String? = null,
    )

    private val context = Injekt.get<Application>()

    init {
        viewModelScope.launchIO {
            try {
                MoveServer(::send) { hasArrived ->
                    mutableState.update { it.copy(progress = null, hasArrived = hasArrived) }
                }.use { server ->
                    // After a move the code is of no use to anybody else.
                    while (state.value.hasArrived != true) {
                        val hosts = context.localAddresses()
                        mutableState.update { state ->
                            state.copy(code = if (hosts.isEmpty()) null else server.code(hosts).toString())
                        }
                        delay(2.seconds)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e)
                mutableState.update { it.copy(error = e.message ?: e.toString()) }
            }
        }
    }

    private fun send(to: OutputStream, have: Set<String>) = runBlocking {
        mutableState.update { it.copy(hasArrived = null, error = null) }
        Everything(context, isMove = true).collect(have) { contents ->
            contents.write(to) { progress -> mutableState.update { it.copy(progress = progress) } }
        }
    }
}

/** Shows the code that the new phone scans. */
class OldPhoneScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val context = LocalContext.current
        val title = stringResource(TDMR.strings.move_old)

        // The logins go along, and somebody who only borrows the phone must not get them.
        var isOwner by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            if (!isOwner) isOwner = (context as FragmentActivity).authenticate(title, subtitle = null)
            if (!isOwner) navigator.pop()
        }
        if (!isOwner) return

        val viewModel = viewModel<OldPhoneViewModel>()
        val state by viewModel.state.collectAsState()

        KeepScreenOn()
        Scaffold(
            topBar = { AppBar(title = title, navigateUp = navigator::pop) },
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
                val code = state.code
                val progress = state.progress
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                when {
                    state.hasArrived == true -> Text(
                        text = stringResource(TDMR.strings.move_sent),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    progress != null -> MoveProgress(progress)
                    code == null -> Text(stringResource(TDMR.strings.move_no_network))
                    else -> {
                        if (state.hasArrived == false) {
                            Text(
                                text = stringResource(TDMR.strings.move_broken),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        QrCode(code, Modifier.widthIn(max = 320.dp).fillMaxWidth())
                        Text(stringResource(TDMR.strings.move_steps), Modifier.fillMaxWidth())
                        Text(
                            text = stringResource(TDMR.strings.move_secret),
                            modifier = Modifier.fillMaxWidth(),
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = { context.copyToClipboard("Yomeru", code, isSecret = true) }) {
                            Text(stringResource(TDMR.strings.move_copy))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MoveProgress(progress: Progress) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        LinearProgressIndicator(
            progress = { progress.done.toFloat() / progress.total },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(stringResource(TDMR.strings.move_progress, progress.done + 1, progress.total, progress.name))
        Text(stringResource(TDMR.strings.move_keep_open), style = MaterialTheme.typography.bodySmall)
    }
}

/** A phone that goes to sleep would interrupt the move. */
@Composable
internal fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun QrCode(text: String, modifier: Modifier) {
    val description = stringResource(TDMR.strings.move_code)
    val code = remember(text) { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0) }
    // White around black in the dark mode as well, or no camera can read it.
    Canvas(modifier.aspectRatio(1f).background(Color.White).semantics { contentDescription = description }) {
        // Whole pixels, so there are no lines between the squares.
        val square = floor(size.width / code.width)
        val margin = floor((size.width - square * code.width) / 2)
        for (y in 0 until code.height) {
            for (x in 0 until code.width) {
                if (code[x, y]) {
                    drawRect(Color.Black, Offset(margin + x * square, margin + y * square), Size(square, square))
                }
            }
        }
    }
}
