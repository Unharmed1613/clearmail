package eu.clearmail.app.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import eu.clearmail.app.Graph
import eu.clearmail.app.R
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.ui.folderName
import eu.clearmail.app.ui.list.MessageRowItem
import eu.clearmail.app.ui.list.rememberTimes
import eu.clearmail.app.ui.list.single
import eu.clearmail.app.ui.problemText
import eu.clearmail.app.ui.theme.clearColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(graph: Graph, snackbar: SnackbarHostState, onBack: () -> Unit, onOpen: (messageId: Long) -> Unit) {
    val model = viewModel { SearchViewModel(graph, createSavedStateHandle()) }
    val state by model.state.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { SearchField(model) },
                navigationIcon = { IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) } },
                actions = {
                    if (model.text.text.isNotEmpty()) {
                        IconButton({ model.text.clearText() }) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.clear_search)) }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding -> Hits(state, onOpen, model::askServer, Modifier.padding(padding)) }
}

@Composable
private fun SearchField(model: SearchViewModel) {
    val name = stringResource(R.string.search_all)
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var begun by rememberSaveable { mutableStateOf(false) }
    // Only when the search is opened: whoever comes back from a message wants to see the hits, not the keyboard.
    LaunchedEffect(Unit) {
        if (!begun) focus.requestFocus()
        begun = true
    }
    BasicTextField(
        model.text, Modifier.fillMaxWidth().focusRequester(focus).testTag("search text").semantics { contentDescription = name },
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = clearColors.heading), cursorBrush = SolidColor(clearColors.mark),
        lineLimits = TextFieldLineLimits.SingleLine,
        // The words stay out of what the keyboard learns, as far as it obeys.
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
        onKeyboardAction = { keyboard?.hide(); model.askServer() },
        decorator = { field ->
            Box(Modifier.padding(vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
                if (model.text.text.isEmpty()) Text(name, color = clearColors.body, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                field()
            }
        },
    )
}

@Composable
private fun Hits(state: SearchState?, onOpen: (Long) -> Unit, onAskServer: () -> Unit, modifier: Modifier) {
    val res = LocalResources.current
    val focus = LocalFocusManager.current
    val time = rememberTimes()
    val hits = state?.hits ?: return
    val emails = if (state.accounts.size > 1) state.accounts.associate { it.id to it.email } else emptyMap()
    LazyColumn(modifier.fillMaxSize()) {
        items(hits, key = { it.message.id }, contentType = { "message" }) { hit ->
            val folder = folderName(res, hit.folderKind, hit.folderName)
            MessageRowItem(
                single(hit.message), time(hit.message.receivedAt), listOfNotNull(folder, emails[hit.message.accountId]).joinToString(" · "),
                own = hit.folderKind == FolderKind.SENT, onClick = { focus.clearFocus(); onOpen(hit.message.id) }, modifier = Modifier.testTag("hit"),
            )
            HorizontalDivider(color = clearColors.soft)
        }
        item { End(state, hits.isEmpty(), { focus.clearFocus(); onAskServer() }) }
    }
}

/** Below the hits: what the servers have to add. */
@Composable
private fun End(state: SearchState, empty: Boolean, onAskServer: () -> Unit) {
    val res = LocalResources.current
    val server = state.server
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
        if (empty && server?.searching != true && server?.problems.isNullOrEmpty()) Line(stringResource(R.string.nothing_found))
        if (server?.searching == true) {
            Row(Modifier.padding(16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.searching_server), color = clearColors.body)
            }
            return@Column
        }
        if (server?.more == true) Line(stringResource(R.string.more_on_server))
        for (account in state.accounts) server?.problems?.get(account.id)?.let { Line(problemText(res, it, account.email)) }
        when {
            !state.online -> Line(stringResource(R.string.searched_offline))
            server == null -> AskButton(R.string.search_server, onAskServer)
            server.problems.isNotEmpty() -> AskButton(R.string.try_again, onAskServer)
        }
    }
}

@Composable
private fun Line(text: String) = Text(text, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = clearColors.body)

@Composable
private fun AskButton(text: Int, onClick: () -> Unit) =
    TextButton(onClick, Modifier.padding(horizontal = 4.dp).heightIn(min = 48.dp)) { Text(stringResource(text)) }
