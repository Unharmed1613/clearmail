package eu.clearmail.app.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.R
import eu.clearmail.app.ai.AiAnswer
import eu.clearmail.app.ai.AiProvider
import eu.clearmail.app.ai.AiServer
import eu.clearmail.app.ai.AiTask
import eu.clearmail.app.sync.FakeMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "max@example.org"

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ReviseTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = TestApp()

    @After fun tearDown() = app.close()

    private fun await(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), 5_000)
    private fun await(id: Int) = await(app.text(id))
    private fun awaitTag(tag: String) = compose.waitUntilAtLeastOneExists(hasTestTag(tag), 5_000)
    private fun awaitIcon(id: Int) = compose.waitUntilAtLeastOneExists(hasContentDescription(app.text(id)), 10_000)
    private fun tap(id: Int) = compose.onNodeWithText(app.text(id)).performClick()
    private fun written() = compose.onNodeWithTag("text").fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private fun type(text: String) = compose.onNodeWithTag("text").performTextInput(text)
    private fun count(id: Int, expected: Int) = compose.onAllNodesWithText(app.text(id)).assertCountEquals(expected)

    private fun setUp(vararg tasks: AiTask = AiTask.entries.toTypedArray()) = runBlocking {
        val settings = app.graph.aiSettings
        settings.save(AiServer(AiProvider.CLAUDE, AiProvider.CLAUDE.baseUrl!!, "test-key"), "some-model")
        for (task in AiTask.entries) settings.setTask(task, task in tasks)
    }

    private fun write() {
        app.addAccount(A)
        app.launch()
        awaitIcon(R.string.write)
        compose.onNodeWithContentDescription(app.text(R.string.write)).performClick()
        awaitTag("text")
    }

    private fun reply() {
        val id = app.addAccount(A)
        app.servers.of(A).inbox += FakeMessage(1, "Friday", text = "Can you come?")
        runBlocking {
            app.db.accounts().setSignature(id, "Max Muster")
            app.engine.refreshInboxes()
        }
        app.launch()
        await("Friday")
        compose.onNodeWithText("Friday").performClick()
        awaitIcon(R.string.reply)
        compose.onNodeWithContentDescription(app.text(R.string.reply)).performScrollTo().performClick()
        awaitTag("text")
    }

    private fun openSheet() {
        await(R.string.revise_text)
        tap(R.string.revise_text)
        await("api.anthropic.com")
    }

    @Test
    fun onlyTheUsersOwnTextIsSentAndReplaced() {
        setUp()
        reply()
        val below = written()
        count(R.string.revise_text, 0)
        type("I can comm.")
        openSheet()
        await(app.text(R.string.revision_goes_own, "api.anthropic.com"))
        assertEquals(0, app.ai.written.size)
        app.ai.answer = { AiAnswer.Text("I can come.", cut = false) }
        tap(R.string.ai_correct)
        await(R.string.text_revised)
        assertEquals("I can come.$below", written())
        val asked = app.ai.written.single()
        assertEquals("<text>\nI can comm.\n</text>", asked.prompt.user)
        assertTrue(runBlocking { app.graph.aiSettings.choice.first()!!.agreed })
        tap(R.string.undo)
        compose.waitUntil(5_000) { written() == "I can comm.$below" }
    }

    @Test
    fun onlyTheMarkedWordIsSentAndReplaced() {
        setUp()
        write()
        type("Kind regards Max")
        compose.onNodeWithTag("text").performTextInputSelection(TextRange(0, 5))
        openSheet()
        await(app.text(R.string.revision_goes_marked, "api.anthropic.com"))
        app.ai.answer = { AiAnswer.Text("Best", cut = false) }
        tap(R.string.revise_shorter)
        await(R.string.text_revised)
        assertEquals("<text>\nKind\n</text>", app.ai.written.single().prompt.user)
        assertEquals("Best regards Max", written())
    }

    @Test
    fun aBadAnswerChangesNothing() {
        setUp()
        write()
        type("Mine")
        openSheet()
        app.ai.answer = { AiAnswer.Text("Half", cut = true) }
        tap(R.string.ai_correct)
        await(R.string.ai_problem_incomplete)
        app.ai.answer = { AiAnswer.Text("", cut = false) }
        tap(R.string.ai_correct)
        await(R.string.ai_problem_provider)
        assertEquals("Mine", written())
    }

    /** Some languages need far more letters for the same words. */
    @Test
    fun aLongAnswerIsNotCut() {
        setUp()
        write()
        type("Mine")
        openSheet()
        val long = "word ".repeat(5_000) + "end"
        app.ai.answer = { AiAnswer.Text(long, cut = false) }
        tap(R.string.ai_translate)
        await(R.string.text_revised)
        assertEquals(long, written())
    }

    @Test
    fun eachOfTwoRevisionsCanBeUndone() {
        setUp()
        write()
        type("Mine")
        for (answer in listOf("First", "Second")) {
            openSheet()
            app.ai.answer = { AiAnswer.Text(answer, cut = false) }
            tap(R.string.ai_correct)
            compose.waitUntil(5_000) { written() == answer }
            // The first message would end in this time, the second one not.
            compose.mainClock.advanceTimeBy(6_000)
        }
        tap(R.string.undo)
        compose.waitUntil(5_000) { written() == "First" }
    }

    @Test
    fun aVeryLongTextIsNotSent() {
        setUp()
        write()
        val long = "a".repeat(10_001)
        compose.onNodeWithTag("text").performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString(long)) }
        openSheet()
        tap(R.string.ai_correct)
        await(R.string.ai_problem_too_large)
        assertEquals(0, app.ai.written.size)
        assertEquals(long, written())
    }

    @Test
    fun whatIsChangedMeanwhileStays() {
        setUp()
        val answer = CompletableDeferred<AiAnswer>()
        app.ai.answer = { answer.await() }
        write()
        type("Mine")
        openSheet()
        tap(R.string.ai_correct)
        await(R.string.revising)
        compose.onNodeWithTag("text").performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("Another")) }
        answer.complete(AiAnswer.Text("Revised", cut = false))
        await(R.string.ai_problem_text_changed)
        assertEquals("Another", written())
    }

    @Test
    fun aClosedSheetChangesNothing() {
        setUp()
        val answer = CompletableDeferred<AiAnswer>()
        app.ai.answer = { answer.await() }
        write()
        type("Mine")
        openSheet()
        tap(R.string.ai_correct)
        await(R.string.revising)
        compose.onNodeWithText(app.text(R.string.cancel)).performClick()
        answer.complete(AiAnswer.Text("Revised", cut = false))
        await(R.string.ai_correct)
        compose.waitForIdle()
        assertEquals("Mine", written())
        count(R.string.text_revised, 0)
    }

    @Test
    fun onlyWhatIsTurnedOnIsOffered() {
        setUp(AiTask.TRANSLATE)
        write()
        type("Mine")
        openSheet()
        count(R.string.ai_translate, 1)
        for (id in listOf(R.string.ai_correct, R.string.revise_shorter, R.string.revise_formal, R.string.revise_friendly)) count(id, 0)
    }

    @Test
    fun theLanguageIsChosenAndKept() {
        setUp()
        write()
        type("Mine")
        openSheet()
        val before = if (app.context.resources.configuration.locales[0].language == "de") "English" else "Deutsch"
        compose.onNodeWithContentDescription(app.text(R.string.translate_to, before)).performClick()
        compose.onNodeWithText("Español").performScrollTo().performClick()
        compose.waitUntil(5_000) { runBlocking { app.settings.translateTo.first() } == "es" }
        awaitLanguage("Español")
        tap(R.string.ai_translate)
        await(R.string.text_revised)
        assertTrue(app.ai.written.single().prompt.system.endsWith("Translate it into Spanish. Keep the tone and the form of address."))
    }

    private fun awaitLanguage(language: String) = compose.waitUntilAtLeastOneExists(hasContentDescription(app.text(R.string.translate_to, language)), 5_000)

    @Test
    fun withoutAnAiNothingIsOffered() {
        write()
        type("Mine")
        compose.waitForIdle()
        count(R.string.revise_text, 0)
        assertFalse(app.ai.written.isNotEmpty())
    }
}
