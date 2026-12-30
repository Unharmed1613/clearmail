package eu.clearmail.app.compose

import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.IdentityEntity
import eu.clearmail.app.mail.AttachmentInfo
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.Unsubscribe
import eu.clearmail.app.sync.FakeMessage
import eu.clearmail.app.sync.SubmitError
import eu.clearmail.app.sync.TestMail
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "a@example.org"
private const val B = "b@example.org"
private val PDF = AttachmentInfo("2", "a.pdf", "application/pdf", "base64", 100, null, false)

@RunWith(AndroidJUnit4::class)
class DraftMakerTest {
    private val mail = TestMail()
    private val maker = mail.maker

    @After
    fun tearDown() = mail.close()

    private suspend fun sign(accountId: Long, signature: String) {
        mail.db.accounts().update(mail.db.accounts().get(accountId)!!.copy(signature = signature))
    }

    private suspend fun received(accountId: Long, message: FakeMessage, email: String = A): Long {
        mail.servers.of(email).inbox += message
        mail.engine.refreshInboxes()
        return mail.messageId(accountId, message.uid)!!
    }

    @Test
    fun anAnswerComesFromTheAddressTheMessageWentTo() = mail.test {
        val a = mail.account(A)
        val alias = mail.db.identities().insert(IdentityEntity(accountId = a, name = "", address = "alias@example.org", position = 1))
        val id = maker.reply(received(a, FakeMessage(1, to = "Alias@example.org")), all = false)!!
        assertEquals(alias, mail.dao.get(id)!!.identityId)
        val other = maker.reply(received(a, FakeMessage(2, to = "list@example.org")), all = false)!!
        assertEquals(mail.db.identities().ofAccount(a).first().id, mail.dao.get(other)!!.identityId)
    }

    @Test
    fun theSignatureStandsBetweenAnswerAndQuote() = mail.test {
        val a = mail.account(A)
        sign(a, "Max")
        val text = mail.dao.get(maker.reply(received(a, FakeMessage(1)), all = false)!!)!!.text
        assertTrue(text, text.startsWith("\n\n-- \nMax\n\n"))
        assertTrue(text, text.contains("Anna Berg") && text.endsWith("> Text 1"))
        assertEquals("\n\n-- \nMax", mail.dao.get(maker.new(a))!!.text)
    }

    @Test
    fun anotherSenderBringsItsSignature() = mail.test {
        val a = mail.account(A)
        val b = mail.account(B)
        sign(a, "Max")
        sign(b, "Firma")
        val identity = mail.db.identities().ofAccount(b).single().id

        val unchanged = maker.new(a, text = "Hi")
        maker.changeSender(unchanged, identity)
        assertEquals("Hi\n\n-- \nFirma", mail.dao.get(unchanged)!!.text)
        assertEquals(b, mail.dao.get(unchanged)!!.accountId)

        val edited = maker.new(a)
        mail.write(edited, text = "Hi\n\n-- \nMax M.")
        maker.changeSender(edited, identity)
        assertEquals("Hi\n\n-- \nMax M.", mail.dao.get(edited)!!.text)
    }

    @Test
    fun aForwardedMessageBringsItsAttachments() = mail.test {
        val a = mail.account(A)
        val message = received(a, FakeMessage(1, attachments = listOf(PDF), content = mapOf("2" to "pdf".toByteArray())))
        mail.servers.of(A).failWith(MailProblem.NO_CONNECTION)
        val id = maker.forward(message)!!
        mail.write(id)
        assertFalse(mail.dao.attachments(id).single().ready)
        assertEquals(MailProblem.NO_CONNECTION, maker.loadFiles(id))
        assertEquals(SubmitError.ATTACHMENT_NOT_READY, mail.outbox.submit(id))

        mail.servers.of(A).failWith(null)
        assertNull(maker.loadFiles(id))
        assertNull(mail.outbox.submit(id))
        mail.now += 10_000
        mail.outbox.sendDue()
        assertEquals("pdf", mail.onServer(A, "Sent").single().content.getValue("2").decodeToString())
    }

