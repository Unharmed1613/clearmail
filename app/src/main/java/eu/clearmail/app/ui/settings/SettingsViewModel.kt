package eu.clearmail.app.ui.settings

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.clearmail.app.Graph
import eu.clearmail.app.ai.AiProvider
import eu.clearmail.app.data.AccountEntity
import eu.clearmail.app.data.SwipeAction
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.ServerConfig
import eu.clearmail.app.ui.setup.Direction
import eu.clearmail.app.ui.setup.ServerFields
import eu.clearmail.app.ui.setup.withoutLineBreaks
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SettingsState(
    val accounts: List<AccountEntity>, val separateInboxes: Boolean, val undoSeconds: Int, val swipeRight: SwipeAction, val swipeLeft: SwipeAction,
)

class SettingsViewModel(private val graph: Graph) : ViewModel() {
    val state: StateFlow<SettingsState?> = combine(
        graph.db.accounts().observeAll(), graph.settings.separateInboxes, graph.settings.undoSeconds, graph.settings.swipeRight, graph.settings.swipeLeft,
        ::SettingsState,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** So many senders whose images are always shown. */
    val imageSenders: StateFlow<Int> = graph.db.imageSenders().observeAll().map { it.size }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    /** Null: no AI is set up. */
    val ai: StateFlow<AiProvider?> = graph.aiSettings.choice.map { it?.provider }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setSeparateInboxes(on: Boolean) {
        viewModelScope.launch { graph.settings.setSeparateInboxes(on) }
    }

    fun setSwipeRight(action: SwipeAction) {
        viewModelScope.launch { graph.settings.setSwipeRight(action) }
    }

    fun setSwipeLeft(action: SwipeAction) {
        viewModelScope.launch { graph.settings.setSwipeLeft(action) }
    }

    fun setUndoSeconds(seconds: Int) {
        viewModelScope.launch { graph.settings.setUndoSeconds(seconds) }
    }
}

const val SIGNATURE_LENGTH = 2_000

enum class AccountPart { NONE, DELIVERY, PASSWORD, SERVERS, SIGNATURE }

sealed interface AccountError {
    data object PasswordMissing : AccountError
    class Failed(val problem: MailProblem, val outgoing: Boolean, val serverText: String?) : AccountError
}

data class AccountState(
    val account: AccountEntity,
    /** The part whose fields are open. */
    val open: AccountPart,
    val incoming: ServerFields,
    val outgoing: ServerFields,
    val showServerErrors: Boolean = false,
    val checking: Boolean = false,
    val error: AccountError? = null,
    val removed: Boolean = false,
) {
    override fun toString() = "AccountState"
}

/** Nothing is stored before the servers have accepted it. */
class AccountViewModel(private val graph: Graph, private val accountId: Long) : ViewModel() {
    private val current = MutableStateFlow<AccountState?>(null)
    val state: StateFlow<AccountState?> = current
    val password = TextFieldState()
    val signature = TextFieldState()

    /** Null until it is read, and when the account is gone. */
    val delivery: StateFlow<Delivery?> = deliveries(graph).map { all -> all.find { it.accountId == accountId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** [then] runs when it is stored. */
    fun setPush(on: Boolean, then: () -> Unit) {
        viewModelScope.launch {
            graph.db.accounts().setPush(accountId, on)
            then()
        }
    }

    init {
        viewModelScope.launch {
            val account = graph.db.accounts().get(accountId) ?: return@launch
            // Who comes here because of a rejected sign-in wants to enter a new password.
            current.value = show(account, if (account.problem == MailProblem.SIGN_IN) AccountPart.PASSWORD else AccountPart.NONE)
        }
    }

    private fun show(account: AccountEntity, open: AccountPart) = AccountState(
        account, open, ServerFields(Direction.INCOMING, account.incoming), ServerFields(Direction.OUTGOING, account.outgoing),
    )

    /** Counts for new messages. Drafts keep what stands in them. */
    fun saveSignature() {
        val text = signature.text.toString().trimEnd()
        viewModelScope.launch {
            graph.db.accounts().setSignature(accountId, text)
            graph.db.accounts().get(accountId)?.let { current.value = show(it, AccountPart.NONE) }
        }
    }

    fun open(part: AccountPart) {
        password.clearText()
        signature.setTextAndPlaceCursorAtEnd(current.value?.account?.signature.orEmpty())
        current.update { it?.let { state -> show(state.account, if (state.open == part) AccountPart.NONE else part) } }
    }

    fun setServer(fields: ServerFields) = current.update {
        if (fields.direction == Direction.INCOMING) it?.copy(incoming = fields) else it?.copy(outgoing = fields)
    }

    fun savePassword() {
        val state = current.value ?: return
        val secret = password.text.withoutLineBreaks()
        if (secret.isEmpty()) return
        check(state, state.account.incoming, state.account.outgoing, secret) { graph.engine.changePassword(accountId, secret) }
    }

    fun saveServers() {
        val state = current.value ?: return
        if (!state.incoming.valid || !state.outgoing.valid) {
            current.value = state.copy(showServerErrors = true)
            return
        }
        val incoming = state.incoming.toConfig()
        val outgoing = state.outgoing.toConfig()
        viewModelScope.launch {
            val typed = password.text.withoutLineBreaks().ifEmpty { null }
            val secret = typed ?: graph.credentials.get(accountId)
            if (secret == null) {
                current.value = state.copy(error = AccountError.PasswordMissing)
            } else {
                check(state, incoming, outgoing, secret) { graph.engine.changeServers(accountId, incoming, outgoing, typed) }
            }
        }
    }

    private fun check(state: AccountState, incoming: ServerConfig, outgoing: ServerConfig, secret: String, save: suspend () -> Unit) {
        if (state.checking) return
        current.value = state.copy(checking = true, showServerErrors = false, error = null)
        viewModelScope.launch {
            val result = graph.check.check(incoming, outgoing, secret)
            if (result.problem != null) {
                val error = AccountError.Failed(result.problem, result.outgoing, result.serverText)
                current.update { it?.copy(checking = false, error = error) }
                return@launch
            }
            save()
            password.clearText()
            val account = graph.db.accounts().get(accountId) ?: return@launch
            current.value = show(account, AccountPart.NONE)
            graph.scope.launch { graph.engine.refreshInbox(accountId) }
        }
    }

    fun remove() {
        viewModelScope.launch {
            // Goes on when the screen closes, so that nothing is left half removed.
            graph.scope.launch { graph.engine.removeAccount(accountId) }.join()
            current.update { it?.copy(removed = true) }
        }
    }
}
