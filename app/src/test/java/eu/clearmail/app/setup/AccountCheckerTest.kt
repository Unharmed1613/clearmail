package eu.clearmail.app.setup

import com.icegreen.greenmail.util.GreenMail
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.PASSWORD
import eu.clearmail.app.mail.PlainServer
import eu.clearmail.app.mail.Security
import eu.clearmail.app.mail.ServerConfig
import eu.clearmail.app.mail.TestServer
import eu.clearmail.app.mail.USER
import eu.clearmail.app.mail.imapConfig
import eu.clearmail.app.mail.smtpConfig
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AccountCheckerTest {
    private lateinit var greenMail: GreenMail

    @Before
    fun setUp() {
        greenMail = TestServer.start()
        greenMail.setUser(USER, USER, PASSWORD)
    }

    @After
    fun tearDown() = greenMail.stop()

    private fun check(
        incoming: ServerConfig = greenMail.imapConfig(),
        outgoing: ServerConfig = greenMail.smtpConfig(),
        password: String = PASSWORD,
    ) = runBlocking { AccountChecker(TestServer.sockets(), "test").check(incoming, outgoing, password) }

    @Test
    fun bothServersAreFine() = assertNull(check().problem)

    @Test
    fun aWrongPasswordFailsAtTheIncomingServer() {
        val result = check(password = "wrong")
        assertEquals(MailProblem.SIGN_IN, result.problem)
        assertFalse(result.outgoing)
        assertFalse(result.serverText.isNullOrBlank())
    }

    @Test
    fun onlyTheOutgoingServerIsWrong() {
        val port = java.net.ServerSocket(0).use { it.localPort }
        val result = check(outgoing = ServerConfig("localhost", port, Security.TLS, USER))
        assertEquals(MailProblem.NO_CONNECTION, result.problem)
        assertTrue(result.outgoing)
    }

    @Test
    fun aWrongUserNameAtTheOutgoingServer() {
        val result = check(outgoing = greenMail.smtpConfig().copy(username = "nobody"))
        assertEquals(MailProblem.SIGN_IN, result.problem)
        assertTrue(result.outgoing)
    }

    @Test
    fun anUntrustedCertificate() {
        assertEquals(MailProblem.CERTIFICATE, check(incoming = greenMail.imapConfig("127.0.0.1")).problem)
    }

    @Test
    fun withoutStartTlsThePasswordIsNotSentToTheOutgoingServer() {
        PlainServer("220 ready") { if (it.startsWith("EHLO")) "250-localhost\r\n250 AUTH PLAIN" else "250 ok" }.use {
            val result = check(outgoing = ServerConfig("localhost", it.port, Security.STARTTLS, USER))
            assertEquals(MailProblem.SERVER, result.problem)
            assertTrue(result.outgoing)
            assertTrue(it.received.toString(), it.received.none { line -> line.startsWith("AUTH") })
        }
    }

    @Test
    fun whatTheMailCoreDoesNotAcceptIsAProblemAndNoCrash() {
        assertEquals(MailProblem.SERVER, check(password = "two\nlines").problem)
    }
}
