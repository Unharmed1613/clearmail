package eu.clearmail.app.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.R
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.messageRow
import eu.clearmail.app.mail.Flags
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.sync.FakeMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "a@example.org"
private const val B = "b@example.org"

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ListScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = TestApp()

    @After fun tearDown() = app.close()

    private fun await(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun awaitGone(text: String) = compose.waitUntilDoesNotExist(hasText(text, substring = true), 10_000)
    private fun awaitFetched() = compose.waitUntil(10_000) { app.engine.running.value.isEmpty() }
    private fun fetch() = runBlocking { app.engine.refreshInboxes() }
    private fun openDrawer() {
        compose.waitUntilAtLeastOneExists(hasTestTag("menu"), 10_000)
        compose.onNodeWithTag("menu").performClick()
    }

    @Test
    fun twoAccountsShareOneInbox() {
        app.addAccount(A)
        app.addAccount(B)
        app.servers.of(A).inbox += FakeMessage(1, "First of a", receivedAt = 1_000)
        app.servers.of(B).inbox += FakeMessage(1, "Second of b", receivedAt = 2_000)
        app.servers.of(A).inbox += FakeMessage(2, null, fromName = null, fromAddress = null, receivedAt = 3_000)
        app.launch()
        await("First of a")
        await("Second of b")
        await(app.text(R.string.no_subject))
        await(app.text(R.string.unknown_sender))
        val tops = listOf(app.text(R.string.no_subject), "Second of b", "First of a").map {
            compose.onNodeWithText(it, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
        }
        assertEquals(tops.sorted(), tops)
        compose.onAllNodesWithText(A, useUnmergedTree = true).assertCountEquals(3) // two rows and the menu
    }

    @Test
    fun aRejectedSignInIsShownAndTheMessagesStay() {
        app.addAccount(A)
        app.servers.of(A).inbox += FakeMessage(1, "Still here")
        fetch()
        app.servers.of(A).failWith(MailProblem.SIGN_IN)
        fetch()
        app.launch()
        await(app.text(R.string.problem_of_account, A, app.text(R.string.problem_sign_in_short)))
        await("Still here")
        compose.onNodeWithText(app.text(R.string.change_password)).assertIsDisplayed()
    }

    @Test
    fun otherProblemsCanBeTriedAgain() {
        app.addAccount(A)
        app.servers.of(A).failWith(MailProblem.SERVER)
        app.launch()
        await(app.text(R.string.problem_server))
        app.servers.of(A).failWith(null)
        compose.onNodeWithText(app.text(R.string.try_again)).performClick()
        awaitGone(app.text(R.string.problem_server))
    }

    @Test
    fun withoutNetworkOneLineIsEnough() {
        app.addAccount(A)
        app.addAccount(B)
        app.online.value = false
        app.servers.of(A).failWith(MailProblem.NO_CONNECTION)
        app.servers.of(B).failWith(MailProblem.NO_CONNECTION)
        fetch()
        app.launch()
        await(app.text(R.string.offline))
        awaitFetched()
        compose.onAllNodesWithText(app.text(R.string.problem_no_connection), substring = true).assertCountEquals(0)
        app.online.value = true
        await(app.text(R.string.problem_no_connection))
    }

    @Test
    fun loadOlderDisappearsWhenEverythingIsThere() {
        app.addAccount(A)
        repeat(250) { app.servers.of(A).inbox += FakeMessage(it + 1L) }
        fetch()
        app.launch()
        await("Subject 250")
        compose.onNodeWithTag("messages").performScrollToNode(hasText(app.text(R.string.load_older)))
        compose.onNodeWithText(app.text(R.string.load_older)).performClick()
        compose.waitUntil(15_000) { runBlocking { app.db.folders().ofAccount(1).first { it.kind == FolderKind.INBOX }.complete } }
        awaitGone(app.text(R.string.load_older))
        compose.onNodeWithTag("messages").performScrollToNode(hasText("Subject 1"))
    }

    @Test
    fun newMessagesDoNotMoveTheReader() {
        app.addAccount(A)
        repeat(100) { app.servers.of(A).inbox += FakeMessage(it + 1L) }
        fetch()
        app.launch()
        await("Subject 100")
        compose.onNodeWithTag("messages").performScrollToIndex(50)
        val before = compose.onNodeWithText("Subject 50").fetchSemanticsNode().positionInRoot
        app.servers.of(A).inbox += FakeMessage(101)
        fetch()
        compose.waitForIdle()
        assertEquals(before, compose.onNodeWithText("Subject 50").fetchSemanticsNode().positionInRoot)
        compose.onNodeWithTag("messages").performScrollToIndex(0)
        await("Subject 101")
        app.servers.of(A).inbox += FakeMessage(102)
        fetch()
        await("Subject 102") // at the top new messages come into view
        compose.onNodeWithText("Subject 102").assertIsDisplayed()
    }

    private fun reply(uid: Long, to: Long, seen: Boolean = false, subject: String = "Subject $uid") =
        FakeMessage(uid, subject, inReplyTo = "<$to@example.org>", flags = Flags(seen, flagged = false, answered = false))

    @Test
    fun aConversationIsOneRow() {
        app.addAccount(A)
        app.servers.of(A).inbox += listOf(FakeMessage(1), reply(2, to = 1), reply(3, to = 2), FakeMessage(4))
        fetch()
        app.launch()
        await("Subject 3")
        compose.onNodeWithContentDescription(app.context.resources.getQuantityString(R.plurals.messages, 3, 3), useUnmergedTree = true).assertExists()
        for (inside in listOf("Subject 1", "Subject 2")) compose.onAllNodesWithText(inside).assertCountEquals(0)
        compose.onNodeWithText("Subject 4").assertIsDisplayed()
    }

    @Test
    fun aReplyMovesTheConversationUpAndMakesItUnread() {
        app.addAccount(A)
        val seen = Flags(seen = true, flagged = false, answered = false)
        app.servers.of(A).inbox += listOf(FakeMessage(1, flags = seen), FakeMessage(2, flags = seen))
        fetch()
        app.launch()
        await("Subject 1")
        compose.onAllNodesWithContentDescription(app.text(R.string.unread), useUnmergedTree = true).assertCountEquals(0)
        app.servers.of(A).inbox += reply(3, to = 1)
        fetch()
        await("Subject 3")
        compose.onNodeWithContentDescription(app.text(R.string.unread), useUnmergedTree = true).assertExists()
        fun top(text: String) = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
        assertTrue(top("Subject 3") < top("Subject 2"))
    }

    @Test
    fun aConversationThatMovesUpDoesNotTakeTheReaderAlong() {
        app.addAccount(A)
        repeat(100) { app.servers.of(A).inbox += FakeMessage(it + 1L) }
        fetch()
        app.launch()
        await("Subject 100")
        compose.onNodeWithTag("messages").performScrollToIndex(50) // Subject 50 is the first row
        app.servers.of(A).inbox += reply(101, to = 50)
        fetch()
        awaitGone("Subject 50")
        compose.onNodeWithText("Subject 49").assertIsDisplayed()
        compose.onAllNodesWithText("Subject 101").assertCountEquals(0)
    }

    @Test
    fun turningThePhoneDoesNotFetchAgain() {
        app.addAccount(A)
        val answer = CompletableDeferred<Unit>()
        app.servers.of(A).before = { if (it.startsWith("window")) answer.await() }
        val scenario = app.launch()
        await(app.text(R.string.loading_messages))
        scenario.recreate()
        await(app.text(R.string.loading_messages))
        answer.complete(Unit)
        awaitGone(app.text(R.string.loading_messages))
        scenario.recreate()
        compose.waitUntilAtLeastOneExists(hasTestTag("messages"), 10_000)
        compose.onAllNodesWithText(app.text(R.string.no_messages)).assertCountEquals(0) // an empty inbox says nothing
        assertEquals(1, app.servers.of(A).log.count { it.startsWith("window INBOX") })
    }

    @Test
    fun foldersOpenFromTheMenu() {
        val a = app.addAccount(A)
        app.addAccount(B)
        val mailbox = app.servers.of(A)
        mailbox.folders["Zoo"] = mutableListOf(FakeMessage(5, "In the zoo"))
        mailbox.folders["Trash"] = mutableListOf()
        mailbox.kinds["Trash"] = FolderKind.TRASH
        fetch()
        app.launch()
        openDrawer()
        await(app.text(R.string.shared_inbox))
        await(app.text(R.string.folder_trash))
        compose.onNodeWithText("Zoo").performClick()
        await("In the zoo")
        assertTrue(runBlocking { app.db.folders().ofAccount(a) }.any { it.name == "Zoo" && it.fetchedAt != null })
    }

    @Test
    fun separateInboxesHideTheSharedOne() {
        app.addAccount(A)
        app.addAccount(B)
        app.servers.of(A).inbox += FakeMessage(1, "Only a")
        app.servers.of(B).inbox += FakeMessage(1, "Only b")
        fetch()
        runBlocking { app.settings.setSeparateInboxes(true) }
        app.launch()
        await("Only a")
        compose.onAllNodesWithText("Only b").assertCountEquals(0)
        openDrawer()
        compose.onAllNodesWithText(app.text(R.string.shared_inbox)).assertCountEquals(0)
    }

    @Test
    fun aLongListReachesItsEnd() {
        val a = app.addAccount(A)
        fetch()
        runBlocking {
            val inbox = app.db.folders().ofAccount(a).first { it.kind == FolderKind.INBOX }
            app.db.messages().insert((1L..2_000L).map { messageRow(inbox.id, it) })
        }
        app.launch()
        await("Subject 2000")
        val start = System.nanoTime()
        for (index in 0 until 2_000 step 100) compose.onNodeWithTag("messages").performScrollToIndex(index)
        compose.onNodeWithTag("messages").performScrollToIndex(1_999)
        compose.onNodeWithText("Subject 1").assertIsDisplayed()
        assertTrue((System.nanoTime() - start) / 1_000_000 < 10_000)
    }

    @Test
    fun unreadIsSaidAndNotOnlyShown() {
        app.addAccount(A)
        app.servers.of(A).inbox += FakeMessage(1, "New one")
        app.launch()
        await("New one")
        compose.onNodeWithContentDescription(app.text(R.string.unread), useUnmergedTree = true).assertExists()
    }

    @Test
    fun aServerWithoutPushIsExplainedOnce() {
        val a = app.addAccount(A)
        runBlocking {
            app.db.accounts().setPush(a, true)
            app.db.accounts().setPushRefused(a)
        }
        app.launch()
        await(app.text(R.string.push_refused, A))
        compose.onNodeWithText(app.text(R.string.understood)).performClick()
        awaitGone(app.text(R.string.push_refused, A))
        assertEquals(false, runBlocking { app.db.accounts().get(a) }!!.run { push || pushRefused })
    }
}
