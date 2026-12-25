package eu.clearmail.app.ui.conversation

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import eu.clearmail.app.Graph
import eu.clearmail.app.R
import eu.clearmail.app.ui.ScreenFrame
import eu.clearmail.app.ui.list.DeleteQuestion
import eu.clearmail.app.ui.list.FolderPicker
import eu.clearmail.app.ui.list.InitialsBadge
import eu.clearmail.app.ui.list.SmallIcon
import eu.clearmail.app.ui.list.actionsIn
import eu.clearmail.app.ui.list.moveIcon
import eu.clearmail.app.ui.list.moveName
import eu.clearmail.app.ui.list.rememberTimes
import eu.clearmail.app.ui.message.MessageBody
import eu.clearmail.app.ui.theme.clearColors
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** So many closed messages above the open one are too many to scroll past. */
private const val FOLD_FROM = 6

@Composable
fun ConversationScreen(
    graph: Graph, messageId: Long, folderId: Long?, snackbar: SnackbarHostState, onBack: () -> Unit, onWrite: (draftId: Long) -> Unit,
) {
    val model = viewModel { ConversationViewModel(graph, messageId, folderId, createSavedStateHandle()) }
    val current by model.state.collectAsStateWithLifecycle()
    val deleting by model.deleting.collectAsStateWithLifecycle(null)
    LaunchedEffect(model) { model.closed.collect { onBack() } }
    deleting?.let { DeleteQuestion(it, model::answerDeleting) }
    val state = current
    ScreenFrame("", onBack, snackbar, actions = { if (state != null && state.mails.isNotEmpty()) Actions(state, model) }) { padding ->
        when {
            state == null -> Unit
            state.mails.isEmpty() -> Text(stringResource(R.string.problem_message_gone), Modifier.padding(padding).padding(16.dp))
            else -> Mails(graph, state, model, snackbar, onWrite, Modifier.padding(padding))
        }
    }
}

@Composable
private fun Actions(state: ConversationState, model: ConversationViewModel) {
    val res = LocalResources.current
    var open by remember { mutableStateOf(false) }
    var moving by rememberSaveable { mutableStateOf(false) }
    if (moving) FolderPicker(state.targets, { moving = false; model.moveAllTo(it) }, { moving = false })
    for (kind in listOfNotNull(state.actions.archive, state.actions.delete)) {
        IconButton({ model.moveAll(kind) }) { Icon(painterResource(moveIcon(kind)), moveName(res, kind, state.from)) }
    }
    IconButton({ open = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.more)) }
    DropdownMenu(open, { open = false }) {
        if (state.targets.isNotEmpty()) DropdownMenuItem({ Text(stringResource(R.string.move)) }, { open = false; moving = true })
        state.actions.spam?.let { kind -> DropdownMenuItem({ Text(moveName(res, kind, state.from)) }, { open = false; model.moveAll(kind) }) }
        DropdownMenuItem({ Text(stringResource(R.string.mark_unread)) }, { open = false; model.markUnread() })
    }
}

