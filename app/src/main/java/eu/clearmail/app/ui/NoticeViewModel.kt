package eu.clearmail.app.ui

import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.clearmail.app.Graph
import eu.clearmail.app.R
import eu.clearmail.app.data.OutgoingState
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** What a screen reports after it has closed. It outlives the turning of the phone. */
class NoticeViewModel(private val graph: Graph, private val text: (Int) -> String) : ViewModel() {
    val host = SnackbarHostState()
    private val draftsToOpen = Channel<Long>(Channel.BUFFERED)

    /** Messages the user has taken back. */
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
