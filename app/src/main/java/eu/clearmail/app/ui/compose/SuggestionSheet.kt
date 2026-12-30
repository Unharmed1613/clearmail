package eu.clearmail.app.ui.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import eu.clearmail.app.R
import eu.clearmail.app.ai.AiChoice
import eu.clearmail.app.ai.AiTask
import eu.clearmail.app.ai.NOTES_LENGTH
import eu.clearmail.app.ui.aiProblemText
import eu.clearmail.app.ui.theme.clearColors
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** What was put into a draft, with the line breaks around it. [before]: what stood there. */
class Inserted(val at: Int, val text: String, val before: String = "")

/** Puts [suggestion] on lines of its own at [cursor]. At the top an empty line follows, because the signature or a quote comes next. */
fun withSuggestion(text: String, cursor: Int, suggestion: String): Pair<String, Inserted> {
    val at = cursor.coerceIn(0, text.length)
    val before = text.substring(0, at)
    val after = text.substring(at)
    val breaks = when {
        after.isEmpty() -> 0
        before.isBlank() -> 2 - after.takeWhile { it == '\n' }.length
        else -> 1 - after.takeWhile { it == '\n' }.length
    }
    val start = if (before.isEmpty() || before.endsWith('\n')) "" else "\n"
    val inserted = start + suggestion + "\n".repeat(maxOf(breaks, 0))
    return before + inserted + after to Inserted(at, inserted)
}

/** Null: the suggestion no longer stands there as it was inserted. */
fun withoutSuggestion(text: String, inserted: Inserted): String? =
    if (text.startsWith(inserted.text, inserted.at)) text.replaceRange(inserted.at, inserted.at + inserted.text.length, inserted.before) else null

/** The line below the subject. */
@Composable
fun SuggestionLine(task: AiTask, onClick: () -> Unit) =
    AiLine(R.drawable.ic_suggestion, if (task == AiTask.REPLY) R.string.suggest_reply else R.string.suggest_text, onClick)

@Composable
fun AiLine(icon: Int, text: Int, onClick: () -> Unit) = Column {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = clearColors.action)
        Text(stringResource(text), color = clearColors.action)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

/** Says each time what goes where, before anything is sent. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SuggestionSheet(model: ComposeViewModel, task: AiTask, choice: AiChoice) = ModalBottomSheet(
    onDismissRequest = model::closeSuggestion, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
) {
    val reply = task == AiTask.REPLY
    Column(
        Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(if (reply) R.string.suggest_reply else R.string.suggest_text), Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
        OutlinedTextField(
            model.notes, Modifier.fillMaxWidth().testTag("notes"), enabled = !model.suggesting,
            label = { Text(stringResource(if (reply) R.string.notes_optional else R.string.notes)) },
            inputTransformation = InputTransformation.maxLengthTrim(NOTES_LENGTH),
            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 2, maxHeightInLines = 6),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
        val place = choice.baseUrl.toHttpUrlOrNull()?.host.orEmpty()
        Text(
            stringResource(if (reply) R.string.suggestion_goes_reply else R.string.suggestion_goes_text, place),
            color = clearColors.body, style = MaterialTheme.typography.bodyMedium,
        )
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            model.aiProblem?.let { Text(aiProblemText(LocalResources.current, it), color = clearColors.error) }
            if (model.suggesting) Suggesting(model::cancelSuggestion)
        }
        if (!model.suggesting) {
            Button({ model.suggest() }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = reply || model.notes.text.isNotBlank()) {
                Text(stringResource(if (choice.agreed) R.string.get_suggestion else R.string.agree_and_get))
            }
        }
    }
}

/** With large text the button moves below, so that the words stay whole. */
@Composable
fun Suggesting(onCancel: () -> Unit, text: Int = R.string.suggesting) = FlowRow(
    Modifier.fillMaxWidth(), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically,
) {
    Row(Modifier.heightIn(min = 48.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        Text(stringResource(text))
    }
    TextButton(onCancel, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) }
}
