package eu.clearmail.app.compose

import eu.clearmail.app.data.MessageEntity
import eu.clearmail.app.data.StoredBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MAX = "max@example.org"
private const val ANNA = "anna@example.org"

private fun message(
    from: String? = ANNA, to: String = MAX, cc: String = "", replyTo: String = "",
    id: String? = "<2@example.org>", references: String? = null, inReplyTo: String? = null,
) = MessageEntity(
    folderId = 1, uid = 1, messageIdHeader = id, inReplyTo = inReplyTo, referencesHeader = references, subject = null,
    fromName = null, fromAddress = from, toList = to, ccList = cc, replyTo = replyTo, sentAt = null, receivedAt = 0, size = 0,
    seen = true, flagged = false, answered = false,
)

class ReplyTest {
    private fun check(message: MessageEntity, all: Boolean, to: List<String>, cc: List<String> = emptyList()) {
        val recipients = replyRecipients(message, all, setOf(MAX))
        assertEquals(to, recipients.to.map { it.address })
        assertEquals(cc, recipients.cc.map { it.address })
    }

    @Test
    fun answering() {
        check(message(), false, listOf(ANNA))
        check(message(replyTo = "liste@example.org"), false, listOf("liste@example.org"))
        check(message(from = null), false, emptyList())
    }

    @Test
    fun answeringAll() {
        check(message(to = "$MAX, ben@example.org", cc = "eva@example.org"), true, listOf(ANNA), listOf("ben@example.org", "eva@example.org"))
        check(
            message(to = "MAX@example.org, ben@example.org", cc = "eva@example.org, Anna <$ANNA>, BEN@example.org"), true,
            listOf(ANNA), listOf("ben@example.org", "eva@example.org"),
        )
        check(
            message(to = "$MAX, Berg, Ben <ben@example.org>", cc = "\"Klein, Eva\" <eva@example.org>"), true,
            listOf(ANNA), listOf("ben@example.org", "eva@example.org"),
        )
    }

    @Test
    fun answeringAnOwnMessage() {
        check(message(from = MAX, to = ANNA), false, listOf(ANNA))
        check(message(from = MAX, to = "$ANNA, $MAX", cc = "eva@example.org, $ANNA"), true, listOf(ANNA), listOf("eva@example.org"))
        check(message(from = MAX, to = MAX), false, listOf(MAX))
    }

    @Test
    fun theAddressItWasWrittenTo() {
        val own = listOf(MAX, "alias@example.org")
        assertEquals("alias@example.org", answeringAddress(message(to = "Max <Alias@example.org>"), own))
        assertEquals("alias@example.org", answeringAddress(message(to = "ben@example.org", cc = "alias@example.org"), own))
        assertEquals("alias@example.org", answeringAddress(message(from = "alias@example.org", to = ANNA), own))
        assertNull(answeringAddress(message(to = "liste@example.org"), own))
    }

    @Test
    fun subjects() {
        assertEquals("Re: Treffen", replySubject("Treffen"))
        assertEquals("Fwd: Treffen", forwardSubject("Treffen"))
        for (kept in listOf("RE: x", "AW: x", "Antw: x")) assertEquals(kept, replySubject(kept))
        for (kept in listOf("FW: x", "WG: x", "Fwd: x")) assertEquals(kept, forwardSubject(kept))
        assertEquals("Re: ", replySubject(null))
        assertEquals("Re: a b", replySubject("a\r\nb"))
        assertEquals("Re: Regen", replySubject("Regen"))
    }

    @Test
    fun quotes() {
        assertEquals("Anna schrieb:\n> a\n>> b\n> \n> c", quote("Anna schrieb:", "a\n> b\n\nc"))
        val long = quote("x", "a".repeat(QUOTE_LENGTH + 1))
        assertTrue(long.endsWith("a\n> […]"))
        assertEquals("x\n> ".length + QUOTE_LENGTH + "\n> […]".length, long.length)
        assertTrue(quote("x", "a".repeat(QUOTE_LENGTH - 1) + "😀😀").endsWith("a\n> […]"))
    }

    @Test
    fun textFromHtml() {
        fun text(html: String) = plainText(StoredBody(html, null))
        assertEquals("a\n\nb\nc", text("<p>a</p><p>b<br>c</p><style>x</style>"))
        assertEquals("a b\nc", text("<div>a\n  <b>b</b></div><div>c</div>"))
        assertEquals("a\n\nb", text("a<br><br>b"))
        assertEquals("1 2\n3", text("<table><tr><td>1</td><td>2</td></tr><tr><td>3</td></tr></table>"))
        assertEquals("a\n  b", text("<pre>a\n  b\n</pre>"))
        assertEquals("", text("<img src='x'>"))
        assertEquals("plain\nb", plainText(StoredBody("<p>html</p>", "plain\r\nb\r\n")))
        assertEquals("html", plainText(StoredBody("<p>html</p>", "  ")))
        text("<div>".repeat(20_000) + "deep")
    }

    /** What only the sender knows of must not reach the AI. */
    @Test
    fun theShownTextIsWhatTheReaderShows() {
        assertEquals("html", shownText(StoredBody("<p>html</p>", "other text")))
        assertEquals("plain", shownText(StoredBody(null, "plain")))
        assertEquals("plain", shownText(StoredBody("<p> </p>", "plain")))
        assertEquals("", shownText(StoredBody("<img src='x'>", "nobody has seen this")))
        val hidden = listOf(
            "hidden", "style='display:none'", "style='color:red; DISPLAY : none !important'", "style='visibility:hidden'", "style='font-size:0'",
            "style='font-size:0px;color:red'", "style='opacity:0'", "style='opacity:0.0'", "style='opacity:.0'",
        )
        for (how in hidden) assertEquals(how, "a\nb", shownText(StoredBody("<div>a</div><div $how>secret<p>more</p></div><div>b</div>", null)))
        val seen = listOf(
            "style='opacity:0.5'", "style='opacity:.5'", "style='opacity:inherit'", "style='font-size:0.9em'", "style='font-size:10px'",
            "style='font-size:small'", "style='font-size: large; color:red'", "style='font-size:var(--size)'",
        )
        for (how in seen) assertEquals(how, "a", shownText(StoredBody("<p $how>a</p>", null)))
        // A quote still has the text of the message as it came.
        assertEquals("other text", plainText(StoredBody("<p>html</p>", "other text")))
    }

    @Test
    fun references() {
        assertEquals("<1@x> <2@example.org>", replyReferences(message(references = "<1@x>")))
        assertEquals("<0@x> <1@x> <2@example.org>", replyReferences(message(references = "<0@x>\r\n\t<1@x>")))
        assertEquals("<1@x> <2@example.org>", replyReferences(message(inReplyTo = "<1@x>")))
        assertNull(replyReferences(message(id = null, references = "<1@x>")))
        val long = replyReferences(message(references = (0..200).joinToString(" ") { "<$it@example.org>" }))!!
        assertTrue(long.length in 800..900)
        assertTrue(long.startsWith("<0@example.org> <") && long.endsWith(" <200@example.org> <2@example.org>"))
    }

    @Test
    fun aFormOnTheOwnWebsiteIsAnsweredToTheCustomer() {
        val form = message(from = MAX, to = MAX, replyTo = "Eva <eva@example.org>")
        assertEquals(listOf("eva@example.org"), replyRecipients(form, false, setOf(MAX)).to.map { it.address })
        val own = message(from = MAX, to = ANNA, replyTo = MAX)
        assertEquals(listOf(ANNA), replyRecipients(own, false, setOf(MAX)).to.map { it.address })
    }
}
