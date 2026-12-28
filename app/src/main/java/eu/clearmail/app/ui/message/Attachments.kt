package eu.clearmail.app.ui.message

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import android.webkit.MimeTypeMap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import eu.clearmail.app.MainActivity
import eu.clearmail.app.R
import eu.clearmail.app.data.AttachmentEntity
import eu.clearmail.app.data.BodyFiles
import eu.clearmail.app.ui.theme.clearColors

private const val NAME_LENGTH = 120
private const val ENDING_LENGTH = 10
private val unsafe = Regex("[\\p{Cc}\\p{Cf}:*?\"<>|]")

/** The sender chooses the name, so it may try to leave its folder or to hide its ending. */
fun safeFileName(name: String): String {
    val clean = name.substringAfterLast('/').substringAfterLast('\\').replace(unsafe, "").trimStart('.', ' ').trimEnd('.', ' ')
    if (clean.isEmpty()) return "attachment"
    if (clean.length <= NAME_LENGTH) return clean
    val ending = clean.substringAfterLast('.', "").takeIf { it.length in 1..ENDING_LENGTH }?.let { ".$it" }.orEmpty()
    val start = clean.take(NAME_LENGTH - ending.length)
    return (if (start.last().isHighSurrogate()) start.dropLast(1) else start) + ending
}

/** Readable only for the app it is handed to. */
fun attachmentUri(context: Context, files: BodyFiles, attachment: AttachmentEntity): Uri = FileProvider.getUriForFile(
    context, "${context.packageName}.files", files.attachment(attachment.messageId, attachment.id), safeFileName(attachment.name),
)

/** Some senders only write "a file"; the ending then says more. */
fun typeOf(attachment: AttachmentEntity): String {
    val given = attachment.mimeType.lowercase()
    if (given != "application/octet-stream" && '/' in given) return given
    val ending = safeFileName(attachment.name).substringAfterLast('.', "").lowercase()
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ending) ?: "application/octet-stream"
}

/** False: no app opens this kind of file. */
fun openAttachment(context: Context, uri: Uri, type: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

fun shareAttachment(context: Context, uri: Uri, type: String) {
    val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(null, uri)
    share(context, send)
}

fun shareText(context: Context, subject: String, text: String) =
    share(context, Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, subject).putExtra(Intent.EXTRA_TEXT, text))

private fun share(context: Context, send: Intent) {
    // To write to someone there is "Forward"; clearmail does not take its own files.
    val self = arrayOf(ComponentName(context, MainActivity::class.java))
    context.startActivity(Intent.createChooser(send, null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, self))
}

@Composable
fun AttachmentRow(attachment: AttachmentEntity, loading: Boolean, onUse: (AttachmentUse) -> Unit) {
    val name = safeFileName(attachment.name)
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(clearColors.soft).clickable(enabled = !loading) { onUse(AttachmentUse.OPEN) }
            .heightIn(min = 56.dp).padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_attachment), contentDescription = null, tint = clearColors.mark)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(name, style = MaterialTheme.typography.bodyMedium)
            Text(
                Formatter.formatShortFileSize(LocalContext.current, attachment.size),
                color = clearColors.body, style = MaterialTheme.typography.bodySmall,
            )
        }
        if (loading) {
            val text = stringResource(R.string.loading_attachment, name)
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(24.dp).semantics { contentDescription = text }, strokeWidth = 2.dp)
            }
        } else {
            Box {
                IconButton({ open = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.attachment_options, name)) }
                DropdownMenu(open, { open = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.save)) }, { open = false; onUse(AttachmentUse.SAVE) })
                    DropdownMenuItem({ Text(stringResource(R.string.share)) }, { open = false; onUse(AttachmentUse.SHARE) })
                }
            }
        }
    }
}
