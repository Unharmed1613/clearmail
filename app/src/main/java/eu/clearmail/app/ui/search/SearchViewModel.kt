package eu.clearmail.app.ui.search

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.clearmail.app.Graph
import eu.clearmail.app.data.AccountEntity
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.SearchRow
import eu.clearmail.app.data.ftsQuery
import eu.clearmail.app.data.searchWords
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.sync.AccountHits
import eu.clearmail.app.sync.ID_BLOCK
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** [searching]: not all accounts have answered yet. */
class ServerState(val searching: Boolean, val messageIds: Set<Long>, val more: Boolean, val problems: Map<Long, MailProblem>)

class SearchState(
    /** Null: nothing is being looked for. */
    val hits: List<SearchRow>?,
    val accounts: List<AccountEntity>,
    /** Null: the servers were not asked. */
    val server: ServerState?,
    val online: Boolean,
) {
    override fun toString() = "SearchState(${hits?.size} hits)"
}

private const val TEXT = "text"
private const val AFTER_TYPING = 200L
private const val MOST_HITS = 200

/** What is searched for stays in this screen and with the user's own servers: it goes into no setting and no log, and ends with it. */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class SearchViewModel(private val graph: Graph, private val saved: SavedStateHandle) : ViewModel() {
    val text = TextFieldState(saved[TEXT] ?: "")
    private val server = MutableStateFlow<ServerState?>(null)
    private var asking: Job? = null

    init {
        viewModelScope.launch {
            snapshotFlow { text.text.toString() }.drop(1).collect {
                saved[TEXT] = it
                asking?.cancel()
                server.value = null
            }
        }
    }

    private val onPhone: Flow<List<SearchRow>?> = snapshotFlow { text.text.toString() }.debounce { if (it.isBlank()) 0 else AFTER_TYPING }
        .flatMapLatest { typed ->
            // Some are copies of others and fall away.
            ftsQuery(typed)?.let { query -> graph.db.search().search(query, MOST_HITS * 2).map { withoutCopies(it).take(MOST_HITS) } } ?: flowOf(null)
        }

    /** The text of these messages is not on the phone, so the phone alone would not find all of them. */
    private val onServer: Flow<List<SearchRow>> = server.map { it?.messageIds.orEmpty() }.distinctUntilChanged().flatMapLatest { ids ->
        if (ids.isEmpty()) flowOf(emptyList())
        else combine(ids.chunked(ID_BLOCK).map { graph.db.search().rows(it) }) { blocks -> blocks.flatMap { it } }
    }

    /** Null until the phone's storage has answered. */
    val state: StateFlow<SearchState?> = combine(
        onPhone, onServer, server, graph.db.accounts().observeAll(), graph.online.onStart { emit(true) },
    ) { onPhone, onServer, server, accounts, online ->
        SearchState(onPhone?.let { withoutCopies((it + onServer).distinctBy { row -> row.message.id }) }, accounts, server, online)
    }.stateIn(viewModelScope, SharingStarted.Lazily, null)

    /** Only when the user asks for it. New input and leaving the screen end it. */
    fun askServer() {
        val words = searchWords(text.text.toString())
        if (words.isEmpty() || state.value?.online == false || server.value?.searching == true) return
        asking?.cancel()
        server.value = ServerState(true, emptySet(), false, emptyMap())
        asking = viewModelScope.launch {
            val answers = mutableMapOf<Long, AccountHits>()
            fun show(searching: Boolean) {
                server.value = ServerState(
                    searching, answers.values.flatMapTo(HashSet()) { it.messageIds }, answers.values.any { it.more },
                    answers.mapNotNull { (account, hits) -> hits.problem?.let { account to it } }.toMap(),
                )
            }
            graph.serverSearch.search(words).collect {
                answers[it.accountId] = it
                show(searching = true)
            }
            show(searching = false)
        }
    }
}

private val placeOrder = listOf(FolderKind.INBOX, FolderKind.OTHER, FolderKind.ARCHIVE, FolderKind.SENT)

/** A message that lies in several folders of an account counts once, preferably outside of spam and trash. */
internal fun withoutCopies(rows: List<SearchRow>): List<SearchRow> = rows.groupBy { row -> row.message.accountId to (row.message.messageIdHeader ?: row.message.id) }
    .values.map { copies -> copies.minBy { row -> placeOrder.indexOf(row.folderKind).let { if (it < 0) placeOrder.size else it } } }
    .sortedByDescending { it.message.receivedAt }
