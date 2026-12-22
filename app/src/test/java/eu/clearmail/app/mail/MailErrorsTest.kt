package eu.clearmail.app.mail

import com.fsck.k9.mail.AuthenticationFailedException
import com.fsck.k9.mail.CertificateValidationException
import com.fsck.k9.mail.MissingCapabilityException
import java.io.IOException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import net.thunderbird.core.common.exception.MessagingException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class MailErrorsTest {
    private fun check(expected: MailProblem, error: Exception) = assertEquals(error.toString(), expected, toMailException(error).problem)

    @Test
    fun problems() {
        check(MailProblem.SIGN_IN, AuthenticationFailedException("no", null, "Wrong password"))
        check(MailProblem.SIGN_IN, MessagingException("Unable to get folder list.", AuthenticationFailedException("no")))
        check(MailProblem.CERTIFICATE, CertificateValidationException(emptyList(), null))
        check(MailProblem.CERTIFICATE, SSLHandshakeException("no").apply { initCause(CertificateException("no")) })
        check(MailProblem.NO_CONNECTION, SSLHandshakeException("closed"))
        check(MailProblem.NO_CONNECTION, UnknownHostException())
        check(MailProblem.NO_CONNECTION, MessagingException("IO Error", IOException("reset")))
        check(MailProblem.NO_SPACE, MessagingException("IO Error", IOException("write failed: ENOSPC (No space left on device)")))
        check(MailProblem.SERVER, MissingCapabilityException("STARTTLS"))
        check(MailProblem.SERVER, MessagingException("Did not find message count during open"))
        check(MailProblem.SERVER, IllegalStateException())
    }

    @Test
    fun theServerTextIsKept() {
        assertEquals("Wrong password", toMailException(AuthenticationFailedException("no", null, "Wrong password")).serverText)
    }

    @Test
    fun aMailExceptionStaysAsItIs() {
        val gone = MailException(MailProblem.MESSAGE_GONE)
        assertSame(gone, toMailException(gone))
    }
}
