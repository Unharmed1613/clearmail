package eu.clearmail.app.mail

import com.icegreen.greenmail.util.GreenMail
import eu.clearmail.app.data.SendProblem
import java.io.File
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SmtpMailSenderTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var greenMail: GreenMail
    private val sender = SmtpMailSender(TestServer.sockets())

    @Before
    fun setUp() {
        greenMail = TestServer.start()
        greenMail.setUser(USER, USER, PASSWORD)
    }

    @After
    fun tearDown() = greenMail.stop()

    private fun send(config: ServerConfig, mail: OutgoingMail = outgoing(), password: String = PASSWORD) =
        runBlocking { sender.send(config, password, mail) }

    private fun assertNotSent(problem: SendProblem, again: Boolean, result: SendResult, serverText: String? = null) {
        val failed = result as? SendResult.NotSent ?: throw AssertionError("$result")
        assertEquals(problem to again, failed.problem to failed.again)
        if (serverText != null) assertTrue(failed.serverText!!.contains(serverText))
    }

    /** Sends to a server that answers [at] with [reply], or hangs up there. */
    private fun sendTo(at: String, reply: String?, mail: OutgoingMail = outgoing()): Pair<SendResult, List<String>> =
        SmtpScript { if (it.startsWith(at)) reply else SmtpScript.fine(it) }.use { send(it.config, mail) to it.commands.toList() }

    @Test
    fun everyoneGetsOneMessageAndNobodySeesTheHiddenOnes() {
        val text = "a".repeat(5_000) + "\n.\nEnde"
        val mail = outgoing(
            text, to = listOf(MailAddress("to@example.org")), cc = listOf(MailAddress("cc@example.org")),
            bcc = listOf(MailAddress("bcc@example.org")),
        )
        assertEquals(SendResult.Sent, send(greenMail.smtpConfig(), mail))
        assertEquals(3, greenMail.receivedMessages.size)
        for (address in listOf("to", "cc", "bcc")) {
            val user = greenMail.userManager.getUserByEmail("$address@example.org")
            val message = greenMail.managers.imapHostManager.getInbox(user).messages.single().mimeMessage
            assertEquals(text.replace("\n", "\r\n"), message.content.toString().trimEnd())
            assertFalse(message.allHeaders.toList().any { it.name.equals("Bcc", true) || it.value.contains("bcc@") })
        }
    }

    @Test
    fun aWrongPassword() {
        assertNotSent(SendProblem.SIGN_IN, false, send(greenMail.smtpConfig(), password = "wrong"))
        assertNotSent(SendProblem.SIGN_IN, false, sendTo("AUTH", "534 5.7.9 app password needed").first, "app password")
        assertNotSent(SendProblem.SERVER, true, sendTo("AUTH", "454 later").first)
    }

    @Test
    fun aBreakAfterTheWholeMessageIsUnclear() = assertEquals(SendResult.Unclear, sendTo(".", null).first)

    @Test
    fun aBreakBeforeIsNot() {
        for (at in listOf("AUTH", "MAIL", "RCPT", "DATA")) {
            assertNotSent(SendProblem.NO_CONNECTION, true, sendTo(at, null).first)
        }
    }

    @Test
    fun repliesOfTheServer() {
        assertNotSent(SendProblem.REFUSED, false, sendTo("RCPT", "550 no such user").first, "no such user")
        assertNotSent(SendProblem.SERVER, true, sendTo("RCPT", "451 later").first)
        assertNotSent(SendProblem.REFUSED, false, sendTo(".", "554 spam").first, "spam")
        assertNotSent(SendProblem.SERVER, true, sendTo(".", "451 later").first)
    }

    @Test
    fun oneRefusedRecipientStopsTheWholeMessage() {
        val mail = outgoing(to = listOf(MailAddress("good@example.org"), MailAddress("bad@example.org")))
        val (result, commands) = sendTo("RCPT TO:<bad", "550 no such user", mail)
        assertNotSent(SendProblem.REFUSED, false, result)
        assertFalse("DATA" in commands)
    }

    @Test
    fun tooLargeForTheServer() {
        val file = OutgoingFile(folder.newFile().apply { writeBytes(ByteArray(2_000)) }, "a.bin", "application/octet-stream")
        SmtpScript(size = 1_000, SmtpScript::fine).use { server ->
            assertNotSent(SendProblem.TOO_LARGE, false, send(server.config, outgoing(files = listOf(file))))
            assertFalse(server.commands.any { it.startsWith("MAIL") })
        }
    }

    @Test
    fun noServer() {
        val config = SmtpScript(answer = SmtpScript::fine).use { it.config }
        assertNotSent(SendProblem.NO_CONNECTION, true, send(config))
    }

    @Test
    fun aForeignCertificate() {
        val foreign = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").build()
        MockWebServer().use { server ->
            server.useHttps(HandshakeCertificates.Builder().heldCertificate(foreign).build().sslSocketFactory())
            server.start()
            assertNotSent(SendProblem.CERTIFICATE, true, send(ServerConfig("localhost", server.port, Security.TLS, USER)))
        }
    }

    @Test
    fun aMissingFile() = SmtpScript(answer = SmtpScript::fine).use { server ->
        val gone = OutgoingFile(File(folder.root, "gone"), "a.pdf", "application/pdf")
        assertNotSent(SendProblem.FILE_MISSING, false, send(server.config, outgoing(files = listOf(gone))))
        assertEquals(emptyList<String>(), server.commands)
    }
}
