package eu.clearmail.app.ui

import android.app.LocaleManager
import android.os.LocaleList
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import eu.clearmail.app.R
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.SwipeAction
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

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SwipeTest {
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

    private fun launch(vararg messages: FakeMessage) {
        account = app.addAccount(A)
        app.servers.of(A).inbox += messages
        fetch()
        app.launch()
        await("Subject 1")
    }

    /** By a part of the width, to the right or, below zero, to the left. */
    private fun swipe(text: String, part: Float, millis: Long = 300) = compose.onNodeWithText(text).performTouchInput {
        val start = Offset(if (part > 0) width * 0.1f else width * 0.9f, centerY)
        swipe(start, start + Offset(width * part, 0f), millis)
    }

    @Test
    fun rightArchivesAndLeftDeletes() {
        launch(FakeMessage(1), FakeMessage(2), FakeMessage(3))
        swipe("Subject 1", 0.6f)
        await(plural(R.plurals.archived, 1))
        awaitGone("Subject 1")
        swipe("Subject 2", -0.6f)
        await(plural(R.plurals.moved_to_trash, 1))
        awaitGone("Subject 2")
        compose.onAllNodesWithText(plural(R.plurals.archived, 1)).assertCountEquals(0) // replaced at once
        compose.onNodeWithText("Subject 3").assertIsDisplayed()
        assertEquals(1, shownIn(FolderKind.ARCHIVE).size)
        assertEquals(1, shownIn(FolderKind.TRASH).size)
        compose.waitUntil(10_000) { app.servers.of(A).inbox.size == 1 } // the server knows as well
    }

    @Test
    @SdkSuppress(minSdkVersion = 33)
    fun rightIsRightAlsoFromRightToLeft() {
        val locales = app.context.getSystemService(LocaleManager::class.java)
        locales.applicationLocales = LocaleList.forLanguageTags("ar")
        try {
            launch(FakeMessage(1), FakeMessage(2))
            app.scenario!!.onActivity { assertEquals(android.view.View.LAYOUT_DIRECTION_RTL, it.resources.configuration.layoutDirection) }
            swipe("Subject 1", 0.6f)
            awaitGone("Subject 1")
            assertEquals(1, shownIn(FolderKind.ARCHIVE).size)
        } finally {
            locales.applicationLocales = LocaleList.getEmptyLocaleList()
        }
    }

    @Test
    fun aMessageThatArrivesDuringTheSwipeStays() {
        launch(FakeMessage(1), FakeMessage(2))
        val list = compose.onNodeWithTag("messages")
        val top = list.fetchSemanticsNode().positionInRoot.y
        val y = compose.onNodeWithText("Subject 1").fetchSemanticsNode().boundsInRoot.center.y - top
        list.performTouchInput {
            down(Offset(width * 0.1f, y))
            repeat(10) { moveBy(Offset(width * 0.05f, 0f), 16) }
        }
        app.servers.of(A).inbox += FakeMessage(3, inReplyTo = "<1@example.org>")
        fetch()
        compose.waitForIdle()
        list.performTouchInput {
            moveBy(Offset(width * 0.05f, 0f), 300)
            up()
        }
        await("Subject 3")
        awaitGone("Subject 1")
        compose.waitUntil(5_000) { shownIn(FolderKind.ARCHIVE).size == 1 }
        compose.onNodeWithText("Subject 3").assertIsDisplayed()
        assertEquals(2, shownIn(FolderKind.INBOX).size)
        assertEquals(0f, compose.onNodeWithText("Subject 3").fetchSemanticsNode().positionInRoot.x) // it did not stay beside the screen
    }

    @Test
    fun undoBringsTheRowBackToItsPlaceAlsoAfterTurning() {
        launch(FakeMessage(1), FakeMessage(2), FakeMessage(3))
        fun top(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().positionInRoot.y
        swipe("Subject 2", 0.6f)
        awaitGone("Subject 2")
        await(app.text(R.string.undo))
        app.recreate()
        await(app.text(R.string.undo))
        compose.onNodeWithText(app.text(R.string.undo)).performClick()
        await("Subject 2")
        compose.waitForIdle()
        assertTrue(top("Subject 3") < top("Subject 2") && top("Subject 2") < top("Subject 1"))
        assertEquals(0f, compose.onNodeWithText("Subject 2").fetchSemanticsNode().positionInRoot.x)
        awaitGone(app.text(R.string.undo))
    }

    @Test
    fun theOfferToUndoEnds() {
        launch(FakeMessage(1), FakeMessage(2))
        swipe("Subject 1", 0.6f)
        await(app.text(R.string.undo))
        compose.waitUntilDoesNotExist(hasText(app.text(R.string.undo)), 15_000)
        assertEquals(null, app.graph.moves.last.value)
    }

    @Test
    fun forGoodOnlyAfterAsking() {
        launch(FakeMessage(1), FakeMessage(2))
        runBlocking { app.graph.moves.move(shownIn(FolderKind.INBOX).toSet(), MoveKind.TRASH) }
        compose.onNodeWithTag("menu").performClick()
        await(app.text(R.string.folder_trash))
        compose.onNodeWithText(app.text(R.string.folder_trash)).performClick()
        await("Subject 1")
        swipe("Subject 1", -0.6f)
        await(plural(R.plurals.delete_forever_question, 1))
        compose.onNodeWithText(app.text(R.string.cancel)).performClick()
        compose.waitUntil(5_000) { compose.onNodeWithText("Subject 1").fetchSemanticsNode().positionInRoot.x == 0f }
        assertEquals(2, shownIn(FolderKind.TRASH).size)
        swipe("Subject 1", -0.6f)
        await(plural(R.plurals.delete_forever_question, 1))
        compose.onNodeWithText(app.text(R.string.delete)).performClick()
        awaitGone("Subject 1")
        assertEquals(1, shownIn(FolderKind.TRASH).size)
        compose.onNodeWithText("Subject 2").assertIsDisplayed()
    }

    @Test
    fun pullingDownStillFetches() {
        launch(FakeMessage(1))
        app.servers.of(A).inbox += FakeMessage(2)
        compose.onNodeWithTag("messages").performTouchInput { swipeDown() }
        await("Subject 2")
    }

    @Test
    fun aShortSwipeDoesNothing() {
        launch(FakeMessage(1))
        swipe("Subject 1", 0.3f, 60) // also when it is quick
        swipe("Subject 1", -0.3f)
        compose.waitForIdle()
        assertEquals(1, shownIn(FolderKind.INBOX).size)
        assertEquals(0f, compose.onNodeWithText("Subject 1").fetchSemanticsNode().positionInRoot.x)
    }

    @Test
    fun aChangedSettingCountsAtOnce() {
        launch(FakeMessage(1))
        runBlocking {
            app.settings.setSwipeRight(SwipeAction.STAR)
            app.settings.setSwipeLeft(SwipeAction.NONE)
        }
        compose.waitForIdle()
        swipe("Subject 1", -0.6f)
        swipe("Subject 1", 0.6f)
        compose.waitUntil(5_000) { runBlocking { app.db.messages().get(shownIn(FolderKind.INBOX).single())!!.flagged } }
        compose.waitForIdle()
        assertEquals(0f, compose.onNodeWithText("Subject 1").fetchSemanticsNode().positionInRoot.x)
    }

    @Test
    fun screenReadersFindTheSameActions() {
        launch(FakeMessage(1), FakeMessage(2))
        val actions = compose.onNodeWithText("Subject 1").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val names = actions.map { it.label }
        for (name in listOf(R.string.archive, R.string.delete, R.string.star, R.string.mark_read)) assertTrue(app.text(name), app.text(name) in names)
        compose.runOnIdle { actions.first { it.label == app.text(R.string.archive) }.action() }
        awaitGone("Subject 1")
        assertEquals(1, shownIn(FolderKind.ARCHIVE).size)
    }

    @Test
    fun whatTheServerRefusedIsSaid() {
        launch(FakeMessage(1))
        app.servers.of(A).before = { if (it.startsWith("move")) throw eu.clearmail.app.mail.MailException(eu.clearmail.app.mail.MailProblem.SERVER) }
        swipe("Subject 1", 0.6f)
        awaitGone("Subject 1")
        await(plural(R.plurals.moves_returned, 1))
        await("Subject 1")
    }
}
