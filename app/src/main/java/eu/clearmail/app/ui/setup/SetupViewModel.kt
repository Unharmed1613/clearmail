package eu.clearmail.app.ui.setup

import android.database.sqlite.SQLiteConstraintException
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.clearmail.app.Graph
import eu.clearmail.app.mail.Account
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.setup.Lookup
import eu.clearmail.app.setup.SetupHint
import eu.clearmail.app.setup.domainOf
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [DELIVERY]: the account is there already, and the user only says when to learn of new messages. */
enum class SetupStep { ADDRESS, PASSWORD, MANUAL, CHECKING, DELIVERY }

sealed interface SetupError {
    data object NotAnAddress : SetupError
    data object AlreadyThere : SetupError
    data object NeedsOAuth : SetupError
    class Failed(val problem: MailProblem, val outgoing: Boolean, val serverText: String?) : SetupError
}

data class SetupState(
    val step: SetupStep = SetupStep.ADDRESS,
    val email: String = "",
    /** What recipients see beside the address. May stay empty. */
    val name: String = "",
    val incoming: ServerFields = ServerFields(Direction.INCOMING),
    val outgoing: ServerFields = ServerFields(Direction.OUTGOING),
    val hint: SetupHint? = null,
    /** The servers were found, so the user need not enter them. */
    val found: Boolean = false,
    val searching: Boolean = false,
    val showServerErrors: Boolean = false,
    val error: SetupError? = null,
    /** Of the new account, from [SetupStep.DELIVERY] on. */
    val accountId: Long = 0,
    val push: Boolean = false,
    val done: Boolean = false,
) {
    override fun toString() = "SetupState($step)"
}

private const val STEP = "step"
private const val EMAIL = "email"
private const val NAME = "name"
private const val INCOMING = "incoming"
private const val OUTGOING = "outgoing"
private const val HINT = "hint"
private const val FOUND = "found"
private const val ACCOUNT = "account"
private const val PUSH = "push"

class SetupViewModel(private val graph: Graph, private val saved: SavedStateHandle) : ViewModel() {
    private val current = MutableStateFlow(restore())
    val state: StateFlow<SetupState> = current

    /** Only here, so that it never gets into the saved state. */
    val password = TextFieldState()
    private var work: Job? = null

    private fun restore() = SetupState(
        step = saved.get<String>(STEP)?.let(SetupStep::valueOf) ?: SetupStep.ADDRESS,
        email = saved[EMAIL] ?: "",
        name = saved[NAME] ?: "",
        incoming = saved.get<ArrayList<String>>(INCOMING)?.let { ServerFields.restore(Direction.INCOMING, it) }
            ?: ServerFields(Direction.INCOMING),
        outgoing = saved.get<ArrayList<String>>(OUTGOING)?.let { ServerFields.restore(Direction.OUTGOING, it) }
            ?: ServerFields(Direction.OUTGOING),
        hint = saved.get<String>(HINT)?.let(SetupHint::valueOf),
        found = saved[FOUND] ?: false,
        accountId = saved[ACCOUNT] ?: 0,
        push = saved[PUSH] ?: false,
    )

    /** All of it also goes into the saved state. */
    private fun set(state: SetupState) {
        current.value = state
        // A check does not survive the end of the app; the user is then asked for the password again.
        saved[STEP] = (if (state.step == SetupStep.CHECKING) SetupStep.PASSWORD else state.step).name
        saved[EMAIL] = state.email
        saved[NAME] = state.name
        saved[INCOMING] = state.incoming.save()
        saved[OUTGOING] = state.outgoing.save()
        saved[HINT] = state.hint?.name
        saved[FOUND] = state.found
        saved[ACCOUNT] = state.accountId
        saved[PUSH] = state.push
    }

    fun setEmail(value: String) {
        password.clearText()
        set(current.value.copy(email = value, error = null))
    }

    fun setName(value: String) = set(current.value.copy(name = value))

    fun setServer(fields: ServerFields) = set(
        if (fields.direction == Direction.INCOMING) current.value.copy(incoming = fields) else current.value.copy(outgoing = fields),
    )

