package eu.clearmail.app.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.data.OutgoingState
import eu.clearmail.app.data.SendProblem
import eu.clearmail.app.mail.MailException
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.SendResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "a@example.org"
private const val B = "b@example.org"

@RunWith(AndroidJUnit4::class)
class OutboxTest {
    private val mail = TestMail()
    private val sender = mail.sender
    private val outbox get() = mail.outbox

    @After
    fun tearDown() = mail.close()

    private fun fails(problem: SendProblem, again: Boolean) {
        sender.answer = { SendResult.NotSent(problem, again, "no") }
    }

    @Test
    fun aSentMessageLeavesOnlyItsCopy() = mail.test {
        val a = mail.account(A)
        val id = mail.draft(a, to = "Anna <anna@example.org>, bo@example.org")
        assertTrue(mail.maker.attach(id, "a.txt", "text/plain") { "content".byteInputStream() })
        assertNull(outbox.submit(id))
        assertEquals(listOf(10_000L), mail.scheduled)
        mail.now += 10_000

        assertFalse(outbox.sendDue())

        val sent = sender.accepted.single()
        assertEquals("Hello", sent.subject)
        val copy = mail.onServer(A, "Sent").single()
        assertEquals(sent.messageId, copy.messageId)
        assertEquals("content", copy.content.getValue("2").decodeToString())
        assertNull(mail.dao.get(id))
        assertEquals(0, mail.filesOnDisk())
        assertEquals("Anna", mail.db.correspondents().get(a, "anna@example.org")!!.name)
        assertEquals(1, mail.db.correspondents().get(a, "bo@example.org")!!.count)
    }

    @Test
    fun withoutANetworkItWaitsAndIsSentOnce() = mail.test {
        val a = mail.account(A)
        val id = mail.submitted(a)
        fails(SendProblem.NO_CONNECTION, again = true)
        repeat(4) {
            assertTrue(outbox.sendDue())
            assertEquals(OutgoingState.WAITING, mail.state(id))
            assertEquals(SendProblem.NO_CONNECTION, mail.dao.get(id)!!.problem)
        }
        sender.answer = { SendResult.Sent }
        outbox.sendDue()
        outbox.sendDue()

        assertEquals(1, sender.accepted.size)
        assertEquals(1, sender.attempts.map { it.messageId }.toSet().size)
        assertEquals(1, mail.onServer(A, "Sent").size)
    }

    @Test
    fun whatMayHaveBeenSentIsNotSentAgainUnasked() = mail.test {
        val a = mail.account(A)
        val id = mail.submitted(a)
        sender.answer = { SendResult.Unclear }
        repeat(3) { outbox.sendDue() }
        mail.engine.refreshInboxes()
        assertEquals(OutgoingState.UNCLEAR, mail.state(id))
        assertEquals(1, sender.attempts.size)

        sender.answer = { SendResult.Sent }
        outbox.resolve(id, sendAgain = true)
        outbox.sendDue()
        outbox.sendDue()
        assertEquals(2, sender.attempts.size)
        assertEquals(sender.attempts[0].messageId, sender.attempts[1].messageId)
        assertNull(mail.dao.get(id))
    }

    @Test
    fun theUserCanSayThatItWasSent() = mail.test {
        val a = mail.account(A)
        val id = mail.submitted(a)
        sender.answer = { SendResult.Unclear }
        outbox.sendDue()
        outbox.resolve(id, sendAgain = false)
        outbox.sendDue()
        assertEquals(1, sender.attempts.size)
        assertEquals(1, mail.onServer(A, "Sent").size)
        assertNull(mail.dao.get(id))
    }

    @Test
    fun aCopyOnTheServerSettlesTheDoubt() = mail.test {
        val a = mail.account(A)
        val id = mail.submitted(a)
        sender.answer = {
            mail.servers.of(A).folders.getValue("Sent") += FakeMessage(50, messageId = it.messageId)
            SendResult.Unclear
        }
        outbox.sendDue()
        assertNull(mail.dao.get(id))
        assertEquals(1, mail.onServer(A, "Sent").size)
    }

