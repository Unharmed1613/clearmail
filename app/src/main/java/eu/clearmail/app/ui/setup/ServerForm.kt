package eu.clearmail.app.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import eu.clearmail.app.R
import eu.clearmail.app.mail.Security
import eu.clearmail.app.mail.ServerConfig
import eu.clearmail.app.ui.theme.clearColors

enum class Direction { INCOMING, OUTGOING }

fun defaultPort(direction: Direction, security: Security) = when (direction) {
    Direction.INCOMING -> if (security == Security.TLS) 993 else 143
    Direction.OUTGOING -> if (security == Security.TLS) 465 else 587
}

/** One server as it stands in the fields. [portTyped]: the user has set the port, so it no longer follows [security]. */
data class ServerFields(
    val direction: Direction,
    val host: String = "",
    val port: String = defaultPort(direction, Security.TLS).toString(),
    val security: Security = Security.TLS,
    val username: String = "",
    val portTyped: Boolean = false,
) {
    constructor(direction: Direction, config: ServerConfig) :
        this(direction, config.host, config.port.toString(), config.security, config.username)

    fun with(security: Security) =
        copy(security = security, port = if (portTyped) port else defaultPort(direction, security).toString())

    val hostValid get() = hostPattern.matches(host.trim())
    val portValid get() = port.trim().toIntOrNull() in 1..65535
    val valid get() = hostValid && portValid && username.isNotBlank()

    fun toConfig() = ServerConfig(host.trim(), port.trim().toInt(), security, username.trim())

    override fun toString() = "ServerFields($direction)"

    fun save() = arrayListOf(host, port, security.name, username, portTyped.toString())

    companion object {
        fun restore(direction: Direction, saved: List<String>) =
            ServerFields(direction, saved[0], saved[1], Security.valueOf(saved[2]), saved[3], saved[4].toBoolean())
    }
}

private val hostPattern = Regex("[\\p{L}\\p{N}]([\\p{L}\\p{N}.-]*[\\p{L}\\p{N}])?")

/** [showErrors]: marks fields that are missing or wrong. */
@Composable
fun ServerForm(fields: ServerFields, showErrors: Boolean, onChange: (ServerFields) -> Unit) = Column(
    Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    val tag = fields.direction.name.lowercase()
    Text(
        stringResource(if (fields.direction == Direction.INCOMING) R.string.incoming_server else R.string.outgoing_server),
        Modifier.padding(top = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium,
    )
    OutlinedTextField(
        value = fields.host,
        onValueChange = { onChange(fields.copy(host = it)) },
        modifier = Modifier.fillMaxWidth().testTag("$tag-host"),
        label = { Text(stringResource(R.string.host)) },
        isError = showErrors && !fields.hostValid,
        supportingText = checkEntry(showErrors && !fields.hostValid),
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
    )
    Text(stringResource(R.string.security), color = clearColors.body, style = MaterialTheme.typography.bodyMedium)
    Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        for (security in Security.entries) {
            Row(
                Modifier.testTag("$tag-$security")
                    .selectable(fields.security == security, role = Role.RadioButton) { onChange(fields.with(security)) }
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(fields.security == security, onClick = null)
                Text(security.name, Modifier.padding(start = 8.dp))
            }
        }
    }
    OutlinedTextField(
        value = fields.port,
        onValueChange = { onChange(fields.copy(port = it.take(5), portTyped = true)) },
        modifier = Modifier.fillMaxWidth().testTag("$tag-port"),
        label = { Text(stringResource(R.string.port)) },
        isError = showErrors && !fields.portValid,
        supportingText = checkEntry(showErrors && !fields.portValid),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
    )
    OutlinedTextField(
        value = fields.username,
        onValueChange = { onChange(fields.copy(username = it)) },
        modifier = Modifier.fillMaxWidth().testTag("$tag-user"),
        label = { Text(stringResource(R.string.user_name)) },
        isError = showErrors && fields.username.isBlank(),
        supportingText = checkEntry(showErrors && fields.username.isBlank()),
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
    )
}

/** In words too, not by color alone. */
@Composable
private fun checkEntry(wrong: Boolean): (@Composable () -> Unit)? = if (wrong) ({ Text(stringResource(R.string.check_entry)) }) else null
