package eu.clearmail.app.ui

import android.app.Instrumentation
import android.content.Intent
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import eu.clearmail.app.R
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.OutgoingState
import eu.clearmail.app.sync.FakeMessage
import eu.clearmail.app.ui.message.MessageModel
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "max@example.org"
private const val ONE_CLICK = "List-Unsubscribe=One-Click"
private const val PAGE = "https://n.example.org/u?id=1&utm_source=x"

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class UnsubscribeTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = TestApp()

    @After fun tearDown() = app.close()

    private fun await(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun await(id: Int, vararg args: Any) = await(app.text(id, *args))
    private fun tap(id: Int) = compose.onNodeWithText(app.text(id)).performClick()
    private fun count(id: Int, expected: Int) = compose.onAllNodesWithText(app.text(id)).assertCountEquals(expected)
    private fun asked() = app.unsubscribe.asked.map { it.url }

    private fun open(header: String?, post: String? = ONE_CLICK) {
        app.addAccount(A)
        app.servers.of(A).inbox += FakeMessage(1, "News", unsubscribe = header, unsubscribePost = post)
        runBlocking { app.engine.refreshInboxes() }
        app.launch()
        read()
    }

    private fun read() {
        await("News")
        compose.onNodeWithText("News").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription(app.text(R.string.reply)), 10_000)
    }

    @Test
    fun withoutAWayNothingIsOffered() {
        open(null)
        count(R.string.unsubscribe, 0)
    }

    @Test
    fun inSpamNothingIsOffered() {
        app.servers.of(A).kinds["Spam"] = FolderKind.SPAM
        app.servers.of(A).folders["Spam"] = mutableListOf(FakeMessage(1, "News", unsubscribe = "<$PAGE>", unsubscribePost = ONE_CLICK))
        val account = app.addAccount(A)
        val state = runBlocking {
            app.engine.refreshInboxes()
            val spam = app.db.folders().ofAccount(account).single { it.kind == FolderKind.SPAM }.id
            app.engine.refreshFolder(spam)
            val message = app.idsShownIn(spam).single()
            assertEquals("<$PAGE>", app.db.messages().get(message)!!.unsubscribe)
            model(message).state.first { it?.message != null }!!
        }
        assertEquals(null, state.unsubscribe)
    }

    private fun model(message: Long) = MessageModel(app.graph, message, SavedStateHandle(), app.graph.scope)

    @Test
    fun cancellingSendsNothing() {
        open("<$PAGE>")
        tap(R.string.unsubscribe)
        await(R.string.unsubscribe_direct, "n.example.org")
        tap(R.string.cancel)
        compose.waitForIdle()
        assertEquals(emptyList<String>(), asked())
        count(R.string.unsubscribe, 1)
    }

    @Test
    fun aConfirmedEndIsKept() {
        open("<$PAGE>")
        tap(R.string.unsubscribe)
        tap(R.string.unsubscribe_now)
        await(R.string.unsubscribed)
        assertEquals(listOf(PAGE), asked())
        app.scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntilDoesNotExist(hasContentDescription(app.text(R.string.reply)), 5_000)
        read()
        await(R.string.unsubscribed)
        count(R.string.unsubscribe, 0)
    }

    @Test
    fun whatIsNotConfirmedGoesByMail() {
        app.unsubscribe.confirm = { false }
        open("<mailto:u@example.org?subject=stop>, <$PAGE>")
        tap(R.string.unsubscribe)
        tap(R.string.unsubscribe_now)
        await(R.string.not_unsubscribed)
        tap(R.string.unsubscribe)
        await(R.string.unsubscribe_by_mail, "u@example.org")
        tap(R.string.unsubscribe_open_mail)
        compose.waitUntilAtLeastOneExists(hasTestTag("text"), 5_000)
        val draft = runBlocking { app.db.outgoing().inState(1, OutgoingState.DRAFT) }
        assertEquals(listOf("u@example.org"), draft.map { it.toList })
        assertEquals(0, runBlocking { app.db.outgoing().waiting().first() }.size)
        assertEquals(1, asked().size)
    }

    /** The parameters can belong to the request, so none is taken out. */
    @Test
    fun thePageOpensUnchanged() {
        val opened = CopyOnWriteArrayList<Intent>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_VIEW) return null
                opened += intent
                return Instrumentation.ActivityResult(0, null)
            }
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        app.unsubscribe.confirm = { false }
        open("<$PAGE>")
        tap(R.string.unsubscribe)
        tap(R.string.unsubscribe_now)
        await(R.string.not_unsubscribed)
        tap(R.string.unsubscribe)
        await(R.string.unsubscribe_on_page, "n.example.org")
        instrumentation.addMonitor(monitor)
        try {
            tap(R.string.unsubscribe_open_page)
            compose.waitUntil(5_000) { opened.size == 1 }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
        assertEquals(PAGE, opened.single().dataString)
    }

    @Test
    fun twoTouchesAreOneRequest() {
        val confirmed = CompletableDeferred<Boolean>()
        app.unsubscribe.confirm = { confirmed.await() }
        open("<$PAGE>")
        val id = runBlocking { app.db.messages().sharedInbox().first().single().id }
        val model = model(id)
        runBlocking { model.state.first { it?.unsubscribe != null } }
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            model.unsubscribe()
            model.unsubscribe()
        }
        confirmed.complete(true)
        await(R.string.unsubscribed)
        assertEquals(1, asked().size)
    }

    @Test
    fun whileItIsAskedNothingCanBeTouched() {
        val confirmed = CompletableDeferred<Boolean>()
        app.unsubscribe.confirm = { confirmed.await() }
        open("<$PAGE>")
        tap(R.string.unsubscribe)
        tap(R.string.unsubscribe_now)
        await(R.string.unsubscribing)
        count(R.string.unsubscribe, 0)
        confirmed.complete(true)
        await(R.string.unsubscribed)
        assertEquals(1, asked().size)
    }

    private fun leave() {
        app.scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntilDoesNotExist(hasContentDescription(app.text(R.string.reply)), 5_000)
    }

    @Test
    fun whoHasLeftTheMessageHearsThatItFailed() {
        val confirmed = CompletableDeferred<Boolean>()
        app.unsubscribe.confirm = { confirmed.await() }
        open("<$PAGE>")
        tap(R.string.unsubscribe)
        tap(R.string.unsubscribe_now)
        await(R.string.unsubscribing)
        leave()
        confirmed.complete(false)
        await(R.string.not_unsubscribed)
        read()
        tap(R.string.unsubscribe)
        await(R.string.unsubscribe_on_page, "n.example.org")
    }

    @Test
    fun whoComesBackDoesNotAskTwice() {
        val confirmed = CompletableDeferred<Boolean>()
        app.unsubscribe.confirm = { confirmed.await() }
        open("<$PAGE>")
        tap(R.string.unsubscribe)
        tap(R.string.unsubscribe_now)
        await(R.string.unsubscribing)
        leave()
        read()
        await(R.string.unsubscribing)
        count(R.string.unsubscribe, 0)
        confirmed.complete(true)
        await(R.string.unsubscribed)
        assertEquals(1, asked().size)
    }

    /** Then there is no row to keep it in, but the message is still on the screen. */
    @Test
    fun aMessageThatDisappearsMeanwhileIsNotOfferedAgain() {
        app.unsubscribe.confirm = {
            app.db.messages().delete(app.db.messages().sharedInbox().first().single().id)
            true
        }
        open("<$PAGE>")
        tap(R.string.unsubscribe)
        tap(R.string.unsubscribe_now)
        await(R.string.unsubscribed)
        count(R.string.unsubscribe, 0)
    }
}
