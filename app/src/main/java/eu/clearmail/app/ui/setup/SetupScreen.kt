package eu.clearmail.app.ui.setup

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import eu.clearmail.app.Graph
import eu.clearmail.app.R
import eu.clearmail.app.setup.SetupHint
import eu.clearmail.app.ui.ScreenFrame
import eu.clearmail.app.ui.problemDetail
import eu.clearmail.app.ui.theme.clearColors

private const val SERVER_TEXT_LENGTH = 200

/** [onBack] null: nothing is behind this screen. */
@Composable
fun SetupScreen(graph: Graph, onBack: (() -> Unit)?, onDone: () -> Unit) {
    val model = viewModel { SetupViewModel(graph, createSavedStateHandle()) }
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.done) { if (state.done) onDone() }
    BackHandler(state.step != SetupStep.ADDRESS) { model.back() }

    val back = if (state.step == SetupStep.ADDRESS) onBack else ({ model.back(); Unit })
    ScreenFrame(stringResource(R.string.add_account), back) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (state.step) {
                    SetupStep.ADDRESS -> AddressStep(state, model)
                    SetupStep.PASSWORD -> PasswordStep(state, model)
                    SetupStep.MANUAL -> ServersStep(state, model)
                    SetupStep.CHECKING -> Progress(stringResource(R.string.checking))
                }
            }
        }
    }
}

@Composable
private fun AddressStep(state: SetupState, model: SetupViewModel) {
    Text(stringResource(R.string.setup_intro), color = clearColors.body)
    OutlinedTextField(
        value = state.email,
        onValueChange = model::setEmail,
        modifier = Modifier.fillMaxWidth().testTag("address").semantics { contentType = ContentType.EmailAddress + ContentType.Username },
        label = { Text(stringResource(R.string.address)) },
        isError = state.error != null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
        keyboardActions = KeyboardActions { model.next() },
    )
    ErrorText(state.error)
    if (state.searching) Progress(stringResource(R.string.searching)) else MainButton(stringResource(R.string.next), model::next)
}

@Composable
private fun PasswordStep(state: SetupState, model: SetupViewModel) {
    var shown by remember { mutableStateOf(false) }
    Column {
        Text(state.email, style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.servers_found, state.incoming.host, state.outgoing.host), color = clearColors.body)
    }
    when (state.hint) {
        SetupHint.APP_PASSWORD -> Text(stringResource(R.string.app_password))
        SetupHint.ENABLE_IMAP -> Text(stringResource(R.string.enable_imap))
        null -> Unit
    }
    OutlinedSecureTextField(
        state = model.password,
        modifier = Modifier.fillMaxWidth().testTag("password").semantics { contentType = ContentType.Password },
        label = { Text(stringResource(R.string.password)) },
        trailingIcon = {
            TextButton({ shown = !shown }, Modifier.padding(end = 4.dp)) {
                Text(stringResource(if (shown) R.string.hide else R.string.show))
            }
        },
        isError = state.error != null,
        textObfuscationMode = if (shown) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        onKeyboardAction = { model.next() },
    )
    ErrorText(state.error)
    MainButton(stringResource(R.string.sign_in), model::next, enabled = model.password.text.isNotEmpty())
    TextButton(model::enterServers, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.enter_servers)) }
}

@Composable
private fun ServersStep(state: SetupState, model: SetupViewModel) {
    // After a failure at the outgoing server its fields come first, right below the reason.
    val outgoingFirst = (state.error as? SetupError.Failed)?.outgoing == true
    if (outgoingFirst) ErrorText(state.error) else Text(stringResource(R.string.servers_intro), color = clearColors.body)
    val servers = listOf(state.incoming, state.outgoing)
    for (fields in if (outgoingFirst) servers.reversed() else servers) ServerForm(fields, state.showServerErrors, model::setServer)
    MainButton(stringResource(if (model.password.text.isEmpty()) R.string.next else R.string.sign_in), model::next)
}

@Composable
private fun ErrorText(error: SetupError?) {
    if (error == null) return
    val res = LocalResources.current
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (error) {
            SetupError.NotAnAddress -> Text(stringResource(R.string.address_invalid), color = clearColors.error)
            SetupError.AlreadyThere -> Text(stringResource(R.string.account_exists), color = clearColors.error)
            SetupError.NeedsOAuth -> Text(stringResource(R.string.needs_oauth), color = clearColors.error)
            is SetupError.Failed -> {
                if (error.outgoing) Text(stringResource(R.string.outgoing_failed), color = clearColors.error)
                Text(problemDetail(res, error.problem), color = clearColors.error)
                if (!error.serverText.isNullOrBlank()) {
                    Text(error.serverText.take(SERVER_TEXT_LENGTH), color = clearColors.body, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun MainButton(text: String, onClick: () -> Unit, enabled: Boolean = true) =
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled) { Text(text) }

@Composable
private fun Progress(text: String) = Row(
    Modifier.heightIn(min = 48.dp).semantics { liveRegion = LiveRegionMode.Polite },
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
    Text(text)
}
