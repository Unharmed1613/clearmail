package eu.clearmail.app.ui.conversation

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.clearmail.app.Graph
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.FolderRow
import eu.clearmail.app.data.MessageEntity
import eu.clearmail.app.data.MessageRow
import eu.clearmail.app.mail.MessageFlag
import eu.clearmail.app.sync.MoveKind
import eu.clearmail.app.ui.list.FolderActions
import eu.clearmail.app.ui.list.actionsIn
import eu.clearmail.app.ui.list.targetsFor
import eu.clearmail.app.ui.message.MessageModel
import eu.clearmail.app.ui.message.ORIGINAL
import eu.clearmail.app.ui.message.ORIGINAL_COLORS
import eu.clearmail.app.ui.message.PLAIN
import eu.clearmail.app.ui.message.REMOTE_CONTENT
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

/** [ids]: all copies of the message in its folder. */
class ConversationMail(val row: MessageRow, val kind: FolderKind, val ids: Set<Long>, val own: Boolean) {
    val id get() = row.id
}

class ConversationState(
    /** Oldest first. Empty: not on the phone (any more). */
    val mails: List<ConversationMail>,
    val openId: Long?,
    /** For the messages of the folder the user came from, or for the open one. */
    val actions: FolderActions,
    val from: FolderKind,
    val availableFolders: Set<FolderKind>,
    /** Where the same messages can be moved to. */
    val targets: List<FolderRow>,
) {
    val open get() = mails.find { it.id == openId }

    override fun toString() = "ConversationState(${mails.size} messages)"
}

private const val OPEN = "open"

