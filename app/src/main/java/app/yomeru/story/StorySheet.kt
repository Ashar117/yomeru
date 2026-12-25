package app.yomeru.story

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import eu.kanade.presentation.components.AdaptiveSheet
import kotlinx.coroutines.CancellationException
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.i18n.MR
import tachiyomi.i18n.novel.TDMR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource

@Composable
fun StorySheet(question: StoryQuestion, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val language = LocalConfiguration.current.locales[0]
    var attempt by remember { mutableIntStateOf(0) }
    val answer by produceState<Result<StoryAnswer>?>(null, attempt) {
        value = null
        value = withIOContext {
            try {
                Result.success(StorySoFar(context).tell(question, language))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    AdaptiveSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(MaterialTheme.padding.large),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
        ) {
            Text(
                text = question.name ?: stringResource(TDMR.strings.story_so_far),
                style = MaterialTheme.typography.titleLarge,
            )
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
    }
}
