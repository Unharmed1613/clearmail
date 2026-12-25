package eu.clearmail.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import eu.clearmail.app.Graph
import eu.clearmail.app.R
import eu.clearmail.app.ui.ScreenFrame
import eu.clearmail.app.ui.list.rememberTimes
import eu.clearmail.app.ui.openAccountNoticeSettings
import eu.clearmail.app.ui.problemDetail
import eu.clearmail.app.ui.setup.DeliveryChoice
import eu.clearmail.app.ui.setup.rememberDeliveryQuestions
import eu.clearmail.app.ui.setup.PasswordField
import eu.clearmail.app.ui.setup.ServerForm
import eu.clearmail.app.ui.setup.ServerProblem
import eu.clearmail.app.ui.theme.clearColors

@Composable
fun AccountScreen(graph: Graph, accountId: Long, onSenders: () -> Unit, onBack: () -> Unit) {
    val model = viewModel { AccountViewModel(graph, accountId) }
    val current by model.state.collectAsStateWithLifecycle()
    val state = current
    val delivery by model.delivery.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val time = rememberTimes()
    val ask = rememberDeliveryQuestions(graph) {}
    var asking by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state?.removed) { if (state?.removed == true) onBack() }

    ScreenFrame(state?.account?.email.orEmpty(), onBack) { padding ->
        if (state == null) return@ScreenFrame
        Column(Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
            delivery?.let { now ->
                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(fetchedText(now, time), color = clearColors.body)
                    now.problem?.let { Text(problemDetail(LocalResources.current, it), color = clearColors.error) }
                }
                SettingsRow(stringResource(R.string.new_mail), stringResource(if (now.push) R.string.push else R.string.every_15_minutes)) {
                    model.open(AccountPart.DELIVERY)
                }
                if (state.open == AccountPart.DELIVERY) {
                    Fields { DeliveryChoice(now.push) { push -> model.setPush(push) { ask(push) } } }
                }
                SettingsRow(stringResource(R.string.sound_and_display)) { context.openAccountNoticeSettings(accountId) }
            }
            SettingsRow(stringResource(R.string.change_password)) { model.open(AccountPart.PASSWORD) }
            if (state.open == AccountPart.PASSWORD) {
                Fields {
                    PasswordField(model.password, stringResource(R.string.new_password), state.error != null, model::savePassword)
                    SaveButton(state, model::savePassword, enabled = model.password.text.isNotEmpty())
                }
            }
            SettingsRow(
                stringResource(R.string.change_servers),
                stringResource(R.string.servers_found, state.account.incoming.host, state.account.outgoing.host),
            ) { model.open(AccountPart.SERVERS) }
            if (state.open == AccountPart.SERVERS) {
                Fields {
                    ServerForm(state.incoming, state.showServerErrors, model::setServer)
                    ServerForm(state.outgoing, state.showServerErrors, model::setServer)
                    PasswordField(model.password, stringResource(R.string.new_password_if), state.error != null, model::saveServers)
                    SaveButton(state, model::saveServers)
                }
            }
            SettingsRow(stringResource(R.string.senders), stringResource(R.string.senders_detail), onClick = onSenders)
            SettingsRow(stringResource(R.string.signature), state.account.signature.ifBlank { null }) { model.open(AccountPart.SIGNATURE) }
            if (state.open == AccountPart.SIGNATURE) {
                Fields {
                    OutlinedTextField(
                        model.signature, Modifier.fillMaxWidth().testTag("signature"), label = { Text(stringResource(R.string.signature)) },
                        inputTransformation = InputTransformation.maxLengthTrim(SIGNATURE_LENGTH),
                        lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 10),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    )
                    SaveButton(state, model::saveSignature)
                }
            }
            SettingsRow(stringResource(R.string.remove_account), color = clearColors.error) { asking = true }
        }
        if (asking) {
            AlertDialog(
                onDismissRequest = { asking = false },
                text = { Text(stringResource(R.string.remove_account_question, state.account.email)) },
                confirmButton = {
                    TextButton({ asking = false; model.remove() }) { Text(stringResource(R.string.remove), color = clearColors.error) }
                },
                dismissButton = { TextButton({ asking = false }) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }
}

@Composable
private fun Fields(content: @Composable () -> Unit) = Column(
    Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
) { content() }

@Composable
private fun SaveButton(state: AccountState, onClick: () -> Unit, enabled: Boolean = true) {
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (val error = state.error) {
            null -> Unit
            AccountError.PasswordMissing -> Text(stringResource(R.string.password_missing), color = clearColors.error)
            is AccountError.Failed -> ServerProblem(error.problem, error.outgoing, error.serverText)
        }
        if (state.checking) {
            Row(Modifier.heightIn(min = 48.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.checking), style = MaterialTheme.typography.bodyLarge)
            }
        } else {
            Button(onClick, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled) { Text(stringResource(R.string.save)) }
        }
    }
}
