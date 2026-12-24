package eu.clearmail.app.ui.search

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.clearmail.app.Graph
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.SearchRow
import eu.clearmail.app.data.ftsQuery
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** [hits] null: nothing is being looked for. */
class SearchState(val hits: List<SearchRow>?, val emails: Map<Long, String>) {
    override fun toString() = "SearchState(${hits?.size} hits)"
}

private const val TEXT = "text"
private const val AFTER_TYPING = 200L
private const val MOST_HITS = 200

/** What is searched for stays in this screen: it goes into no setting and no log, and ends with it. */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class SearchViewModel(private val graph: Graph, private val saved: SavedStateHandle) : ViewModel() {
    val text = TextFieldState(saved[TEXT] ?: "")

    init {
        viewModelScope.launch { snapshotFlow { text.text.toString() }.collect { saved[TEXT] = it } }
    }

    private val hits: Flow<List<SearchRow>?> = snapshotFlow { text.text.toString() }.debounce { if (it.isBlank()) 0 else AFTER_TYPING }
        .flatMapLatest { typed ->
            // Some are copies of others and fall away.
            ftsQuery(typed)?.let { query -> graph.db.search().search(query, MOST_HITS * 2).map(::withoutCopies) } ?: flowOf(null)
        }

    /** Null until the phone's storage has answered. */
    val state: StateFlow<SearchState?> = combine(hits, graph.db.accounts().observeAll()) { hits, accounts ->
        SearchState(hits, if (accounts.size > 1) accounts.associate { it.id to it.email } else emptyMap())
    }.stateIn(viewModelScope, SharingStarted.Lazily, null)
}

private val placeOrder = listOf(FolderKind.INBOX, FolderKind.OTHER, FolderKind.ARCHIVE, FolderKind.SENT)

/** A message that lies in several folders of an account counts once, preferably outside of spam and trash. */
internal fun withoutCopies(rows: List<SearchRow>): List<SearchRow> = rows.groupBy { row -> row.message.accountId to (row.message.messageIdHeader ?: row.message.id) }
    .values.map { copies -> copies.minBy { row -> placeOrder.indexOf(row.folderKind).let { if (it < 0) placeOrder.size else it } } }
    .sortedByDescending { it.message.receivedAt }.take(MOST_HITS)
