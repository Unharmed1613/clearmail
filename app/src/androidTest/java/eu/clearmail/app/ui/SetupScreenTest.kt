package eu.clearmail.app.ui

import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Parcel
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import eu.clearmail.app.MainActivity
import eu.clearmail.app.R
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.Security
import eu.clearmail.app.setup.AccountCheck
import eu.clearmail.app.setup.CheckResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val SECRET = "very-secret-password"

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SetupScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = TestApp()

    @After fun tearDown() = app.close()

    private fun await(id: Int) = compose.waitUntilAtLeastOneExists(hasText(app.text(id), substring = true), 10_000)
    private fun click(id: Int) = compose.onNodeWithText(app.text(id)).performScrollTo().performClick()
    private fun accounts() = runBlocking { app.db.accounts().all() }

    private fun enterAddress(email: String) {
        await(R.string.address)
        compose.onNodeWithTag("address").performTextReplacement(email)
        click(R.string.next)
    }

    private fun enterPassword() {
        await(R.string.password)
        compose.onNodeWithTag("password").performTextInput(SECRET)
        click(R.string.sign_in)
    }

    private fun awaitList() = compose.waitUntilAtLeastOneExists(hasTestTag("menu"), 10_000)

    /** The question when to learn of new messages, answered with what is chosen already. */
    private fun passDelivery() {
        await(R.string.delivery_question)
        click(R.string.done)
        awaitList()
    }

    private fun addGmx() {
        app.launch()
        enterAddress("max@gmx.net")
        enterPassword()
        await(R.string.delivery_question)
    }

    @Test
    fun every15MinutesIsChosenAlready() {
        addGmx()
        compose.onNode(hasText(app.text(R.string.every_15_minutes))).assertIsSelected()
        compose.onNode(hasText(app.text(R.string.push))).assertIsNotSelected()
        passDelivery()
        assertFalse(accounts().single().push)
        assertFalse(app.settings.run { runBlocking { noticesAsked.first() } }) // the test app has the permission already
    }

    @Test
    fun pushIsStoredAndTheChoiceSurvivesTurningThePhone() {
        addGmx()
        click(R.string.push)
        app.recreate()
        await(R.string.delivery_question)
        compose.onNode(hasText(app.text(R.string.push))).assertIsSelected()
        passDelivery()
        assertTrue(accounts().single().push)
    }

    @Test
    fun backAfterTheAccountIsThereGoesOnWithout() {
        addGmx()
        click(R.string.push)
        app.scenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        awaitList()
        assertFalse(accounts().single().push)
    }

    @Test
    fun pushExplainsTheBatteryOnce() {
        app.limits.batteryExempt = false
        addGmx()
        click(R.string.push)
        click(R.string.done)
        await(R.string.battery_question)
        compose.onNodeWithText(app.text(R.string.later)).performClick()
        awaitList()
        assertTrue(accounts().single().push)
    }

    @Test
    fun aKnownProviderNeedsAddressAndPasswordOnly() {
        app.launch()
        enterAddress("max@gmx.net")
        await(R.string.enable_imap)
        compose.onNodeWithText("imap.gmx.net", substring = true).assertIsDisplayed()
        enterPassword()
        passDelivery()
        assertEquals("imap.gmx.net", accounts().single().incoming.host)
        assertEquals(SECRET, app.credentials.passwords.values.single())
    }

    @Test
    fun anUnknownDomainAsksForTheServers() {
        app.launch()
        enterAddress("max@example.org")
        await(R.string.incoming_server)
        compose.onNodeWithTag("incoming-port").assertTextContains("993")
        compose.onNodeWithTag("outgoing-port").assertTextContains("465")
        compose.onNodeWithTag("incoming-host").performScrollTo().performTextInput("imap.example.org")
        compose.onNodeWithTag("outgoing-host").performScrollTo().performTextInput("smtp.example.org")
        click(R.string.next)
        enterPassword()
        passDelivery()
        val account = accounts().single()
        assertEquals("imap.example.org", account.incoming.host)
        assertEquals("max@example.org", account.outgoing.username)
    }

    @Test
    fun startTlsSetsThePortsUnlessTheyWereTyped() {
        app.launch()
        enterAddress("max@example.org")
        await(R.string.incoming_server)
        compose.onNodeWithTag("incoming-STARTTLS").performScrollTo().performClick()
        compose.onNodeWithTag("incoming-port").assertTextContains("143")
        compose.onNodeWithTag("outgoing-port").performScrollTo().performTextReplacement("2525")
        compose.onNodeWithTag("outgoing-STARTTLS").performScrollTo().performClick()
        compose.onNodeWithTag("outgoing-port").assertTextContains("2525")
    }

    @Test
    fun hotmailStaysAtTheAddress() {
        app.launch()
        enterAddress("max@hotmail.com")
        await(R.string.needs_oauth)
        compose.onNodeWithTag("address").assertTextContains("max@hotmail.com")
    }

    @Test
    fun aWrongPasswordKeepsTheField() {
        app.check = AccountCheck { _, _, _ -> CheckResult(MailProblem.SIGN_IN, false, "[AUTH] <b>no</b>") }
        app.launch()
        enterAddress("max@gmx.net")
        enterPassword()
        await(R.string.problem_sign_in)
        compose.onNodeWithText("[AUTH] <b>no</b>").performScrollTo().assertIsDisplayed()
        click(R.string.show)
        compose.onNodeWithTag("password").assertTextContains(SECRET)
        assertTrue(accounts().isEmpty())
    }

    @Test
    fun aProblemAtTheOutgoingServerLeadsToItsFields() {
        app.check = AccountCheck { _, outgoing, _ ->
            if (outgoing.security == Security.TLS) CheckResult(MailProblem.NO_CONNECTION, true, null) else CheckResult(null, false, null)
        }
        app.launch()
        enterAddress("max@gmx.net")
        enterPassword()
        await(R.string.outgoing_failed)
        compose.onNodeWithTag("outgoing-host").assertTextContains("mail.gmx.net")
        compose.onNodeWithTag("outgoing-STARTTLS").performScrollTo().performClick()
        click(R.string.sign_in) // the password is still there
        passDelivery()
        assertEquals(587, accounts().single().outgoing.port)
    }

    @Test
    fun addressAndStepSurviveButThePasswordIsNeverSaved() {
        val scenario = app.launch()
        enterAddress("max@gmx.net")
        await(R.string.password)
        compose.onNodeWithTag("password").performTextInput(SECRET)
        val saved = savedState(scenario)
        assertTrue(contains(saved, "max@gmx.net"))
        assertFalse(contains(saved, SECRET))

        scenario.recreate()
        await(R.string.enable_imap)
        compose.onNodeWithText("max@gmx.net", substring = true).assertIsDisplayed()
    }

    private fun savedState(scenario: ActivityScenario<MainActivity>): ByteArray {
        val state = Bundle()
        scenario.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnSaveInstanceState(it, state) }
        val parcel = Parcel.obtain()
        return try {
            parcel.writeBundle(state)
            parcel.marshall()
        } finally {
            parcel.recycle()
        }
    }

    private fun contains(bytes: ByteArray, text: String) =
        listOf(Charsets.UTF_8, Charsets.UTF_16LE).any { String(bytes, Charsets.ISO_8859_1).contains(String(text.toByteArray(it), Charsets.ISO_8859_1)) }

    @Test
    fun aLineBreakCopiedWithThePasswordIsLeftOut() {
        var given = ""
        app.check = AccountCheck { _, _, password ->
            given = password
            CheckResult(null, false, null)
        }
        app.launch()
        enterAddress("max@gmx.net")
        await(R.string.password)
        compose.onNodeWithTag("password").performTextInput("abcd\nefgh\n")
        click(R.string.sign_in)
        passDelivery()
        assertEquals("abcdefgh", given)
    }

    @Test
    fun anAddressThatIsAlreadyThereIsRefused() {
        app.addAccount("max@gmx.net")
        app.launch()
        await(R.string.inbox)
        compose.onNodeWithTag("menu").performClick()
        compose.onNodeWithText(app.text(R.string.add_account)).performClick()
        enterAddress("MAX@gmx.net")
        await(R.string.account_exists)
        assertEquals(1, accounts().size)
    }

    @Test
    fun backDuringTheCheckAddsNothing() {
        val answer = CompletableDeferred<CheckResult>()
        app.check = AccountCheck { _, _, _ -> answer.await() }
        val scenario = app.launch()
        enterAddress("max@gmx.net")
        enterPassword()
        await(R.string.checking)
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        await(R.string.enable_imap)
        answer.complete(CheckResult(null, false, null))
        compose.waitForIdle()
        assertTrue(accounts().isEmpty())
    }

    @Test
    fun theNameBecomesThatOfTheSender() {
        app.launch()
        enterAddress("max@gmx.net")
        await(R.string.password)
        compose.onNodeWithTag("name").performScrollTo().performTextInput("Max Berg")
        enterPassword()
        passDelivery()
        assertEquals(listOf("Max Berg" to "max@gmx.net"), runBlocking { app.db.identities().ofAccount(accounts().single().id) }.map { it.name to it.address })
    }

    /** Only with the permission taken away beforehand; the question itself is a window of Android. */
    @Test
    fun whoWasAskedForNotificationsIsNotAskedAgain() {
        assumeTrue(app.context.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED)
        runBlocking { app.settings.setNoticesAsked() }
        addGmx()
        passDelivery()
        assertEquals(1, accounts().size)
    }
}
