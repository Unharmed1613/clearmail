package eu.clearmail.app.push

import android.os.SystemClock
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.MailDb
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.PushHost
import eu.clearmail.app.mail.ServerConfig
import eu.clearmail.app.mail.WaitEnd
import eu.clearmail.app.sync.SyncEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class PushState { CONNECTING, WAITING, NO_CONNECTION, SIGN_IN }

private const val FIRST_PAUSE = 10_000L
private const val LONGEST_PAUSE = 15 * 60 * 1000L

/** A connection that has lasted this long works, even if it reported nothing. */
private const val LASTING = 5 * 60 * 1000L

/**
 * Keeps a connection for each account with push and fetches when its inbox changes.
 * [network]: another value means that old connections are dead; null: there is no network.
 * [settleMillis]: changes within this time make one fetch, because servers also report what the phone itself has changed.
 */
class Push(
    private val db: MailDb,
    private val engine: SyncEngine,
    private val network: Flow<Long?>,
    private val host: PushHost,
    private val settleMillis: Long = 2_000,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    /** Whatever is different here needs a new connection. */
    private data class Wanted(val id: Long, val server: ServerConfig, val rejected: Boolean)

    private val one = Mutex()
    private val retries = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val current = MutableStateFlow<Map<Long, PushState>>(emptyMap())

    /** Only accounts with push, and only while [run] runs. */
    val states: StateFlow<Map<Long, PushState>> = current

    private val runs = MutableStateFlow(false)
    val running: StateFlow<Boolean> = runs

    /** Does not wait any longer where the last try failed. */
    fun retryNow() {
        retries.tryEmit(Unit)
    }

    /** Returns when no account uses push any more. */
    suspend fun run() = one.withLock {
        runs.value = true
        try {
            coroutineScope {
                val running = HashMap<Wanted, Job>()
                wanted().takeWhile { it.isNotEmpty() }.collect { wanted ->
                    for (old in running.keys - wanted) {
                        running.remove(old)?.cancelAndJoin()
                        current.update { it - old.id }
                    }
                    for (new in wanted - running.keys) running[new] = launch { keep(new) }
                }
                coroutineContext.cancelChildren()
            }
        } finally {
            current.value = emptyMap()
            runs.value = false
        }
    }

    private fun wanted(): Flow<Set<Wanted>> = db.accounts().observeAll().map { accounts ->
        accounts.filter { it.push && !it.pushRefused }.map { Wanted(it.id, it.incoming, it.problem == MailProblem.SIGN_IN) }.toSet()
    }.distinctUntilChanged()

    private fun show(id: Long, state: PushState) = current.update { it + (id to state) }

    private suspend fun keep(account: Wanted) = coroutineScope {
        val id = account.id
        // The next fetch that goes through ends this.
        if (account.rejected) return@coroutineScope show(id, PushState.SIGN_IN)
        val changes = Channel<Unit>(Channel.CONFLATED)
        launch {
            // In the scope of the engine, so that a new network does not cut a fetch in two.
            var pause = FIRST_PAUSE
            var again: AutoCloseable? = null
            try {
                for (change in changes) {
                    again?.close()
                    again = null
                    engine.scope.launch { awake { engine.refreshAfterChange(id) } }.join()
                    val problem = db.accounts().get(id)?.problem
                    // The server reports a message only once. Without a connection, the next one brings a fetch anyway.
                    if (problem != null && problem != MailProblem.SIGN_IN && current.value[id] == PushState.WAITING) {
                        again = host.startTimer(pause) { changes.trySend(Unit) }
                        pause = (pause * 2).coerceAtMost(LONGEST_PAUSE)
                    } else {
                        pause = FIRST_PAUSE
                    }
                }
            } finally {
                again?.close()
            }
        }
        network.distinctUntilChanged().collectLatest { network ->
            if (network == null) show(id, PushState.NO_CONNECTION) else connect(id, changes)
        }
    }

    private suspend fun connect(id: Long, changes: Channel<Unit>) {
        var pause = FIRST_PAUSE
        while (true) {
            show(id, PushState.CONNECTING)
            var supported = true
            var waitingSince: Long? = null
            val problem = awake { inbox(id) }?.let { inbox ->
                engine.withConnection(id) { server ->
                    while (supported) {
                        val end = server.awaitChange(inbox, host) {
                            // Listen first and fetch then: what arrived before is never reported.
                            show(id, PushState.WAITING)
                            waitingSince = waitingSince ?: clock()
                            changes.trySend(Unit)
                        }
                        // Not before: a server may accept to wait and then hang up at once, each time.
                        pause = FIRST_PAUSE
                        if (end == WaitEnd.NOT_SUPPORTED) supported = false else awake { delay(settleMillis) }
                    }
                }
            } ?: MailProblem.NO_CONNECTION.takeIf { supported }
            if (waitingSince?.let { clock() - it >= LASTING } == true) pause = FIRST_PAUSE
            if (!supported) {
                db.accounts().setPushRefused(id)
                awaitCancellation()
            }
            if (problem == MailProblem.SIGN_IN) {
                show(id, PushState.SIGN_IN)
                db.accounts().observeAll().first { all -> all.none { it.id == id && it.problem == MailProblem.SIGN_IN } }
            }
            show(id, if (problem == MailProblem.SIGN_IN) PushState.SIGN_IN else PushState.NO_CONNECTION)
            wait(pause)
            pause = (pause * 2).coerceAtMost(LONGEST_PAUSE)
        }
    }

    /** Null: it is not known yet, not even after a fetch. */
    private suspend fun inbox(id: Long): String? {
        suspend fun known() = db.folders().ofAccount(id).firstOrNull { it.kind == FolderKind.INBOX }?.serverId
        return known() ?: run {
            engine.refreshInbox(id)
            known()
        }
    }

    /** Not with delay, which stands still while the phone sleeps. */
    private suspend fun wait(millis: Long) = coroutineScope {
        val over = CompletableDeferred<Unit>()
        val retry = launch {
            retries.first()
            over.complete(Unit)
        }
        host.startTimer(millis) { over.complete(Unit) }.use { over.await() }
        retry.cancel()
    }

    private inline fun <T> awake(block: () -> T): T {
        host.stayAwake()
        try {
            return block()
        } finally {
            host.maySleep()
        }
    }
}