/** Not a lazy list: the text of the open message would have to load again whenever it leaves the screen. */
@Composable
private fun Mails(
    graph: Graph, state: ConversationState, model: ConversationViewModel, snackbar: SnackbarHostState, onWrite: (Long) -> Unit, modifier: Modifier,
) {
    val message by model.message.collectAsStateWithLifecycle()
    val scroll = rememberScrollState()
    val time = rememberTimes()
    val place = state.mails.indexOfFirst { it.id == state.openId }
    var unfolded by rememberSaveable { mutableStateOf(false) }
    val folded = if (unfolded || place < FOLD_FROM) IntRange.EMPTY else 1..place - 2
    var openTop by remember { mutableIntStateOf(0) }
    JumpToOpen(state.openId, place, scroll) { openTop }

    Column(modifier.fillMaxSize().verticalScroll(scroll)) {
        val subject = state.mails.first().row.subject.orEmpty().trim()
        Text(
            subject.ifEmpty { stringResource(R.string.no_subject) }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Medium,
        )
        state.mails.forEachIndexed { index, mail ->
            if (index == folded.first && !folded.isEmpty()) {
                Text(
                    pluralStringResource(R.plurals.more_messages, folded.count(), folded.count()),
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { unfolded = true }.heightIn(min = 48.dp).padding(start = 68.dp, end = 16.dp, top = 12.dp),
                    color = clearColors.mark, style = MaterialTheme.typography.bodyMedium,
                )
                HorizontalDivider(color = clearColors.soft)
            }
            if (index in folded) return@forEachIndexed
            key(mail.id) {
                if (mail.id != state.openId) {
                    ClosedMail(mail, time(mail.row.receivedAt)) { model.open(mail.id) }
                } else {
                    Box(Modifier.testTag("open message").onGloballyPositioned { openTop = it.positionInParent().y.toInt() }) {
                        val opened = message?.takeIf { it.messageId == mail.id } ?: return@Box
                        // Replies name the subject once more; only another one is news.
                        val other = mail.row.subject?.trim()?.takeIf { it.isNotEmpty() && !it.endsWith(subject, ignoreCase = true) }
                        val delete = actionsIn(mail.kind, state.availableFolders).delete
                        MessageBody(graph, opened, other, snackbar, onWrite, onDelete = delete?.let { { model.move(mail.id, it) } })
                    }
                }
                HorizontalDivider(color = clearColors.soft)
            }
        }
    }
}

/** Brings the message that has just been opened to the top, as soon as there is enough below it, unless the user scrolls first. */
@Composable
private fun JumpToOpen(openId: Long?, place: Int, scroll: ScrollState, top: () -> Int) {
    var reached by rememberSaveable { mutableLongStateOf(-1) }
    LaunchedEffect(openId, place < 0) {
        if (openId == null || place < 0 || reached == openId) return@LaunchedEffect
        if (place > 0) {
            val jump = launch {
                snapshotFlow { minOf(top(), scroll.maxValue) to (scroll.maxValue >= top()) }.first { (target, enough) ->
                    scroll.scrollTo(target)
                    enough && target > 0
                }
            }
            val touch = launch {
                scroll.interactionSource.interactions.filterIsInstance<DragInteraction.Start>().first()
                jump.cancel()
            }
            jump.join()
            touch.cancel()
        }
        reached = openId
    }
}

@Composable
private fun ClosedMail(mail: ConversationMail, time: String, onClick: () -> Unit) {
    val row = mail.row
    val type = MaterialTheme.typography
    val weight = if (row.seen) FontWeight.Normal else FontWeight.Bold
    val color = if (row.seen) clearColors.body else clearColors.heading
    Row(
        Modifier.fillMaxWidth().background(clearColors.raised).clickable(onClickLabel = stringResource(R.string.open), onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        InitialsBadge(row.fromName, row.fromAddress)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!row.seen) {
                    val unread = stringResource(R.string.unread)
                    Box(Modifier.padding(end = 6.dp).size(8.dp).clip(CircleShape).background(clearColors.mark).semantics { contentDescription = unread })
                }
                Text(
                    if (mail.own) stringResource(R.string.me) else row.fromName ?: row.fromAddress ?: stringResource(R.string.unknown_sender),
                    Modifier.weight(1f), color = color, fontWeight = weight, style = type.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (row.hasAttachments) SmallIcon(R.drawable.ic_attachment, R.string.has_attachments)
                if (row.flagged) SmallIcon(R.drawable.ic_star, R.string.starred)
                Text(time, Modifier.padding(start = 8.dp), color = clearColors.body, style = type.bodySmall, maxLines = 1)
            }
            if (!row.preview.isNullOrEmpty()) {
                Text(row.preview, color = clearColors.body, style = type.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
