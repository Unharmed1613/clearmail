package eu.clearmail.app.ui.outbox

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import eu.clearmail.app.Graph
import eu.clearmail.app.R
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.FolderRow
import eu.clearmail.app.data.OutgoingRow
import eu.clearmail.app.data.OutgoingState
import eu.clearmail.app.data.SendProblem
import eu.clearmail.app.ui.ScreenFrame
import eu.clearmail.app.ui.recipientNames
import eu.clearmail.app.ui.sendProblemText
import eu.clearmail.app.ui.settings.SectionTitle
import eu.clearmail.app.ui.theme.clearColors
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val SERVER_TEXT_LENGTH = 200

/** Drafts of accounts without a folder for them, which would otherwise be nowhere. */
fun draftsWithoutFolder(drafts: List<OutgoingRow>, folders: List<FolderRow>): List<OutgoingRow> {
    val accounts = folders.filter { it.kind == FolderKind.DRAFTS }.map { it.accountId }.toSet()
    return drafts.filter { it.accountId !in accounts }
}

class OutboxState(val waiting: List<OutgoingRow>, val drafts: List<OutgoingRow>)

class OutboxViewModel(private val graph: Graph) : ViewModel() {
    val state: StateFlow<OutboxState?> = combine(
        graph.db.outgoing().waiting(), graph.db.outgoing().allDrafts(), graph.db.folders().withUnread(),
    ) { waiting, drafts, folders -> OutboxState(waiting, draftsWithoutFolder(drafts, folders)) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val editable = Channel<Long?>(Channel.BUFFERED)

    /** A draft again; null: too late. */
    val edits = editable.receiveAsFlow()

    fun edit(id: Long) {
        viewModelScope.launch { editable.send(id.takeIf { graph.outbox.undo(id) }) }
    }

    fun retry(id: Long) = inBackground { graph.outbox.retry(id) }
    fun sendAgain(id: Long) = inBackground { graph.outbox.resolve(id, sendAgain = true) }
    fun markSent(id: Long) = inBackground { graph.outbox.resolve(id, sendAgain = false) }
    fun removeWithoutCopy(id: Long) = inBackground { graph.outbox.removeWithoutCopy(id) }

    private fun inBackground(block: suspend () -> Unit) {
        graph.scope.launch { block() }
    }
}

@Composable
fun OutboxScreen(
    graph: Graph, snackbar: SnackbarHostState, onBack: () -> Unit, onEdit: (Long) -> Unit, onChangePassword: (Long) -> Unit, onTooLate: () -> Unit,
) {
    val model = viewModel { OutboxViewModel(graph) }
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(model) { model.edits.collect { if (it == null) onTooLate() else onEdit(it) } }
    ScreenFrame(stringResource(R.string.outbox), onBack, snackbar) { padding ->
        val shown = state ?: return@ScreenFrame
        LazyColumn(Modifier.fillMaxSize().padding(padding).testTag("outbox")) {
            items(shown.waiting, key = OutgoingRow::id) { row ->
                OutgoingItem(row, model, onChangePassword)
                HorizontalDivider(color = clearColors.soft)
            }
            if (shown.drafts.isNotEmpty()) item(key = "drafts") { SectionTitle(stringResource(R.string.folder_drafts)) }
            items(shown.drafts, key = OutgoingRow::id) { row ->
                Column(Modifier.fillMaxWidth().background(clearColors.raised).clickable { onEdit(row.id) }.padding(16.dp)) { Names(row) }
                HorizontalDivider(color = clearColors.soft)
            }
            if (shown.waiting.isEmpty() && shown.drafts.isEmpty()) {
                item(key = "empty") { Text(stringResource(R.string.outbox_empty), Modifier.padding(24.dp), color = clearColors.body) }
            }
        }
    }
}

@Composable
private fun Names(row: OutgoingRow) {
    Text(
        recipientNames(LocalResources.current, row.toList), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
    Text(
        row.subject.ifBlank { stringResource(R.string.no_subject) }, style = MaterialTheme.typography.bodyMedium,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OutgoingItem(row: OutgoingRow, model: OutboxViewModel, onChangePassword: (Long) -> Unit) =
    Column(Modifier.fillMaxWidth().background(clearColors.raised).padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
        Names(row)
        val failed = row.state == OutgoingState.FAILED || row.state == OutgoingState.UNCLEAR
        Text(
            sendProblemText(LocalResources.current, row), Modifier.padding(top = 6.dp),
            color = if (failed) clearColors.error else clearColors.body, style = MaterialTheme.typography.bodyMedium,
        )
        if (row.problem == SendProblem.REFUSED && !row.serverText.isNullOrBlank()) {
            Text(row.serverText.take(SERVER_TEXT_LENGTH), color = clearColors.body, style = MaterialTheme.typography.bodySmall)
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            when (row.state) {
                OutgoingState.WAITING -> {
                    Action(R.string.edit) { model.edit(row.id) }
                    Action(R.string.send_now) { model.retry(row.id) }
                }
                OutgoingState.FAILED -> {
                    if (row.problem == SendProblem.SIGN_IN) Action(R.string.change_password) { onChangePassword(row.accountId) }
                    Action(R.string.edit) { model.edit(row.id) }
                    Action(R.string.try_again) { model.retry(row.id) }
                }
                OutgoingState.UNCLEAR -> {
                    Action(R.string.file_as_sent) { model.markSent(row.id) }
                    Action(R.string.send_again) { model.sendAgain(row.id) }
                }
                OutgoingState.FILING -> Action(R.string.remove_without_copy) { model.removeWithoutCopy(row.id) }
                OutgoingState.SENDING, OutgoingState.DRAFT -> Unit
            }
        }
    }

@Composable
private fun Action(text: Int, onClick: () -> Unit) = TextButton(onClick) { Text(stringResource(text)) }
