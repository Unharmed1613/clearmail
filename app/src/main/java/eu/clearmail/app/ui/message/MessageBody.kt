package eu.clearmail.app.ui.message

import android.app.Activity
import android.content.Intent
import android.webkit.WebView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.text.font.FontFamily
import eu.clearmail.app.ui.list.SmallIcon
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.clearmail.app.Graph
import eu.clearmail.app.R
import eu.clearmail.app.data.MessageEntity
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.MessageFlag
import eu.clearmail.app.reader.Showing
import eu.clearmail.app.reader.cleanLink
import eu.clearmail.app.ui.list.InitialsBadge
import eu.clearmail.app.ui.problemDetail
import eu.clearmail.app.ui.theme.clearColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch

/** Archiving or deleting, as a button below the message. */
class Answer(val icon: Int, val name: String, val onClick: () -> Unit)

/** An open message with all that belongs to it. [subject] null: it stands above already. [below]: what stands beside "Reply". */
@Composable
fun MessageBody(
    graph: Graph, model: MessageModel, subject: String?, snackbar: SnackbarHostState, onWrite: (draftId: Long) -> Unit, below: List<Answer>,
    modifier: Modifier = Modifier,
) {
    val current by model.state.collectAsStateWithLifecycle()
    val darkTheme = isSystemInDarkTheme()
    val original by model.originalColors.collectAsStateWithLifecycle()
    Events(graph, model, snackbar, onWrite)
    ReadingSheet(model.aid)

    Column(modifier.fillMaxWidth()) {
        val state = current ?: return@Column
        if (state.message == null) {
            Text(stringResource(R.string.problem_message_gone), Modifier.padding(16.dp))
            return@Column
        }
        Header(state, subject, model::unsubscribe)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for (attachment in state.attachments) {
                AttachmentRow(attachment, attachment.id in state.loadingAttachments) { model.use(attachment, it) }
            }
        }
        // A note below has the same color as the attachments.
        if (state.attachments.isNotEmpty()) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (state.message.bodyCut && state.content is Content.Loaded) Note { Text(stringResource(R.string.message_cut), style = MaterialTheme.typography.bodyMedium) }
        MessageContent(state.content, darkTheme && !original, model, snackbar)
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            val reply = Answer(R.drawable.ic_reply, stringResource(R.string.reply)) { model.reply(all = false) }
            for (answer in listOf(reply) + below) {
                IconButton(answer.onClick) { Icon(painterResource(answer.icon), answer.name, tint = clearColors.action) }
            }
        }
    }
}

@Composable
private fun Header(state: MessageState, subject: String?, onUnsubscribe: () -> Unit) = Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
    val message = state.message ?: return@Column
    val type = MaterialTheme.typography
    Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        InitialsBadge(message.fromName, message.fromAddress, Modifier.padding(top = 4.dp))
        Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
            // The name can be anything the sender likes, so the address always stands next to it.
            Text(message.fromName ?: message.fromAddress ?: stringResource(R.string.unknown_sender), style = type.bodyLarge)
            if (message.fromName != null && message.fromAddress != null) {
                Text(message.fromAddress, color = clearColors.body, style = type.bodyMedium)
            }
            Text(fullTime(message.receivedAt), color = clearColors.body, style = type.bodyMedium)
        }
        if (message.flagged) Box(Modifier.padding(top = 4.dp)) { SmallIcon(R.drawable.ic_star, R.string.starred) }
    }
    Recipients(message)
    UnsubscribeLine(state, onUnsubscribe)
    if (subject != null) Text(subject, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = type.bodyLarge, fontWeight = FontWeight.Medium)
}

