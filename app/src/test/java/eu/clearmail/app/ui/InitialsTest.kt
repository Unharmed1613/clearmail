package eu.clearmail.app.ui

import eu.clearmail.app.ui.list.initials
import eu.clearmail.app.ui.list.initialsColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InitialsTest {
    @Test
    fun firstLettersOfFirstAndLastWord() {
        assertEquals("MM", initials("Max Mustermann", "max@example.org"))
        assertEquals("AB", initials("anna von der berg", null))
        assertEquals("M", initials("Max", null))
        assertEquals("MB", initials("\"Max\" (Berg)", null))
    }

    @Test
    fun theAddressStandsInForTheName() {
        assertEquals("A", initials(null, "anna@example.org"))
        assertEquals("A", initials("  ", "anna@example.org"))
        assertEquals("?", initials(null, null))
        assertEquals("?", initials("🎄", "🎄"))
    }

    @Test
    fun picturesAreSkippedAndLettersOfAllScriptsCount() {
        assertEquals("W", initials("🎄 Weihnachtsmarkt", null))
        assertEquals("李", initials("李", null))
        assertEquals("𐐀", initials("𐐨", null)) // a letter outside the basic plane stays whole
    }

    @Test
    fun theSameAddressHasTheSameColor() {
        assertEquals(initialsColor("Anna@example.org"), initialsColor("anna@example.org"))
        for (i in 0..100) assertTrue(initialsColor("a$i@example.org") in 0..7)
        assertEquals(8, (0..100).map { initialsColor("a$it@example.org") }.toSet().size)
        assertTrue(initialsColor(null) in 0..7)
    }
}
