package eu.clearmail.app.sync

import eu.clearmail.app.mail.MailSender
import eu.clearmail.app.mail.OutgoingMail
import eu.clearmail.app.mail.SendResult
import eu.clearmail.app.mail.ServerConfig
import java.util.concurrent.CopyOnWriteArrayList

class FakeMailSender : MailSender {
    val attempts = CopyOnWriteArrayList<OutgoingMail>()

    /** What the server took. */
    val accepted = CopyOnWriteArrayList<OutgoingMail>()
    var answer: suspend (OutgoingMail) -> SendResult = { SendResult.Sent }

    override suspend fun send(config: ServerConfig, password: String, mail: OutgoingMail): SendResult {
        attempts += mail
        return answer(mail).also { if (it == SendResult.Sent) accepted += mail }
    }
}
