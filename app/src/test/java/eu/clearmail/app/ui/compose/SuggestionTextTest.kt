package eu.clearmail.app.ui.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private const val BELOW = "\n\n-- \nMax\n\nAnna wrote:\n> Hello"

class SuggestionTextTest {
    @Test
    fun aboveSignatureAndQuoteFollowsOneEmptyLine() {
        assertEquals("Yes.$BELOW", withSuggestion(BELOW, 0, "Yes.").first)
        assertEquals("Yes.\n\nAnna wrote:", withSuggestion("Anna wrote:", 0, "Yes.").first)
        assertEquals("Yes.\n\nAnna wrote:", withSuggestion("\nAnna wrote:", 0, "Yes.").first)
        assertEquals("Yes.", withSuggestion("", 0, "Yes.").first)
    }

    @Test
    fun inTheTextItGetsItsOwnLine() {
        assertEquals("Hi Anna,\nYes.\nBye$BELOW", withSuggestion("Hi Anna,Bye$BELOW", 8, "Yes.").first)
        assertEquals("Hi Anna,\nYes.\nBye", withSuggestion("Hi Anna,\nBye", 9, "Yes.").first)
        assertEquals("Hi Anna,\nYes.$BELOW", withSuggestion("Hi Anna,$BELOW", 8, "Yes.").first)
        assertEquals("Hi\nYes.", withSuggestion("Hi", 99, "Yes.").first)
    }

    @Test
    fun itCanBeTakenBackAsLongAsItIsUnchanged() {
        for ((text, cursor) in listOf(BELOW to 0, "Hi Anna,Bye$BELOW" to 8, "Hi" to 2, "" to 0)) {
            val (now, inserted) = withSuggestion(text, cursor, "Yes.\nMax")
            assertEquals(text, withoutSuggestion(now, inserted))
            assertEquals("$text more", withoutSuggestion("$now more", inserted))
        }
    }

    @Test
    fun aChangedSuggestionStays() {
        val (now, inserted) = withSuggestion(BELOW, 0, "Yes.")
        assertNull(withoutSuggestion(now.replace("Yes", "No"), inserted))
        assertNull(withoutSuggestion("Hi $now", inserted))
        assertNull(withoutSuggestion("", inserted))
    }

    @Test
    fun aReplacedTextComesBack() {
        val replaced = Inserted(4, "best wishes", before = "greetings")
        assertEquals("Hi, greetings!", withoutSuggestion("Hi, best wishes!", replaced))
        assertNull(withoutSuggestion("Hi, kind wishes!", replaced))
    }
}
