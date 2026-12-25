package eu.clearmail.app.reader

import eu.clearmail.app.data.StoredBody
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MailRendererTest {
    private val renderer = MailRenderer()
    private fun html(html: String, remoteContent: Boolean = false) = renderer.render(StoredBody(html, null), remoteContent)
    private fun text(text: String) = renderer.render(StoredBody(null, text), false)
    private fun remote(html: String) = html(html).hasRemoteContent

    @Test
    fun activePartsAreGone() {
        val mail = html(
            """<html><head><base href="https://evil.example/"><meta http-equiv="refresh" content="0;url=https://evil.example/">
               <meta http-equiv="Content-Security-Policy" content="default-src *"><link rel="prefetch" href="https://evil.example/p"></head>
               <body onload="x()"><script>alert(1)</script><iframe src="https://evil.example"></iframe><object data="x"></object>
               <form action="https://evil.example"><input name="a"><p onclick="x()">Hello</p></form></body></html>""",
        )
        val document = Jsoup.parse(mail.html)
        assertTrue(document.select("script, iframe, form, input, object, embed, base, link").isEmpty())
        assertFalse(mail.html.contains("onclick") || mail.html.contains("onload") || mail.html.contains("evil.example"))
        assertEquals("Hello", document.body().text())
    }

    @Test
    fun theRuleAgainstLoadingComesFirst() {
        val head = Jsoup.parse(html("<style>p{color:red}</style><p>Hi</p>").html).head()
        val rule = head.child(0)
        assertEquals("Content-Security-Policy", rule.attr("http-equiv"))
        assertEquals("default-src 'none'; style-src 'unsafe-inline'; img-src cid: data:", rule.attr("content"))
        assertEquals(listOf("Content-Security-Policy", ""), head.select("meta").map { it.attr("http-equiv") })
        assertEquals("viewport", head.select("meta")[1].attr("name"))
        val allowed = Jsoup.parse(html("<p>Hi</p>", remoteContent = true).html).head().child(0).attr("content")
        assertEquals("default-src 'none'; style-src 'unsafe-inline'; img-src cid: data: https:", allowed)
    }

    @Test
    fun linksCarryOnlyTheirNumber() {
        val mail = html("""<a href="https://example.org/a">One <b>two</b></a> <a href="javascript:x()">Bad</a> <a href="mailto:a@example.org">Mail</a>""")
        assertEquals(listOf(MailLink("https://example.org/a", "One two"), MailLink("mailto:a@example.org", "Mail")), mail.links)
        val links = Jsoup.parse(mail.html).select("a[href]").map { it.attr("href") }
        assertEquals(listOf("clearmail-link:0", "clearmail-link:1"), links)
        assertTrue(Jsoup.parse(mail.html).text().contains("Bad"))
    }

    @Test
    fun remoteContentIsFound() {
        assertTrue(remote("""<img src="https://example.org/a.png">"""))
        assertTrue(remote("""<table background="https://example.org/a.png"><tr><td>x</td></tr></table>"""))
        assertTrue(remote("""<p style="background:url( 'https://example.org/a.png')">x</p>"""))
        assertTrue(remote("""<style>p{background:url(https://example.org/a.png)}</style><p>x</p>"""))
        assertFalse(remote("""<img src="cid:a@example.org"><img src="data:image/png;base64,AAAA"><a href="https://example.org">x</a>"""))
    }

    @Test
    fun embeddedImagesStay() {
        val images = Jsoup.parse(html("""<img src="cid:a@example.org">""").html).select("img")
        assertEquals("cid:a@example.org", images.single().attr("src"))
    }

    @Test
    fun plainTextIsShownAsWritten() {
        val mail = text("Hi <b>you</b> & all\nsecond line: https://example.org/a?b=1&c=2.")
        val body = Jsoup.parse(mail.html).body()
        assertEquals("Hi <b>you</b> & all\nsecond line: https://example.org/a?b=1&c=2.", body.wholeText().trim())
        assertEquals(listOf(MailLink("https://example.org/a?b=1&c=2", "https://example.org/a?b=1&c=2")), mail.links)
    }

    @Test
    fun plainTextRunsInTheDirectionOfItsWords() {
        assertEquals("auto", Jsoup.parse(text("مرحبا بك").html).selectFirst(".clearmail-text")!!.attr("dir"))
    }

    @Test
    fun anEmptyHtmlPartGivesWayToTheText() {
        for (empty in listOf("", " ", "<html><body><br></body></html>")) {
            val mail = renderer.render(StoredBody(empty, "The text"), false)
            assertEquals("The text", Jsoup.parse(mail.html).body().text())
        }
    }

    @Test
    fun nothingAtAllIsEmpty() {
        assertEquals(RenderedMail("", emptyList(), false), renderer.render(StoredBody(null, null), false))
        assertEquals(RenderedMail("", emptyList(), false), renderer.render(StoredBody("", "  "), false))
    }

    @Test(timeout = 3_000)
    fun fiveMegabytesTakeUnderThreeSeconds() {
        val row = """<tr><td style="padding:4px"><a href="https://example.org/?utm_source=x">Offer</a> and more words</td></tr>"""
        val mail = html("<table>" + row.repeat(5 * 1024 * 1024 / row.length) + "</table>")
        assertTrue(mail.links.size > 40_000)
    }
}
