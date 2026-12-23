package eu.clearmail.app.mail

import eu.clearmail.app.data.SendProblem
import java.io.File
import java.util.UUID

class OutgoingFile(val file: File, val name: String, val mimeType: String)

/** A finished message. Names, subject and text are as the user wrote them. */
class OutgoingMail(
    val from: MailAddress,
    val to: List<MailAddress>,
    val cc: List<MailAddress>,
    val bcc: List<MailAddress>,
    val subject: String,
    val text: String,
    val messageId: String,
    val inReplyTo: String?,
    val references: String?,
    val date: Long,
    val files: List<OutgoingFile>,
)

/** Says nothing about the phone or the app. */
fun newMessageId(address: String): String = "<${UUID.randomUUID()}@${address.substringAfterLast('@')}>"

sealed interface SendResult {
    data object Sent : SendResult

    /** Everything went out, but no answer came back. */
    data object Unclear : SendResult

    /** Certainly not sent. [again]: a later attempt may work without the user. [serverText] is for the screen only. */
    class NotSent(val problem: SendProblem, val again: Boolean, val serverText: String?) : SendResult {
        override fun toString() = "NotSent($problem)"
    }
}

fun interface MailSender {
    suspend fun send(config: ServerConfig, password: String, mail: OutgoingMail): SendResult
}
