package eu.clearmail.app.ui

import androidx.compose.ui.test.onAllNodesWithText
import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import android.os.PatternMatcher
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import eu.clearmail.app.BuildConfig
import eu.clearmail.app.R
import eu.clearmail.app.data.ImageSender
import eu.clearmail.app.data.SwipeAction
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.setup.AccountCheck
import eu.clearmail.app.setup.CheckResult
import eu.clearmail.app.sync.FakeMessage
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
private const val B = "b@example.org"

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SettingsScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = TestApp()

    @After fun tearDown() = app.close()

    private fun await(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun click(id: Int) = compose.onNodeWithText(app.text(id)).performScrollTo().performClick()
    private fun account(id: Long) = runBlocking { app.db.accounts().get(id) }

    private fun openInfo() {
        await(app.text(R.string.inbox))
        compose.onNodeWithContentDescription(app.text(R.string.info_page_title)).performClick()
    }

    private fun openSettings() {
        await(app.text(R.string.inbox))
        compose.onNodeWithContentDescription(app.text(R.string.more)).performClick()
        compose.onNode(hasText(app.text(R.string.settings)) and hasAnyAncestor(isPopup())).performClick()
        await(app.text(R.string.separate_inboxes))
    }

    private fun openAccount(email: String) {
        openSettings()
        compose.onNodeWithText(email).performClick()
        await(app.text(R.string.remove_account))
    }

    @Test
    fun removingAnAccountLeavesNothingOfItAndKeepsTheOther() {
        val a = app.addAccount(A)
        val b = app.addAccount(B)
        app.servers.of(A).inbox += FakeMessage(1, "Of a")
        app.servers.of(B).inbox += FakeMessage(1, "Of b")
        runBlocking { app.engine.refreshInboxes() }
        val message = runBlocking { app.db.messages().idsOfAccount(a) }.single()
        assertTrue(app.files.read(message) != null)
        app.launch()
        openAccount(A)
        click(R.string.remove_account)
        await(app.text(R.string.remove_account_question, A))
        compose.onNodeWithText(app.text(R.string.remove)).performClick()
        compose.waitUntil(5_000) { account(a) == null && app.credentials.passwords[a] == null }
        assertTrue(runBlocking { app.db.messages().idsOfAccount(a) }.isEmpty())
        assertNull(app.files.read(message))
        assertEquals("secret", app.credentials.passwords[b])
        await(app.text(R.string.separate_inboxes))
        compose.onNodeWithText(B).assertIsDisplayed()
    }

    @Test
    fun withoutAnAccountTheSetupOpens() {
        app.addAccount(A)
        app.launch()
        openAccount(A)
        click(R.string.remove_account)
        compose.onNodeWithText(app.text(R.string.remove)).performClick()
        await(app.text(R.string.setup_intro))
    }

    @Test
    fun aWrongNewPasswordKeepsTheOldOne() {
        val a = app.addAccount(A)
        app.check = AccountCheck { _, _, _ -> CheckResult(MailProblem.SIGN_IN, false, null) }
        app.launch()
        openAccount(A)
        click(R.string.change_password)
        compose.onNodeWithTag("password").performTextInput("wrong")
        click(R.string.save)
        await(app.text(R.string.problem_sign_in))
        assertEquals("secret", app.credentials.passwords[a])
    }

    @Test
    fun theRightPasswordEndsTheProblemAndFetches() {
        val a = app.addAccount(A)
        app.servers.of(A).inbox += FakeMessage(1, "Finally here")
        app.servers.of(A).failWith(MailProblem.SIGN_IN)
        app.check = AccountCheck { _, _, password -> CheckResult(MailProblem.SIGN_IN.takeIf { password != "right" }, false, null) }
        app.launch()
        await(app.text(R.string.change_password))
        compose.onNodeWithText(app.text(R.string.change_password)).performClick()
        await(app.text(R.string.remove_account))
        app.servers.of(A).failWith(null)
        compose.onNodeWithTag("password").performTextInput("right") // already open, because that is why one comes here
        click(R.string.save)
        compose.waitUntil(10_000) { app.credentials.passwords[a] == "right" }
        compose.onNodeWithContentDescription(app.text(R.string.back)).performClick()
        await("Finally here")
        assertEquals("right", app.credentials.passwords[a])
        assertNull(account(a)!!.problem)
    }

    @Test
    fun newServersAreCheckedWithTheStoredPassword() {
        val a = app.addAccount(A)
        var checked = ""
        app.check = AccountCheck { incoming, _, password ->
            checked = "${incoming.host} $password"
            CheckResult(null, false, null)
        }
        app.launch()
        openAccount(A)
        click(R.string.change_servers)
        compose.onNodeWithTag("incoming-host").assertTextContains("mail.example.org")
        compose.onNodeWithTag("incoming-host").performTextReplacement("new.example.org")
        click(R.string.save)
        compose.waitUntil(5_000) { account(a)!!.incoming.host == "new.example.org" }
        assertEquals("new.example.org secret", checked)
    }

    @Test
    fun serversAndPasswordCanChangeTogether() {
        val a = app.addAccount(A)
        app.check = AccountCheck { incoming, _, password ->
            CheckResult(MailProblem.SIGN_IN.takeIf { incoming.host != "new.example.org" || password != "new secret" }, false, null)
        }
        app.launch()
        openAccount(A)
        click(R.string.change_servers)
        compose.onNodeWithTag("incoming-host").performTextReplacement("new.example.org")
        click(R.string.save)
        await(app.text(R.string.problem_sign_in))
        assertEquals("mail.example.org", account(a)!!.incoming.host)
        compose.onNodeWithTag("password").performTextInput("new secret")
        click(R.string.save)
        compose.waitUntil(5_000) { account(a)!!.incoming.host == "new.example.org" }
        compose.waitUntil(5_000) { app.credentials.passwords[a] == "new secret" }
    }

    @Test
    fun theSwitchForSeparateInboxesStays() {
        app.addAccount(A)
        app.launch().use {
            openSettings()
            compose.onNodeWithText(app.text(R.string.separate_inboxes)).assertIsOff().performClick()
            compose.waitUntil(5_000) { runBlocking { app.settings.separateInboxes.first() } }
        }
        app.launch()
        openSettings()
        compose.onNodeWithText(app.text(R.string.separate_inboxes)).assertIsOn()
    }

    @Test
    fun theInfoScreenSaysWhatTheAiReceivesAndOpensThePrivacyPolicy() {
        // Catches the link, so that no browser opens.
        val policy = IntentFilter(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addDataScheme("https")
            addDataAuthority("clearapps.eu", null)
            addDataPath("/clearmail/privacy.html", PatternMatcher.PATTERN_LITERAL)
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val monitor = instrumentation.addMonitor(policy, Instrumentation.ActivityResult(0, null), true)
        app.addAccount(A)
        app.launch()
        openInfo()
        await(app.text(R.string.ai_data_text))
        click(R.string.info_page_privacy)
        compose.waitUntil(5_000) { monitor.hits == 1 }
        instrumentation.removeMonitor(monitor)
    }

    @Test
    fun theInfoScreenNamesVersionSourceAndLicenses() {
        app.addAccount(A)
        app.launch()
        openInfo()
        await(BuildConfig.VERSION_NAME)
        await(app.text(R.string.info_page_license_text))
        click(R.string.info_page_libraries)
        compose.onAllNodesWithText("Copyright notices")[1].performScrollTo().performClick() // below the list of libraries
        for (text in listOf("K-9 Mail Developers", "Apache License", "jsoup", "Changed for clearmail")) {
            compose.onAllNodesWithText(text, substring = true)[0].assertExists()
        }
    }

    @Test
    fun sendersAreAddedOrderedAndRemoved() {
        val a = app.addAccount(A)
        fun addresses() = runBlocking { app.db.identities().ofAccount(a) }.sortedBy { it.position }.map { it.address }
        app.launch()
        openAccount(A)
        click(R.string.senders)
        await(app.text(R.string.add_sender))
        click(R.string.add_sender)
        compose.onNodeWithTag("sender address").performTextReplacement("no address")
        click(R.string.save)
        await(app.text(R.string.address_invalid))
        compose.onNodeWithTag("name").performTextInput("Shop")
        compose.onNodeWithTag("sender address").performTextReplacement("shop@example.org")
        click(R.string.save)
        await("Shop")
        assertEquals(listOf(A, "shop@example.org"), addresses())

        click(R.string.add_sender)
        compose.onNodeWithTag("sender address").performTextReplacement("SHOP@example.org")
        click(R.string.save)
        await(app.text(R.string.sender_exists))
        click(R.string.add_sender)

        compose.onNodeWithText("Shop").performClick()
        click(R.string.use_as_default)
        compose.waitUntil(5_000) { addresses().first() == "shop@example.org" }
        compose.onNodeWithText("Shop").performClick()
        click(R.string.remove)
        compose.waitUntil(5_000) { addresses() == listOf(A) }
    }

    @Test
    fun theSignatureIsSaved() {
        val a = app.addAccount(A)
        app.launch()
        openAccount(A)
        click(R.string.signature)
        compose.onNodeWithTag("signature").performTextInput("Greetings\nMax")
        click(R.string.save)
        compose.waitUntil(5_000) { account(a)!!.signature == "Greetings\nMax" }
    }

    @Test
    fun whatASwipeDoesIsChosen() {
        app.addAccount(A)
        app.launch()
        openSettings()
        click(R.string.swipe_right)
        compose.onNode(hasText(app.text(R.string.read_or_unread)) and hasAnyAncestor(isPopup())).performClick()
        compose.waitUntil(5_000) { runBlocking { app.settings.swipeRight.first() } == SwipeAction.SEEN }
        click(R.string.swipe_left)
        compose.onNode(hasText(app.text(R.string.nothing)) and hasAnyAncestor(isPopup())).performClick()
        compose.waitUntil(5_000) { runBlocking { app.settings.swipeLeft.first() } == SwipeAction.NONE }
        await(app.text(R.string.nothing))
    }

    @Test
    fun theTimeForUndoIsChosen() {
        app.addAccount(A)
        app.launch()
        openSettings()
        click(R.string.undo_sending)
        compose.onNode(hasText("30", substring = true) and hasAnyAncestor(isPopup())).performClick()
        compose.waitUntil(5_000) { runBlocking { app.settings.undoSeconds.first() } == 30 }
    }

    @Test
    fun anAccountSaysWhenItWasFetchedAndHowItAnnounces() {
        val a = app.addAccount(A)
        app.launch()
        openAccount(A)
        await(app.text(R.string.fetched_at, ""))
        compose.onNodeWithText(app.text(R.string.sound_and_display)).assertIsDisplayed()
        click(R.string.new_mail)
        click(R.string.push_detail)
        compose.waitUntil(5_000) { account(a)!!.push }
        click(R.string.every_15_minutes_detail)
        compose.waitUntil(5_000) { !account(a)!!.push }
    }

    @Test
    fun anAccountSaysWhatIsWrong() {
        app.addAccount(A)
        app.servers.of(A).failWith(MailProblem.SERVER)
        app.launch()
        openAccount(A)
        await(app.text(R.string.never_fetched))
        await(app.text(R.string.problem_server))
    }

    @Test
    fun theSettingsSayWhenThereIsSomethingToCheck() {
        app.addAccount(A)
        app.servers.of(A).failWith(MailProblem.SERVER)
        app.board.allowed = false
        app.launch()
        openSettings()
        await(app.text(R.string.please_check))
        await(app.text(R.string.problem_server))
        click(R.string.notifications)
        await(app.text(R.string.check_not_allowed))
    }

    @Test
    fun aSenderWhoseImagesAlwaysAppearCanBeRemoved() {
        app.addAccount(A)
        runBlocking { for (address in listOf("news@example.org", "shop@example.org")) app.db.imageSenders().allow(ImageSender(address)) }
        app.launch()
        openSettings()
        await(app.context.resources.getQuantityString(R.plurals.senders_count, 2, 2))
        click(R.string.images_always)
        await("news@example.org")
        await(app.text(R.string.image_senders_hint))
        for (address in listOf("news@example.org", "shop@example.org")) {
            compose.onNodeWithContentDescription(app.text(R.string.remove_item, address)).performClick()
            compose.waitUntilDoesNotExist(hasText(address), 5_000)
        }
        await(app.text(R.string.no_image_senders))
        assertTrue(runBlocking { app.db.imageSenders().observeAll().first() }.isEmpty())
    }
}