    @Test
    fun aForwardedMessageKeepsItsText() = mail.test {
        val a = mail.account(A)
        val row = mail.dao.get(maker.forward(received(a, FakeMessage(1)))!!)!!
        assertTrue(row.text, row.text.contains("anna@example.org") && row.text.endsWith("\n\nText 1"))
        assertTrue(row.subject, row.subject.endsWith("Subject 1"))
        assertNull(row.inReplyTo)
    }

    @Test
    fun nobodyPassesOnHalfAMessageUnawares() = mail.test {
        val a = mail.account(A)
        val message = received(a, FakeMessage(1, cut = true))
        assertTrue(mail.dao.get(maker.reply(message, all = false)!!)!!.text.endsWith("> Text 1\n> […]"))
        assertTrue(mail.dao.get(maker.forward(message)!!)!!.text.endsWith("Text 1\n[…]"))
    }

    @Test
    fun nothingIsForwardedWithoutItsText() = mail.test {
        val a = mail.account(A)
        val message = received(a, FakeMessage(1, size = 10_000_000))
        mail.servers.of(A).failWith(MailProblem.NO_CONNECTION)
        assertNull(maker.forward(message))
    }

    @Test
    fun aDraftOfAnotherDeviceOpensWithEverything() = mail.test {
        val a = mail.account(A)
        mail.servers.of(A).folders.getValue("Drafts") += FakeMessage(
            9, text = "Hi", fromAddress = A, bcc = "secret@example.org", attachments = listOf(PDF), content = mapOf("2" to "pdf".toByteArray()),
        )
        mail.engine.refreshFolder(mail.folder(a, FolderKind.DRAFTS).id)
        val message = mail.messageId(a, 9, FolderKind.DRAFTS)!!
        val id = maker.fromServer(message)!!
        assertEquals(id, maker.fromServer(message))
        val row = mail.dao.get(id)!!
        assertEquals(listOf("Hi", "secret@example.org"), listOf(row.text, row.bccList))
        assertNull(maker.loadFiles(id))
        val attachment = mail.dao.attachments(id).single()
        assertEquals("pdf", mail.files.file(id, attachment.id).readText())

        // Closed without a change it stays the same on the server.
        mail.drafts.closed(id, changed = false)
        assertEquals(listOf(9L), mail.onServer(A, "Drafts").map { it.uid })
    }

    @Test
    fun aFileThatCannotBeReadIsNotAttached() = mail.test {
        val a = mail.account(A)
        val id = maker.new(a)
        assertFalse(maker.attach(id, "a", "text/plain") { null })
        assertFalse(maker.attach(id, "a", "text/plain") { throw IOException() })
        assertFalse(maker.attach(id, "a", "text/plain") { throw SecurityException() })
        assertTrue(mail.dao.attachments(id).isEmpty())
        assertEquals(0, mail.filesOnDisk())
    }

    @Test
    fun aNewsletterIsEndedFromTheAddressItWentTo() = mail.test {
        val a = mail.account(A)
        sign(a, "Max")
        val news = mail.db.identities().insert(IdentityEntity(accountId = a, name = "", address = "news@example.org", position = 1))
        val message = received(a, FakeMessage(1, to = "news@example.org"))
        val link = "mailto:u@example.org?subject=stop&body=id%201&cc=c@example.org&bcc=b@example.org"
        val draft = mail.dao.get(maker.unsubscribe(message, Unsubscribe.ByMail(link, "u@example.org"))!!)!!
        assertEquals(listOf("u@example.org", "", "", "stop", "id 1"), listOf(draft.toList, draft.ccList, draft.bccList, draft.subject, draft.text))
        assertEquals(news, draft.identityId)
        assertNull(draft.sourceId)
        assertEquals("unsubscribe", mail.dao.get(maker.unsubscribe(message, Unsubscribe.ByMail("mailto:u@example.org", "u@example.org"))!!)!!.subject)
        assertNull(maker.unsubscribe(-1, Unsubscribe.ByMail(link, "u@example.org")))
    }
}
