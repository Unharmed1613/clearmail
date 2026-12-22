package eu.clearmail.app.ui.message

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import eu.clearmail.app.R
import eu.clearmail.app.reader.CleanLink
import eu.clearmail.app.reader.LinkWarning
import eu.clearmail.app.ui.theme.clearColors

private val invisible = Regex("[\\p{Cf}\\p{Cc}]")

/** Shows where a link leads before anything opens. [onOpen] is null for kinds that clearmail cannot open yet. */
@Composable
fun LinkDialog(link: CleanLink, onOpen: (() -> Unit)?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val mail = link.target.startsWith("mailto:", ignoreCase = true)
    val shown = if (mail) mailAddress(link.target) else link.target.replace(invisible) { Uri.encode(it.value) }
    // Addresses always run from left to right, also in a language that does not.
    val address = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(link.host ?: shown.removePrefix("tel:"), style = address) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (link.host != null) Text(shown, style = address)
                for (warning in link.warnings) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = clearColors.error)
                        Text(stringResource(warning.text()), color = clearColors.error)
                    }
                }
                if (link.removed > 0) {
                    Text(
                        pluralStringResource(R.plurals.tracking_removed, link.removed, link.removed),
                        color = clearColors.body, style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            if (onOpen != null) TextButton({ onDismiss(); onOpen() }) { Text(stringResource(R.string.open)) }
        },
        dismissButton = {
            TextButton({ copy(context, if (mail) shown else link.target); onDismiss() }) { Text(stringResource(R.string.copy)) }
            TextButton(onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

private fun LinkWarning.text() = when (this) {
    LinkWarning.OTHER_HOST_SHOWN -> R.string.warning_other_host
    LinkWarning.LOOKALIKE_HOST -> R.string.warning_lookalike
    LinkWarning.HIDDEN_HOST -> R.string.warning_hidden
    LinkWarning.NOT_ENCRYPTED -> R.string.warning_not_encrypted
}

private fun mailAddress(target: String) =
    Uri.decode(target.substringAfter(':').substringBefore('?')).replace(invisible, "")

private fun copy(context: Context, text: String) =
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))

/** False: no app opens it. */
fun openLink(context: Context, target: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)).addCategory(Intent.CATEGORY_BROWSABLE))
    true
} catch (_: ActivityNotFoundException) {
    false
}
