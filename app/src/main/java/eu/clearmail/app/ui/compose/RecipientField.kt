package eu.clearmail.app.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.clearmail.app.R
import eu.clearmail.app.compose.Recipients
import eu.clearmail.app.compose.Suggestion
import eu.clearmail.app.mail.MailAddress
import eu.clearmail.app.ui.list.InitialsBadge
import eu.clearmail.app.ui.theme.clearColors

/** Finished recipients as chips, the rest as text behind them. */
@Suppress("DEPRECATION") // Typing can turn the text into chips, which needs the text and the chips to change together.
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecipientField(
    label: String,
    recipients: Recipients,
    isError: Boolean,
    onType: (String) -> Unit,
    onFinish: () -> Unit,
    onRemove: (MailAddress) -> Unit,
    modifier: Modifier = Modifier,
    end: @Composable () -> Unit = {},
) = Column {
    val invalid = stringResource(R.string.address_invalid)
    FieldRow(label, isError, end) {
        FlowRow(Modifier.fillMaxWidth(), itemVerticalAlignment = Alignment.CenterVertically) {
            for (person in recipients.people) Chip(person) { onRemove(person) }
            val focus = LocalFocusManager.current
            var focused by remember { mutableStateOf(false) }
            BasicTextField(
                value = recipients.input,
                onValueChange = onType,
                modifier = modifier.weight(1f).widthIn(min = 120.dp).heightIn(min = 48.dp).testTag("recipients $label")
                    .onFocusChanged {
                        if (focused && !it.isFocused) onFinish()
                        focused = it.isFocused
                    }
                    .onPreviewKeyEvent {
                        val last = recipients.people.lastOrNull()
                        val back = it.key == Key.Backspace && it.type == KeyEventType.KeyDown && recipients.input.isEmpty() && last != null
                        if (back) onRemove(last)
                        back
                    }
                    .semantics {
                        contentDescription = label
                        if (isError) error(invalid)
                    },
                textStyle = LocalTextStyle.current.merge(MaterialTheme.typography.bodyLarge)
                    .copy(color = if (isError) clearColors.error else clearColors.heading, textDirection = TextDirection.Content),
                singleLine = true,
                cursorBrush = SolidColor(clearColors.mark),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(onNext = {
                    if (recipients.input.isBlank()) focus.moveFocus(androidx.compose.ui.focus.FocusDirection.Next) else onFinish()
                }),
                decorationBox = { field -> Box(contentAlignment = Alignment.CenterStart) { field() } },
            )
        }
    }
    if (isError) {
        Text(invalid, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = clearColors.error, style = MaterialTheme.typography.bodySmall)
    }
}

/** The name can hide the address, so tapping shows it. */
@Composable
private fun Chip(person: MailAddress, onRemove: () -> Unit) {
    var full by remember(person) { mutableStateOf(false) }
    val name = person.name
    Row(
        Modifier.padding(end = 6.dp, top = 4.dp, bottom = 4.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.secondaryContainer),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val show = stringResource(R.string.show_address)
        Box(
            Modifier.weight(1f, fill = false).heightIn(min = 48.dp)
                .then(if (name == null) Modifier else Modifier.clickable(onClickLabel = show) { full = !full }).padding(start = 14.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                if (name == null) person.address else if (full) "$name\n${person.address}" else name,
                color = clearColors.heading, style = MaterialTheme.typography.bodyMedium,
                maxLines = if (full) 4 else 1, overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onRemove) {
            Icon(
                painterResource(R.drawable.ic_close), stringResource(R.string.remove_item, name ?: person.address),
                Modifier.size(18.dp), tint = clearColors.heading,
            )
        }
    }
}

/** [onContacts] null: contacts are searched already, or the user does not want that. */
@Composable
fun SuggestionList(suggestions: List<Suggestion>, onChoose: (MailAddress) -> Unit, onContacts: (() -> Unit)?) =
    Column(Modifier.fillMaxWidth().background(clearColors.raised).testTag("suggestions")) {
        for (suggestion in suggestions) {
            val person = suggestion.address
            Row(
                Modifier.fillMaxWidth().clickable { onChoose(person) }.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                InitialsBadge(person.name, person.address)
                Column(Modifier.padding(start = 12.dp)) {
                    if (person.name != null) Text(person.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(person.address, color = clearColors.body, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (onContacts != null) {
            Box(Modifier.fillMaxWidth().clickable(onClick = onContacts).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp), Alignment.CenterStart) {
                Text(stringResource(R.string.suggest_contacts), color = clearColors.action)
            }
        }
    }
