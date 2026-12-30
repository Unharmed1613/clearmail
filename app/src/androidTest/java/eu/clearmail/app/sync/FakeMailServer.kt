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
import eu.clearmail.app.mail.PushHost
import eu.clearmail.app.mail.SearchHits
import eu.clearmail.app.mail.ServerConfig
import eu.clearmail.app.mail.OutgoingMail
import eu.clearmail.app.mail.ServerFolder
import eu.clearmail.app.mail.WaitEnd
import eu.clearmail.app.mail.toText
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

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
    val messageId: String? = "<$uid@example.org>",
    val to: String = "max@example.org",
    val cc: String = "",
    val bcc: String = "",
    val replyTo: String = "",
    /** What was in the files of [attachments], by section. */
    val content: Map<String, ByteArray> = emptyMap(),
    val draft: Boolean = false,
    val inReplyTo: String? = null,
    val references: String? = null,
    /** The texts are only the beginning. */
    val cut: Boolean = false,
    val unsubscribe: String? = null,
    val unsubscribePost: String? = null,
) {
    fun withUid(uid: Long) = FakeMessage(
        uid, subject, html, text, attachments, size, flags, fromName, fromAddress, receivedAt, messageId, to, cc, bcc, replyTo, content, draft,
        inReplyTo, references, cut, unsubscribe, unsubscribePost,
    )
}

/** What one account looks like on its server. */
class FakeMailbox {
    val folders = ConcurrentHashMap<String, MutableList<FakeMessage>>(mapOf("INBOX" to mutableListOf()))
    val kinds = ConcurrentHashMap(mapOf("INBOX" to FolderKind.INBOX))
    var uidValidity = 7L
    var createsFolders = true
    var tellsUids = true

    /** Stores what is appended and moves what is moved, but the connection breaks before the answer. */
    var losesAnswers = false
    val opened = AtomicInteger()
    val closed = AtomicInteger()

    /** Requests in order, such as "headers INBOX [3, 2, 1]". */
    val log = java.util.concurrent.CopyOnWriteArrayList<String>()

    /** Runs before each request is answered and may wait or throw. */
    var before: suspend (request: String) -> Unit = {}

    val inbox get() = folders.getValue("INBOX")

    var canPush = true

    /** Accepts to wait and breaks the connection right after that. */
    var hangsUp = false

    /** So many connections are waiting for a change. */
    val waiting = AtomicInteger()
    val changes = MutableStateFlow(0)

    /** Whoever waits learns that something is different. */
    fun change() = changes.update { it + 1 }

    /** The connections that wait break. */
    fun breakWaiting() {
        hangsUp = true
        change()
    }

