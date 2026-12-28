package eu.clearmail.app.reader

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Test

class PrintPageTest {
    @Test
    fun theLinesStandAboveTheTextAndAreNeverReadAsHtml() {
        val page = printPage(RenderedMail("<html><head></head><body><p>Hello</p></body></html>", emptyList(), false), listOf("From: <b>x</b>", "Subject: A & B"))
        val body = Jsoup.parse(page).body()
        assertEquals(listOf("From: <b>x</b>", "Subject: A & B"), body.child(0).children().map { it.text() })
        assertEquals("Hello", body.child(1).text())
        assertEquals(0, body.select("b").size)
    }
}
