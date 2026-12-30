package eu.clearmail.app.mail

import eu.clearmail.app.data.MessageDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How far the one request to the sender's server has come. */
enum class DirectWay { ASKING, DONE, REFUSED }

/** The requests go on when the message is closed, so what comes of them is kept for as long as the app runs. */
class Unsubscribing(private val messages: MessageDao, private val client: UnsubscribeClient, private val scope: CoroutineScope) {
    private val ways = MutableStateFlow<Map<Long, DirectWay>>(emptyMap())
    private val refusals = Channel<Unit>(Channel.CONFLATED)

    /** To be reported wherever the user is by then. */
    val refused: Flow<Unit> = refusals.receiveAsFlow()

    /** Null: not asked yet. */
    fun of(messageId: Long): Flow<DirectWay?> = ways.map { it[messageId] }.distinctUntilChanged()

    /** Only once for each message. */
    fun end(messageId: Long, way: Unsubscribe.Direct) {
        if (messageId in ways.getAndUpdate { if (messageId in it) it else it + (messageId to DirectWay.ASKING) }) return
        scope.launch {
            val confirmed = client.end(way)
            if (confirmed) messages.setUnsubscribed(messageId, System.currentTimeMillis())
            ways.update { it + (messageId to if (confirmed) DirectWay.DONE else DirectWay.REFUSED) }
            if (!confirmed) refusals.trySend(Unit)
        }
    }
}
