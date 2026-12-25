package eu.clearmail.app.ui.list

import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.FolderRow
import org.junit.Assert.assertEquals
import org.junit.Test

class FolderPickerTest {
    private fun folder(id: Long, account: Long, kind: FolderKind, name: String = kind.name) = FolderRow(id, account, name, kind, complete = true, fetchedAt = null, unread = 0)

    // As the database sorts them: by name.
    private val folders = listOf(
        folder(1, 1, FolderKind.ARCHIVE), folder(2, 1, FolderKind.OTHER, "Bills"), folder(3, 1, FolderKind.DRAFTS), folder(4, 1, FolderKind.INBOX),
        folder(5, 1, FolderKind.OTHER, "Travel"), folder(6, 2, FolderKind.INBOX), folder(7, 2, FolderKind.OTHER, "Work"),
    )

    private fun targets(from: Long?, vararg accounts: Long) = targetsFor(folders, accounts.toSet(), from).map { it.id }

    @Test
    fun allFoldersOfTheAccountAsInTheMenu() {
        assertEquals(listOf(1L, 2L, 5L), targets(4, 1))
        assertEquals(listOf(4L, 1L, 5L), targets(2, 1))
        assertEquals(listOf(7L), targets(6, 2))
        assertEquals(listOf(4L, 1L, 2L, 5L), targets(null, 1))
    }

    @Test
    fun nothingForTwoAccountsOrDrafts() {
        assertEquals(emptyList<Long>(), targets(null, 1, 2))
        assertEquals(emptyList<Long>(), targets(3, 1))
        assertEquals(emptyList<Long>(), targets(null))
    }
}
