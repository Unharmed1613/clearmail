package eu.clearmail.app.ui.list

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.clearmail.app.R
import eu.clearmail.app.data.MessageRow
import eu.clearmail.app.mail.parseAddresses
import eu.clearmail.app.ui.recipientNames
import eu.clearmail.app.ui.theme.clearColors

/** [account]: the address the message was sent to, where several accounts share a list. [own]: written by the user, so the recipients matter. */
@Composable
fun MessageRowItem(message: MessageRow, time: String, account: String?, own: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val res = LocalResources.current
    val first = if (own) remember(message.toList) { parseAddresses(message.toList).valid.firstOrNull() } else null
    val who = if (own) remember(message.toList) { recipientNames(res, message.toList) } else message.fromName ?: message.fromAddress ?: stringResource(R.string.unknown_sender)
    val color = if (message.seen) clearColors.body else clearColors.heading
    val weight = if (message.seen) FontWeight.Normal else FontWeight.Bold
    val type = MaterialTheme.typography
    Row(
        modifier.fillMaxWidth().background(clearColors.raised).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (own) InitialsBadge(first?.name, first?.address) else InitialsBadge(message.fromName, message.fromAddress)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!message.seen) {
                    val unread = stringResource(R.string.unread)
                    Box(
                        Modifier.padding(end = 6.dp).size(8.dp).clip(CircleShape).background(clearColors.mark)
                            .semantics { contentDescription = unread },
                    )
                }
                Text(
                    if (own) stringResource(R.string.to, who) else who,
                    Modifier.weight(1f), color = color, fontWeight = weight, style = type.bodyLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(time, Modifier.padding(start = 8.dp), color = clearColors.body, style = type.bodySmall, maxLines = 1)
            }
            if (account != null) {
                Text(account, color = clearColors.body, style = type.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    message.subject?.takeIf(String::isNotBlank) ?: stringResource(R.string.no_subject),
                    Modifier.weight(1f), color = color, fontWeight = weight, style = type.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (message.hasAttachments) SmallIcon(R.drawable.ic_attachment, R.string.has_attachments)
                if (message.flagged) SmallIcon(R.drawable.ic_star, R.string.starred)
            }
            if (!message.preview.isNullOrEmpty()) {
                Text(message.preview, color = clearColors.body, style = type.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SmallIcon(icon: Int, text: Int) =
    Icon(painterResource(icon), stringResource(text), Modifier.padding(start = 6.dp).size(18.dp), tint = clearColors.mark)