@Composable
private fun Recipients(message: MessageEntity) {
    if (message.toList.isBlank() && message.ccList.isBlank()) return
    var all by rememberSaveable { mutableStateOf(false) }
    val label = stringResource(if (all) R.string.hide_recipients else R.string.show_recipients)
    Column(
        Modifier.fillMaxWidth().clickable(onClickLabel = label) { all = !all }.heightIn(min = 48.dp)
            .padding(start = 68.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        val lines = if (all) Int.MAX_VALUE else 1
        for ((text, people) in listOf(R.string.to to message.toList, R.string.cc to message.ccList)) {
            if (people.isBlank()) continue
            Text(
                stringResource(text, people), color = clearColors.body, style = MaterialTheme.typography.bodyMedium,
                maxLines = lines, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun fullTime(at: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    return DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale)
        .format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))
}

@Composable
private fun MessageContent(content: Content, dark: Boolean, model: MessageModel, snackbar: SnackbarHostState) = when (content) {
    Content.Loading -> Row(
        Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        Text(stringResource(R.string.loading_message))
    }
    is Content.Failed -> Failure(content.problem, model::load)
    is Content.AsText -> Words(content.text)
    is Content.Loaded -> Loaded(content, dark, model, snackbar)
}

@Composable
private fun Failure(problem: MailProblem, onRetry: () -> Unit) = Column(
    Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    if (problem == MailProblem.MESSAGE_GONE) {
        Text(stringResource(R.string.problem_message_gone))
    } else {
        Text(stringResource(R.string.not_on_phone))
        Text(problemDetail(LocalResources.current, problem), color = clearColors.body)
        TextButton(onRetry) { Text(stringResource(R.string.try_again)) }
    }
}

/** Says something about the message, above its text. */
@Composable
private fun Note(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().background(clearColors.soft).padding(horizontal = 16.dp, vertical = 12.dp), content = content)

/** What the phone cannot show as it was sent. */
@Composable
private fun PlainMessage(text: String, canTryOriginal: Boolean, model: MessageModel) {
    Note {
        Text(stringResource(R.string.only_as_text), style = MaterialTheme.typography.bodyMedium)
        if (canTryOriginal) TextButton(model::showOriginal, Modifier.align(Alignment.End)) { Text(stringResource(R.string.show_original_message)) }
    }
    Words(text)
}

@Composable
private fun Words(text: String) {
    if (text.isEmpty()) {
        Text(stringResource(R.string.no_text), Modifier.padding(16.dp), color = clearColors.body)
    } else {
        SelectionContainer { Text(text, Modifier.fillMaxWidth().padding(16.dp)) }
    }
}

@Composable
private fun Loaded(content: Content.Loaded, dark: Boolean, model: MessageModel, snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val noApp = stringResource(R.string.no_app_for_link)
    var link by rememberSaveable { mutableIntStateOf(-1) }
    val mail = when (val showing = content.showing) {
        is Showing.Html -> showing.mail
        is Showing.Plain -> return PlainMessage(content.text, showing.canTryOriginal, model)
    }

    if (mail.hasRemoteContent && !content.remoteContent) {
        Note {
            Text(stringResource(R.string.images_hidden), style = MaterialTheme.typography.bodyMedium)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (content.canLoadAlways) TextButton(model::loadImagesAlways) { Text(stringResource(R.string.load_images_always)) }
                TextButton(model::loadImages) { Text(stringResource(R.string.load_images)) }
            }
        }
    }
    if (mail.html.isEmpty()) {
        Text(stringResource(R.string.no_text), Modifier.padding(16.dp), color = clearColors.body)
    } else {
        MailWebView(
            mail, content.images, content.remoteContent, dark,
            onLink = { link = it }, onFailed = model::showingFailed, modifier = Modifier.fillMaxWidth(),
        )
    }
    val target = mail.links.getOrNull(link)?.let { cleanLink(it.href, it.shownText) } ?: return
    LinkDialog(
        target,
        onOpen = {
            when {
                target.target.startsWith("mailto:", ignoreCase = true) -> model.write(target.target)
                !openLink(context, target.target) -> scope.launch { snackbar.showSnackbar(noApp) }
            }
        },
        onDismiss = { link = -1 },
    )
}

/** Does what the user has asked for once the phone has what it takes. */
@Composable
private fun Events(graph: Graph, model: MessageModel, snackbar: SnackbarHostState, onWrite: (Long) -> Unit) {
    val context = LocalContext.current
    val res = LocalResources.current
    var saving by rememberSaveable { mutableLongStateOf(0) }
    var headers by rememberSaveable { mutableStateOf<String?>(null) }
    headers?.let { HeadersDialog(it) { headers = null } }
    // The printing reads from this view until it is done, so it stays until another message is printed or closed.
    var printing by remember { mutableStateOf<WebView?>(null) }
    DisposableEffect(Unit) { onDispose { printing?.destroy() } }
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val target = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && target != null) model.saveTo(saving, target, context.applicationContext.contentResolver)
    }
    LaunchedEffect(model) {
        model.events.collect { event ->
            val text = when (event) {
                is MessageEvent.AttachmentFailed -> problemDetail(res, event.problem)
                is MessageEvent.Written -> {
                    onWrite(event.draftId)
                    null
                }
                MessageEvent.NotUnsubscribed -> res.getString(R.string.not_unsubscribed)
                is MessageEvent.OpenPage -> if (openLink(context, event.url)) null else res.getString(R.string.no_app_for_link)
                MessageEvent.NotOnPhone -> res.getString(R.string.not_on_phone)
                is MessageEvent.Headers -> {
                    headers = event.text
                    null
                }
                is MessageEvent.Share -> {
                    shareText(context, event.subject, event.text)
                    null
                }
                is MessageEvent.Print -> {
                    printing?.destroy()
                    printing = printMail(context, event)
                    if (printing == null) res.getString(R.string.print_failed) else null
                }
                is MessageEvent.Saved -> res.getString(if (event.worked) R.string.saved else R.string.save_failed)
                is MessageEvent.Ready -> {
                    val type = typeOf(event.attachment)
                    when (event.use) {
                        AttachmentUse.OPEN -> {
                            if (openAttachment(context, attachmentUri(context, graph.files, event.attachment), type)) null
                            else res.getString(R.string.no_app_for_file)
                        }
                        AttachmentUse.SHARE -> {
                            shareAttachment(context, attachmentUri(context, graph.files, event.attachment), type)
                            null
                        }
                        AttachmentUse.SAVE -> {
                            saving = event.attachment.id
                            val create = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type)
                                .putExtra(Intent.EXTRA_TITLE, safeFileName(event.attachment.name))
                            try {
                                chooser.launch(create)
                                null
                            } catch (_: android.content.ActivityNotFoundException) {
                                res.getString(R.string.save_failed)
                            }
                        }
                    }
                }
            }
            if (text != null) launch { snackbar.showSnackbar(text) }
        }
    }
}

/** The header lines as the server has them. */
@Composable
private fun HeadersDialog(text: String, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(stringResource(R.string.headers)) },
    text = {
        SelectionContainer(Modifier.verticalScroll(rememberScrollState())) {
            Text(text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
    },
    confirmButton = { TextButton(onClose) { Text(stringResource(R.string.close)) } },
)
