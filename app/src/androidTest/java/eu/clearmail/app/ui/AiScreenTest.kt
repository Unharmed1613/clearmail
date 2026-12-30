package eu.clearmail.app.ui

import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.AnnotatedString
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.R
import eu.clearmail.app.ai.AiChoice
import eu.clearmail.app.ai.AiModel
import eu.clearmail.app.ai.AiModels
import eu.clearmail.app.ai.AiProblem
import eu.clearmail.app.ai.AiProvider
import eu.clearmail.app.ai.AiServer
import eu.clearmail.app.ai.AiTask
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val KEY = "test-key-1"
private val claude = AiServer(AiProvider.CLAUDE, AiProvider.CLAUDE.baseUrl!!, KEY)

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AiScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = TestApp()
    private val settings get() = app.graph.aiSettings

    @After fun tearDown() = app.close()

    private fun await(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), 5_000)
    private fun awaitGone(text: String) = compose.waitUntilDoesNotExist(hasText(text, substring = true), 5_000)
    private fun click(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()
    private fun click(id: Int) = click(app.text(id))
    private fun choice(): AiChoice? = runBlocking { settings.choice.first() }
    private fun server(): AiServer? = runBlocking { settings.server() }
    private fun save(server: AiServer = claude, model: String = "other") = runBlocking { settings.save(server, model) }
    private fun check() = click(R.string.ai_check)

    private fun open() {
        app.addAccount("a@example.org")
        app.launch()
        await(app.text(R.string.inbox))
        compose.onNodeWithContentDescription(app.text(R.string.more)).performClick()
        compose.onNode(hasText(app.text(R.string.settings)) and hasAnyAncestor(isPopup())).performClick()
        await(app.text(R.string.ai_writing))
        click(R.string.ai_writing)
        await(app.text(R.string.ai_intro))
    }

    private fun choose(from: String, to: String) {
        click(from)
        compose.onNode(hasText(to) and hasAnyAncestor(isPopup())).performClick()
    }

    @Test
    fun aWrongKeyIsNotSaved() {
        app.ai.models = { AiModels.Failed(AiProblem.KEY) }
        open()
        compose.onNodeWithTag("password").performTextInput(KEY)
        check()
        await(app.text(R.string.ai_problem_key))
        assertNull(choice())
        assertNull(runBlocking { app.credentials.aiKey() })
        assertEquals(KEY, app.ai.asked.single().key)
        compose.onNodeWithTag("password").assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDataType, ContentDataType.None))
    }

    @Test
    fun aGoodKeyIsSavedAndNeverShownAgain() {
        open()
        compose.onNodeWithTag("password").performTextInput("  $KEY\n")
        check()
        await("Claude Opus 5.6")
        assertEquals(AiProvider.CLAUDE.baseUrl, app.ai.asked.single().baseUrl)
        assertEquals("claude-opus-5-6", choice()!!.model)
        assertEquals(AiTask.entries.toSet(), choice()!!.tasks)
        assertFalse(choice()!!.agreed)
        assertEquals(KEY, server()!!.key)
        compose.onNodeWithTag("password").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        await(app.text(R.string.ai_key_saved))
        compose.onNodeWithText(app.text(R.string.ai_reply)).performScrollTo().assertIsOn().performClick()
        compose.waitUntil(5_000) { choice()!!.tasks == AiTask.entries.toSet() - AiTask.REPLY }
        compose.onNodeWithText(app.text(R.string.ai_reply)).assertIsOff()
        compose.onNodeWithText(app.text(R.string.ai_draft)).assertIsOn()
        assertEquals(0, app.ai.written.size)
    }

    @Test
    fun anotherModelCanBeChosen() {
        save(model = "claude-opus-5-6")
        open()
        click("claude-opus-5-6")
        compose.waitUntilAtLeastOneExists(hasText("Other") and hasAnyAncestor(isDialog()), 5_000)
        compose.onNodeWithText("Other").performClick()
        compose.waitUntil(5_000) { choice()!!.model == "other" }
        assertEquals(KEY, app.ai.asked.single().key)
    }

    /** Without the model the app would choose there is none to begin with. */
    @Test
    fun withoutTheUsualModelTheUserChooses() {
        app.ai.models = { AiModels.Found(listOf(AiModel("x", "Model X"), AiModel("y", "Model Y"))) }
        open()
        compose.onNodeWithTag("password").performTextInput(KEY)
        check()
        await("Model Y")
        assertNull(choice())
        compose.onNodeWithText("Model Y").performClick()
        compose.waitUntil(5_000) { choice()?.model == "y" }
        assertEquals(KEY, server()!!.key)
    }

    @Test
    fun anotherProviderReplacesTheKeyAndAsksAgain() {
        save()
        runBlocking { settings.agree() }
        assertTrue(choice()!!.agreed)
        app.ai.models = { AiModels.Found(listOf(AiModel("mistral-medium-latest", "mistral-medium-latest"))) }
        open()
        compose.onNodeWithTag("password").performTextInput("for claude")
        choose("Claude", "Mistral")
        compose.onNodeWithTag("password").performTextInput("second")
        assertEquals(KEY, server()!!.key) // nothing has changed yet
        check()
        compose.waitUntil(5_000) { choice()?.provider == AiProvider.MISTRAL }
        assertEquals("second", server()!!.key)
        assertEquals("second", app.ai.asked.single().key)
        assertEquals(AiProvider.MISTRAL.baseUrl, server()!!.baseUrl)
        assertFalse(choice()!!.agreed)
    }

    @Test
    fun theOwnServerNeedsAnAddressAndMayHaveNoList() {
        app.ai.models = { AiModels.Failed(AiProblem.MODEL) }
        open()
        choose("Claude", app.text(R.string.ai_own_server))
        compose.onNodeWithTag("ai_address").performTextInput("http://ki.example.org/v1")
        check()
        await(app.text(R.string.ai_address_wrong))
        assertEquals(0, app.ai.asked.size)
        compose.onNodeWithTag("ai_address").performTextReplacement("ki.example.org/v1/")
        check()
        await(app.text(R.string.ai_model_missing))
        compose.onNodeWithTag("ai_model").performScrollTo().performTextInput("llama")
        check()
        compose.waitUntil(5_000) { choice() != null }
        assertEquals("https://ki.example.org/v1", server()!!.baseUrl)
        assertNull(server()!!.key)
        assertEquals("llama", choice()!!.model)
    }

    @Test
    fun removingLeavesNothing() {
        save()
        open()
        click(R.string.ai_remove)
        compose.waitUntil(5_000) { choice() == null }
        assertNull(server())
        assertNull(runBlocking { app.credentials.aiKey() })
        awaitGone(app.text(R.string.ai_remove))
    }

    @Test
    fun turningThePhoneDoesNotDisturbTheCheck() {
        val found = CompletableDeferred<AiModels>()
        app.ai.models = { found.await() }
        open()
        compose.onNodeWithTag("password").performTextInput(KEY)
        check()
        await(app.text(R.string.ai_checking))
        app.recreate()
        await(app.text(R.string.ai_checking))
        found.complete(AiModels.Found(listOf(AiModel("claude-opus-5-6", "Claude Opus 5.6"))))
        await("Claude Opus 5.6")
        assertEquals(1, app.ai.asked.size)
        assertEquals(KEY, server()!!.key)
    }

    @Test
    fun theKeyIsBoundToItsAddress() {
        val own = AiServer(AiProvider.OWN, "https://a.example.org/v1", KEY)
        save(own)
        runBlocking { settings.agree() }
        save(own, "new")
        assertTrue(choice()!!.agreed)
        save(AiServer(AiProvider.OWN, "https://b.example.org/v1", null))
        assertFalse(choice()!!.agreed)
        assertNull(server()!!.key)
        // A key that can no longer be read is not the same as none.
        runBlocking { app.credentials.removeAiKey() }
        assertNull(server())
    }
}
