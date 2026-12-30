package eu.clearmail.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.MainActivity
import eu.clearmail.app.R
import eu.clearmail.app.notify.OPEN_ACCOUNT
import eu.clearmail.app.notify.OPEN_INBOX
import eu.clearmail.app.notify.OPEN_MESSAGE
import eu.clearmail.app.sync.FakeMessage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "a@example.org"

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class OpenFromNoticeTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = TestApp()
    private var account = 0L

    @Before
    fun setUp() {
        account = app.addAccount(A)
        app.servers.of(A).inbox += FakeMessage(1, "First", fromAddress = "one@example.org")
        app.servers.of(A).inbox += FakeMessage(2, "Second", fromAddress = "two@example.org")
        app.servers.of(A).folders["Bills"] = mutableListOf(FakeMessage(1, "Electricity"))
        runBlocking { app.engine.refreshInboxes() }
    }

    @After fun tearDown() = app.close()

    private fun await(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun awaitGone(text: String) = compose.waitUntilDoesNotExist(hasText(text, substring = true), 10_000)
    private fun pressBack() = app.scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    private fun awaitList() = compose.waitUntilDoesNotExist(hasTestTag("open message"), 10_000)
    private fun id(subject: String) = runBlocking { app.db.messages().sharedInbox().first().single { it.subject == subject }.id }
    private fun intent(what: String, id: Long) = Intent(app.context, MainActivity::class.java).setAction(what).setData(Uri.parse("clearmail:$what/$id"))

    /** While the app is open. */
    private fun tap(what: String, id: Long) =
        app.scenario!!.onActivity { it.startActivity(intent(what, id).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)) }

    @Test
    fun aClosedAppOpensTheMessageOnce() {
        app.launch(intent(OPEN_MESSAGE, id("First")))
        await("one@example.org")
        pressBack()
        awaitList()
        await("Second")
        app.recreate()
        await("Second")
        awaitList()
    }

    @Test
    fun anotherMessageTakesThePlaceOfTheOpenOne() {
        app.launch()
        await("First")
        tap(OPEN_MESSAGE, id("First"))
        await("one@example.org")
        tap(OPEN_MESSAGE, id("Second"))
        await("two@example.org")
        awaitGone("one@example.org")
        pressBack()
        awaitList()
        await("First")
    }

    @Test
    fun aDraftIsStillThere() {
        app.launch(Intent(app.context, MainActivity::class.java).setAction(Intent.ACTION_SENDTO).setData(Uri.parse("mailto:")))
        compose.waitUntilAtLeastOneExists(hasTestTag("text"), 10_000)
        compose.onNodeWithTag("text").performTextInput("Half a sentence")
        tap(OPEN_MESSAGE, id("First"))
        await("one@example.org")
        tap(OPEN_MESSAGE, id("Second"))
        await("two@example.org")
        pressBack()
        await("Half a sentence")
    }

    @Test
    fun aMessageThatIsGoneIsExplained() {
        app.launch(intent(OPEN_MESSAGE, 987_654))
        await(app.text(R.string.message_not_there))
        await("First")
    }

    @Test
    fun problemsOpenTheAccountAndSummariesTheList() {
        app.launch(intent(OPEN_ACCOUNT, account))
        await(app.text(R.string.remove_account))
        tap(OPEN_INBOX, account)
        await("First")
        awaitGone(app.text(R.string.remove_account))
    }

    /** Two accounts, and the folder "Bills" of the first one is open. */
    private fun openBills() {
        app.addAccount("b@example.org")
        app.launch()
        await("First")
        compose.onNodeWithTag("menu").performClick()
        await("Bills")
        compose.onNodeWithText("Bills").performClick()
        await("Electricity")
    }

    @Test
    fun theInboxOpensAlsoWhenAnotherFolderWasOpen() {
        openBills()
        tap(OPEN_INBOX, 0)
        await("First")
        awaitGone("Electricity")
    }

    @Test
    fun withSeparateInboxesItIsTheOneOfTheFirstAccount() {
        runBlocking { app.settings.setSeparateInboxes(true) }
        openBills()
        tap(OPEN_INBOX, 0)
        await("First")
        awaitGone("Electricity")
    }

    @Test
    fun withoutAnAccountTheSetupOpens() {
        runBlocking { app.db.accounts().delete(account) }
        app.launch(intent(OPEN_INBOX, 0))
        await(app.text(R.string.setup_intro))
    }
}
