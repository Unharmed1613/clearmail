package eu.clearmail.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ConversationRefsTest {
    @Test
    fun theOwnIdComesFirstAndEachCountsOnce() =
        assertEquals(listOf("a@x", "b@x", "c@x"), referencesOf("<a@x>", "<b@x>", "<c@x> <b@x>"))

    @Test
    fun listsMayBeFoldedOrSeparatedByCommas() {
        assertEquals(listOf("a@x", "b@x", "c@x", "d@x"), referencesOf("<a@x>", null, "<b@x>\r\n\t<c@x>,<d@x>"))
        assertEquals(listOf("b@x", "c@x"), referencesOf(null, null, "<b@x><c@x>"))
    }

    @Test
    fun textWithoutAngleBracketsIsIgnored() {
        assertEquals(listOf("b@x"), referencesOf("a@x", "Your message of Monday <b@x>", "c@x <> < > <d@x"))
    }

    @Test
    fun ofManyReferencesTheFirstAndTheLatestCount() {
        val references = (1..200).joinToString(" ") { "<$it@x>" }
        assertEquals(listOf("own@x", "1@x") + (152..200).map { "$it@x" }, referencesOf("<own@x>", null, references))
        val fifty = (1..50).map { "$it@x" }
        assertEquals(fifty, referencesOf(null, null, fifty.joinToString(" ") { "<$it>" }))
    }

    @Test
    fun endlessIdsAreLeftOut() {
        val longest = "a".repeat(1_000)
        assertEquals(listOf(longest), referencesOf("<${longest}a>", "<$longest>", null))
    }

    @Test
    fun nothingInNothingOut() {
        assertEquals(emptyList<String>(), referencesOf(null, null, null))
        assertEquals(emptyList<String>(), referencesOf("", " ", ""))
    }
}
