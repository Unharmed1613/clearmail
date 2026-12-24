package eu.clearmail.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.clearmail.app.Graph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class NotificationsState(val accounts: List<Delivery>, val checks: List<NoticeCheck>, val blocked: Set<Long>, val backgroundAt: Long?)

class NotificationsViewModel(private val graph: Graph) : ViewModel() {
    /** Android does not tell when its settings change. */
    private val looks = MutableStateFlow(0)

    val state: StateFlow<NotificationsState?> = combine(deliveries(graph), graph.settings.backgroundFetchAt, looks) { accounts, at, _ ->
        val status = graph.board.status()
        val withPush = accounts.filter { it.push }
        val states = withPush.mapNotNull { account -> account.pushState?.let { account.accountId to it } }.toMap()
        val checks = checksOf(status, graph.limits.backgroundRestricted, graph.limits.batteryExempt, withPush.map { it.accountId }.toSet(), states)
        NotificationsState(accounts, checks, status.blockedAccounts, at)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun lookAgain() = looks.update { it + 1 }

    fun reconnect() {
        viewModelScope.launch {
            graph.startPush()
            graph.push.retryNow()
        }
    }

    suspend fun asked() = graph.settings.noticesAsked.first()

    fun nowAsked() {
        viewModelScope.launch { graph.settings.setNoticesAsked() }
    }

    /** False: Android does not show it, and [state] says why. */
    fun sendTest(): Boolean = graph.board.showTest().also { lookAgain() }
}
