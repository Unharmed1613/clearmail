package eu.clearmail.app.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.R
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.messageRow
import eu.clearmail.app.mail.Flags
import eu.clearmail.app.sync.FakeMessage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "a@example.org"
private const val B = "b@example.org"

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SelectionTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = TestApp()

    @After fun tearDown() = app.close()

    private fun await(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun awaitGone(text: String) = compose.waitUntilDoesNotExist(hasText(text, substring = true), 10_000)
    private fun fetch() = runBlocking { app.engine.refreshInboxes() }
    private fun plural(id: Int, count: Int) = app.context.resources.getQuantityString(id, count, count)
    private fun folder(account: Long, kind: FolderKind) = runBlocking { app.db.folders().ofAccount(account) }.first { it.kind == kind }.id
    private fun shownIn(account: Long, kind: FolderKind) = runBlocking { app.idsShownIn(folder(account, kind)) }
    private fun awaitSelected(count: Int) = compose.waitUntilAtLeastOneExists(hasContentDescription(plural(R.plurals.selected, count)), 10_000)
    private fun hold(text: String) = compose.onNodeWithText(text).performTouchInput { longClick() }
    private fun back() = app.scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }.let { }
    private fun button(id: Int) = compose.onNodeWithContentDescription(app.text(id)).performClick()
    private fun fromMenu(id: Int) {
        button(R.string.more)
        compose.onNode(hasText(app.text(id)) and hasAnyAncestor(isPopup())).performClick()
    }

    @Test
    fun rowsOfTwoAccountsAreArchivedAndComeBackTogether() {
        val a = app.addAccount(A)
        val b = app.addAccount(B)
        app.servers.of(A).inbox += listOf(FakeMessage(1, "A one"), FakeMessage(2, "A two"))
        app.servers.of(B).inbox += listOf(FakeMessage(1, "B one"), FakeMessage(2, "B two"))
        fetch()
        app.launch()
        await("A one")
        hold("A one")
        awaitSelected(1)
        compose.onNodeWithText("A one").assertIsSelected()
        compose.onNodeWithText("A two").performClick()
        compose.onNodeWithText("B one").performTouchInput { click(Offset(36.dp.toPx(), centerY)) } // the initials
        awaitSelected(3)
        button(R.string.archive)
        await(plural(R.plurals.archived, 3))
        for (text in listOf("A one", "A two", "B one")) awaitGone(text)
        compose.onNodeWithText("B two").assertIsDisplayed()
        compose.onNodeWithTag("menu").assertIsDisplayed() // the selection has ended
        assertEquals(2 to 1, shownIn(a, FolderKind.ARCHIVE).size to shownIn(b, FolderKind.ARCHIVE).size)
        compose.onNodeWithText(app.text(R.string.undo)).performClick()
        for (text in listOf("A one", "A two", "B one")) await(text)
        assertEquals(0 to 0, shownIn(a, FolderKind.ARCHIVE).size to shownIn(b, FolderKind.ARCHIVE).size)
    }

    @Test
    fun theInitialsBeginASelection() {
        app.addAccount(A)
        app.servers.of(A).inbox += FakeMessage(1)
        fetch()
        app.launch()
        await("Subject 1")
        compose.onNodeWithText("Subject 1").performTouchInput { click(Offset(36.dp.toPx(), centerY)) }
        awaitSelected(1)
        compose.onNodeWithText("Subject 1").performClick()
        compose.waitUntilDoesNotExist(hasContentDescription(plural(R.plurals.selected, 1)), 5_000) // none is left
    }

    @Test
    fun turningKeepsTheSelectionAndNewMessagesDoNotMoveIt() {
        app.addAccount(A)
        app.servers.of(A).inbox += listOf(FakeMessage(1), FakeMessage(2))
        fetch()
        app.launch()
        await("Subject 1")
        hold("Subject 1")
        awaitSelected(1)
        app.recreate()
        awaitSelected(1)
        app.servers.of(A).inbox += FakeMessage(3)
        fetch()
        await("Subject 3")
        compose.onNodeWithText("Subject 1").assertIsSelected()
        assertFalse(compose.onNodeWithText("Subject 3").fetchSemanticsNode().config[SemanticsProperties.Selected])
        awaitSelected(1)
    }

    @Test
    fun aRowThatDisappearsLeavesTheSelection() {
        app.addAccount(A)
        app.servers.of(A).inbox += listOf(FakeMessage(1), FakeMessage(2))
        fetch()
        app.launch()
        await("Subject 1")
        hold("Subject 1")
        compose.onNodeWithText("Subject 2").performClick()
        awaitSelected(2)
        app.servers.of(A).inbox.removeAll { it.uid == 1L }
        fetch()
        awaitSelected(1)
        app.servers.of(A).inbox.clear()
        fetch()
        await(app.text(R.string.no_messages))
        compose.onNodeWithTag("menu").assertIsDisplayed()
    }

    @Test
    fun fifteenHundredRowsAtOnce() {
        val a = app.addAccount(A)
        fetch()
        val inbox = folder(a, FolderKind.INBOX)
        runBlocking { app.db.messages().insert((1L..1_500L).map { messageRow(inbox, it) }) }
        app.launch()
        await("Subject 1500")
        hold("Subject 1500")
        awaitSelected(1)
        fromMenu(R.string.select_all)
        awaitSelected(1_500)
        button(R.string.archive)
        await(plural(R.plurals.archived, 1_500))
        await(app.text(R.string.no_messages))
        assertEquals(1_500, shownIn(a, FolderKind.ARCHIVE).size)
        compose.onNodeWithText(app.text(R.string.undo)).performClick()
        await("Subject 1500")
    }

    @Test
    fun backEndsTheSelectionBeforeItLeavesTheFolder() {
        val a = app.addAccount(A)
        app.addAccount(B)
        app.servers.of(A).inbox += FakeMessage(1)
        fetch()
        app.launch()
        await("Subject 1")
        runBlocking { app.graph.moves.move(shownIn(a, FolderKind.INBOX).toSet(), eu.clearmail.app.sync.MoveKind.ARCHIVE) }
        compose.onNodeWithTag("menu").performClick()
        await(app.text(R.string.folder_archive))
        compose.onAllNodesWithText(app.text(R.string.folder_archive))[0].performClick()
        await("Subject 1")
        hold("Subject 1")
        awaitSelected(1)
        back()
        compose.waitUntilDoesNotExist(hasContentDescription(plural(R.plurals.selected, 1)), 5_000)
        compose.onNodeWithText("Subject 1").assertIsDisplayed() // still the archive
        back()
        await(app.text(R.string.shared_inbox))
    }

    @Test
    fun flagsCountForAll() {
        val a = app.addAccount(A)
        app.servers.of(A).inbox += listOf(FakeMessage(1, flags = Flags(seen = true, flagged = true, answered = false)), FakeMessage(2))
        fetch()
        app.launch()
        await("Subject 1")
        fun rows() = runBlocking { app.db.messages().inFolder(folder(a, FolderKind.INBOX)).first() }
        hold("Subject 1")
        compose.onNodeWithText("Subject 2").performClick()
        awaitSelected(2)
        fromMenu(R.string.mark_read)
        compose.waitUntil(5_000) { rows().all { it.seen } }
        hold("Subject 1")
        compose.onNodeWithText("Subject 2").performClick()
        fromMenu(R.string.star)
        compose.waitUntil(5_000) { rows().all { it.flagged } }
        hold("Subject 1")
        button(R.string.more)
        compose.onAllNodesWithText(app.text(R.string.star)).assertCountEquals(0)
        compose.onNodeWithText(app.text(R.string.mark_unread)).assertIsDisplayed()
    }

    @Test
    fun messagesWithoutASuitableFolderStay() {
        app.addAccount(A)
        app.addAccount(B)
        app.servers.of(A).inbox += FakeMessage(1, "Has spam")
        app.servers.of(A).folders["Junk"] = mutableListOf()
        app.servers.of(A).kinds["Junk"] = FolderKind.SPAM
        app.servers.of(B).inbox += FakeMessage(1, "Has none")
        fetch()
        app.launch()
        await("Has none")
        hold("Has none")
        compose.onNodeWithText("Has spam").performClick()
        awaitSelected(2)
        fromMenu(R.string.to_spam)
        await(plural(R.plurals.no_suitable_folder, 1))
        awaitGone("Has spam")
        compose.onNodeWithText("Has none").assertIsDisplayed()
    }
}
