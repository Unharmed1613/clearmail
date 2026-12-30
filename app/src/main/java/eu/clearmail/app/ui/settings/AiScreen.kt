package eu.clearmail.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import eu.clearmail.app.Graph
import eu.clearmail.app.R
import eu.clearmail.app.ai.AiModel
import eu.clearmail.app.ai.AiProvider
import eu.clearmail.app.ai.AiTask
import eu.clearmail.app.ui.ScreenFrame
import eu.clearmail.app.ui.aiProblemText
import eu.clearmail.app.ui.providerName
import eu.clearmail.app.ui.setup.PasswordField
import eu.clearmail.app.ui.theme.clearColors

@Composable
fun AiScreen(graph: Graph, onBack: () -> Unit) {
    val model = viewModel { AiViewModel(graph) }
    val res = LocalResources.current
    ScreenFrame(stringResource(R.string.ai_writing), onBack) { padding ->
        if (!model.ready) return@ScreenFrame
        Column(Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
            Text(stringResource(R.string.ai_intro), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), color = clearColors.body)
            ChoiceRow(R.string.ai_provider, model.provider, AiProvider.entries, { providerName(res, it) }, model::changeProvider)
            Column(
                Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            ) { Fields(model) }
            val shown = model.shown ?: return@Column
            SettingsRow(stringResource(R.string.ai_model), model.modelName(shown.model), onClick = model::openModels)
            for (task in AiTask.entries) SwitchRow(taskName(task), null, task in shown.tasks, quiet = true) { model.setTask(task, it) }
            SettingsRow(stringResource(R.string.ai_remove), color = clearColors.error, onClick = model::remove)
        }
    }
    model.picker?.let { Models(it, model::chooseModel, model::closeModels) }
}

@Composable
private fun taskName(task: AiTask) = stringResource(
    when (task) {
        AiTask.DRAFT -> R.string.ai_draft
        AiTask.REPLY -> R.string.ai_reply
        AiTask.CORRECT -> R.string.ai_correct
        AiTask.REPHRASE -> R.string.ai_rephrase
        AiTask.TRANSLATE -> R.string.ai_translate
        AiTask.SUMMARIZE -> R.string.ai_summarize
    },
)

@Composable
private fun Fields(model: AiViewModel) {
    val own = model.provider == AiProvider.OWN
    val saved = model.shown != null
    if (own) AddressField(model.address, model.missing == AiField.ADDRESS)
    PasswordField(
        model.key, stringResource(if (own) R.string.ai_key_optional else R.string.ai_key), model.problem != null, model::check, autofill = false,
    )
    if (saved && model.hasKey) Text(stringResource(R.string.ai_key_saved), color = clearColors.body, style = MaterialTheme.typography.bodyMedium)
    if (own) {
        OutlinedTextField(
            model.ownModel, Modifier.fillMaxWidth().testTag("ai_model"), label = { Text(stringResource(R.string.ai_model)) },
            isError = model.missing == AiField.MODEL, lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done), onKeyboardAction = { model.check() },
        )
    }
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        val wrong = when (model.missing) {
            AiField.ADDRESS -> stringResource(R.string.ai_address_wrong)
            AiField.MODEL -> stringResource(R.string.ai_model_missing)
            null -> model.problem?.let { aiProblemText(LocalResources.current, it) }
        }
        if (wrong != null) Text(wrong, color = clearColors.error)
        if (model.checking) Waiting()
    }
    if (!model.checking) {
        Button(model::check, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = own || saved || model.key.text.isNotBlank()) {
            Text(stringResource(R.string.ai_check))
        }
    }
}

@Composable
private fun AddressField(address: TextFieldState, isError: Boolean) = OutlinedTextField(
    address, Modifier.fillMaxWidth().testTag("ai_address"), label = { Text(stringResource(R.string.ai_address)) },
    isError = isError, lineLimits = TextFieldLineLimits.SingleLine,
    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
)

@Composable
private fun Waiting() = Row(Modifier.heightIn(min = 48.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
    Text(stringResource(R.string.ai_checking), style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun Models(picker: ModelPicker, onChoose: (AiModel) -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.ai_model)) },
    text = {
        when {
            picker.problem != null -> Text(aiProblemText(LocalResources.current, picker.problem), color = clearColors.error)
            picker.models == null -> Waiting()
            else -> LazyColumn {
                items(picker.models, key = { it.id }) { model ->
                    Box(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { onChoose(model) }.heightIn(min = 48.dp).padding(vertical = 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) { Text(model.name, color = clearColors.heading, style = MaterialTheme.typography.bodyLarge) }
                }
            }
        }
    },
    confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
)
