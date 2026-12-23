package eu.clearmail.app.ui.list

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.clearmail.app.R
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.ui.folderName
import eu.clearmail.app.ui.theme.clearColors

@Composable
fun FolderDrawer(state: ListState, onOpen: (Place) -> Unit, onOutbox: () -> Unit, onAddAccount: () -> Unit, onSettings: () -> Unit) = ModalDrawerSheet {
    val res = LocalResources.current
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp)) {
        if (state.hasSharedInbox) {
            val unread = state.folders.filter { it.kind == FolderKind.INBOX }.sumOf { it.unread }
            Entry(stringResource(R.string.shared_inbox), state.place == Place.SharedInbox, unread) { onOpen(Place.SharedInbox) }
        }
        val waiting = state.outbox.size + state.homelessDrafts.size
        if (waiting > 0) {
            Entry(stringResource(R.string.outbox), false, waiting, R.plurals.waiting_count, onOutbox)
        }
        for (account in state.accounts) {
            Text(
                account.email,
                Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
                color = clearColors.body, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            // The kinds are declared in the order of the menu; folders of the same kind come sorted by name.
            for (folder in state.folders.filter { it.accountId == account.id }.sortedBy { it.kind }) {
                val place = Place.InFolder(folder.id)
                val alone = state.accounts.size == 1 && state.place == Place.SharedInbox && folder.kind == FolderKind.INBOX
                Entry(folderName(res, folder.kind, folder.name), state.place == place || alone, folder.unread) { onOpen(place) }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Entry(stringResource(R.string.add_account), false, 0, onClick = onAddAccount)
        Entry(stringResource(R.string.settings), false, 0, onClick = onSettings)
    }
}

@Composable
private fun Entry(name: String, selected: Boolean, count: Int, words: Int = R.plurals.unread_count, onClick: () -> Unit) = NavigationDrawerItem(
    label = { Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
    selected = selected,
    onClick = onClick,
    modifier = Modifier.fillMaxWidth(),
    badge = if (count == 0) null else ({
        val text = pluralStringResource(words, count, count)
        Text("$count", Modifier.semantics { contentDescription = text })
    }),
    colors = NavigationDrawerItemDefaults.colors(unselectedTextColor = clearColors.heading),
)
