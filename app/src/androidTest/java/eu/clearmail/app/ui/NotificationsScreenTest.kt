package eu.clearmail.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.MainActivity
import eu.clearmail.app.R
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.notify.OPEN_NOTIFICATIONS
import kotlinx.coroutines.launch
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
class NotificationsScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = TestApp()

    @After fun tearDown() = app.close()

    private fun await(id: Int, vararg args: Any) = compose.waitUntilAtLeastOneExists(hasText(app.text(id, *args), substring = true), 10_000)
    private fun awaitGone(id: Int) = compose.waitUntilDoesNotExist(hasText(app.text(id), substring = true), 10_000)

    /** As a tap on the notification that stays while push runs. */
    private fun open() {
        app.launch(Intent(app.context, MainActivity::class.java).setAction(OPEN_NOTIFICATIONS).setData(Uri.parse("clearmail:$OPEN_NOTIFICATIONS/0")))
        await(R.string.send_test_notice)
    }

    private fun away(change: () -> Unit) {
        app.scenario!!.moveToState(Lifecycle.State.CREATED)
        change()
        app.scenario!!.moveToState(Lifecycle.State.RESUMED)
    }

    @Test
    fun whenAllIsWellItSaysSoAndSendsATest() {
        app.addAccount(A)
        open()
        await(R.string.all_is_well)
        await(R.string.background_never)
        compose.onNodeWithText(app.text(R.string.send_test_notice)).performScrollTo().performClick()
        compose.waitUntil(5_000) { app.board.tests == 1 }
    }

    @Test
    fun eachThingToCheckIsLookedAtAgainAfterTheSettings() {
        val a = app.addAccount(A)
        app.board.allowed = false
        app.limits.backgroundRestricted = true
        open()
        await(R.string.check_not_allowed)
        await(R.string.check_background)
        away {
            app.board.allowed = true
            app.board.blocked = setOf(a)
            app.limits.backgroundRestricted = false
        }
        await(R.string.check_account_blocked, A)
        awaitGone(R.string.check_not_allowed)
        awaitGone(R.string.check_background)
        away { app.board.blocked = emptySet() }
        await(R.string.all_is_well)
    }

    @Test
    fun aTestThatAndroidHidesIsNoSuccess() {
        app.addAccount(A)
        open()
        await(R.string.all_is_well)
        app.board.allowed = false
        compose.onNodeWithText(app.text(R.string.send_test_notice)).performScrollTo().performClick()
        await(R.string.check_not_allowed)
    }

    @Test
    fun pushThatDoesNotRunCanBeStarted() {
        val a = app.addAccount(A)
        runBlocking { app.db.accounts().setPush(a, true) }
        app.limits.batteryExempt = false
        open()
        await(R.string.battery_question)
        await(R.string.check_push)
        await(R.string.push_not_running)
        val before = app.pushStarts.get()
        compose.onNodeWithText(app.text(R.string.connect_again)).performScrollTo().performClick()
        compose.waitUntil(5_000) { app.pushStarts.get() > before }
        app.graph.scope.launch { app.graph.push.run() }
        await(R.string.push_connected)
        awaitGone(R.string.check_push)
    }

    @Test
    fun theSettingsShowEachAccountAndWhetherToCheck() {
        app.addAccount(A)
        app.servers.of(A).failWith(MailProblem.SERVER)
        app.board.allowed = false
        open()
        await(R.string.problem_server)
        assertEquals(0, app.board.tests)
        assertTrue(app.pushStarts.get() > 0) // with every start of the screen
    }
}
