package eu.clearmail.app.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.R
import eu.clearmail.app.sync.FakeMessage
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "a@example.org"
private const val B = "b@example.org"

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class MoveScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = TestApp()

    @After fun tearDown() = app.close()

    private fun await(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun awaitGone(text: String) = compose.waitUntilDoesNotExist(hasText(text, substring = true), 10_000)
    private fun movedTo(folder: String, count: Int) = app.context.resources.getQuantityString(R.plurals.moved_to_folder, count, count, folder)
    private fun hold(text: String) = compose.onNodeWithText(text).performTouchInput { longClick() }
    private fun more() = compose.onNodeWithContentDescription(app.text(R.string.more)).performClick()
    private fun shownIn(account: Long, folder: String) = runBlocking {
        app.idsShownIn(app.db.folders().ofAccount(account).single { it.serverId == folder }.id).size
    }

    private fun account(email: String, vararg subjects: String): Long {
        val id = app.addAccount(email)
        app.servers.of(email).inbox += subjects.mapIndexed { i, subject -> FakeMessage(i + 1L, subject) }
        for (name in listOf("Bills") + (1..30).map { "Folder $it" } + "Zoo") app.servers.of(email).folders[name] = CopyOnWriteArrayList()
        return id
    }

    private fun launch() {
        runBlocking { app.engine.refreshInboxes() }
        app.launch()
    }

    private fun choose(folder: String) {
        await(app.text(R.string.move_to))
        compose.onNodeWithTag("folders").performScrollToNode(hasText(folder))
        compose.onNode(hasText(folder) and hasAnyAncestor(hasTestTag("folders"))).performClick() // the closed menu has it as well
    }

    @Test
    fun twoSelectedMessagesGoToAFolder() {
        val a = account(A, "One", "Two", "Three")
        launch()
        await("One")
        hold("One")
        compose.onNodeWithText("Two").performClick()
        more()
        compose.onNodeWithText(app.text(R.string.move)).performClick()
        await(app.text(R.string.move_to))
        app.recreate()
        choose("Zoo")
        await(movedTo("Zoo", 2))
        awaitGone("One")
        compose.onNodeWithTag("menu").assertIsDisplayed() // the selection has ended
        assertEquals(2, shownIn(a, "Zoo"))
        compose.onNodeWithText(app.text(R.string.undo)).performClick()
        await("One")
        assertEquals(0, shownIn(a, "Zoo"))
    }

    @Test
    fun movingAConversationClosesIt() {
        val a = account(A, "One", "Two")
        launch()
        await("One")
        compose.onNodeWithText("One").performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription(app.text(R.string.back)), 10_000)
        compose.waitUntilAtLeastOneExists(hasContentDescription(app.text(R.string.more)), 10_000)
        more()
        compose.onNodeWithText(app.text(R.string.move)).performClick()
        choose("Bills")
        await(movedTo("Bills", 1))
        await("Two")
        assertEquals(1, shownIn(a, "Bills"))
    }

    @Test
    fun messagesOfTwoAccountsHaveNoCommonFolder() {
        account(A, "Of a")
        account(B, "Of b")
        launch()
        await("Of a")
        hold("Of a")
        more()
        compose.onNodeWithText(app.text(R.string.move)).assertIsDisplayed()
        compose.onNodeWithText(app.text(R.string.select_all)).performClick()
        compose.waitUntilAtLeastOneExists(hasContentDescription(app.context.resources.getQuantityString(R.plurals.selected, 2, 2)), 10_000)
        more()
        await(app.text(R.string.select_all))
        compose.onAllNodesWithText(app.text(R.string.move)).assertCountEquals(0)
    }
}
