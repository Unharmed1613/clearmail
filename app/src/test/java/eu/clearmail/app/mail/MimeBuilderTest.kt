package eu.clearmail.app.mail

import jakarta.mail.Message.RecipientType
import jakarta.mail.Part
import jakarta.mail.Session
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimeMultipart
import jakarta.mail.internet.MimeUtility
import java.io.ByteArrayOutputStream
import java.util.Properties
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

const val AT = 1_798_000_000_000

fun outgoing(
    text: String = "Hallo", subject: String = "Treffen", from: MailAddress = MailAddress(USER, "Max"),
    to: List<MailAddress> = listOf(MailAddress("anna@example.org", "Anna")), cc: List<MailAddress> = emptyList(),
    bcc: List<MailAddress> = emptyList(), files: List<OutgoingFile> = emptyList(), inReplyTo: String? = null, references: String? = null,
) = OutgoingMail(from, to, cc, bcc, subject, text, "<m1@example.org>", inReplyTo, references, AT, files)

class MimeBuilderTest {
    @get:Rule val folder = TemporaryFolder()

    private fun bytes(mail: OutgoingMail) = ByteArrayOutputStream().also { buildMessage(mail).writeTo(it) }.toByteArray()
    private fun read(mail: OutgoingMail) = MimeMessage(Session.getInstance(Properties()), bytes(mail).inputStream())
    private fun names(message: MimeMessage, type: RecipientType) =
        message.getRecipients(type).orEmpty().map { (it as InternetAddress).address to it.personal }

    private fun file(name: String, type: String, content: ByteArray): OutgoingFile =
        OutgoingFile(folder.newFile().apply { writeBytes(content) }, name, type)

    private fun Part.fileNameAsRead() = MimeUtility.decodeText(fileName)

    @Test
    fun umlautsAndEmojiArriveUnchanged() {
        val name = "Jürgen \"Jü\" Groß, 😀 GmbH"
        val mail = outgoing(
            text = "Grüße 😀\n\n-- \nMax = 100 %", subject = "Straße 😀 " + "sehr ".repeat(40) + "lang", from = MailAddress(USER, name),
            to = List(40) { MailAddress("a$it@example.org", "$name $it") }, cc = listOf(MailAddress("c@example.org")),
        )
        val message = read(mail)
        assertEquals(mail.subject, message.subject)
        assertEquals(name, (message.from.single() as InternetAddress).personal)
        assertEquals(mail.to.map { it.address to it.name }, names(message, RecipientType.TO))
        assertEquals(listOf("c@example.org" to null), names(message, RecipientType.CC))
        assertEquals("Grüße 😀\r\n\r\n-- \r\nMax = 100 %", message.content)
        assertEquals("text/plain; charset=utf-8", MimeUtility.unfold(message.contentType).lowercase())
        assertTrue(String(bytes(mail)).lines().all { it.length < 998 && it.all { c -> c.code < 128 } })
    }

    @Test
    fun longLinesAndDots() {
        val text = "a".repeat(5_000) + "\n.\n..\n" + "ü ".repeat(2_500) + "\nEnde"
        assertEquals(text.replace("\n", "\r\n"), read(outgoing(text)).content)
    }

    @Test
    fun attachmentsArriveByteForByte() {
        val content = Random(1).nextBytes(300_001)
        val names = listOf("Übersicht für Größe 😀.pdf", "a \"b\" \\ c.pdf", "x".repeat(180) + ".pdf")
        val mail = outgoing(files = names.map { file(it, "application/pdf", content) } + file("m.eml", "message/rfc822", content))
        val parts = read(mail).content as MimeMultipart
        assertEquals("Hallo", parts.getBodyPart(0).content)
        for ((i, name) in names.withIndex()) {
            val part = parts.getBodyPart(i + 1)
            assertEquals(name, part.fileNameAsRead())
            assertEquals("attachment", part.disposition)
            assertTrue(part.isMimeType("application/pdf"))
            assertArrayEquals(content, part.inputStream.readBytes())
        }
        assertTrue(parts.getBodyPart(names.size + 1).isMimeType("application/octet-stream"))
        assertArrayEquals(content, parts.getBodyPart(names.size + 1).inputStream.readBytes())
    }

    @Test
    fun anAttachedMailStaysAMailIfItNeedsNoEncoding() {
        val plain = "Subject: Hi\r\n\r\n.\r\nText\r\n".toByteArray()
        val others = listOf("Subject: Grüße\r\n".toByteArray(), "bare\nbreaks\n".toByteArray(), "a".repeat(1_000).toByteArray())
        val mail = outgoing(files = (listOf(plain) + others).map { file("m.eml", "message/rfc822", it) })
        val parts = read(mail).content as MimeMultipart
        val attached = parts.getBodyPart(1)
        assertTrue(attached.isMimeType("message/rfc822"))
        assertArrayEquals("7bit".toByteArray(), attached.getHeader("Content-Transfer-Encoding").single().toByteArray())
        assertTrue(String(bytes(mail)).contains(String(plain)))
        for ((i, content) in others.withIndex()) {
            val part = parts.getBodyPart(i + 2)
            assertTrue(part.isMimeType("application/octet-stream"))
            assertArrayEquals(content, part.inputStream.readBytes())
        }
    }

    @Test
    fun itCanBeWrittenTwice() {
        val message = buildMessage(outgoing(files = listOf(file("a.txt", "text/plain", "x".toByteArray()))))
        val written = List(2) { String(ByteArrayOutputStream().also(message::writeTo).toByteArray()) }
        assertEquals(written[0], written[1])
    }

    @Test
    fun answersPointToTheirMessage() {
        val message = read(outgoing(inReplyTo = "<1@x>", references = "<0@x> <1@x>"))
        assertEquals("<1@x>", message.getHeader("In-Reply-To").single())
        assertEquals("<0@x> <1@x>", message.getHeader("References").single())
        assertEquals("<m1@example.org>", message.messageID)
    }

    @Test
    fun aLineBreakStartsNoHeader() {
        val evil = "x\r\nBcc: evil@example.org"
        val mail = outgoing(
            subject = evil, from = MailAddress(USER, evil), to = listOf(MailAddress("anna@example.org", evil)),
            files = listOf(file(evil, "text/plain\r\nBcc: evil@example.org", ByteArray(1))),
        )
        assertNull(read(mail).getHeader("Bcc"))
        assertFalse(String(bytes(mail)).lines().any { it.startsWith("Bcc") })
        assertEquals("x Bcc: evil@example.org", read(mail).subject)
    }

    @Test
    fun nothingAboutThePhoneAndNoReceipts() {
        val headers = read(outgoing(cc = listOf(MailAddress("c@example.org")))).allHeaders.toList().associate { it.name to it.value }
        assertEquals(
            setOf("Date", "From", "To", "Cc", "Subject", "Message-ID", "MIME-Version", "Content-Type", "Content-Transfer-Encoding"),
            headers.keys,
        )
        assertTrue(headers.getValue("Date").endsWith("+0000"))
        assertTrue(Regex("<[0-9a-f-]{36}@example\\.org>").matches(newMessageId("max@example.org")))
    }
}
