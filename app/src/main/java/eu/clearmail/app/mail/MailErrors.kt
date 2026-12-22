package eu.clearmail.app.mail

import com.fsck.k9.mail.AuthenticationFailedException
import com.fsck.k9.mail.CertificateValidationException
import java.io.IOException
import java.security.cert.CertificateException

/** Every error of the mail core becomes one of the problems the app can explain. */
fun toMailException(error: Exception): MailException {
    val chain = generateSequence<Throwable>(error) { it.cause }.take(10).toList()
    chain.firstNotNullOfOrNull { it as? MailException }?.let { return it }
    chain.firstNotNullOfOrNull { it as? AuthenticationFailedException }?.let {
        return MailException(MailProblem.SIGN_IN, it.messageFromServer, error)
    }
    val problem = when {
        chain.any { it is CertificateValidationException || it is CertificateException } -> MailProblem.CERTIFICATE
        chain.any { it is IOException && it.isStorageFull() } -> MailProblem.NO_SPACE
        chain.any { it is IOException } -> MailProblem.NO_CONNECTION
        else -> MailProblem.SERVER
    }
    return MailException(problem, cause = error)
}

private fun IOException.isStorageFull() =
    message.orEmpty().let { "ENOSPC" in it || "No space left" in it }
