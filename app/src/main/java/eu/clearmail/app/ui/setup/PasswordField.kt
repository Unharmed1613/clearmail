package eu.clearmail.app.ui.setup

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import eu.clearmail.app.R
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.ui.hasLargeText
import eu.clearmail.app.ui.problemDetail
import eu.clearmail.app.ui.theme.clearColors

private const val SERVER_TEXT_LENGTH = 200

/** Copied passwords often bring a line break along, which no password has. */
fun CharSequence.withoutLineBreaks() = filterNot { it == '\r' || it == '\n' }.toString()

/** [password] must live in a ViewModel, not in saved state. [autofill]: password managers may fill it in and offer to keep it. */
@Composable
fun PasswordField(password: TextFieldState, label: String, isError: Boolean, onDone: () -> Unit, autofill: Boolean = true) = Column {
    var shown by remember { mutableStateOf(false) }
    val showOrHide = @Composable { modifier: Modifier ->
        TextButton({ shown = !shown }, modifier) { Text(stringResource(if (shown) R.string.hide else R.string.show)) }
    }
    val below = hasLargeText()
    OutlinedSecureTextField(
        state = password,
        modifier = Modifier.fillMaxWidth().testTag("password").semantics {
            if (autofill) contentType = ContentType.Password else contentDataType = ContentDataType.None
        },
        label = { Text(label) },
        trailingIcon = if (below) null else ({ showOrHide(Modifier.padding(end = 4.dp)) }),
        isError = isError,
        textObfuscationMode = if (shown) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        onKeyboardAction = { onDone() },
    )
    if (below) showOrHide(Modifier)
}

/** Why a server refused, in our words and below in those of the server. */
@Composable
fun ServerProblem(problem: MailProblem, outgoing: Boolean, serverText: String?) {
    if (outgoing) Text(stringResource(R.string.outgoing_failed), color = clearColors.error)
    Text(problemDetail(LocalResources.current, problem), color = clearColors.error)
    if (!serverText.isNullOrBlank()) {
        Text(serverText.take(SERVER_TEXT_LENGTH), color = clearColors.body, style = MaterialTheme.typography.bodyMedium)
    }
}
