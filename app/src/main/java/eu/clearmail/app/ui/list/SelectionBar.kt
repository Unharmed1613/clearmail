package eu.clearmail.app.ui.list

import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import eu.clearmail.app.R
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.mail.MessageFlag
import eu.clearmail.app.ui.ClearMenu
import eu.clearmail.app.ui.theme.clearColors
import java.text.NumberFormat

/** Stands in the place of the title while [rows] are selected. [onMove] null: they have no other folder in common. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectionBar(
    state: ListState, rows: List<ConversationRow>, onAction: (RowAction) -> Unit, onMove: (() -> Unit)?, onAll: () -> Unit, onClose: () -> Unit,
) {
    val res = LocalResources.current
    val from = state.folder?.kind ?: FolderKind.INBOX
    val actions = remember(state.kinds, rows) {
        actionsFor(rows.distinctBy { it.accountId }.map { actionsIn(from, state.kinds[it.accountId].orEmpty()) })
    }
    val locale = LocalConfiguration.current.locales[0]
    val spoken = pluralStringResource(R.plurals.selected, rows.size, rows.size)
    var open by remember { mutableStateOf(false) }

    @Composable
    fun Button(action: RowAction) = IconButton({ onAction(action) }) { Icon(painterResource(action.icon), action.name(res, from)) }

    @Composable
    fun Item(action: RowAction) = DropdownMenuItem({ Text(action.name(res, from)) }, { open = false; onAction(action) })

    TopAppBar(
        title = {
            Text(
                NumberFormat.getIntegerInstance(locale).format(rows.size),
                Modifier.clearAndSetSemantics {
                    contentDescription = spoken
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
            )
        },
        navigationIcon = { IconButton(onClose) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.end_selection)) } },
        actions = {
            actions.archive?.let { Button(RowAction.Move(it)) }
            actions.delete?.let { Button(RowAction.Move(it)) }
            IconButton({ open = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.more)) }
            ClearMenu(open, { open = false }) {
                if (onMove != null) DropdownMenuItem({ Text(stringResource(R.string.move)) }, { open = false; onMove() })
                actions.spam?.let { Item(RowAction.Move(it)) }
                Item(RowAction.Flag(MessageFlag.SEEN, rows.any { !it.seen }))
                Item(RowAction.Flag(MessageFlag.FLAGGED, rows.any { !it.flagged }))
                DropdownMenuItem({ Text(stringResource(R.string.select_all)) }, { open = false; onAll() })
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = clearColors.tint, scrolledContainerColor = clearColors.tint),
    )
}