    fun next() {
        val state = current.value
        when (state.step) {
            SetupStep.ADDRESS -> if (!state.searching) search()
            SetupStep.PASSWORD -> if (password.text.isNotEmpty()) check()
            SetupStep.MANUAL -> when {
                !state.incoming.valid || !state.outgoing.valid -> set(state.copy(showServerErrors = true))
                password.text.isEmpty() -> set(state.copy(step = SetupStep.PASSWORD, showServerErrors = false, error = null))
                else -> check()
            }
            SetupStep.CHECKING, SetupStep.DELIVERY -> Unit
        }
    }

    fun enterServers() = set(current.value.copy(step = SetupStep.MANUAL, error = null))

    /** False: there is no step before this one. */
    fun back(): Boolean {
        work?.cancel()
        val state = current.value
        val before = when (state.step) {
            SetupStep.ADDRESS, SetupStep.DELIVERY -> return false
            SetupStep.PASSWORD -> if (state.found) SetupStep.ADDRESS else SetupStep.MANUAL
            SetupStep.MANUAL -> if (state.found) SetupStep.PASSWORD else SetupStep.ADDRESS
            SetupStep.CHECKING -> SetupStep.PASSWORD
        }
        set(state.copy(step = before, searching = false, error = null))
        return true
    }

    fun choose(push: Boolean) = set(current.value.copy(push = push))

    /** Stores the choice. [then] runs when it is stored. */
    fun store(push: Boolean, then: () -> Unit) {
        choose(push)
        viewModelScope.launch {
            graph.db.accounts().setPush(current.value.accountId, push)
            then()
        }
    }

    fun finish() = set(current.value.copy(done = true))

    private fun search() {
        val email = current.value.email.trim()
        if (domainOf(email) == null) return set(current.value.copy(error = SetupError.NotAnAddress))
        set(current.value.copy(email = email, searching = true, error = null))
        work = viewModelScope.launch {
            if (graph.db.accounts().count(email) > 0) {
                return@launch set(current.value.copy(searching = false, error = SetupError.AlreadyThere))
            }
            val answer = graph.lookup(email)
            ensureActive()
            // The address may have been changed while the answer was on its way.
            if (current.value.email != email) return@launch set(current.value.copy(searching = false))
            val state = current.value.copy(searching = false, showServerErrors = false)
            set(
                when (answer) {
                    is Lookup.Found -> state.copy(
                        step = SetupStep.PASSWORD, found = true, hint = answer.hint,
                        incoming = ServerFields(Direction.INCOMING, answer.incoming),
                        outgoing = ServerFields(Direction.OUTGOING, answer.outgoing),
                    )
                    Lookup.NeedsOAuth -> state.copy(error = SetupError.NeedsOAuth)
                    Lookup.Unknown -> state.copy(
                        step = SetupStep.MANUAL, found = false, hint = null,
                        incoming = ServerFields(Direction.INCOMING, username = email),
                        outgoing = ServerFields(Direction.OUTGOING, username = email),
                    )
                },
            )
        }
    }

    private fun check() {
        val state = current.value
        val secret = password.text.withoutLineBreaks()
        set(state.copy(step = SetupStep.CHECKING, showServerErrors = false, error = null))
        work = viewModelScope.launch {
            val incoming = state.incoming.toConfig()
            val outgoing = state.outgoing.toConfig()
            val result = graph.check.check(incoming, outgoing, secret)
            ensureActive()
            if (result.problem != null) {
                return@launch set(
                    state.copy(
                        step = if (result.outgoing) SetupStep.MANUAL else SetupStep.PASSWORD,
                        error = SetupError.Failed(result.problem, result.outgoing, result.serverText),
                    ),
                )
            }
            // From here on going back no longer stops it.
            withContext(NonCancellable) {
                try {
                    val id = graph.engine.addAccount(Account(email = state.email, incoming = incoming, outgoing = outgoing), secret, state.name)
                    password.clearText()
                    set(current.value.copy(step = SetupStep.DELIVERY, accountId = id))
                } catch (_: SQLiteConstraintException) {
                    set(state.copy(step = SetupStep.ADDRESS, error = SetupError.AlreadyThere))
                }
            }
        }
    }
}
