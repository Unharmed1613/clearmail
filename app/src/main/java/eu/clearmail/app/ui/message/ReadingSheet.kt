package eu.clearmail.app.ui.message

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.clearmail.app.R
import eu.clearmail.app.ai.AiTask
import eu.clearmail.app.ui.aiProblemText
import eu.clearmail.app.ui.compose.LanguageChoice
import eu.clearmail.app.ui.compose.Suggesting
import eu.clearmail.app.ui.theme.clearColors
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Says each time what goes where, before anything is sent. The answer is only text: a message can try to put words into it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadingSheet(aid: ReadingAid) {
    val choice by aid.choice.collectAsStateWithLifecycle()
    val provider = choice ?: return
    val task = aid.task ?: return
    val translating = task == AiTask.TRANSLATE
    ModalBottomSheet(onDismissRequest = aid::close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(if (translating) R.string.ai_translate else R.string.summarize), Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
            if (translating && !aid.asking) LanguageChoice(aid.language) { aid.open(task, it) }
            Text(
                stringResource(R.string.reading_goes, provider.baseUrl.toHttpUrlOrNull()?.host.orEmpty()),
                color = clearColors.body, style = MaterialTheme.typography.bodyMedium,
            )
            val result = aid.result
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                aid.problem?.let { Text(aiProblemText(LocalResources.current, it), color = clearColors.error) }
                if (aid.asking) Suggesting(aid::cancel, R.string.reading_message)
                if (result != null) {
                    val hint = stringResource(R.string.from_the_ai) + if (result.partly) " " + stringResource(R.string.only_the_beginning) else ""
                    Text(hint, color = clearColors.body, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (result != null) {
                SelectionContainer {
                    Text(result.text, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content))
                }
                TextButton(aid::close, Modifier.align(Alignment.End).heightIn(min = 48.dp)) { Text(stringResource(R.string.close)) }
            } else if (!aid.asking) {
                Button(aid::ask, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(if (translating) R.string.get_translation else R.string.get_summary), textAlign = TextAlign.Center)
                }
            }
        }
    }
}
