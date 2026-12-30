package eu.clearmail.app.ui.list

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import eu.clearmail.app.Graph
import eu.clearmail.app.R
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.MessageRow
import eu.clearmail.app.data.OutgoingRow
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.onOneLine
import eu.clearmail.app.ui.ClearMenu
import eu.clearmail.app.ui.Notices
import eu.clearmail.app.ui.ScreenTitle
import eu.clearmail.app.ui.TimeWords
import eu.clearmail.app.ui.folderName
import eu.clearmail.app.ui.listTime
import eu.clearmail.app.ui.problemText
import eu.clearmail.app.ui.theme.clearColors
import java.time.ZonedDateTime
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

class ListActions(
    /** [folderId] null: only this message was meant, not all of its conversation in a folder. */
    val openMessage: (messageId: Long, folderId: Long?) -> Unit,
    val changePassword: (accountId: Long) -> Unit,
    val addAccount: () -> Unit,
    val settings: () -> Unit,
    val search: () -> Unit,
    val info: () -> Unit,
    val write: (draftId: Long) -> Unit,
    val outbox: () -> Unit,
    /** The text of a draft could not be loaded. */
    val notOnPhone: () -> Unit,
)

/** [showInbox]: the inbox is wanted in place of the open folder. */
@Composable
fun ListScreen(graph: Graph, snackbar: SnackbarHostState, showInbox: Flow<Unit>, actions: ListActions) {
    val model = viewModel { ListViewModel(graph, createSavedStateHandle()) }
    val current by model.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { model.opened() }
    LaunchedEffect(model) { model.draftsToOpen.collect { if (it == null) actions.notOnPhone() else actions.write(it) } }
    LaunchedEffect(model) { showInbox.collect { model.open(Place.SharedInbox) } }
    val state = current ?: return

    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    fun closeDrawer() = scope.launch { drawer.close() }
    BackHandler(state.place != Place.SharedInbox && !drawer.isOpen && state.hasSharedInbox) { model.open(Place.SharedInbox) }
    val keys by model.selected.collectAsStateWithLifecycle()
    val selected = remember(keys, state.conversations) { state.conversations.filter { it.key in keys } }
    BackHandler(selected.isNotEmpty()) { model.clearSelection() }
    BackHandler(drawer.isOpen) { closeDrawer() }

    val deleting by model.deleting.collectAsStateWithLifecycle()
    deleting?.let { DeleteQuestion(it.size, model::answerDeleting) }

    val targets = remember(state.folders, selected) {
        targetsFor(state.folders, selected.mapTo(HashSet()) { it.accountId }, selected.map { it.newest.folderId }.distinct().singleOrNull())
    }
    var moving by rememberSaveable { mutableStateOf(false) }
    if (moving && targets.isEmpty()) moving = false // the messages have gone meanwhile
    if (moving) FolderPicker(targets, { moving = false; model.moveTo(selected, it) }, { moving = false })

    ModalNavigationDrawer(
        drawerContent = {
            FolderDrawer(
                state,
                onOpen = { model.open(it); closeDrawer() },
                onOutbox = { closeDrawer(); actions.outbox() },
                onAddAccount = { closeDrawer(); actions.addAccount() },
                onSettings = { closeDrawer(); actions.settings() },
            )
        },
        drawerState = drawer,
        // Closed, it would take the swipes on the rows.
        gesturesEnabled = drawer.isOpen,
        scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = 0.5f),
    ) {
        Scaffold(
            topBar = {
                if (selected.isEmpty()) {
                    TitleBar(state, { scope.launch { drawer.open() } }, model::refresh, actions.settings, actions.search, actions.info)
                } else {
                    SelectionBar(
                        state, selected, { model.actOn(selected, it) }, onMove = if (targets.isEmpty()) null else ({ moving = true }),
                        onAll = model::selectAll, onClose = model::clearSelection,
                    )
                }
            },
            snackbarHost = { Notices(snackbar) },
            floatingActionButton = {
                if (selected.isEmpty()) ExtendedFloatingActionButton(
                    text = { Text(stringResource(R.string.write)) },
                    // The button hides its text from screen readers.
                    icon = { Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.write)) },
                    onClick = model::write,
                    containerColor = MaterialTheme.colorScheme.primary,
                )
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                Problems(state, actions.changePassword, model::refresh, actions.outbox, model::withoutPush)
                key(state.place) { Messages(state, model, actions, keys, deleting.orEmpty()) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TitleBar(state: ListState, onMenu: () -> Unit, onFetch: () -> Unit, onSettings: () -> Unit, onSearch: () -> Unit, onInfo: () -> Unit) {
    val res = LocalResources.current
    val folder = state.folder
    val title = when {
        folder != null -> folderName(res, folder.kind, folder.name)
        state.hasSharedInbox -> stringResource(R.string.shared_inbox)
        else -> stringResource(R.string.inbox)
    }
    var open by remember { mutableStateOf(false) }
    TopAppBar(
        title = {
            Column {
                ScreenTitle(title)
                val account = state.accounts.find { it.id == folder?.accountId }
                if (account != null && state.accounts.size > 1) {
                    Text(
                        account.email, color = clearColors.body, style = MaterialTheme.typography.bodySmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        navigationIcon = {
            IconButton(onMenu, Modifier.testTag("menu")) { Icon(painterResource(R.drawable.ic_menu), stringResource(R.string.menu)) }
        },
        actions = {
            IconButton(onSearch) { Icon(painterResource(R.drawable.ic_search), stringResource(R.string.search)) }
            IconButton(onInfo) { Icon(painterResource(R.drawable.info_page_info), stringResource(R.string.info_page_title)) }
            IconButton({ open = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.more)) }
            ClearMenu(open, { open = false }) {
                DropdownMenuItem({ Text(stringResource(R.string.fetch)) }, { open = false; onFetch() })
                DropdownMenuItem({ Text(stringResource(R.string.settings)) }, { open = false; onSettings() })
            }
        },
    )
}

@Composable
private fun Problems(state: ListState, onChangePassword: (Long) -> Unit, onRetry: () -> Unit, onOutbox: () -> Unit, onWithoutPush: (Long) -> Unit) {
    val res = LocalResources.current
    if (state.notSent > 0 && (state.folder == null || state.folder?.kind == FolderKind.INBOX)) {
        ProblemLine(pluralStringResource(R.plurals.not_sent, state.notSent, state.notSent), stringResource(R.string.view), onOutbox)
    }
    for (account in state.accounts) {
        if (!account.push || !account.pushRefused) continue
        ProblemLine(stringResource(R.string.push_refused, account.email), stringResource(R.string.understood)) { onWithoutPush(account.id) }
    }
    if (!state.online) return ProblemLine(stringResource(R.string.offline), null) {}
    for (account in state.accounts) {
        val problem = account.problem ?: continue
        if (problem == MailProblem.SIGN_IN) {
            ProblemLine(problemText(res, problem, account.email), stringResource(R.string.change_password)) { onChangePassword(account.id) }
        } else {
            ProblemLine(problemText(res, problem, account.email), stringResource(R.string.try_again), onRetry)
        }
    }
}

/** The action stands beside the text, or below when both do not fit in a line. */
@Composable
private fun ProblemLine(text: String, action: String?, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().background(clearColors.soft).heightIn(min = 48.dp).padding(start = 16.dp, end = 4.dp)
        .semantics { liveRegion = LiveRegionMode.Polite },
    verticalAlignment = Alignment.CenterVertically,
) {
    val large = LocalDensity.current.fontScale > 1.3f
    Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = clearColors.error)
    Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
        if (action != null && large) TextButton(onClick, Modifier.align(Alignment.End)) { Text(action) }
    }
    if (action != null && !large) TextButton(onClick) { Text(action) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Messages(state: ListState, model: ListViewModel, actions: ListActions, selected: Set<Long>, deleting: Set<Long>) =
    PullToRefreshBox(state.fetching, model::refresh, Modifier.fillMaxSize()) {
        val position = rememberLazyListState()
        KeepPlace(position, state.conversations)
        val res = LocalResources.current
        val scope = rememberCoroutineScope()
        val time = rememberTimes()
        val emails = if (state.folder == null && state.accounts.size > 1) state.accounts.associate { it.id to it.email } else emptyMap()
        LazyColumn(Modifier.fillMaxSize().testTag("messages"), position, contentPadding = PaddingValues(bottom = 88.dp)) {
            items(state.drafts, key = { "draft ${it.id}" }, contentType = { "message" }) { draft ->
                MessageRowItem(single(draft.asMessage()), time(draft.changedAt), null, own = true, { actions.write(draft.id) })
                HorizontalDivider(color = clearColors.soft)
            }
            val kind = state.folder?.kind
            val selecting = selected.isNotEmpty()
            val select: ((ConversationRow) -> Unit)? = if (kind == FolderKind.DRAFTS) null else ({ model.toggle(it.key) })
            items(state.conversations, key = ConversationRow::key, contentType = { "message" }) { row ->
                val rowKind = state.kindFor(row)
                val available = state.kinds[row.accountId].orEmpty()
                SwipeRow(
                    row, rowKind,
                    right = if (selecting) null else swiped(state.swipeRight, rowKind, available, row),
                    left = if (selecting) null else swiped(state.swipeLeft, rowKind, available, row),
                    asking = row.messageIds.any { it in deleting }, onAction = model::act,
                    // Only the others move up; the row itself is already gone or comes at once.
                    modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                ) { shown ->
                    MessageRowItem(
                        shown, time(shown.newest.receivedAt), emails[shown.accountId], own = kind == FolderKind.SENT || kind == FolderKind.DRAFTS,
                        onClick = {
                            when {
                                kind == FolderKind.DRAFTS -> model.openServerDraft(shown.newest.id)
                                selecting -> model.toggle(shown.key)
                                // In "Sent" each message has a row of its own.
                                else -> actions.openMessage(shown.newest.id, shown.newest.folderId.takeIf { kind != FolderKind.SENT })
                            }
                        },
                        onSelect = select?.let { { it(shown) } }, selected = if (selecting) shown.key in selected else null,
                        modifier = Modifier.semantics {
                            if (selecting) return@semantics
                            customActions = allActions(rowKind, available, shown).map { action ->
                                CustomAccessibilityAction(action.name(res, rowKind)) {
                                    scope.launch { model.act(action, shown.messageIds) }
                                    true
                                }
                            }
                        },
                    )
                }
                HorizontalDivider(color = clearColors.soft)
            }
            if (state.conversations.isEmpty() && state.drafts.isEmpty()) {
                item {
                    Box(Modifier.fillParentMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        if (state.fetched) {
                            // An empty inbox stays empty; in other folders the words say that nothing is missing.
                            if (kind != null && kind != FolderKind.INBOX) Text(stringResource(R.string.no_messages), color = clearColors.body)
                        } else if (state.fetching) {
                            Text(stringResource(R.string.loading_messages), color = clearColors.body)
                        }
                    }
                }
            } else if (state.hasOlder) {
                item {
                    Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                        TextButton(model::loadOlder, Modifier.heightIn(min = 48.dp), enabled = !state.fetching) {
                            Text(stringResource(R.string.load_older))
                        }
                    }
                }
            }
        }
    }

@Composable
fun DeleteQuestion(messages: Int, onAnswer: (yes: Boolean) -> Unit) = AlertDialog(
    onDismissRequest = { onAnswer(false) },
    text = { Text(pluralStringResource(R.plurals.delete_forever_question, messages, messages)) },
    confirmButton = { TextButton({ onAnswer(true) }) { Text(stringResource(R.string.delete), color = clearColors.error) } },
    dismissButton = { TextButton({ onAnswer(false) }) { Text(stringResource(R.string.cancel)) } },
)

private fun OutgoingRow.asMessage() = MessageRow(
    id = id, accountId = accountId, folderId = 0, fromName = null, fromAddress = null, subject = subject, preview = preview.onOneLine(),
    receivedAt = changedAt, seen = true, flagged = false, hasAttachments = hasAttachments, toList = toList,
    conversationId = null, messageIdHeader = null,
)

@Composable
private fun KeepPlace(position: LazyListState, rows: List<ConversationRow>) {
    val last = remember { LastRows(rows) }
    SideEffect {
        if (last.rows === rows) return@SideEffect
        Snapshot.withoutReadObservation { positionAfter(last.rows, rows, position.firstVisibleItemIndex, position.firstVisibleItemScrollOffset) }
            ?.let { position.requestScrollToItem(it.index, it.offset) }
        last.rows = rows
    }
}

private class LastRows(var rows: List<ConversationRow>)

/** The time of a message as short as a list needs it. */
@Composable
fun rememberTimes(): (Long) -> String {
    val context = LocalContext.current
    val locale: Locale = LocalConfiguration.current.locales[0]
    val yesterday = stringResource(R.string.yesterday)
    val hours24 = DateFormat.is24HourFormat(context)
    val words = remember(locale, yesterday, hours24) {
        fun pattern(parts: String) = DateFormat.getBestDateTimePattern(locale, parts)
        TimeWords(yesterday, pattern(if (hours24) "Hmm" else "hmm"), pattern("dMMM"))
    }
    val now = ZonedDateTime.now()
    return { listTime(it, now, locale, words) }
}
