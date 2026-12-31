package eu.clearmail.app.compose

import org.junit.Assert.assertEquals
import org.junit.Test

class OwnTextTest {
    private fun own(text: String, signature: String = "") = ownText(text, signature, "Weitergeleitete Mail")?.let(text::substring)

    @Test
    fun withoutSignatureAndQuoteAllIsOwn() {
        assertEquals("Hallo Anna,\nbis Freitag.", own("Hallo Anna,\nbis Freitag."))
        assertEquals("Drei Punkte:\n- eins", own("Drei Punkte:\n- eins"))
        assertEquals("Hallo", own("\n Hallo \n"))
    }

    @Test
    fun itEndsAboveTheSignature() {
        assertEquals("Ja, gern.", own("\n\nJa, gern.\n\n-- \nMax\n\nAm 1. schrieb Anna:\n> Kommst du?", "Max"))
        assertEquals("Ja.\n\n-- \nMaxi", own("Ja.\n\n-- \nMaxi", "Max"))
    }

    @Test
    fun itEndsAboveAQuoteAndItsHeading() {
        assertEquals("Ja.", own("Ja.\n\nAm 1. schrieb Anna:\n> Kommst du?"))
        assertEquals("Ja.", own("Ja.\n> Kommst du?"))
        assertEquals("> 5 Personen", null, own("> 5 Personen"))
        assertEquals("Chinese has a colon of its own", null, own("\n\n陈思雨 于 2026年12月31日 08:51 写道：\n> 太好了"))
    }

    @Test
    fun itEndsAboveAForwardedMessage() = assertEquals("Zur Info", own("Zur Info\n\nWeitergeleitete Mail\nVon: Anna"))

    @Test
    fun nothingOfTheUsersOwn() {
        assertEquals(null, own("\n\n-- \nMax", "Max"))
        assertEquals(null, own(""))
        assertEquals(null, own("Am 1. schrieb Anna:\n> Kommst du?"))
    }
}
