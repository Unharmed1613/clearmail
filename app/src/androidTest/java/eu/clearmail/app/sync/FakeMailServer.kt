package eu.clearmail.app.sync

import eu.clearmail.app.data.CredentialStore
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.mail.AttachmentInfo
import eu.clearmail.app.mail.Flags
import eu.clearmail.app.mail.FolderWindow
import eu.clearmail.app.mail.LoadedBody
import eu.clearmail.app.mail.MailException
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.MailServer
import eu.clearmail.app.mail.MailServerFactory
import eu.clearmail.app.mail.MessageFlag
import eu.clearmail.app.mail.MessageHeader
import eu.clearmail.app.mail.ServerConfig
import eu.clearmail.app.mail.ServerFolder
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class FakeMessage(
    val uid: Long,
    val subject: String? = "Subject $uid",
    val html: String? = null,
    val text: String? = "Text $uid",
    val attachments: List<AttachmentInfo> = emptyList(),
    val size: Int = 1000,
    var flags: Flags = Flags(seen = false, flagged = false, answered = false),
    val fromName: String? = "Anna Berg",
    val fromAddress: String? = "anna@example.org",
    val receivedAt: Long = uid,
)

/** What one account looks like on its server. */
class FakeMailbox {
    val folders = ConcurrentHashMap<String, MutableList<FakeMessage>>(mapOf("INBOX" to mutableListOf()))
    val kinds = ConcurrentHashMap(mapOf("INBOX" to FolderKind.INBOX))
    var uidValidity = 7L
    val opened = AtomicInteger()
    val closed = AtomicInteger()

    /** Requests in order, such as "headers INBOX [3, 2, 1]". */
    val log = java.util.concurrent.CopyOnWriteArrayList<String>()

    /** Runs before each request is answered and may wait or throw. */
    var before: suspend (request: String) -> Unit = {}

    val inbox get() = folders.getValue("INBOX")

    fun failWith(problem: MailProblem?) {
        before = { if (problem != null) throw MailException(problem) }
    }
}

/** Accounts are told apart by the user name of their incoming server. */
class FakeServers : MailServerFactory {
    val mailboxes = ConcurrentHashMap<String, FakeMailbox>()
    fun of(email: String) = mailboxes.getOrPut(email) { FakeMailbox() }

    override fun open(config: ServerConfig, password: String): MailServer {
        val mailbox = of(config.username)
        mailbox.opened.incrementAndGet()
        return FakeMailServer(mailbox)
    }
}

private class FakeMailServer(private val mailbox: FakeMailbox) : MailServer {
    private suspend fun request(text: String) {
        mailbox.log += text
        mailbox.before(text)
    }

    private fun messages(folder: String) = mailbox.folders[folder] ?: throw MailException(MailProblem.SERVER)
    private fun message(folder: String, uid: Long) =
        messages(folder).find { it.uid == uid } ?: throw MailException(MailProblem.MESSAGE_GONE)

    private fun check(uidValidity: Long?) {
        if (uidValidity != null && uidValidity != mailbox.uidValidity) throw MailException(MailProblem.MESSAGE_GONE)
    }

    override suspend fun folders(): List<ServerFolder> {
        request("folders")
        return mailbox.folders.keys.map { ServerFolder(it, it, mailbox.kinds[it] ?: FolderKind.OTHER) }
    }

    override suspend fun window(folder: String, limit: Int): FolderWindow {
        request("window $folder $limit")
        val all = messages(folder).sortedBy { it.uid }
        return FolderWindow(mailbox.uidValidity, all.size <= limit, all.takeLast(limit).associate { it.uid to it.flags })
    }

    override suspend fun headers(folder: String, uids: List<Long>): List<MessageHeader> {
        request("headers $folder $uids")
        return messages(folder).filter { it.uid in uids }.map {
            MessageHeader(
                it.uid, "<${it.uid}@example.org>", null, null, it.subject, it.fromName, it.fromAddress, "max@example.org", "", "",
                it.receivedAt, it.receivedAt, it.size, it.flags,
            )
        }
    }

    override suspend fun body(folder: String, uid: Long, uidValidity: Long?): LoadedBody {
        request("body $folder $uid")
        check(uidValidity)
        return message(folder, uid).let { LoadedBody(it.html, it.text, it.attachments) }
    }

    override suspend fun download(folder: String, uid: Long, attachment: AttachmentInfo, target: File, uidValidity: Long?) {
        target.writeText("half")
        request("download $folder $uid ${attachment.section}")
        check(uidValidity)
        message(folder, uid)
        target.writeText("content of ${attachment.section}")
    }

    override suspend fun setFlag(folder: String, uids: List<Long>, flag: MessageFlag, value: Boolean, uidValidity: Long?) {
        request("setFlag $folder $uids $flag $value")
        check(uidValidity)
        val messages = uids.map { message(folder, it) }
        for (message in messages) {
            message.flags = when (flag) {
                MessageFlag.SEEN -> message.flags.copy(seen = value)
                MessageFlag.FLAGGED -> message.flags.copy(flagged = value)
            }
        }
    }

    override fun close() {
        mailbox.closed.incrementAndGet()
    }
}

class FakeCredentials : CredentialStore {
    val passwords = ConcurrentHashMap<Long, String>()
    override suspend fun put(accountId: Long, password: String) {
        passwords[accountId] = password
    }
    override suspend fun get(accountId: Long) = passwords[accountId]
    override suspend fun remove(accountId: Long) {
        passwords.remove(accountId)
    }
}
