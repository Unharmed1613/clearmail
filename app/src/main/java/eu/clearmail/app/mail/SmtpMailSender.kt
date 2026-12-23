package eu.clearmail.app.mail

import com.fsck.k9.mail.MissingCapabilityException
import com.fsck.k9.mail.ssl.TrustedSocketFactory
import com.fsck.k9.mail.transport.smtp.NegativeSmtpReplyException
import com.fsck.k9.mail.transport.smtp.SmtpResponseParserException
import com.fsck.k9.mail.transport.smtp.SmtpTransport
import eu.clearmail.app.data.SendProblem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import net.thunderbird.core.common.exception.MessagingException

/** Replies that are about the sign-in: required, too weak, or rejected. */
private val signInCodes = setOf(530, 534, 535, 538)
private const val SERVER_TEXT_LENGTH = 1_000

/** The only place where the app speaks SMTP. */
class SmtpMailSender(private val sockets: TrustedSocketFactory) : MailSender {
    /** Once begun it goes on to the end, so that the result is known. */
    override suspend fun send(config: ServerConfig, password: String, mail: OutgoingMail): SendResult = withContext(NonCancellable) {
        withContext(Dispatchers.IO) {
            if (mail.files.any { !it.file.canRead() }) return@withContext SendResult.NotSent(SendProblem.FILE_MISSING, false, null)
            try {
                SmtpTransport(config.toServerSettings("smtp", password), sockets, null).sendMessage(buildMessage(mail))
                SendResult.Sent
            } catch (e: Exception) {
                resultOf(e)
            }
        }
    }

    private fun resultOf(error: Exception): SendResult {
        val chain = generateSequence<Throwable>(error) { it.cause }.take(10).toList()
        val reply = chain.firstNotNullOfOrNull { it as? NegativeSmtpReplyException }
        if (reply != null) {
            val text = reply.replyText.take(SERVER_TEXT_LENGTH)
            return when {
                reply.replyCode in signInCodes -> SendResult.NotSent(SendProblem.SIGN_IN, false, text)
                reply.replyCode in 500..599 -> SendResult.NotSent(SendProblem.REFUSED, false, text)
                else -> SendResult.NotSent(SendProblem.SERVER, true, text)
            }
        }
        if (error is MissingCapabilityException) return SendResult.NotSent(SendProblem.SERVER, false, null)
        // The mail core marks two cases as permanent: too large for the server, and a break after the last byte.
        if (error is MessagingException && error.isPermanentFailure) {
            return if (error.cause == null) SendResult.NotSent(SendProblem.TOO_LARGE, false, null) else SendResult.Unclear
        }
        // Where a reply should be, the connection had ended.
        if (chain.any { it is SmtpResponseParserException }) return SendResult.NotSent(SendProblem.NO_CONNECTION, true, null)
        return when (toMailException(error).problem) {
            MailProblem.SIGN_IN -> SendResult.NotSent(SendProblem.SIGN_IN, false, null)
            MailProblem.CERTIFICATE -> SendResult.NotSent(SendProblem.CERTIFICATE, true, null)
            MailProblem.NO_CONNECTION -> SendResult.NotSent(SendProblem.NO_CONNECTION, true, null)
            else -> SendResult.NotSent(SendProblem.SERVER, true, null)
        }
    }
}