    @Test
    fun aServerThatKeepsCopiesItselfGetsNoSecondOne() = mail.test {
        val a = mail.account(A)
        mail.submitted(a)
        sender.answer = {
            mail.servers.of(A).folders.getValue("Sent") += FakeMessage(50, messageId = it.messageId)
            SendResult.Sent
        }
        outbox.sendDue()
        assertEquals(1, mail.onServer(A, "Sent").size)
    }

    @Test
    fun sendingInterruptedByTheEndOfTheAppIsUnclear() = mail.test {
        val a = mail.account(A)
        val id = mail.submitted(a)
        assertEquals(1, mail.dao.claim(id, mail.now))
        mail.outbox = mail.newOutbox()
        outbox.sendDue()
        assertEquals(OutgoingState.UNCLEAR, mail.state(id))
        assertTrue(sender.attempts.isEmpty())
    }

    @Test
    fun atTheSameTimeItIsStillSentOnce() = mail.test {
        val a = mail.account(A)
        repeat(5) { mail.submitted(a, "Mail $it") }
        val other = mail.newOutbox() // not even a second outbox sends twice
        coroutineScope { List(6) { async { (if (it % 2 == 0) outbox else other).sendDue() } }.awaitAll() }
        assertEquals(5, sender.attempts.size)
        assertEquals(5, sender.accepted.map { it.subject }.toSet().size)
    }

    @Test
    fun undoMakesItADraftAgain() = mail.test {
        val a = mail.account(A)
        val id = mail.draft(a)
        outbox.submit(id)
        mail.now += 9_999
        outbox.sendDue()
        assertTrue(outbox.undo(id))
        mail.now += 10_000
        outbox.sendDue()
        assertEquals(OutgoingState.DRAFT, mail.state(id))
        assertNull(mail.dao.get(id)!!.messageIdHeader)
        assertTrue(sender.attempts.isEmpty())

        outbox.submit(id)
        mail.now += 10_000
        assertEquals(1, mail.dao.claim(id, mail.now))
        assertFalse(outbox.undo(id))
    }

    @Test
    fun aRejectedPasswordIsTriedOnce() = mail.test {
        val a = mail.account(A)
        val ids = listOf(mail.submitted(a, "one"), mail.submitted(a, "two"))
        fails(SendProblem.SIGN_IN, again = false)
        assertFalse(outbox.sendDue())
        mail.engine.refreshInboxes()
        outbox.sendDue()
        assertEquals(1, sender.attempts.size)
        for (id in ids) assertEquals(SendProblem.SIGN_IN, mail.dao.get(id)!!.problem)

        sender.answer = { SendResult.Sent }
        mail.scheduled.clear()
        mail.engine.changePassword(a, "new")
        assertEquals(listOf(0L), mail.scheduled)
        outbox.sendDue()
        assertEquals(setOf("one", "two"), sender.accepted.map { it.subject }.toSet())
    }

    @Test
    fun aFailedCopyDoesNotSendAgain() = mail.test {
        val a = mail.account(A)
        val id = mail.submitted(a)
        mail.servers.of(A).before = { if (it.startsWith("append")) throw MailException(MailProblem.SERVER) }
        repeat(3) { assertTrue(outbox.sendDue()) }
        assertEquals(OutgoingState.FILING, mail.state(id))

        mail.servers.of(A).failWith(null)
        assertFalse(outbox.sendDue())
        assertEquals(1, sender.attempts.size)
        assertEquals(1, mail.onServer(A, "Sent").size)
        assertNull(mail.dao.get(id))
    }

    @Test
    fun withoutAFolderForItThereIsNoCopy() = mail.test {
        mail.servers.of(A).createsFolders = false
        val a = mail.account(A)
        val id = mail.submitted(a)
        assertFalse(outbox.sendDue())
        assertEquals(1, sender.accepted.size)
        assertNull(mail.dao.get(id))
    }

