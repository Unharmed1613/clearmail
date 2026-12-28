package eu.clearmail.app.ui

import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.R
import eu.clearmail.app.compose.ContactSearch
import eu.clearmail.app.data.IdentityEntity
import eu.clearmail.app.data.OutgoingState
import eu.clearmail.app.mail.MailAddress
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.sync.FakeMessage
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "a@example.org"

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ComposeScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = TestApp()
    private val dao = app.db.outgoing()

    @After fun tearDown() = app.close()

    private fun await(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun await(id: Int) = await(app.text(id))
    private fun awaitList() = compose.waitUntilAtLeastOneExists(hasContentDescription(app.text(R.string.write)), 10_000)
    private fun awaitTag(tag: String) = compose.waitUntilAtLeastOneExists(hasTestTag(tag), 10_000)
    private fun awaitReply() = compose.waitUntilAtLeastOneExists(hasContentDescription(app.text(R.string.reply)), 10_000)
    private fun tapReply() = compose.onNodeWithContentDescription(app.text(R.string.reply)).performScrollTo().performClick()
    private fun tap(id: Int) = compose.onNodeWithText(app.text(id)).performClick()
    private fun tapIcon(id: Int) = compose.onNodeWithContentDescription(app.text(id)).performClick()
    private fun to() = compose.onNodeWithTag("recipients ${app.text(R.string.to_label)}")
    private fun written(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private fun rows() = runBlocking { dao.allIds().mapNotNull { dao.get(it) } }

    /** Opens the window for writing from the list. */
    private fun write() {
        app.launch()
        awaitList()
        compose.onNodeWithContentDescription(app.text(R.string.write)).performClick()
        awaitTag("text")
    }

    private fun openMessage(message: FakeMessage) {
        app.servers.of(A).inbox += message
        runBlocking { app.engine.refreshInboxes() }
        app.launch()
        await(message.subject!!)
        compose.onNodeWithText(message.subject).performClick()
        awaitReply()
    }

    @Test
    fun aMessageIsWrittenAndSent() {
        app.addAccount(A)
        runBlocking { app.settings.setUndoSeconds(0) }
        write()
        to().performTextInput("Berg, Anna <anna@example.org>")
        await("Berg, Anna")
        compose.onNodeWithTag("subject").performTextInput("Hello")
        compose.onNodeWithTag("text").performTextInput("Hi Anna")
        val send = compose.onNodeWithContentDescription(app.text(R.string.send))
        send.performClick()
        runCatching { send.performClick() } // a hurried second tap
        compose.waitUntil(15_000) { app.sender.accepted.isNotEmpty() && rows().isEmpty() }
        val mail = app.sender.accepted.single()
        assertEquals(listOf(MailAddress("anna@example.org", "Berg, Anna")), mail.to)
        assertEquals("Hello|Hi Anna", "${mail.subject}|${mail.text}")
    }

    @Test
    fun whatIsMissingIsSaidBeforeSending() {
        app.addAccount(A)
        write()
        tapIcon(R.string.send)
        await(R.string.no_recipient)
        to().performTextInput("nonsense")
        tapIcon(R.string.send)
        await(R.string.address_invalid)
        assertEquals("nonsense", written("recipients ${app.text(R.string.to_label)}"))
        to().performTextInput("@example.org")
        to().performImeAction()
        tapIcon(R.string.send)
        await(R.string.send_without_subject)
        tap(R.string.cancel)
        assertEquals(OutgoingState.DRAFT, rows().single().state)
    }

    @Test
    fun aForgottenAttachmentIsAskedForOnce() {
        app.addAccount(A)
        runBlocking { app.settings.setUndoSeconds(0) }
        write()
        to().performTextInput("anna@example.org,")
        compose.onNodeWithTag("text").performTextInput("The list is attached.")
        tapIcon(R.string.send)
        await(R.string.send_without_subject)
        tap(R.string.send)
        await(R.string.attachment_forgotten)
        tap(R.string.back)
        compose.waitUntilDoesNotExist(hasText(app.text(R.string.attachment_forgotten)), 5_000)
        assertEquals(OutgoingState.DRAFT, rows().single().state)
        compose.onNodeWithTag("subject").performTextInput("List")
        tapIcon(R.string.send)
        await(R.string.attachment_forgotten)
        tap(R.string.send_anyway)
        compose.waitUntil(15_000) { app.sender.accepted.isNotEmpty() && rows().isEmpty() }
        assertEquals("The list is attached.", app.sender.accepted.single().text)
    }

    @Test
    fun withAFileNobodyIsAsked() {
        app.addAccount(A)
        runBlocking { app.settings.setUndoSeconds(0) }
        write()
        to().performTextInput("anna@example.org,")
        compose.onNodeWithTag("subject").performTextInput("List")
        compose.onNodeWithTag("text").performTextInput("The list is attached.")
        val id = rows().single().id
        runBlocking { app.graph.draftMaker.attach(id, "a.txt", "text/plain") { "x".byteInputStream() } }
        await("a.txt")
        tapIcon(R.string.send)
        compose.waitUntil(15_000) { app.sender.accepted.isNotEmpty() }
    }

    @Test
    fun turningThePhoneLosesNothing() {
        app.addAccount(A)
        write()
        to().performTextInput("anna@example.org,")
        compose.onNodeWithTag("text").performTextInput("Draft text")
        val id = rows().single().id
        runBlocking { app.graph.draftMaker.attach(id, "a.txt", "text/plain") { "x".byteInputStream() } }
        await("a.txt")
        app.recreate()
        awaitTag("text")
        await("anna@example.org")
        await("a.txt")
        assertEquals("Draft text", written("text"))
    }

    @Test
    fun theDatabaseAloneBringsEverythingBack() {
        app.addAccount(A)
        val scenario = run { write(); app.scenario!! }
        to().performTextInput("anna@example.org, ")
        compose.onNodeWithTag("text").performTextInput("Draft text")
        scenario.moveToState(Lifecycle.State.CREATED) // to the background
        compose.waitUntil(10_000) { rows().single().text == "Draft text" }
        assertEquals("anna@example.org", rows().single().toList)
    }

    @Test
    fun anEmptyWindowLeavesNothing() {
        app.addAccount(A)
        write()
        tapIcon(R.string.back)
        awaitList()
        compose.waitUntil(10_000) { rows().isEmpty() }
    }

    @Test
    fun goingBackKeepsTheDraftUntilItIsDiscarded() {
        app.addAccount(A)
        write()
        compose.onNodeWithTag("subject").performTextInput("Later")
        tapIcon(R.string.back)
        await(R.string.draft_saved)
        compose.waitUntil(10_000) { app.servers.of(A).folders["Drafts"]?.size == 1 || rows().single().subject == "Later" }
        val id = rows().single().id
        runBlocking { app.graph.drafts.discard(id) }
        assertTrue(rows().isEmpty())
    }

    @Test
    fun aReplyOfflineQuotesTheMessage() {
        app.addAccount(A)
        app.servers.of(A).inbox += FakeMessage(1, "Question", text = "How are you?")
        runBlocking { app.engine.refreshInboxes() }
        app.servers.of(A).failWith(MailProblem.NO_CONNECTION)
        app.launch()
        await("Question")
        compose.onNodeWithText("Question").performClick()
        awaitReply()
        tapReply()
        awaitTag("text")
        await("Anna Berg")
        assertTrue(written("text").endsWith("> How are you?"))
        assertEquals("Re: Question", written("subject"))
    }

    @Test
    fun aLongQuoteStaysUsable() {
        app.addAccount(A)
        openMessage(FakeMessage(1, "Long", text = "A line of this long message.\n".repeat(4_000)))
        tapReply()
        awaitTag("text")
        val before = System.nanoTime()
        compose.onNodeWithTag("text").performTextInput("Short answer")
        compose.waitForIdle()
        val millis = (System.nanoTime() - before) / 1_000_000
        android.util.Log.i("ComposeScreenTest", "input in $millis ms")
        assertTrue("$millis ms", millis < 5_000)
        app.scenario!!.moveToState(Lifecycle.State.CREATED)
        compose.waitUntil(10_000) { rows().single().text.startsWith("Short answer") }
        app.scenario!!.moveToState(Lifecycle.State.RESUMED)
        awaitTag("text")
        assertTrue(written("text").length > 90_000)
    }

    @Test
    fun allAreAnsweredOnlyIfThereAreMore() {
        app.addAccount(A)
        openMessage(FakeMessage(1, "Only me", to = A))
        tapIcon(R.string.more)
        compose.onAllNodesWithText(app.text(R.string.reply_all)).assertCountEquals(0)
        app.recreate() // closes the menu
        awaitReply()
        tapIcon(R.string.back)
        app.servers.of(A).inbox += FakeMessage(2, "Many", to = "$A, bo@example.org")
        runBlocking { app.engine.refreshInboxes() }
        await("Many")
        compose.onNodeWithText("Many").performClick()
        awaitReply()
        tapIcon(R.string.more)
        await(R.string.reply_all)
        tap(R.string.reply_all)
        await("bo@example.org")
    }

    @Test
    fun contactsAreSearchedOnlyWithPermission() {
        val asked = AtomicInteger()
        app.contacts = ContactSearch { asked.incrementAndGet(); emptyList() }
        val account = app.addAccount(A)
        runBlocking { app.db.correspondents().written(account, "anna@example.org", "Anna Berg", 1) }
        write()
        assertEquals(0, asked.get())
        to().performTextInput("ann")
        await("Anna Berg")
        await(R.string.suggest_contacts) // the test app does not have the permission
        compose.onNodeWithText("anna@example.org").performClick()
        compose.waitUntilDoesNotExist(hasTestTag("suggestions"), 5_000)
        compose.onNodeWithText("Anna Berg").assertIsDisplayed()
    }

    @Test
    fun theDefaultSenderAndTheSignatureCount() {
        val account = app.addAccount(A)
        runBlocking {
            app.db.identities().insert(IdentityEntity(accountId = account, name = "Max", address = "alias@example.org", position = -1))
            app.db.accounts().setSignature(account, "Greetings")
        }
        write()
        await("alias@example.org")
        assertEquals("\n\n-- \nGreetings", written("text"))
        runBlocking { app.db.accounts().setSignature(account, "Other") }
        compose.onNodeWithTag("text").performTextInput("Hi")
        assertEquals("Hi\n\n-- \nGreetings", written("text"))
        runBlocking { app.db.identities().delete(app.db.identities().ofAccount(account).first().id) }
        tapIcon(R.string.back)
        await(R.string.draft_saved)
        assertNull(rows().single().identityId)
    }

    @Test
    fun openingAMessageSendsNothing() {
        app.addAccount(A)
        openMessage(FakeMessage(1, "Just read"))
        assertTrue(rows().isEmpty())
        assertTrue(runBlocking { dao.waiting().first() }.isEmpty() && app.sender.attempts.isEmpty())
    }

    @Test
    fun aDraftSentElsewhereCloses() {
        app.addAccount(A)
        write()
        to().performTextInput("anna@example.org,")
        compose.waitUntil(10_000) { rows().single().toList == "anna@example.org" }
        runBlocking { app.settings.setUndoSeconds(30); app.graph.outbox.submit(rows().single().id) }
        awaitList()
        assertEquals(OutgoingState.WAITING, rows().single().state)
    }

    @Test
    fun filesOnTheirWayHoldUpTheMessage() {
        app.addAccount(A)
        write()
        to().performTextInput("anna@example.org,")
        compose.onNodeWithTag("subject").performTextInput("Hello")
        val goOn = kotlinx.coroutines.CompletableDeferred<Unit>()
        app.graph.draftMaker.attachingTo(rows().single().id, app.graph.scope) { goOn.await() }
        await(R.string.attachment_loading)
        tapIcon(R.string.send)
        compose.waitForIdle()
        assertEquals(OutgoingState.DRAFT, rows().single().state)
        goOn.complete(Unit)
        compose.waitUntil(10_000) { app.graph.draftMaker.attaching.value.isEmpty() }
        tapIcon(R.string.send)
        await(R.string.undo)
    }
}
