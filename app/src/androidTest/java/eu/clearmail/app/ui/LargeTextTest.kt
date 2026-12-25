package eu.clearmail.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import eu.clearmail.app.R
import eu.clearmail.app.ui.compose.Suggesting
import eu.clearmail.app.ui.setup.PasswordField
import eu.clearmail.app.ui.theme.ClearMailTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The largest text of Android on a narrow phone: nothing is cut off, and no word is torn apart. */
@RunWith(AndroidJUnit4::class)
class LargeTextTest {
    @get:Rule val compose = createComposeRule()

    private fun show(width: Dp = 320.dp, content: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
            ClearMailTheme(darkTheme = false) { Box(Modifier.width(width)) { content() } }
        }
    }

    private fun layoutOf(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val node = compose.onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode()
        compose.runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action!!(results) }
        return results.single()
    }

    /** Every line but the last ends where a word ends. */
    private fun assertWordsWhole(text: String) {
        val layout = layoutOf(text)
        for (line in 0 until layout.lineCount - 1) assertTrue(text, text[layout.getLineEnd(line) - 1].isWhitespace())
    }

    @Test
    fun aTitleIsShownWhole() {
        show { ScreenFrame("KI beim Schreiben", onBack = {}) { } }
        assertFalse(layoutOf("KI beim Schreiben").isLineEllipsized(0))
    }

    @Test
    fun theNameOfThePasswordFieldKeepsItsWordsWhole() {
        // As narrow as with the margins of a screen and the German word for "Show".
        show(240.dp) { PasswordField(TextFieldState(), "Neues Passwort, falls geändert", isError = false, onDone = {}) }
        assertWordsWhole("Neues Passwort, falls geändert")
    }

    @Test
    fun aNoticeWithAButtonKeepsItsWordsWhole() {
        val host = SnackbarHostState()
        show {
            LaunchedEffect(Unit) { host.showSnackbar("Vorschlag eingefügt. Bitte prüfen.", "Rückgängig", duration = SnackbarDuration.Indefinite) }
            ScreenFrame("KI", onBack = {}, snackbar = host) { }
        }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Rückgängig")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Rückgängig").assertIsDisplayed()
        assertWordsWhole("Vorschlag eingefügt. Bitte prüfen.")
    }

    @Test
    fun whileASuggestionIsWrittenTheWordsStayWhole() {
        val text = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.suggesting)
        show(240.dp) { Suggesting(onCancel = {}) }
        assertWordsWhole(text)
    }
}
