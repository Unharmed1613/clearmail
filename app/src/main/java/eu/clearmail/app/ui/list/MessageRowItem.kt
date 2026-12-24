package eu.clearmail.app.ui.list

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.clearmail.app.R
import eu.clearmail.app.mail.parseAddresses
import eu.clearmail.app.ui.recipientNames
import eu.clearmail.app.ui.theme.clearColors
import java.text.NumberFormat

/**
 * [place]: the address the message was sent to, where several accounts share a list, or where a hit of the search lies. [own]: written by the user, so the recipients matter.
 * [onSelect]: by holding the row or by touching the initials. [selected] null: nothing is being selected.
 */
@Composable
fun MessageRowItem(
    row: ConversationRow, time: String, place: String?, own: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier,
    onSelect: (() -> Unit)? = null, selected: Boolean? = null,
) {
    val res = LocalResources.current
    val message = row.newest
    val first = if (own) remember(message.toList) { parseAddresses(message.toList).valid.firstOrNull() } else null
    val who = if (own) remember(message.toList) { recipientNames(res, message.toList) } else namesLine(row.people, stringResource(R.string.unknown_sender))
    val color = if (row.seen) clearColors.body else clearColors.heading
    val weight = if (row.seen) FontWeight.Normal else FontWeight.Bold
    val type = MaterialTheme.typography
    Row(
        modifier.fillMaxWidth().background(if (selected == true) clearColors.tint else clearColors.raised)
            .combinedClickable(onLongClickLabel = stringResource(R.string.select), onLongClick = onSelect, onClick = onClick)
            .semantics { if (selected != null) this.selected = selected }
            .padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Screen readers select by holding the row.
        Box(
            Modifier.size(48.dp).clip(CircleShape).then(if (onSelect == null) Modifier else Modifier.clearAndSetSemantics {}.clickable(onClick = onSelect)),
            contentAlignment = Alignment.Center,
        ) {
            when {
                selected == true -> Check()
                own -> InitialsBadge(first?.name, first?.address)
                else -> InitialsBadge(message.fromName, message.fromAddress)
            }
        }
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!row.seen) {
                    val unread = stringResource(R.string.unread)
                    Box(
                        Modifier.padding(end = 6.dp).size(8.dp).clip(CircleShape).background(clearColors.mark)
                            .semantics { contentDescription = unread },
                    )
                }
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (own) stringResource(R.string.to, who) else who,
                        Modifier.weight(1f, fill = false), color = color, fontWeight = weight, style = type.bodyLarge,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (row.size > 1) Count(row.size)
                }
                Text(time, Modifier.padding(start = 8.dp), color = clearColors.body, style = type.bodySmall, maxLines = 1)
            }
            if (place != null) {
                Text(place, color = clearColors.body, style = type.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    message.subject?.takeIf(String::isNotBlank) ?: stringResource(R.string.no_subject),
                    Modifier.weight(1f), color = color, fontWeight = weight, style = type.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (row.hasAttachments) SmallIcon(R.drawable.ic_attachment, R.string.has_attachments)
                if (row.flagged) SmallIcon(R.drawable.ic_star, R.string.starred)
            }
            if (!message.preview.isNullOrEmpty()) {
                Text(message.preview, color = clearColors.body, style = type.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Check() = Box(Modifier.size(40.dp).clip(CircleShape).background(clearColors.action), contentAlignment = Alignment.Center) {
    Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = clearColors.onAction)
}

@Composable
private fun Count(messages: Int) {
    val locale = LocalConfiguration.current.locales[0]
    val number = remember(messages, locale) { NumberFormat.getIntegerInstance(locale).format(messages) }
    val spoken = pluralStringResource(R.plurals.messages, messages, messages)
    Text(
        number, Modifier.padding(start = 6.dp).clearAndSetSemantics { contentDescription = spoken },
        color = clearColors.body, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
    )
}

@Composable
fun SmallIcon(icon: Int, text: Int) =
    Icon(painterResource(icon), stringResource(text), Modifier.padding(start = 6.dp).size(18.dp), tint = clearColors.mark)