    @Test
    fun aRefusedMessageDoesNotHoldUpTheNext() = mail.test {
        val a = mail.account(A)
        val bad = mail.submitted(a, "bad")
        val good = mail.submitted(a, "good")
        sender.answer = { if (it.subject == "bad") SendResult.NotSent(SendProblem.REFUSED, false, "550 no") else SendResult.Sent }
        outbox.sendDue()
        assertEquals("550 no", mail.dao.get(bad)!!.serverText)
        assertEquals(OutgoingState.FAILED, mail.state(bad))
        assertNull(mail.dao.get(good))

        sender.answer = { SendResult.Sent }
        outbox.retry(bad)
        outbox.sendDue()
        assertNull(mail.dao.get(bad))
    }

    @Test
    fun oneAccountWithoutAConnectionDoesNotHoldUpTheOther() = mail.test {
        val a = mail.account(A)
        val b = mail.account(B)
        val first = mail.submitted(a)
        val second = mail.submitted(b)
        sender.answer = { if (it.from.address == A) SendResult.NotSent(SendProblem.NO_CONNECTION, true, null) else SendResult.Sent }
        outbox.sendDue()
        assertEquals(OutgoingState.WAITING, mail.state(first))
        assertNull(mail.dao.get(second))
    }

    @Test
    fun anAccountRemovedWhileSendingLeavesNothing() = mail.test {
        val a = mail.account(A)
        val id = mail.draft(a)
        mail.maker.attach(id, "a.txt", "text/plain") { "content".byteInputStream() }
        outbox.submit(id)
        mail.now += 10_000
        val started = CompletableDeferred<Unit>()
        val goOn = CompletableDeferred<Unit>()
        sender.answer = {
            started.complete(Unit)
            goOn.await()
            SendResult.Sent
        }
        coroutineScope {
            val sending = async { outbox.sendDue() }
            started.await()
            mail.engine.removeAccount(a)
            goOn.complete(Unit)
            assertFalse(sending.await())
        }
        assertNull(mail.dao.get(id))
        assertEquals(0, mail.filesOnDisk())
    }

    @Test
    fun anAnswerMarksItsMessage() = mail.test {
        val a = mail.account(A)
        mail.servers.of(A).inbox += FakeMessage(1)
        mail.engine.refreshInboxes()
        val id = mail.maker.reply(mail.messageId(a, 1)!!, all = false)!!
        outbox.submit(id)
        mail.now += 10_000
        outbox.sendDue()
        assertTrue(mail.db.messages().get(mail.messageId(a, 1)!!)!!.answered)
        assertTrue(mail.servers.of(A).inbox.single().flags.answered)
        assertEquals("<1@example.org>", sender.accepted.single().inReplyTo)
    }

    @Test
    fun whatIsNotCompleteStaysADraft() = mail.test {
        val a = mail.account(A)
        val id = mail.draft(a, to = "")
        assertEquals(SubmitError.NO_RECIPIENT, outbox.submit(id))
        mail.write(id, to = "anna@example.org, nonsense")
        assertEquals(SubmitError.INVALID_RECIPIENT, outbox.submit(id))
        assertEquals(OutgoingState.DRAFT, mail.state(id))
        assertNotNull(mail.dao.get(id))
        assertTrue(mail.scheduled.isEmpty())
    }

    @Test
    fun aFailureOnThePhoneLeavesNothingUnderWay() = mail.test {
        val a = mail.account(A)
        val id = mail.submitted(a)
        mail.credentials.broken = true
        assertTrue(outbox.sendDue())
        assertEquals(OutgoingState.WAITING, mail.state(id))
        mail.credentials.broken = false
        sender.answer = { error("unexpected") }
        outbox.sendDue()
        assertEquals(OutgoingState.UNCLEAR, mail.state(id)) // who knows how far it got
    }

    @Test
    fun onlyADraftCanBeSubmitted() = mail.test {
        val a = mail.account(A)
        val id = mail.submitted(a)
        assertEquals(SubmitError.NOT_A_DRAFT, outbox.submit(id))
        assertEquals(SubmitError.NOT_A_DRAFT, outbox.submit(12345))
        assertFalse(mail.maker.attach(id, "a", "text/plain") { "x".byteInputStream() })
        assertFalse(mail.maker.attach(12345, "a", "text/plain") { "x".byteInputStream() })
    }
}
