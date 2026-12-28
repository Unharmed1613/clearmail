package eu.clearmail.app.ui

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.R
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.messageRow
import eu.clearmail.app.mail.Flags
import eu.clearmail.app.mail.MailException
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
class ConversationScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = TestApp()
    private var account = 0L

    @After fun tearDown() = app.close()

    private fun await(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun awaitGone(text: String) = compose.waitUntilDoesNotExist(hasText(text, substring = true), 10_000)
    private fun fetch() = runBlocking { app.engine.refreshInboxes() }
    private fun plural(id: Int, count: Int) = app.context.resources.getQuantityString(id, count, count)
    private fun folder(kind: FolderKind) = runBlocking { app.db.folders().ofAccount(account) }.first { it.kind == kind }.id
    private fun shownIn(kind: FolderKind) = runBlocking { app.idsShownIn(folder(kind)) }
    private fun message(uid: Long, name: String, seen: Boolean, to: Long? = 1, subject: String = "Meeting") = FakeMessage(
        uid, subject, text = "Text of $name", fromName = name, fromAddress = "${name.lowercase()}@example.org",
        inReplyTo = to?.takeIf { it != uid }?.let { "<$it@example.org>" }, flags = Flags(seen, flagged = false, answered = false),
    )

    /** Opened from the inbox. */
    private fun open(vararg messages: FakeMessage, sent: List<FakeMessage> = emptyList()) {
        account = app.addAccount(A)
        app.servers.of(A).inbox += messages
        app.servers.of(A).folders["Sent"] = sent.toMutableList()
        app.servers.of(A).kinds["Sent"] = FolderKind.SENT
        fetch()
        app.launch()
        await("Meeting")
        compose.onNodeWithText("Meeting").performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("open message"), 10_000)
    }

    /** Only the message that is open shows the address of its sender. */
    private fun assertOpen(name: String) {
        await("${name.lowercase()}@example.org")
        compose.onAllNodesWithTag("open message").assertCountEquals(1)
        compose.onAllNodesWithText("@example.org", substring = true).assertCountEquals(2) // sender and recipient of this one
    }

    @Test
    fun theOldestUnreadMessageIsOpenAndOnlyItBecomesRead() {
        open(message(1, "Anna", true), message(2, "Ben", false), message(3, "Carl", false))
        assertOpen("Ben")
        compose.waitUntil(5_000) { app.servers.of(A).inbox[1].flags.seen }
        assertEquals(listOf(true, true, false), app.servers.of(A).inbox.map { it.flags.seen })
    }

    @Test
    fun withoutUnreadMessagesTheNewestIsOpen() {
        open(message(1, "Anna", true), message(2, "Ben", true))
        assertOpen("Ben")
        compose.onNodeWithText("Anna").performClick()
        assertOpen("Anna")
        app.recreate()
        assertOpen("Anna")
    }

    @Test
    fun onlyOneMessageHasAWebView() {
        open(message(1, "Anna", true), message(2, "Ben", true))
        compose.waitUntil(20_000) { webViews() == 1 }
        compose.onNodeWithText("Anna").performClick()
        assertOpen("Anna")
        compose.waitUntil(20_000) { webViews() == 1 }
    }

    private fun webViews(): Int {
        var count = 0
        app.scenario!!.onActivity { count = count(it.window.decorView) }
        return count
    }

    private fun count(view: View): Int =
        if (view is WebView) 1 else (view as? ViewGroup)?.let { group -> (0 until group.childCount).sumOf { count(group.getChildAt(it)) } } ?: 0

    @Test
    fun ownRepliesAreShownAndStayWhenArchiving() {
        val own = FakeMessage(9, "Re: Meeting", fromName = "Max", fromAddress = A, inReplyTo = "<1@example.org>", flags = Flags(true, false, false))
        open(message(1, "Anna", true), message(10, "Ben", true), sent = listOf(own))
        await(app.text(R.string.me))
        compose.onNodeWithContentDescription(app.text(R.string.archive)).performClick()
        await(plural(R.plurals.archived, 2))
        compose.waitUntilAtLeastOneExists(hasTestTag("menu"), 10_000) // back in the list
        assertEquals(2, shownIn(FolderKind.ARCHIVE).size)
        assertEquals(1, shownIn(FolderKind.SENT).size)
        compose.onNodeWithText(app.text(R.string.undo)).performClick()
        await("Meeting")
    }

    @Test
    fun deletingOneMessageLeavesTheOthers() {
        open(message(1, "Anna", true), message(2, "Ben", true))
        assertOpen("Ben")
        fromMenu(R.string.delete_this)
        awaitGone("Ben")
        assertOpen("Anna")
        assertEquals(1 to 1, shownIn(FolderKind.INBOX).size to shownIn(FolderKind.TRASH).size)
        compose.onNodeWithContentDescription(app.text(R.string.delete)).performClick() // only one is left: the button does it
        compose.waitUntilAtLeastOneExists(hasTestTag("menu"), 10_000) // nothing left to read
    }

    @Test
    fun manyMessagesAboveAreFolded() {
        open(*(1L..8L).map { message(it, "Person$it", true) }.toTypedArray())
        assertOpen("Person8")
        compose.onNodeWithText("Person1").assertExists()
        compose.onNodeWithText("Person7").assertExists()
        compose.onAllNodesWithText("Person4").assertCountEquals(0)
        compose.onNodeWithText(plural(R.plurals.more_messages, 5)).performScrollTo().performClick()
        for (i in 1..7) compose.onNodeWithText("Person$i").assertExists()
    }

    @Test
    fun aMessageThatArrivesAppearsBelow() {
        open(message(1, "Anna", true), message(2, "Ben", true))
        assertOpen("Ben")
        compose.waitUntil(20_000) { webViews() == 1 }
        val before = compose.onNodeWithTag("open message").fetchSemanticsNode().positionInRoot
        app.servers.of(A).inbox += message(3, "Carl", false)
        fetch()
        await("Carl")
        assertOpen("Ben")
        assertEquals(before, compose.onNodeWithTag("open message").fetchSemanticsNode().positionInRoot)
        fun top(matcher: androidx.compose.ui.test.SemanticsMatcher) = compose.onNode(matcher).fetchSemanticsNode().positionInRoot.y
        assertTrue(top(hasText("Carl")) > top(hasTestTag("open message")))
    }

    @Test
    fun theOpenMessageStaysWhenItDisappearsElsewhere() {
        open(message(1, "Anna", true), message(2, "Ben", true))
        assertOpen("Ben")
        app.servers.of(A).inbox.removeAll { it.uid == 2L }
        fetch()
        compose.waitUntil(5_000) { shownIn(FolderKind.INBOX).size == 1 }
        compose.waitForIdle()
        assertOpen("Ben")
        compose.onNodeWithText("Anna").performClick()
        assertOpen("Anna")
        awaitGone("Ben")
    }

    @Test
    fun theSameMessageInTwoFoldersIsShownOnce() {
        val twice = message(2, "Ben", true)
        open(message(1, "Anna", true), twice, sent = listOf(twice.withUid(20)))
        assertOpen("Ben")
        compose.onNodeWithText("Anna").performClick()
        assertOpen("Anna")
        compose.onAllNodesWithText("Ben").assertCountEquals(1)
    }

    @Test
    fun aLongConversationOpensQuickly() {
        account = app.addAccount(A)
        fetch()
        runBlocking {
            val inbox = folder(FolderKind.INBOX)
            app.db.messages().insert((1L..200L).map { messageRow(inbox, it, subject = "Meeting", references = "<1@example.org>") })
            app.engine.tidyUp()
        }
        app.servers.of(A).before = { throw MailException(MailProblem.NO_CONNECTION) }
        app.launch()
        await("Meeting")
        compose.waitForIdle()
        val start = System.nanoTime()
        compose.onNodeWithText("Meeting").performClick() // all are unread, so 199 rows stand below the open one
        compose.waitUntilAtLeastOneExists(hasTestTag("open message"), 10_000)
        val millis = (System.nanoTime() - start) / 1_000_000
        assertTrue("$millis ms", millis < 2_000)
    }

    private fun fromMenu(id: Int) {
        compose.onNodeWithContentDescription(app.text(R.string.more)).performClick()
        compose.onNode(hasText(app.text(id)) and hasAnyAncestor(isPopup())).performScrollTo().performClick()
    }

    private fun outgoing() = runBlocking { app.db.outgoing().run { allIds().mapNotNull { get(it) } } }

    @Test
    fun theButtonsBelowActOnTheWholeConversation() {
        open(message(1, "Anna", true), message(2, "Ben", true))
        assertOpen("Ben")
        compose.onNodeWithContentDescription(app.text(R.string.delete)).performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("menu"), 10_000)
        compose.waitUntil(5_000) { shownIn(FolderKind.TRASH).size == 2 }
    }

    @Test
    fun theHeaderLinesAreShownAsTheServerHasThem() {
        open(FakeMessage(1, "Meeting", content = mapOf("HEADER" to "Received: from somewhere\r\nX-Strange: yes\r\n\r\n".toByteArray())))
        fromMenu(R.string.show_headers)
        await("X-Strange: yes")
        compose.onNodeWithText(app.text(R.string.close)).performClick()
        awaitGone("X-Strange")
    }

    @Test
    fun aMessageCanBeShownWithoutFormattingAndBack() {
        open(FakeMessage(1, "Meeting", html = "<p><b>Bold</b> words</p>", text = null))
        fromMenu(R.string.show_plain)
        await("Bold words")
        compose.waitUntil(20_000) { webViews() == 0 }
        fromMenu(R.string.show_formatted)
        compose.waitUntil(20_000) { webViews() == 1 }
    }

    @Test
    fun aMessageGoesOnAsAttachment() {
        val raw = "Subject: Meeting\r\n\r\nThe whole message\r\n".toByteArray()
        open(FakeMessage(1, "Meeting", content = mapOf("" to raw)))
        fromMenu(R.string.forward_attached)
        compose.waitUntilAtLeastOneExists(hasTestTag("text"), 10_000)
        val draft = outgoing().single()
        assertEquals("Fwd: Meeting", draft.subject)
        val file = runBlocking { app.db.outgoing().attachments(draft.id) }.single()
        assertEquals("Meeting.eml" to "message/rfc822", file.name to file.mimeType)
        assertEquals(String(raw), app.outgoingFiles.file(draft.id, file.id).readText())
    }

    @Test
    fun aMessageIsEditedAsANewOne() {
        open(message(1, "Anna", true))
        fromMenu(R.string.edit_as_new)
        compose.waitUntilAtLeastOneExists(hasTestTag("text"), 10_000)
        val draft = outgoing().single()
        assertEquals(listOf("Meeting", "max@example.org", "Text of Anna", null), listOf(draft.subject, draft.toList, draft.text, draft.inReplyTo))
    }

    @Test
    fun unreadGoesBackToTheList() {
        open(message(1, "Anna", true), message(2, "Ben", true))
        assertOpen("Ben")
        compose.onNodeWithContentDescription(app.text(R.string.more)).performClick()
        compose.onNodeWithText(app.text(R.string.mark_unread)).performScrollTo().performClick()
        compose.waitUntilAtLeastOneExists(hasTestTag("menu"), 5_000)
        compose.waitUntilAtLeastOneExists(hasContentDescription(app.text(R.string.unread)), 5_000)
    }
}
