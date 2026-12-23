package eu.clearmail.app.ui.compose

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import eu.clearmail.app.R
import eu.clearmail.app.ui.theme.clearColors

/** Many providers refuse more. */
private const val LARGE = 20_000_000L

@Composable
fun AttachmentList(files: List<ComposeFile>, attaching: Boolean, onRetry: () -> Unit, onRemove: (ComposeFile) -> Unit) =
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (files.sumOf { it.attachment.size } > LARGE) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = clearColors.error)
                Text(stringResource(R.string.attachments_large), style = MaterialTheme.typography.bodyMedium)
            }
        }
        for (file in files) FileRow(file, onRetry) { onRemove(file) }
        if (attaching && files.none { it.state == FileState.LOADING }) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.attachment_loading), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }

@Composable
private fun FileRow(file: ComposeFile, onRetry: () -> Unit, onRemove: () -> Unit) {
    val name = file.attachment.name
    Row(
        Modifier.fillMaxWidth().background(clearColors.soft).heightIn(min = 56.dp).padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_attachment), contentDescription = null, tint = clearColors.mark)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(name, style = MaterialTheme.typography.bodyMedium)
            when (file.state) {
                FileState.FAILED -> {
                    Text(stringResource(R.string.attachment_failed), color = clearColors.error, style = MaterialTheme.typography.bodySmall)
                    if (file.attachment.sourceAttachmentId != null) TextButton(onRetry) { Text(stringResource(R.string.try_again)) }
                }
                else -> if (file.attachment.size > 0) {
                    Text(
                        Formatter.formatShortFileSize(LocalContext.current, file.attachment.size),
                        color = clearColors.body, style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
        if (file.state == FileState.LOADING) {
            val text = stringResource(R.string.loading_attachment, name)
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(24.dp).semantics { contentDescription = text }, strokeWidth = 2.dp)
            }
        }
        IconButton(onRemove) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.remove_item, name)) }
    }
}
