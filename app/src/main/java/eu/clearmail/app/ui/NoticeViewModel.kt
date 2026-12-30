package eu.clearmail.app.ui

import android.content.ContentResolver
import android.content.Intent
import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.clearmail.app.Graph
import eu.clearmail.app.R
import eu.clearmail.app.compose.attachFiles
import eu.clearmail.app.compose.sharedContent
import eu.clearmail.app.compose.sharedFileCount
import eu.clearmail.app.data.OutgoingState
import eu.clearmail.app.sync.Moved
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val UNDO_MILLIS = 8_000L

/** What a screen reports after it has closed, and what other apps hand over. It outlives the turning of the phone. */
class NoticeViewModel(private val graph: Graph, private val resources: () -> Resources, private val patience: (millis: Long) -> Long) : ViewModel() {
    val host = SnackbarHostState()
    private val draftsToOpen = Channel<Long>(Channel.BUFFERED)

    init {
        // Each move takes the place of the one before.
        viewModelScope.launch { graph.moves.last.collectLatest { if (it != null) offerUndo(it) } }
        viewModelScope.launch { graph.moves.returned.collect { show(resources().getQuantityString(R.plurals.moves_returned, it, it)) } }
        viewModelScope.launch { graph.unsubscribing.refused.collect { show(R.string.not_unsubscribed) } }
    }

    private suspend fun offerUndo(moved: Moved) {
        host.currentSnackbarData?.dismiss()
        val res = resources()
        val done = if (moved.kind != null) {
            movedText(res, moved.kind, moved.from.size)
        } else {
            val folder = moved.folderId?.let { graph.db.folders().get(it) } ?: return graph.moves.forget(moved)
            movedText(res, folderName(res, folder.kind, folder.name), moved.from.size)
        }
        val text = if (moved.left == 0) done else "$done\n${res.getQuantityString(R.plurals.no_suitable_folder, moved.left, moved.left)}"
        val answer = withTimeoutOrNull(patience(UNDO_MILLIS)) {
            host.showSnackbar(text, text(R.string.undo), duration = SnackbarDuration.Indefinite)
        }
        if (answer != SnackbarResult.ActionPerformed) return graph.moves.forget(moved)
        // Not in this coroutine: it ends when there is nothing left to undo.
        graph.scope.launch {
            val all = graph.moves.undo(moved)
            graph.engine.sendSoon()
            if (!all) show(R.string.undo_failed)
        }
    }

    private fun text(@StringRes id: Int) = resources().getString(id)

    /** Another app wanted to share something, but there is no account yet. */
    var accountNeeded by mutableStateOf(false)
        private set

    fun accountAdded() {
        accountNeeded = false
    }

    /** Opens a draft at once and copies the files into it while it is shown. */
    fun share(intent: Intent, resolver: ContentResolver, ownAuthority: String) {
        val content = sharedContent(intent, ownAuthority) ?: return
        val refused = sharedFileCount(intent) - content.files.size
        val maker = graph.draftMaker
        viewModelScope.launch {
            if (graph.db.accounts().all().isEmpty()) {
                accountNeeded = true
                return@launch
            }
            val id = graph.scope.async { maker.new(null, content.to, content.cc, content.bcc, content.subject, content.text) }.await()
            val copying = if (content.files.isEmpty()) null else maker.attachingTo(id, graph.scope) { maker.attachFiles(id, content.files, resolver, ownAuthority) }
            draftsToOpen.send(id)
            if (refused + (copying?.await() ?: 0) > 0) show(R.string.file_not_attached)
        }
    }

    /** Messages the user has taken back, and drafts from [share]. */
    val reopened: Flow<Long> = draftsToOpen.receiveAsFlow()

    /** Conflated, so that a request made before the list is there is not lost. */
    private val inboxWanted = Channel<Unit>(Channel.CONFLATED)

    /** A tile or a notification has asked for the inbox, whatever folder was open. */
    val inbox: Flow<Unit> = inboxWanted.receiveAsFlow()

    fun showInbox() {
        inboxWanted.trySend(Unit)
    }

    fun show(@StringRes id: Int) = show(text(id))

    private fun show(text: String) {
        host.currentSnackbarData?.dismiss()
        viewModelScope.launch { host.showSnackbar(text) }
    }

    /** "Undo" stays as long as it works, also for those who need more time to reach it. */
    fun sent(id: Long) {
        host.currentSnackbarData?.dismiss()
        viewModelScope.launch {
            val row = graph.db.outgoing().get(id)
            val left = (row?.sendAt ?: 0) - System.currentTimeMillis()
            if (row?.state != OutgoingState.WAITING || left <= 0) return@launch show(R.string.sending_message)
            val shown = async {
                host.showSnackbar(text(R.string.sending_message), text(R.string.undo), duration = SnackbarDuration.Indefinite)
            }
            val timer = launch {
                delay(left)
                shown.cancel()
            }
            if (shown.runCatching { await() }.getOrNull() == SnackbarResult.ActionPerformed) {
                if (graph.outbox.undo(id)) draftsToOpen.send(id) else show(R.string.undo_too_late)
            }
            timer.cancel()
        }
    }
}
