package eu.clearmail.app.ui.compose

import android.Manifest
import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import eu.clearmail.app.Graph
import eu.clearmail.app.R
import eu.clearmail.app.compose.mayReadContacts
import eu.clearmail.app.data.IdentityEntity
import eu.clearmail.app.data.OutgoingKind
import eu.clearmail.app.data.TEXT_LENGTH
import eu.clearmail.app.ui.ClearMenu
import eu.clearmail.app.ui.ScreenFrame
import eu.clearmail.app.ui.theme.clearColors

private const val SUBJECT_LENGTH = 900

/** [onClosed]: true if there is a draft to come back to. */
@Composable
fun ComposeScreen(graph: Graph, id: Long, snackbar: SnackbarHostState, onClosed: (saved: Boolean) -> Unit, onSent: () -> Unit) {
    val model = viewModel { ComposeViewModel(graph, id) }
    val context = LocalContext.current
    val files by model.files.collectAsStateWithLifecycle()
    val attaching by model.attaching.collectAsStateWithLifecycle()
    val aiTask by model.aiTask.collectAsStateWithLifecycle()
    val ai by model.ai.collectAsStateWithLifecycle()
    val revisions by model.revisions.collectAsStateWithLifecycle()
    fun close() {
        model.close()?.let(onClosed)
    }

    BackHandler { close() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { model.saveNow() }
    LaunchedEffect(model.gone) { if (model.gone) onClosed(false) }
    LaunchedEffect(model.sent) { if (model.sent) onSent() }

    val notAttached = stringResource(R.string.file_not_attached)
    LaunchedEffect(model.filesFailed) {
        if (model.filesFailed > 0) {
            snackbar.showSnackbar(notAttached)
            model.filesFailedShown()
        }
    }
    val forwardTitle = stringResource(R.string.forward_title)
    val inserted = stringResource(R.string.suggestion_inserted)
    val incomplete = "$inserted ${stringResource(R.string.suggestion_cut)}"
    val undo = stringResource(R.string.undo)
    val undoFailed = stringResource(R.string.undo_failed)
    val revised = stringResource(R.string.text_revised)
    LaunchedEffect(model.aiResult, model.aiResults) {
        val text = when (model.aiResult ?: return@LaunchedEffect) {
            AiResult.SUGGESTED -> inserted
            AiResult.SUGGESTED_CUT -> incomplete
            AiResult.REVISED -> revised
        }
        val result = snackbar.showSnackbar(text, undo, duration = SnackbarDuration.Long)
        if (result == SnackbarResult.ActionPerformed && !model.undoSuggestion()) snackbar.showSnackbar(undoFailed)
        model.suggestionReported()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        if (it.isNotEmpty()) model.attach(it, context.applicationContext.contentResolver, "${context.packageName}.files")
    }
    var noPicker by remember { mutableStateOf(false) }
    val noApp = stringResource(R.string.no_app_for_file)
    LaunchedEffect(noPicker) {
        if (noPicker) snackbar.showSnackbar(noApp)
        noPicker = false
    }

    ScreenFrame(
        title = stringResource(
            when (model.kind) {
                OutgoingKind.NEW -> R.string.new_message
                OutgoingKind.REPLY -> R.string.reply
                OutgoingKind.FORWARD -> R.string.forward
            },
        ),
        onBack = ::close,
        snackbar = snackbar,
        actions = {
            IconButton({
                try {
                    picker.launch(arrayOf("*/*"))
                } catch (_: ActivityNotFoundException) {
                    noPicker = true
                }
            }, enabled = model.ready) { Icon(painterResource(R.drawable.ic_attachment), stringResource(R.string.attach_file)) }
            IconButton({ model.send(forwardTitle) }, enabled = model.ready && !model.sending) {
                Icon(painterResource(R.drawable.ic_send), stringResource(R.string.send))
            }
            DiscardMenu { model.discard(); onClosed(false) }
        },
    ) { padding ->
        if (!model.ready) return@ScreenFrame
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding).imePadding()) {
            val height = maxHeight
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                Problem(model.error)
                Sender(model)
                val first = remember { FocusRequester() }
                val body = remember { FocusRequester() }
                RecipientLines(model, first)
                SubjectLine(model.subject)
                aiTask?.let { SuggestionLine(it, model::openSuggestion) }
                val canRevise by remember(forwardTitle) { derivedStateOf { model.canRevise(forwardTitle) } }
                if (canRevise && revisions.isNotEmpty()) AiLine(R.drawable.ic_edit, R.string.revise_text) { model.openRevision(forwardTitle) }
                // As high as the window at most and then scrolling in itself: long quotes would be higher than Compose can handle.
                TextArea(model.text, Modifier.focusRequester(body).heightIn(min = 160.dp, max = maxOf(height, 160.dp)))
                AttachmentList(files, attaching, model::loadFiles, model::removeFile)
                var focused by rememberSaveable { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    if (!focused) (if (model.recipients(RecipientKind.TO).people.isEmpty()) first else body).requestFocus()
                    focused = true
                }
            }
        }
    }
    if (model.askingForSuggestion) {
        val task = aiTask
        val choice = ai
        if (task != null && choice != null) SuggestionSheet(model, task, choice)
    }
    model.revising?.let { text -> ai?.let { ReviseSheet(model, text, it, revisions) } }
    if (model.askingForSubject) {
        AlertDialog(
            onDismissRequest = { model.askingForSubject = false },
            text = { Text(stringResource(R.string.send_without_subject)) },
            confirmButton = {
                TextButton({ model.askingForSubject = false; model.send(forwardTitle, withoutSubject = true) }) { Text(stringResource(R.string.send)) }
            },
            dismissButton = { TextButton({ model.askingForSubject = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (model.askingForAttachment) {
        AlertDialog(
            onDismissRequest = { model.askingForAttachment = false },
            text = { Text(stringResource(R.string.attachment_forgotten)) },
            confirmButton = {
                TextButton({ model.askingForAttachment = false; model.send(forwardTitle, withoutSubject = true, withoutAttachment = true) }) {
                    Text(stringResource(R.string.send_anyway))
                }
            },
            dismissButton = { TextButton({ model.askingForAttachment = false }) { Text(stringResource(R.string.back)) } },
        )
    }
}

@Composable
private fun DiscardMenu(onDiscard: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.more)) }
        ClearMenu(open, { open = false }) {
            DropdownMenuItem({ Text(stringResource(R.string.discard_draft)) }, { open = false; asking = true })
        }
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            text = { Text(stringResource(R.string.discard_question)) },
            confirmButton = { TextButton({ asking = false; onDiscard() }) { Text(stringResource(R.string.discard), color = clearColors.error) } },
            dismissButton = { TextButton({ asking = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Problem(error: ComposeError?) = Box(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
    val text = when (error) {
        ComposeError.NO_RECIPIENT -> R.string.no_recipient
        ComposeError.ATTACHMENT_LOADING -> R.string.attachment_loading
        ComposeError.ATTACHMENT_MISSING -> R.string.attachment_missing
        ComposeError.INVALID_RECIPIENT -> R.string.address_invalid
        null -> null
    }
    if (text != null) Text(stringResource(text), Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = clearColors.error)
}

/** A label, the field and a line below. */
@Composable
fun FieldRow(label: String, isError: Boolean = false, end: @Composable () -> Unit = {}, content: @Composable () -> Unit) = Column {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.widthIn(min = 56.dp).padding(end = 12.dp), color = clearColors.body, style = MaterialTheme.typography.bodyMedium)
        Box(Modifier.weight(1f)) { content() }
        end()
    }
    HorizontalDivider(color = if (isError) clearColors.error else MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun Sender(model: ComposeViewModel) {
    val identities by model.identities.collectAsStateWithLifecycle()
    val sender = model.sender ?: return
    var open by remember { mutableStateOf(false) }
    val choice = identities.size > 1
    val label = stringResource(R.string.change_sender)
    Box(Modifier.testTag("sender").then(if (choice) Modifier.clickable(onClickLabel = label) { open = true } else Modifier)) {
        FieldRow(
            stringResource(R.string.from_label),
            end = { if (choice) Icon(painterResource(R.drawable.ic_expand), contentDescription = null, Modifier.padding(12.dp), tint = clearColors.body) },
        ) { Text(sender.address, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        ClearMenu(open, { open = false }) {
            for (identity in identities) {
                DropdownMenuItem({ IdentityText(identity) }, { open = false; model.changeSender(identity) })
            }
        }
    }
}

@Composable
private fun IdentityText(identity: IdentityEntity) = Column(Modifier.padding(vertical = 4.dp)) {
    if (identity.name.isNotBlank()) Text(identity.name)
    Text(identity.address, color = if (identity.name.isBlank()) clearColors.heading else clearColors.body)
}

@Composable
private fun RecipientLines(model: ComposeViewModel, first: FocusRequester) {
    val context = LocalContext.current
    val hidden = listOf(RecipientKind.CC, RecipientKind.BCC).all { model.recipients(it).run { people.isEmpty() && input.isEmpty() } }
    var all by rememberSaveable { mutableStateOf(!hidden) }
    val declined by model.contactsDeclined.collectAsStateWithLifecycle()
    var allowed by remember { mutableStateOf(mayReadContacts(context)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = it
        if (it) model.searchAgain() else model.declineContacts()
    }
    for (kind in RecipientKind.entries) {
        if (kind != RecipientKind.TO && !all) continue
        val recipients = model.recipients(kind)
        val label = stringResource(
            when (kind) {
                RecipientKind.TO -> R.string.to_label
                RecipientKind.CC -> R.string.cc_label
                RecipientKind.BCC -> R.string.bcc_label
            },
        )
        RecipientField(
            label, recipients,
            // While someone types, an unfinished address is no mistake.
            isError = recipients.input.isNotBlank() && model.active != kind,
            onType = { model.type(kind, it) }, onFinish = { model.finish(kind) }, onRemove = { model.remove(kind, it) },
            modifier = if (kind == RecipientKind.TO) Modifier.focusRequester(first) else Modifier,
            end = {
                if (kind == RecipientKind.TO && !all) {
                    IconButton({ all = true }) { Icon(painterResource(R.drawable.ic_expand), stringResource(R.string.show_cc), tint = clearColors.body) }
                }
            },
        )
        if (model.active == kind && recipients.input.trim().length > 1) {
            SuggestionList(
                model.suggestions, { model.choose(kind, it) },
                onContacts = if (allowed || declined) null else ({ permission.launch(Manifest.permission.READ_CONTACTS) }),
            )
        }
    }
}

@Composable
private fun SubjectLine(subject: TextFieldState) {
    val label = stringResource(R.string.subject_label)
    FieldRow(label) {
        BasicTextField(
            subject, Modifier.fillMaxWidth().testTag("subject").semantics { contentDescription = label },
            inputTransformation = InputTransformation.maxLengthTrim(SUBJECT_LENGTH),
            textStyle = LocalTextStyle.current.merge(MaterialTheme.typography.bodyLarge)
                .copy(color = clearColors.heading, textDirection = TextDirection.Content),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
            lineLimits = TextFieldLineLimits.SingleLine,
            cursorBrush = SolidColor(clearColors.mark),
            decorator = { field -> Box(Modifier.heightIn(min = 48.dp), Alignment.CenterStart) { field() } },
        )
    }
}

@Composable
private fun TextArea(text: TextFieldState, modifier: Modifier) {
    val label = stringResource(R.string.text_label)
    BasicTextField(
        text, modifier.fillMaxWidth().testTag("text").semantics { contentDescription = label },
        inputTransformation = InputTransformation.maxLengthTrim(TEXT_LENGTH),
        textStyle = LocalTextStyle.current.merge(MaterialTheme.typography.bodyLarge)
            .copy(color = clearColors.heading, textDirection = TextDirection.Content),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        cursorBrush = SolidColor(clearColors.mark),
        decorator = { field ->
            Box(Modifier.fillMaxWidth().padding(16.dp)) {
                if (text.text.isEmpty()) Text(stringResource(R.string.write_text), color = clearColors.body)
                field()
            }
        },
    )
}
