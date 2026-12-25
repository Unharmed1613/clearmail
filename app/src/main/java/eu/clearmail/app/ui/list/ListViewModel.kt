package eu.clearmail.app.ui.list

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.clearmail.app.Graph
import eu.clearmail.app.data.AccountEntity
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.FolderRow
import eu.clearmail.app.data.OutgoingRow
import eu.clearmail.app.data.OutgoingState
import eu.clearmail.app.data.SwipeAction
import eu.clearmail.app.sync.MoveKind
import eu.clearmail.app.ui.outbox.draftsWithoutFolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface Place {
    data object SharedInbox : Place
    data class InFolder(val folderId: Long) : Place
}

data class ListState(
    val place: Place,
    val accounts: List<AccountEntity>,
    val folders: List<FolderRow>,
    val separateInboxes: Boolean,
    val conversations: List<ConversationRow>,
    val running: Set<Long>,
    val online: Boolean,
    /** All that is on its way. */
    val outbox: List<OutgoingRow>,
    val allDrafts: List<OutgoingRow>,
    val swipeRight: SwipeAction,
    val swipeLeft: SwipeAction,
) {
    val hasSharedInbox get() = accounts.size > 1 && !separateInboxes
    /** Of a row in this list. */
    fun kindFor(row: ConversationRow) = folders.find { it.id == row.newest.folderId }?.kind ?: FolderKind.INBOX
    val kinds: Map<Long, Set<FolderKind>> = folders.groupBy({ it.accountId }, { it.kind }).mapValues { it.value.toSet() }
    val folder get() = (place as? Place.InFolder)?.let { place -> folders.find { it.id == place.folderId } }

    /** The folders whose messages are in the list. */
    val shownFolders get() = folder?.let(::listOf) ?: folders.filter { it.kind == FolderKind.INBOX }
    val fetching get() = if (folder == null) running.isNotEmpty() else folder?.accountId in running

    /** Everything shown has been fetched at least once, so an empty list means that there are no messages. */
    val fetched get() = shownFolders.isNotEmpty() && shownFolders.size >= (if (folder == null) accounts.size else 1) &&
        shownFolders.all { it.fetchedAt != null }
    /** Of the folder shown. They stand above the messages. */
    val drafts get() = folder?.takeIf { it.kind == FolderKind.DRAFTS }?.let { folder -> allDrafts.filter { it.accountId == folder.accountId } }.orEmpty()
    val homelessDrafts get() = draftsWithoutFolder(allDrafts, folders)
    val notSent get() = outbox.count { it.state == OutgoingState.FAILED || it.state == OutgoingState.UNCLEAR }
    val hasOlder get() = shownFolders.any { it.fetchedAt != null && !it.complete }

    override fun toString() = "ListState(${conversations.size} conversations)"
}

private const val FOLDER = "folder"
private const val SELECTED = "selected"
private const val STALE_AFTER = 5 * 60 * 1000L

private class Base(val place: Place, val accounts: List<AccountEntity>, val folders: List<FolderRow>, val choices: Choices)

private class Choices(val separateInboxes: Boolean, val swipeRight: SwipeAction, val swipeLeft: SwipeAction)

@OptIn(ExperimentalCoroutinesApi::class)
class ListViewModel(private val graph: Graph, private val saved: SavedStateHandle) : ViewModel() {
    private val base: Flow<Base> = combine(
        saved.getStateFlow<Long?>(FOLDER, null),
        graph.db.accounts().observeAll(),
        graph.db.folders().withUnread(),
        combine(graph.settings.separateInboxes, graph.settings.swipeRight, graph.settings.swipeLeft, ::Choices),
    ) { wanted, accounts, folders, choices -> Base(placeFor(wanted, accounts, folders, choices.separateInboxes), accounts, folders, choices) }

    private val conversations = base.map { base -> base.place to base.folders.find { it.id == (base.place as? Place.InFolder)?.folderId }?.kind }
        .distinctUntilChanged().flatMapLatest { (place, kind) ->
            val messages = graph.db.messages()
            val folder = (place as? Place.InFolder)?.folderId
            val rows = if (folder == null) messages.sharedInbox() else messages.inFolder(folder)
            val conversations = if (kind == FolderKind.SENT || kind == FolderKind.DRAFTS) {
                rows.map { it.map(::single) }
            } else {
                val sizes = messages.conversationSizes(folder).map { sizes -> sizes.associate { it.conversationId to it.size } }.distinctUntilChanged()
                combine(rows, sizes, ::conversationsOf)
            }
            conversations.map { place to it }
        }.flowOn(Dispatchers.Default)

