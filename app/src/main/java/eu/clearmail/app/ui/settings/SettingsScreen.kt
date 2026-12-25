package eu.clearmail.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import eu.clearmail.app.Graph
import eu.clearmail.app.R
import eu.clearmail.app.data.SwipeAction
import eu.clearmail.app.data.undoChoices
import eu.clearmail.app.ui.ScreenFrame
import eu.clearmail.app.ui.list.rememberTimes
import eu.clearmail.app.ui.problemDetail
import eu.clearmail.app.ui.swipeName
import eu.clearmail.app.ui.theme.clearColors

@Composable
fun SettingsScreen(
    graph: Graph, onBack: () -> Unit, onAccount: (Long) -> Unit, onAddAccount: () -> Unit, onNotifications: () -> Unit, onImageSenders: () -> Unit,
    onAbout: () -> Unit,
) {
    val model = viewModel { SettingsViewModel(graph) }
    val res = LocalResources.current
    val current by model.state.collectAsStateWithLifecycle()
    val imageSenders by model.imageSenders.collectAsStateWithLifecycle()
    val notices = viewModel { NotificationsViewModel(graph) }
    val delivery by notices.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { notices.lookAgain() }
    val time = rememberTimes()
    ScreenFrame(stringResource(R.string.settings), onBack) { padding ->
        val state = current ?: return@ScreenFrame
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            SectionTitle(stringResource(R.string.accounts))
            for (account in state.accounts) {
                val detail = delivery?.accounts?.find { it.accountId == account.id }?.let { now -> now.problem?.let { problemDetail(res, it) } ?: fetchedText(now, time) }
                SettingsRow(account.email, detail) { onAccount(account.id) }
            }
            SettingsRow(stringResource(R.string.add_account), color = clearColors.mark, onClick = onAddAccount)
            SectionTitle(stringResource(R.string.new_mail))
            val toCheck = delivery?.checks?.isNotEmpty() == true
            SettingsRow(stringResource(R.string.notifications), if (toCheck) stringResource(R.string.please_check) else null, onClick = onNotifications)
            SectionTitle(stringResource(R.string.inbox))
            Row(
                Modifier.fillMaxWidth().background(clearColors.raised)
                    .toggleable(state.separateInboxes, role = Role.Switch, onValueChange = model::setSeparateInboxes)
                    .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 16.dp)) {
                    Text(stringResource(R.string.separate_inboxes))
                    Text(
                        stringResource(R.string.separate_inboxes_detail),
                        color = clearColors.body, style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Switch(state.separateInboxes, onCheckedChange = null)
            }
            SectionTitle(stringResource(R.string.swipe))
            fun swipe(action: SwipeAction) = swipeName(res, action)
            ChoiceRow(R.string.swipe_right, state.swipeRight, SwipeAction.entries, ::swipe, model::setSwipeRight)
            ChoiceRow(R.string.swipe_left, state.swipeLeft, SwipeAction.entries, ::swipe, model::setSwipeLeft)
            SectionTitle(stringResource(R.string.reading))
            SettingsRow(stringResource(R.string.images_always), pluralStringResource(R.plurals.senders_count, imageSenders, imageSenders), onClick = onImageSenders)
            SectionTitle(stringResource(R.string.write))
            fun seconds(choice: Int) = if (choice == 0) res.getString(R.string.off) else res.getQuantityString(R.plurals.seconds, choice, choice)
            ChoiceRow(R.string.undo_sending, state.undoSeconds, undoChoices, ::seconds, model::setUndoSeconds)
            SectionTitle(stringResource(R.string.app_name))
            SettingsRow(stringResource(R.string.about), onClick = onAbout)
        }
    }
}

/** A setting with a few possible values. */
@Composable
private fun <T> ChoiceRow(title: Int, chosen: T, choices: List<T>, name: (T) -> String, onChoose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        SettingsRow(stringResource(title), name(chosen)) { open = true }
        DropdownMenu(open, { open = false }) {
            for (choice in choices) DropdownMenuItem({ Text(name(choice)) }, { open = false; onChoose(choice) })
        }
    }
}

@Composable
fun SectionTitle(text: String) = Text(
    text, Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp).semantics { heading() },
    color = clearColors.body, style = MaterialTheme.typography.titleSmall,
)

@Composable
fun SettingsRow(text: String, detail: String? = null, color: Color = clearColors.heading, onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().background(clearColors.raised).clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.Center,
) {
    Text(text, color = color)
    if (detail != null) Text(detail, color = clearColors.body, style = MaterialTheme.typography.bodyMedium)
}
