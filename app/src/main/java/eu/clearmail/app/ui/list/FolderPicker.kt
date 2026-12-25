package eu.clearmail.app.ui.list

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.clearmail.app.R
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.FolderRow
import eu.clearmail.app.ui.folderName
import eu.clearmail.app.ui.theme.clearColors

/** Where messages can be moved to, in the order of the menu. Empty for messages of several accounts. [from]: the folder they are in. */
fun targetsFor(folders: List<FolderRow>, accountIds: Set<Long>, from: Long?): List<FolderRow> {
    val account = accountIds.singleOrNull() ?: return emptyList()
    if (folders.any { it.id == from && it.kind == FolderKind.DRAFTS }) return emptyList()
    return folders.filter { it.accountId == account && it.id != from && it.kind != FolderKind.DRAFTS }.sortedBy { it.kind }
}

@Composable
fun FolderPicker(targets: List<FolderRow>, onChoose: (Long) -> Unit, onDismiss: () -> Unit) {
    val res = LocalResources.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.move_to)) },
        text = {
            LazyColumn(Modifier.testTag("folders")) {
                items(targets, key = { it.id }) { folder ->
                    Box(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { onChoose(folder.id) }.heightIn(min = 48.dp).padding(vertical = 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            folderName(res, folder.kind, folder.name), color = clearColors.heading, style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
