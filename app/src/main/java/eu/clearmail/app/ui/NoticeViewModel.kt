package eu.clearmail.app.ui

import android.content.ContentResolver
import android.content.Intent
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
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** What a screen reports after it has closed, and what other apps hand over. It outlives the turning of the phone. */
class NoticeViewModel(private val graph: Graph, private val text: (Int) -> String) : ViewModel() {
    val host = SnackbarHostState()
    private val draftsToOpen = Channel<Long>(Channel.BUFFERED)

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

    fun show(@StringRes id: Int) {
        host.currentSnackbarData?.dismiss()
        viewModelScope.launch { host.showSnackbar(text(id)) }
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
