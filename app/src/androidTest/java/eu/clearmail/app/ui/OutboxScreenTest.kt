package eu.clearmail.app.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.R
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.OutgoingEntity
import eu.clearmail.app.data.OutgoingState
import eu.clearmail.app.data.SendProblem
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.sync.FakeMessage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "a@example.org"

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class OutboxScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = TestApp()
    private val dao = app.db.outgoing()

    @After fun tearDown() = app.close()

    private fun await(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun await(id: Int) = await(app.text(id))
    private fun awaitList() = compose.waitUntilAtLeastOneExists(hasContentDescription(app.text(R.string.write)), 10_000)
    private fun tap(text: String) = compose.onNodeWithText(text).performClick()
    private fun openDrawer() {
        compose.waitUntilAtLeastOneExists(hasTestTag("menu"), 10_000)
        compose.onNodeWithTag("menu").performClick()
    }
    private suspend fun row(account: Long, state: OutgoingState, problem: SendProblem? = null, subject: String = "$state $problem") = dao.insert(
        OutgoingEntity(
            accountId = account, state = state, problem = problem, subject = subject, toList = "Anna <anna@example.org>", text = "Text",
            serverText = "550 not wanted", changedAt = 5, messageIdHeader = "<x@example.org>", sentAt = 5,
            // far enough ahead that nothing is sent during the test, but not a clock that was set back
            sendAt = System.currentTimeMillis() + 50_000,
        ),
    )

    @Test
    fun everyStateSaysWhatItIsAndWhatCanBeDone() {
        val account = app.addAccount(A)
        app.servers.of(A).failWith(MailProblem.NO_CONNECTION)
        val texts = mapOf(
            (OutgoingState.WAITING to null) to listOf(R.string.send_waiting, R.string.edit, R.string.send_now),
            (OutgoingState.FAILED to SendProblem.SIGN_IN) to listOf(R.string.problem_sign_in, R.string.change_password, R.string.try_again),
            (OutgoingState.FAILED to SendProblem.REFUSED) to listOf(R.string.send_refused, R.string.edit),
            (OutgoingState.FAILED to SendProblem.TOO_LARGE) to listOf(R.string.send_too_large),
            (OutgoingState.FAILED to SendProblem.FILE_MISSING) to listOf(R.string.send_file_missing),
            (OutgoingState.UNCLEAR to null) to listOf(R.string.send_unclear, R.string.send_again, R.string.file_as_sent),
            (OutgoingState.FILING to null) to listOf(R.string.send_filing, R.string.remove_without_copy),
        )
        runBlocking { for (key in texts.keys) row(account, key.first, key.second) }
        app.launch()
        await(app.context.resources.getQuantityString(R.plurals.not_sent, 5, 5))
        tap(app.text(R.string.view))
        compose.waitUntilAtLeastOneExists(hasTestTag("outbox"), 10_000)
        val list = compose.onNodeWithTag("outbox")
        for (text in texts.values.flatten()) list.performScrollToNode(hasText(app.text(text)))
        list.performScrollToNode(hasText("550 not wanted"))
        assertTrue(app.sender.attempts.isEmpty())
    }

    @Test
    fun undoBringsTheMessageBackEvenAfterTurningThePhone() {
        app.addAccount(A)
        runBlocking { app.settings.setUndoSeconds(30) }
        app.launch()
        awaitList()
        compose.onNodeWithContentDescription(app.text(R.string.write)).performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("text"), 10_000)
        compose.onNodeWithTag("recipients ${app.text(R.string.to_label)}").performTextInput("anna@example.org,")
        compose.onNodeWithTag("subject").performTextInput("Hello")
        compose.onNodeWithTag("text").performTextInput("Hi Anna")
        val id = runBlocking { dao.allIds().single() }
        runBlocking { app.graph.draftMaker.attach(id, "a.txt", "text/plain") { "x".byteInputStream() } }
        await("a.txt")
        compose.onNodeWithContentDescription(app.text(R.string.send)).performClick()
        await(R.string.undo)
        app.recreate()
        await(R.string.undo)
        tap(app.text(R.string.undo))
        await("Hi Anna")
        await("a.txt")
        assertEquals(OutgoingState.DRAFT, runBlocking { dao.get(id)!!.state })
        assertTrue(app.sender.attempts.isEmpty())
    }

    @Test
    fun aDraftIsInItsFolderOnce() {
        val account = app.addAccount(A)
        runBlocking {
            app.engine.refreshInboxes()
            val id = app.graph.draftMaker.new(account)
            dao.write(id, "Anna <anna@example.org>", "", "", "My draft", "Text", 5)
            app.graph.drafts.closed(id, changed = true)
            app.servers.of(A).folders.getValue("Drafts") += FakeMessage(90, "From elsewhere", to = "bo@example.org")
            app.engine.refreshFolder(app.db.folders().ofAccount(account).single { it.kind == FolderKind.DRAFTS }.id)
        }
        app.launch()
        awaitList()
        openDrawer()
        tap(app.text(R.string.folder_drafts))
        await("My draft")
        await("From elsewhere")
        await(app.text(R.string.to, "bo@example.org"))
        compose.onAllNodesWithText("My draft").assertCountEquals(1)
        tap("From elsewhere")
        compose.waitUntilAtLeastOneExists(hasTestTag("subject"), 10_000)
        assertEquals(2, runBlocking { dao.allIds().size })
    }

    @Test
    fun withoutAFolderDraftsAreInTheOutbox() {
        app.servers.of(A).createsFolders = false
        val account = app.addAccount(A)
        runBlocking {
            app.engine.refreshInboxes()
            row(account, OutgoingState.DRAFT, subject = "Homeless")
        }
        app.launch()
        awaitList()
        openDrawer()
        await(R.string.outbox)
        tap(app.text(R.string.outbox))
        await("Homeless")
        tap("Homeless")
        compose.waitUntilAtLeastOneExists(hasTestTag("text"), 10_000)
    }
}
