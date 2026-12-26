package app.yomeru.story

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import eu.kanade.presentation.components.AdaptiveSheet
import eu.kanade.presentation.components.imeAwareDialogProperties
import kotlinx.coroutines.CancellationException
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.i18n.MR
import tachiyomi.i18n.novel.TDMR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

/** Starts with the answer to [question], or if it is empty with a field to type one. */
@Composable
fun StorySheet(question: StoryQuestion, onDismiss: () -> Unit) {
    val questions = remember { listOf(question).filter { it.ask != "" }.toMutableStateList() }
    val answers = remember { mutableStateListOf<Pair<String, String>>() }

    AdaptiveSheet(onDismissRequest = onDismiss, properties = imeAwareDialogProperties) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(MaterialTheme.padding.large),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
        ) {
            questions.forEachIndexed { index, it ->
                val title = it.name ?: it.ask ?: stringResource(TDMR.strings.story_so_far)
                Text(title, style = MaterialTheme.typography.titleLarge)
                Answer(it, before = answers.take(index), onAnswer = { answer -> answers += title to answer })
            }
            if (answers.size == questions.size) {
                Ask { questions += question.copy(name = null, ask = it) }
            }
        }
    }
}

@Composable
private fun Answer(question: StoryQuestion, before: List<Pair<String, String>>, onAnswer: (String) -> Unit) {
    val context = LocalContext.current
    val language = LocalConfiguration.current.locales[0]
    var attempt by remember { mutableIntStateOf(0) }
    val answer by produceState<Result<StoryAnswer>?>(null, attempt) {
        value = null
        value = withIOContext {
            try {
                Result.success(StorySoFar(context).tell(question, language, before))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
        value?.onSuccess { onAnswer(it.text) }
    }

    answer?.onSuccess {
        SelectionContainer { Text(it.text) }
        Text(
            text = stringResource(TDMR.strings.story_from, it.ai, it.chapters.first, it.chapters.second),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }?.onFailure {
        Text(it.message ?: it.toString(), color = MaterialTheme.colorScheme.error)
        TextButton(onClick = { attempt++ }) { Text(stringResource(MR.strings.action_retry)) }
    } ?: LinearProgressIndicator(Modifier.fillMaxWidth())
}

@Composable
private fun Ask(onAsk: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val send = {
        if (text.isNotBlank()) onAsk(text.trim())
        text = ""
    }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(TDMR.strings.story_ask)) },
        supportingText = { Text(stringResource(TDMR.strings.story_ask_info)) },
        trailingIcon = {
            IconButton(onClick = send, enabled = text.isNotBlank()) {
                Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = stringResource(TDMR.strings.story_ask))
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { send() }),
    )
}

/** Offers the story so far to somebody who comes back to a novel after a long time. */
@Composable
fun StoryOffer(mangaId: Long, onAccept: () -> Unit) {
    val context = LocalContext.current
    var days by rememberSaveable { mutableLongStateOf(0) }
    LaunchedEffect(mangaId) { days = withIOContext { StorySoFar(context).daysAway(mangaId) } }
    if (days < 14) return
    AlertDialog(
        onDismissRequest = { days = 0 },
        title = { Text(stringResource(TDMR.strings.story_so_far)) },
        text = { Text(stringResource(TDMR.strings.story_offer, days)) },
        confirmButton = {
            TextButton(
                onClick = {
                    days = 0
                    onAccept()
                },
            ) { Text(stringResource(TDMR.strings.story_tell)) }
        },
        dismissButton = { TextButton(onClick = { days = 0 }) { Text(stringResource(MR.strings.action_not_now)) } },
    )
}
