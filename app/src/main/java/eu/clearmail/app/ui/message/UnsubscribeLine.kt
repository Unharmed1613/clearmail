package eu.clearmail.app.ui.message

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import eu.clearmail.app.R
import eu.clearmail.app.mail.Unsubscribe
import eu.clearmail.app.ui.theme.clearColors

/** Below the recipients. Nothing happens before the user has seen with whom. */
@Composable
fun UnsubscribeLine(state: MessageState, onUnsubscribe: () -> Unit) {
    val way = state.unsubscribe
    var asking by rememberSaveable { mutableStateOf(false) }
    val offered = way != null && !state.unsubscribed && !state.unsubscribing
    val text = when {
        state.unsubscribed -> R.string.unsubscribed
        state.unsubscribing -> R.string.unsubscribing
        way != null -> R.string.unsubscribe
        else -> return
    }
    Box(
        Modifier.fillMaxWidth().then(if (offered) Modifier.clickable(role = Role.Button) { asking = true } else Modifier)
            .heightIn(min = 48.dp).padding(start = 68.dp, end = 16.dp, top = 4.dp, bottom = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        Alignment.CenterStart,
    ) {
        Text(stringResource(text), color = if (offered) clearColors.action else clearColors.body, style = MaterialTheme.typography.bodyMedium)
    }
    if (!asking || !offered) return
    AlertDialog(
        onDismissRequest = { asking = false },
        text = {
            Text(
                when (way) {
                    is Unsubscribe.Direct -> stringResource(R.string.unsubscribe_direct, way.host)
                    is Unsubscribe.ByMail -> stringResource(R.string.unsubscribe_by_mail, way.address)
                    is Unsubscribe.OnPage -> stringResource(R.string.unsubscribe_on_page, way.host)
                },
            )
        },
        confirmButton = {
            TextButton({ asking = false; onUnsubscribe() }) {
                Text(
                    stringResource(
                        when (way) {
                            is Unsubscribe.Direct -> R.string.unsubscribe_now
                            is Unsubscribe.ByMail -> R.string.unsubscribe_open_mail
                            is Unsubscribe.OnPage -> R.string.unsubscribe_open_page
                        },
                    ),
                )
            }
        },
        dismissButton = { TextButton({ asking = false }) { Text(stringResource(R.string.cancel)) } },
    )
}
