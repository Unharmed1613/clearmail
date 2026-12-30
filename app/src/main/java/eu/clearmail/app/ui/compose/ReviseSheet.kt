package eu.clearmail.app.ui.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.clearmail.app.R
import eu.clearmail.app.ai.AiChoice
import eu.clearmail.app.ai.Revision
import eu.clearmail.app.ai.firstLanguageToWrite
import eu.clearmail.app.ai.languageName
import eu.clearmail.app.ai.languages
import eu.clearmail.app.ui.ClearMenu
import eu.clearmail.app.ui.aiProblemText
import eu.clearmail.app.ui.theme.clearColors
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Says each time what goes where. A touch on a line sends it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviseSheet(model: ComposeViewModel, text: ToRevise, choice: AiChoice, revisions: List<Revision>) = ModalBottomSheet(
    onDismissRequest = model::closeRevision, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
) {
    val chosen by model.translateTo.collectAsStateWithLifecycle()
    val language = chosen ?: firstLanguageToWrite(LocalConfiguration.current.locales[0])
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        val side = Modifier.padding(horizontal = 16.dp)
        Text(stringResource(R.string.revise_text), side.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(if (text.marked) R.string.revision_goes_marked else R.string.revision_goes_own, choice.baseUrl.toHttpUrlOrNull()?.host.orEmpty()),
            side.padding(vertical = 12.dp), color = clearColors.body, style = MaterialTheme.typography.bodyMedium,
        )
        Column(side.semantics { liveRegion = LiveRegionMode.Polite }) {
            model.aiProblem?.let { Text(aiProblemText(LocalResources.current, it), Modifier.padding(bottom = 12.dp), color = clearColors.error) }
            if (model.suggesting) Suggesting(model::cancelSuggestion, R.string.revising)
        }
        if (!model.suggesting) for (revision in revisions) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.weight(1f).clickable(role = Role.Button) { model.revise(revision, language.takeIf { revision == Revision.TRANSLATE }) }
                        .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    Alignment.CenterStart,
                ) { Text(revisionName(revision), color = clearColors.action) }
                if (revision == Revision.TRANSLATE) LanguageChoice(language, model::chooseLanguage)
            }
        }
    }
}

@Composable
private fun revisionName(revision: Revision) = stringResource(
    when (revision) {
        Revision.CORRECT -> R.string.ai_correct
        Revision.SHORTER -> R.string.revise_shorter
        Revision.FORMAL -> R.string.revise_formal
        Revision.FRIENDLY -> R.string.revise_friendly
        Revision.TRANSLATE -> R.string.ai_translate
    },
)

/** [chosen]: a tag of [languages]. */
@Composable
fun LanguageChoice(chosen: String, onChoose: (String) -> Unit) = Box {
    var open by remember { mutableStateOf(false) }
    val spoken = stringResource(R.string.translate_to, languageName(chosen))
    TextButton({ open = true }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = spoken }) {
        Text(languageName(chosen))
        Icon(painterResource(R.drawable.ic_expand), contentDescription = null)
    }
    ClearMenu(open, { open = false }) {
        for (tag in languages) DropdownMenuItem({ Text(languageName(tag)) }, { open = false; onChoose(tag) })
    }
}
