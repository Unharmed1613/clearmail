package eu.clearmail.app.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.R
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.sync.FakeMessage
import eu.clearmail.app.sync.MoveKind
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
class SearchScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = TestApp()

    @After fun tearDown() = app.close()

    private fun await(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun awaitGone(text: String) = compose.waitUntilDoesNotExist(hasText(text, substring = true), 10_000)
    private fun fetch() = runBlocking { app.engine.refreshInboxes() }
    private fun back() = app.scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }.let { }

    private fun openSearch() {
        app.launch()
        compose.waitUntilAtLeastOneExists(hasTestTag("menu"), 10_000)
        compose.onNodeWithContentDescription(app.text(R.string.search)).performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("search text"), 10_000)
    }

    private fun type(text: String) = compose.onNodeWithTag("search text").performTextReplacement(text)

    @Test
    fun typingFindsAndTouchingOpens() {
        app.addAccount(A)
        app.servers.of(A).inbox += listOf(
            FakeMessage(1, "Harbour", flags = eu.clearmail.app.mail.Flags(false, false, false)),
            FakeMessage(2, "Re: Harbour", inReplyTo = "<1@example.org>", fromName = "Ben", fromAddress = "ben@example.org"),
            FakeMessage(3, "Lighthouse"),
        )
        fetch()
        openSearch()
        compose.onNodeWithTag("search text").assertIsFocused()
        type("harb")
        await("Re: Harbour")
        awaitGone("Lighthouse")
        compose.onAllNodesWithText(app.text(R.string.inbox), substring = true).assertCountEquals(2) // each hit names its folder
        compose.onNodeWithText("Re: Harbour").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("open message"), 10_000)
        await("ben@example.org") // the hit is open, not the oldest unread one
        back()
        compose.waitUntilAtLeastOneExists(hasTestTag("search text"), 10_000)
        compose.onNodeWithTag("search text").assertTextContains("harb")
        await("Re: Harbour")
        app.recreate()
        compose.waitUntilAtLeastOneExists(hasTestTag("search text"), 10_000)
        compose.onNodeWithTag("search text").assertTextContains("harb")
        back()
        compose.waitUntilAtLeastOneExists(hasTestTag("menu"), 10_000)
        compose.onNodeWithContentDescription(app.text(R.string.search)).performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("search text"), 10_000)
        compose.onAllNodesWithText("harb").assertCountEquals(0) // it was closed
    }

    @Test
    fun allAccountsAreSearchedAndNamed() {
        app.addAccount(A)
        app.addAccount(B)
        app.servers.of(A).inbox += FakeMessage(1, "Harbour of a")
        app.servers.of(B).inbox += FakeMessage(1, "Harbour of b")
        fetch()
        val id = runBlocking { app.idsShownIn(app.db.folders().ofAccount(2).first { it.kind == FolderKind.INBOX }.id) }.single()
        runBlocking { app.graph.moves.move(setOf(id), MoveKind.TRASH) }
        openSearch()
        type("harbour")
        await("Harbour of a")
        await("Harbour of b")
        await("${app.text(R.string.inbox)} · $A")
        await("${app.text(R.string.folder_trash)} · $B")
    }

    @Test
    fun theSameMessageIsFoundOnce() {
        app.addAccount(A)
        val message = FakeMessage(1, "Harbour")
        app.servers.of(A).inbox += message
        app.servers.of(A).folders["Sent"] = mutableListOf(message.withUid(5))
        app.servers.of(A).kinds["Sent"] = FolderKind.SENT
        fetch()
        openSearch()
        type("harbour")
        await(app.text(R.string.inbox))
        compose.onAllNodesWithTag("hit").assertCountEquals(1)
    }

    private fun serverHits() = app.servers.of(A).log.count { it.startsWith("search") }

    private fun oldMessage() {
        app.addAccount(A)
        repeat(210) { app.servers.of(A).inbox += FakeMessage(it + 1L, if (it == 2) "Harbour long ago" else "Subject ${it + 1}") }
        fetch()
    }

    @Test
    fun theServerIsAskedOnlyWhenToldTo() {
        oldMessage()
        openSearch()
        type("harbour")
        await(app.text(R.string.nothing_found))
        assertEquals(0, serverHits())
        compose.onNodeWithText(app.text(R.string.search_server)).performClick()
        await("Harbour long ago")
        awaitGone(app.text(R.string.searching_server))
        compose.onAllNodesWithText(app.text(R.string.nothing_found)).assertCountEquals(0)
        compose.onNodeWithText("Harbour long ago").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("open message"), 10_000)
        back()
        await("Harbour long ago")
        back()
        compose.waitUntilAtLeastOneExists(hasTestTag("menu"), 10_000)
        compose.onAllNodesWithText("Harbour long ago").assertCountEquals(0)
    }

    @Test
    fun theSearchKeyAsksTheServerAndNewInputStopsIt() {
        oldMessage()
        openSearch()
        type("harbour")
        await(app.text(R.string.nothing_found))
        app.servers.of(A).before = { if (it.startsWith("search")) kotlinx.coroutines.awaitCancellation() }
        compose.onNodeWithTag("search text").performImeAction()
        await(app.text(R.string.searching_server))
        type("harbours")
        awaitGone(app.text(R.string.searching_server))
        app.servers.of(A).before = {}
        await(app.text(R.string.search_server))
        assertEquals(1, serverHits())
        runBlocking { kotlinx.coroutines.withTimeout(5_000) { app.engine.refreshInboxes() } } // the account is free again
    }

    @Test
    fun problemsAreNamedByAccount() {
        app.addAccount(A)
        fetch()
        openSearch()
        type("harbour")
        await(app.text(R.string.search_server))
        app.servers.of(A).failWith(MailProblem.NO_CONNECTION)
        compose.onNodeWithText(app.text(R.string.search_server)).performClick()
        await(app.text(R.string.problem_of_account, A, app.text(R.string.problem_no_connection)))
        app.servers.of(A).failWith(null)
        app.servers.of(A).inbox += FakeMessage(1, "Harbour")
        compose.onNodeWithText(app.text(R.string.try_again)).performClick()
        await("Harbour")
        awaitGone(app.text(R.string.problem_no_connection))
        app.online.value = false
        type("harb")
        await(app.text(R.string.searched_offline))
        compose.onAllNodesWithText(app.text(R.string.search_server)).assertCountEquals(0)
    }

    @Test
    fun strangeInputDoesNoHarm() {
        app.addAccount(A)
        app.servers.of(A).inbox += FakeMessage(1, "Harbour")
        fetch()
        openSearch()
        for (text in listOf("\"", "*", "-", "OR", "max@example.org", "a\"b*(c", "'; DROP TABLE messages; --")) {
            type(text)
            Thread.sleep(300)
            compose.waitForIdle()
        }
        type("harb")
        await("Harbour")
        compose.onNodeWithContentDescription(app.text(R.string.clear_search)).performClick()
        awaitGone("Harbour")
        compose.onNodeWithTag("search text").performTextInput("nothing like this")
        await(app.text(R.string.nothing_found))
        assertTrue(app.servers.of(A).log.none { it.startsWith("search") })
    }
}
