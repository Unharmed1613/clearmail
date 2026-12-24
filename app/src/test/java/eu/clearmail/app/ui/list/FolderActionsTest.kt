package eu.clearmail.app.ui.list

import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.SwipeAction
import eu.clearmail.app.mail.MessageFlag
import eu.clearmail.app.sync.MoveKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FolderActionsTest {
    private val all = FolderKind.entries.toSet()
    private fun check(kind: FolderKind, archive: MoveKind?, delete: MoveKind?, spam: MoveKind?, available: Set<FolderKind> = all) =
        assertEquals("$kind", FolderActions(archive, delete, spam), actionsIn(kind, available))

    @Test
    fun everyFolderHasItsActions() {
        check(FolderKind.INBOX, MoveKind.ARCHIVE, MoveKind.TRASH, MoveKind.SPAM)
        check(FolderKind.OTHER, MoveKind.ARCHIVE, MoveKind.TRASH, MoveKind.SPAM)
        check(FolderKind.ARCHIVE, MoveKind.INBOX, MoveKind.TRASH, MoveKind.SPAM)
        check(FolderKind.SENT, null, MoveKind.TRASH, null)
        check(FolderKind.SPAM, MoveKind.INBOX, MoveKind.TRASH, null)
        check(FolderKind.TRASH, MoveKind.INBOX, MoveKind.FOREVER, null)
        check(FolderKind.DRAFTS, null, null, null)
    }

    @Test
    fun withoutTheFoldersOnlyDeletingIsLeft() =
        check(FolderKind.INBOX, null, MoveKind.FOREVER, null, setOf(FolderKind.INBOX, FolderKind.SENT))

    @Test
    fun forGoodOnlyIfNoAccountHasATrash() {
        val with = actionsIn(FolderKind.INBOX, all)
        val without = actionsIn(FolderKind.INBOX, setOf(FolderKind.INBOX))
        assertEquals(with, actionsFor(listOf(without, with)))
        assertEquals(without, actionsFor(listOf(without)))
    }

    private fun conversation(seen: Boolean, flagged: Boolean) = conversationsOf(listOf(row(1, seen = seen, flagged = flagged)), emptyMap()).single()

    @Test
    fun aSwipeDoesWhatTheFolderAllows() {
        val row = conversation(seen = false, flagged = true)
        assertEquals(RowAction.Move(MoveKind.ARCHIVE), swiped(SwipeAction.ARCHIVE, FolderKind.INBOX, all, row))
        assertEquals(RowAction.Move(MoveKind.INBOX), swiped(SwipeAction.ARCHIVE, FolderKind.ARCHIVE, all, row))
        assertNull(swiped(SwipeAction.ARCHIVE, FolderKind.SENT, all, row))
        assertNull(swiped(SwipeAction.NONE, FolderKind.INBOX, all, row))
        for (action in SwipeAction.entries) assertNull(swiped(action, FolderKind.DRAFTS, all, row))
    }

    @Test
    fun starAndReadTurnAround() {
        assertEquals(RowAction.Flag(MessageFlag.FLAGGED, false), swiped(SwipeAction.STAR, FolderKind.INBOX, all, conversation(seen = true, flagged = true)))
        assertEquals(RowAction.Flag(MessageFlag.FLAGGED, true), swiped(SwipeAction.STAR, FolderKind.INBOX, all, conversation(seen = true, flagged = false)))
        assertEquals(RowAction.Flag(MessageFlag.SEEN, true), swiped(SwipeAction.SEEN, FolderKind.INBOX, all, conversation(seen = false, flagged = false)))
        assertEquals(RowAction.Flag(MessageFlag.SEEN, false), swiped(SwipeAction.SEEN, FolderKind.INBOX, all, conversation(seen = true, flagged = false)))
    }
}