    /** Null until the first messages are read from the phone. */
    val state: StateFlow<ListState?> = combine(
        base, conversations, graph.engine.running, graph.online.onStart { emit(true) },
        combine(graph.db.outgoing().waiting(), graph.db.outgoing().allDrafts(), ::Pair),
    ) { base, (place, rows), running, online, (outbox, drafts) ->
        // Messages of the folder before are not shown under the name of the new one.
        ListState(
            place, base.accounts, base.folders, base.choices.separateInboxes, rows, running, online, outbox, drafts,
            base.choices.swipeRight, base.choices.swipeLeft,
        ).takeIf { place == base.place }
    }.onEach { if (it != null) forgetMissing(it.conversations) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val selectedKeys = saved.getStateFlow(SELECTED, LongArray(0))

    /** The keys of the selected rows. */
    val selected: StateFlow<Set<Long>> = selectedKeys.map { it.toSet() }.stateIn(viewModelScope, SharingStarted.Eagerly, selectedKeys.value.toSet())

    private fun select(keys: Collection<Long>) {
        saved[SELECTED] = keys.toLongArray()
    }

    fun toggle(key: Long) = selectedKeys.value.toSet().let { select(if (key in it) it - key else it + key) }

    /** What is loaded, not the older messages on the server. */
    fun selectAll() = select(state.value?.conversations.orEmpty().map { it.key })

    fun clearSelection() = select(emptyList())

    /** A row that comes back later must not be selected without the user seeing it. */
    private fun forgetMissing(rows: List<ConversationRow>) {
        val keys = selectedKeys.value
        if (keys.isEmpty()) return
        val there = rows.mapTo(HashSet()) { it.key }
        if (keys.any { it !in there }) select(keys.filter { it in there })
    }

    /** [rows]: as the user saw them. */
    fun actOn(rows: List<ConversationRow>, action: RowAction) {
        if (action != RowAction.Move(MoveKind.FOREVER)) clearSelection()
        viewModelScope.launch { act(action, rows.flatMapTo(HashSet()) { it.messageIds }) }
    }

    /** [rows]: as the user saw them. */
    fun moveTo(rows: List<ConversationRow>, folderId: Long) {
        clearSelection()
        graph.scope.launch {
            graph.moves.moveTo(rows.flatMapTo(HashSet()) { it.messageIds }, folderId)
            graph.engine.sendSoon()
        }
    }

    /** The user knows that the server cannot do it. */
    fun withoutPush(accountId: Long) {
        viewModelScope.launch { graph.db.accounts().setPush(accountId, false) }
    }

    private var lastAttempt = 0L

    private fun placeFor(wanted: Long?, accounts: List<AccountEntity>, folders: List<FolderRow>, separate: Boolean): Place {
        if (wanted != null && folders.any { it.id == wanted }) return Place.InFolder(wanted)
        if (!separate) return Place.SharedInbox
        val first = accounts.firstOrNull()?.id
        return folders.find { it.accountId == first && it.kind == FolderKind.INBOX }?.let { Place.InFolder(it.id) } ?: Place.SharedInbox
    }

    /** The app has come to the front. */
    fun opened() {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            if (now - lastAttempt in 0..STALE_AFTER) return@launch
            val accounts = graph.db.accounts().all()
            val inboxes = accounts.map { account -> graph.db.folders().ofAccount(account.id).find { it.kind == FolderKind.INBOX } }
            if (inboxes.any { now - (it?.fetchedAt ?: 0) !in 0..STALE_AFTER }) {
                lastAttempt = now
                graph.engine.refreshInboxes()
            }
        }
    }

    fun open(place: Place) {
        clearSelection()
        saved[FOLDER] = (place as? Place.InFolder)?.folderId
        if (place is Place.InFolder) viewModelScope.launch { graph.engine.refreshFolder(place.folderId) } else opened()
    }

    fun refresh() {
        val folder = state.value?.folder
        lastAttempt = System.currentTimeMillis()
        viewModelScope.launch {
            if (folder == null || folder.kind == FolderKind.INBOX) graph.engine.refreshInboxes() else graph.engine.refreshFolder(folder.id)
        }
    }

    private val asked = MutableStateFlow<Set<Long>?>(null)

    /** Messages the user must confirm to delete for good. */
    val deleting: StateFlow<Set<Long>?> = asked

    /** Returns whether the messages leave the list. Goes on when the screen closes. */
    suspend fun act(action: RowAction, messageIds: Set<Long>): Boolean = when (action) {
        RowAction.Move(MoveKind.FOREVER) -> {
            asked.value = messageIds
            true
        }
        is RowAction.Move -> graph.scope.async { move(messageIds, action.kind).isEmpty() }.await()
        is RowAction.Flag -> {
            graph.scope.launch {
                graph.engine.setFlag(messageIds, action.flag, action.value)
                graph.engine.sendSoon()
            }
            false
        }
    }

    private suspend fun move(messageIds: Set<Long>, kind: MoveKind) = graph.moves.move(messageIds, kind).also { graph.engine.sendSoon() }

    fun answerDeleting(yes: Boolean) {
        val ids = asked.value ?: return
        if (!yes) {
            asked.value = null
            return
        }
        graph.scope.launch {
            move(ids, MoveKind.FOREVER)
            asked.compareAndSet(ids, null)
        }
    }

    private val drafts = Channel<Long?>(Channel.BUFFERED)

    /** Drafts to open; null: the text of the draft could not be loaded. */
    val draftsToOpen: Flow<Long?> = drafts.receiveAsFlow()
    private var opening = false

    /** From the account whose folder is open. */
    fun write() = openDraft { graph.draftMaker.new(state.value?.folder?.accountId) }

    fun openServerDraft(messageId: Long) = openDraft { graph.draftMaker.fromServer(messageId) }

    private fun openDraft(find: suspend () -> Long?) {
        if (opening) return
        opening = true
        viewModelScope.launch {
            try {
                drafts.send(find())
            } finally {
                opening = false
            }
        }
    }

    fun loadOlder() {
        val folders = state.value?.shownFolders.orEmpty().filter { !it.complete }
        for (folder in folders) viewModelScope.launch { graph.engine.loadOlder(folder.id) }
    }
}
