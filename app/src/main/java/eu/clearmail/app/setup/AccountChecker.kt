package eu.clearmail.app.setup

import com.fsck.k9.mail.ServerSettings
import com.fsck.k9.mail.server.ServerSettingsValidationResult as Result
import com.fsck.k9.mail.server.ServerSettingsValidator
import com.fsck.k9.mail.ssl.TrustedSocketFactory
import com.fsck.k9.mail.store.imap.ImapServerSettingsValidator
import com.fsck.k9.mail.transport.smtp.SmtpServerSettingsValidator
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.ServerConfig
import eu.clearmail.app.mail.toMailException
import eu.clearmail.app.mail.toServerSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** [problem] null: both servers accepted the sign-in. [outgoing]: the problem is at the outgoing server. */
data class CheckResult(val problem: MailProblem?, val outgoing: Boolean, val serverText: String?)

fun interface AccountCheck {
    suspend fun check(incoming: ServerConfig, outgoing: ServerConfig, password: String): CheckResult
}

/** Signs in at both servers once, incoming first. */
class AccountChecker(sockets: TrustedSocketFactory, appVersion: String) : AccountCheck {
    private val imap = ImapServerSettingsValidator(sockets, null, "clearmail", appVersion)
    private val smtp = SmtpServerSettingsValidator(sockets, null)

    override suspend fun check(incoming: ServerConfig, outgoing: ServerConfig, password: String): CheckResult =
        withContext(Dispatchers.IO) {
            try {
                signIn(incoming, outgoing, password)
            } catch (e: IllegalArgumentException) { // a value that the mail core does not take, such as a line break
                CheckResult(MailProblem.SERVER, false, null)
            }
        }

    private suspend fun signIn(incoming: ServerConfig, outgoing: ServerConfig, password: String): CheckResult {
        val first = imap.check(incoming.toServerSettings("imap", password), outgoing = false)
        currentCoroutineContext().ensureActive()
        return if (first.problem != null) first else smtp.check(outgoing.toServerSettings("smtp", password), outgoing = true)
    }

    private fun ServerSettingsValidator.check(settings: ServerSettings, outgoing: Boolean): CheckResult {
        fun failed(problem: MailProblem, serverText: String? = null) = CheckResult(problem, outgoing, serverText)
        fun failed(error: Exception) = toMailException(error).let { failed(it.problem, it.serverText) }
        return when (val result = checkServerSettings(settings, null)) {
            is Result.Success -> CheckResult(null, false, null)
            is Result.AuthenticationError -> failed(MailProblem.SIGN_IN, result.serverMessage)
            is Result.CertificateError -> failed(MailProblem.CERTIFICATE)
            is Result.NetworkError -> failed(result.exception)
            is Result.ServerError -> failed(MailProblem.SERVER, result.serverMessage)
            is Result.MissingServerCapabilityError -> failed(MailProblem.SERVER, result.capabilityName)
            is Result.ClientCertificateError -> failed(MailProblem.SERVER)
            is Result.UnknownError -> failed(result.exception)
        }
    }
}