    /** Runs when messages have been moved, before the phone learns of it. */
    var afterMove: suspend () -> Unit = {}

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
                it.uid, it.messageId, it.inReplyTo, it.references, it.subject, it.fromName, it.fromAddress, it.to, it.cc, it.bcc, it.replyTo,
                it.receivedAt, it.receivedAt, it.size, it.flags, it.unsubscribe, it.unsubscribePost,
            )
        }
    }

    override suspend fun body(folder: String, uid: Long, uidValidity: Long?): LoadedBody {
        request("body $folder $uid")
        check(uidValidity)
        return message(folder, uid).let { LoadedBody(it.html, it.text, it.attachments, it.cut) }
    }

    override suspend fun download(folder: String, uid: Long, attachment: AttachmentInfo, target: File, uidValidity: Long?) {
        target.outputStream().use {
            it.write("half".toByteArray())
            request("download $folder $uid ${attachment.section}")
            check(uidValidity)
            it.channel.truncate(0)
            it.write(message(folder, uid).content[attachment.section] ?: "content of ${attachment.section}".toByteArray())
        }
    }

    override suspend fun append(folder: String, mail: OutgoingMail, draft: Boolean): Long? {
        request("append $folder ${mail.subject}")
        val uid = 1 + (mailbox.folders.values.flatten().maxOfOrNull { it.uid } ?: 0)
        val files = mail.files.withIndex().associate { (i, file) -> "${i + 2}" to file }
        messages(folder) += FakeMessage(
            uid, mail.subject, text = mail.text, flags = Flags(seen = true, flagged = false, answered = false),
            attachments = files.map { (section, it) -> AttachmentInfo(section, it.name, it.mimeType, "base64", it.file.length(), null, false) },
            fromName = mail.from.name, fromAddress = mail.from.address, receivedAt = mail.date, messageId = mail.messageId,
            to = mail.to.toText(), cc = mail.cc.toText(), bcc = mail.bcc.toText(), draft = draft,
            content = files.mapValues { it.value.file.readBytes() },
        )
        if (mailbox.losesAnswers) throw MailException(MailProblem.NO_CONNECTION)
        return uid.takeIf { mailbox.tellsUids }
    }

    override suspend fun find(folder: String, messageId: String): Long? {
        request("find $folder")
        return messages(folder).find { it.messageId == messageId }?.uid
    }

    override suspend fun delete(folder: String, uids: List<Long>, uidValidity: Long?) {
        request("delete $folder $uids")
        check(uidValidity)
        messages(folder).removeAll { it.uid in uids }
    }

    override suspend fun move(folder: String, uids: List<Long>, target: String, uidValidity: Long?): Map<Long, Long> {
        request("move $folder $uids $target")
        check(uidValidity)
        val from = messages(folder)
        val to = messages(target)
        val moved = synchronized(mailbox) {
            uids.mapNotNull { uid -> from.find { it.uid == uid } }.associate { message ->
                val uid = 1 + (mailbox.folders.values.flatten().maxOfOrNull { it.uid } ?: 0)
                to += message.withUid(uid)
                from -= message
                message.uid to uid
            }
        }
        mailbox.afterMove()
        if (mailbox.losesAnswers) throw MailException(MailProblem.NO_CONNECTION)
        return if (mailbox.tellsUids) moved else emptyMap()
    }

    override suspend fun search(folder: String, words: List<String>): SearchHits {
        request("search $folder $words")
        val hits = messages(folder).filter { message ->
            val all = listOf(message.subject, message.fromName, message.fromAddress, message.text).joinToString(" ")
            words.all { all.contains(it, ignoreCase = true) }
        }
        return SearchHits(mailbox.uidValidity, hits.map { it.uid }.sortedDescending())
    }

    override suspend fun createFolder(kind: FolderKind): Boolean {
        request("createFolder $kind")
        if (!mailbox.createsFolders) return false
        val name = when (kind) {
            FolderKind.SENT -> "Sent"
            FolderKind.DRAFTS -> "Drafts"
            FolderKind.ARCHIVE -> "Archive"
            FolderKind.TRASH -> "Trash"
            else -> throw IllegalArgumentException("$kind")
        }
        mailbox.folders[name] = java.util.concurrent.CopyOnWriteArrayList()
        mailbox.kinds[name] = kind
        return true
    }

    override suspend fun awaitChange(folder: String, host: PushHost, onWaiting: () -> Unit): WaitEnd {
        request("await $folder")
        if (!mailbox.canPush) return WaitEnd.NOT_SUPPORTED
        val before = mailbox.changes.value
        mailbox.waiting.incrementAndGet()
        try {
            onWaiting()
            if (mailbox.hangsUp) throw MailException(MailProblem.NO_CONNECTION)
            mailbox.changes.first { it != before }
            if (mailbox.hangsUp) throw MailException(MailProblem.NO_CONNECTION)
        } finally {
            mailbox.waiting.decrementAndGet()
        }
        return WaitEnd.CHANGED
    }

    override suspend fun setFlag(folder: String, uids: List<Long>, flag: MessageFlag, value: Boolean, uidValidity: Long?) {
        request("setFlag $folder $uids $flag $value")
        check(uidValidity)
        val messages = uids.map { message(folder, it) }
        for (message in messages) {
            message.flags = when (flag) {
                MessageFlag.SEEN -> message.flags.copy(seen = value)
                MessageFlag.FLAGGED -> message.flags.copy(flagged = value)
                MessageFlag.ANSWERED -> message.flags.copy(answered = value)
            }
        }
    }

    override fun close() {
        mailbox.closed.incrementAndGet()
    }
}

class FakeCredentials : CredentialStore {
    val passwords = ConcurrentHashMap<Long, String>()
    var broken = false
    override suspend fun put(accountId: Long, password: String) {
        passwords[accountId] = password
    }
    override suspend fun get(accountId: Long) = if (broken) throw java.io.IOException() else passwords[accountId]
    override suspend fun remove(accountId: Long) {
        passwords.remove(accountId)
    }

    @Volatile private var aiKey: String? = null
    override suspend fun putAiKey(key: String) {
        aiKey = key
    }
    override suspend fun aiKey() = aiKey
    override suspend fun removeAiKey() {
        aiKey = null
    }
}