/** [folderId] null: not opened from the row of a folder but as a single message, which is then the open one. */
@OptIn(ExperimentalCoroutinesApi::class)
class ConversationViewModel(
    private val graph: Graph, private val messageId: Long, private val folderId: Long?, private val saved: SavedStateHandle,
) : ViewModel() {
    private class Deleting(val ids: Set<Long>, val close: Boolean)

    private val openId = saved.getStateFlow<Long?>(OPEN, null)
    private val model = MutableStateFlow<MessageModel?>(null)
    private val closing = Channel<Unit>(Channel.CONFLATED)
    private val asked = MutableStateFlow<Deleting?>(null)

    /** The open message as it was last seen. */
    private var last: MessageRow? = null

    /** What the user has moved from here. Other messages that disappear stay while they are open. */
    private val removed = MutableStateFlow<Set<Long>>(emptySet())

    /** The open message. */
    val message: StateFlow<MessageModel?> = model

    /** There is nothing left to read. */
    val closed: Flow<Unit> = closing.receiveAsFlow()

    /** So many messages the user must confirm to delete for good. */
    val deleting: Flow<Int?> = asked.map { it?.ids?.size }

    private val rows: Flow<List<MessageRow>> = flow {
        // A message from the trash that was found by a search is shown with the others there.
        emit(folderId ?: graph.db.moves().places(listOf(messageId)).firstOrNull()?.shownFolderId)
    }.flatMapLatest { folder ->
        graph.db.messages().observe(messageId).scan<MessageEntity?, Pair<Long?, Boolean>>(null to false) { (last, _), now -> (now?.conversationId ?: last) to true }
            .filter { (_, answered) -> answered }.distinctUntilChanged()
            .flatMapLatest { (conversation, _) -> graph.db.messages().ofConversation(conversation, messageId, folder) }
    }

    /** Null until the phone's storage has answered. */
    val state: StateFlow<ConversationState?> = combine(
        rows, openId,
        // Without what every fetch changes.
        graph.db.folders().withUnread().map { all -> all.map { it.copy(complete = false, fetchedAt = null, unread = 0) } }.distinctUntilChanged(),
        graph.db.identities().observeAll(),
    ) { rows, open, folders, identities ->
        fun kind(folder: Long?) = folders.find { it.id == folder }?.kind ?: FolderKind.OTHER
        val own = identities.mapTo(HashSet()) { it.accountId to it.address.lowercase(Locale.ROOT) }
        val mails = shown(rows, open, ::kind).map { row ->
            val copies = if (row.messageIdHeader == null) emptyList() else rows.filter { it.messageIdHeader == row.messageIdHeader && it.folderId == row.folderId }
            ConversationMail(
                row, kind(row.folderId), copies.mapTo(hashSetOf(row.id)) { it.id }, own = (row.accountId to row.fromAddress?.lowercase(Locale.ROOT)) in own,
            )
        }
        val place = folderId ?: mails.find { it.id == open }?.row?.folderId
        val from = kind(place)
        val account = mails.firstOrNull()?.row?.accountId
        val available = folders.filter { it.accountId == account }.mapTo(HashSet()) { it.kind }
        ConversationState(mails, open, actionsIn(from, available), from, available, targetsFor(folders, setOfNotNull(account), place))
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        // After the phone was turned the model is still there, after the app was closed by Android it is not.
        openId.value?.let(::start)
        viewModelScope.launch {
            state.filterNotNull().collect { state ->
                if (state.openId != openId.value) return@collect
                if (state.mails.isEmpty()) {
                    if (removed.value.isNotEmpty()) closing.send(Unit)
                } else if (state.open == null) {
                    open(next(state.mails))
                }
            }
        }
    }

    /** Each message once, also when it lies in several folders. */
    private fun shown(rows: List<MessageRow>, open: Long?, kind: (Long?) -> FolderKind): List<MessageRow> {
        val order = compareBy<MessageRow>(
            { it.id != (open ?: messageId.takeIf { folderId == null }) }, { it.folderId != folderId }, { kind(it.folderId) != FolderKind.INBOX }, { it.id },
        )
        val all = rows.groupBy { it.messageIdHeader ?: it.id }.values.map { copies -> copies.minWith(order) }.sortedBy { it.receivedAt }
        all.find { it.id == open }?.let {
            last = it
            return all
        }
        val gone = last?.takeIf { it.id == open && it.id !in removed.value } ?: return all
        return (all.filter { it.messageIdHeader == null || it.messageIdHeader != gone.messageIdHeader } + gone).sortedBy { it.receivedAt }
    }

    private fun next(mails: List<ConversationMail>): Long {
        val before = last
        val mail = when {
            before != null -> mails.find { it.row.receivedAt >= before.receivedAt } ?: mails.last()
            folderId == null -> mails.find { it.id == messageId } ?: mails.last()
            else -> mails.find { !it.row.seen } ?: mails.last()
        }
        return mail.id
    }

    /** Closes the one before. */
    fun open(messageId: Long) {
        if (messageId == openId.value) return
        saved[REMOTE_CONTENT] = false
        saved[ORIGINAL] = false
        saved[PLAIN] = false
        saved[ORIGINAL_COLORS] = false
        saved[OPEN] = messageId
        start(messageId)
    }

    private fun start(messageId: Long) {
        model.value?.close()
        val context = viewModelScope.coroutineContext
        model.value = MessageModel(graph, messageId, saved, CoroutineScope(context + SupervisorJob(context.job)))
    }

    /** Those of the folder the user came from; the messages are the ones on the screen. */
    private fun shownIds(): Set<Long> {
        val state = state.value ?: return emptySet()
        val mails = if (folderId == null) listOfNotNull(state.open) else state.mails.filter { it.row.folderId == folderId }
        return mails.flatMapTo(HashSet()) { it.ids }
    }

    fun moveAll(kind: MoveKind) = move(Deleting(shownIds(), close = true), kind)

    fun moveAllTo(folderId: Long) = begin(Deleting(shownIds(), close = true)) { graph.moves.moveTo(it, folderId) }

    fun move(messageId: Long, kind: MoveKind) {
        val mail = state.value?.mails?.find { it.id == messageId } ?: return
        move(Deleting(mail.ids, close = false), kind)
    }

    private fun move(what: Deleting, kind: MoveKind) {
        if (kind == MoveKind.FOREVER) {
            asked.value = what
            return
        }
        begin(what) { graph.moves.move(it, kind) }
    }

    fun answerDeleting(yes: Boolean) {
        val what = asked.value ?: return
        asked.value = null
        if (yes) begin(what) { graph.moves.move(it, MoveKind.FOREVER) }
    }

    private fun begin(what: Deleting, move: suspend (Set<Long>) -> Unit) {
        removed.update { it + what.ids }
        graph.scope.launch {
            move(what.ids)
            graph.engine.sendSoon()
        }
        if (what.close) closing.trySend(Unit)
    }

    fun markUnread() {
        val ids = shownIds()
        graph.scope.launch {
            graph.engine.setFlag(ids, MessageFlag.SEEN, false)
            graph.engine.sendSoon()
        }
        closing.trySend(Unit)
    }
}
