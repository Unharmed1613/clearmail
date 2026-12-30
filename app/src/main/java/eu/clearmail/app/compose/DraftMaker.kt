package eu.clearmail.app.compose

import android.content.Context
import android.text.format.DateFormat
import androidx.room.withTransaction
import eu.clearmail.app.R
import eu.clearmail.app.data.BodyFiles
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.IdentityEntity
import eu.clearmail.app.data.MailDb
import eu.clearmail.app.data.MessageEntity
import eu.clearmail.app.data.OutgoingAttachmentEntity
import eu.clearmail.app.data.OutgoingEntity
import eu.clearmail.app.data.OutgoingFiles
import eu.clearmail.app.data.OutgoingKind
import eu.clearmail.app.data.OutgoingState
import eu.clearmail.app.data.StoredBody
import eu.clearmail.app.data.TEXT_LENGTH
import eu.clearmail.app.mail.MAIL_TYPE
import eu.clearmail.app.mail.MailAddress
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.Unsubscribe
import eu.clearmail.app.mail.toText
import eu.clearmail.app.sync.SyncEngine
import eu.clearmail.app.ui.message.safeFileName
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val FORWARD_LENGTH = 300_000
private const val CUT_MARK = "\n[…]"

private fun signatureBlock(signature: String) = if (signature.isBlank()) "" else "\n\n-- \n${signature.trimEnd()}"

/** Replaces the signature where it stands unchanged. Null: it does not. */
fun changeSignature(text: String, old: String, new: String): String? {
    val block = signatureBlock(old).ifEmpty { return null }
    val at = text.indexOf(block)
    val end = at + block.length
    if (at < 0 || (end < text.length && text[end] != '\n')) return null
    return text.replaceRange(at, end, signatureBlock(new))
}

/** Creates drafts. A new one has changedAt = 0 until the user touches it. */
@OptIn(DelicateCoroutinesApi::class) // for ATOMIC: what was counted must be counted down
class DraftMaker(
    private val db: MailDb,
    private val files: OutgoingFiles,
    private val bodies: BodyFiles,
    private val engine: SyncEngine,
    private val context: Context,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.outgoing()
    private val loading = Mutex()
    private val busy = MutableStateFlow<Set<Long>>(emptySet())

    /** The attachments whose files are on their way. */
    val copying: StateFlow<Set<Long>> = busy

    /** [accountId] null: the first account. */
    suspend fun new(accountId: Long?, to: String = "", cc: String = "", bcc: String = "", subject: String = "", text: String = ""): Long {
        val account = checkNotNull(accountId?.let { db.accounts().get(it) } ?: db.accounts().all().firstOrNull()) { "No account" }
        val signature = signatureBlock(account.signature)
        val start = shortened(text, TEXT_LENGTH - signature.length) ?: text
        return dao.insert(
            OutgoingEntity(
                accountId = account.id, identityId = db.identities().ofAccount(account.id).firstOrNull()?.id,
                toList = to, ccList = cc, bccList = bcc, subject = subject, text = start + signature, changedAt = 0,
            ),
        )
    }

    /** Without a quote if the text cannot be loaded. Null: the message is gone. */
    suspend fun reply(messageId: Long, all: Boolean): Long? {
        val source = source(messageId) ?: return null
        val message = source.message
        val recipients = replyRecipients(message, all, source.identities.map { it.address }.toSet())
        val quote = source.body?.let { "\n\n" + quote(intro(message), plain(it) + source.cutMark) }.orEmpty()
        return dao.insert(
            source.draft(OutgoingKind.REPLY, quote).copy(
                toList = recipients.to.toText(), ccList = recipients.cc.toText(), subject = replySubject(message.subject),
                inReplyTo = message.messageIdHeader, referencesHeader = replyReferences(message),
            ),
        )
    }

    /**
     * As text, with all attachments. Those that are not on the phone yet come with [loadFiles].
     * Null: the text could not be loaded, so nobody knows which attachments there are.
     */
    suspend fun forward(messageId: Long): Long? {
        val source = source(messageId) ?: return null
        val message = source.message
        val text = plain(source.body ?: return null)
        val shown = shortened(text, FORWARD_LENGTH)?.plus(CUT_MARK) ?: (text + source.cutMark)
        val id = db.withTransaction {
            dao.insert(source.draft(OutgoingKind.FORWARD, "\n\n${heading(message)}\n\n$shown").copy(subject = forwardSubject(message.subject)))
                .also { takeAttachments(it, messageId) }
        }
        copyLoaded(id)
        return id
    }

    /** A new message with the recipients, the text and the attachments of this one. Null: its text could not be loaded. */
    suspend fun editAsNew(messageId: Long): Long? {
        val source = source(messageId) ?: return null
        val message = source.message
        val text = plain(source.body ?: return null)
        val sender = source.identities.find { it.address.equals(message.fromAddress, ignoreCase = true) }
        val id = db.withTransaction {
            val draft = source.draft(OutgoingKind.NEW, "").copy(
                sourceId = null, toList = message.toList, ccList = message.ccList, bccList = message.bccList,
                subject = message.subject.orEmpty(), text = shortened(text, TEXT_LENGTH) ?: text,
            )
            dao.insert(if (sender == null) draft else draft.copy(identityId = sender.id)).also { takeAttachments(it, messageId) }
        }
        copyLoaded(id)
        return id
    }

    /** With the message as a file of its own, with all its header lines. [onProblem]: it could not be loaded. */
    suspend fun forwardAsAttachment(messageId: Long, onProblem: suspend (MailProblem) -> Unit): Long? {
        val source = source(messageId) ?: return null
        val subject = source.message.subject
        val raw = withContext(Dispatchers.IO) { File.createTempFile("raw", ".eml", context.cacheDir) }
        try {
            engine.loadRaw(messageId, "", raw)?.let {
                onProblem(it)
                return null
            }
            val name = safeFileName(subject?.takeIf(String::isNotBlank)?.plus(".eml") ?: "message.eml")
            val attachment = OutgoingAttachmentEntity(outgoingId = 0, name = name, mimeType = MAIL_TYPE, size = 0)
            val (id, stored) = db.withTransaction {
                val id = dao.insert(source.draft(OutgoingKind.FORWARD, "").copy(subject = forwardSubject(subject)))
                id to attachment.copy(outgoingId = id).let { it.copy(id = dao.insertAttachment(it)) }
            }
            if (!store(stored) { raw.inputStream() }) {
                dao.deleteAttachment(stored.id)
                onProblem(MailProblem.NO_SPACE)
            }
            return id
        } finally {
            raw.delete()
        }
    }

    /** From the address the newsletter went to. Only what a list server needs: no copies, no signature. Null: the message is gone. */
    suspend fun unsubscribe(messageId: Long, way: Unsubscribe.ByMail): Long? {
        val message = db.messages().get(messageId) ?: return null
        val accountId = db.folders().get(message.folderId)?.accountId ?: return null
        val mail = parseMailto(way.link) ?: return null
        val source = Source(message, null, accountId, db.identities().ofAccount(accountId), signature = "")
        return dao.insert(
            source.draft(OutgoingKind.NEW, mail.text).copy(sourceId = null, toList = way.address, subject = mail.subject.ifBlank { "unsubscribe" }),
        )
    }

    /** Sender, date, subject and recipients, a line each, as they head a forwarded or printed message. */
    fun headerLines(message: MessageEntity, withCc: Boolean = true): List<String> {
        val at = message.sentAt ?: message.receivedAt
        val from = message.fromAddress?.let { listOf(MailAddress(it, message.fromName)).toText() } ?: nameOf(message)
        return listOfNotNull(
            context.getString(R.string.forward_from, from),
            context.getString(R.string.forward_date, day(at), time(at)),
            context.getString(R.string.forward_subject, message.subject.orEmpty()),
            context.getString(R.string.forward_to, message.toList).takeIf { message.toList.isNotBlank() },
            context.getString(R.string.cc, message.ccList).takeIf { withCc && message.ccList.isNotBlank() },
        )
    }

    /** The message as words for another app. Null: its text could not be loaded. */
    suspend fun shareText(messageId: Long): Pair<String, String>? {
        val source = source(messageId) ?: return null
        val text = headerLines(source.message).joinToString("\n") + "\n\n" + plain(source.body ?: return null)
        return source.message.subject.orEmpty() to (shortened(text, QUOTE_LENGTH)?.plus(CUT_MARK) ?: (text + source.cutMark))
    }

    /** The draft for a message in the drafts folder, always the same one. Null: its text could not be loaded. */
    suspend fun fromServer(messageId: Long): Long? {
        val source = source(messageId) ?: return null
        val message = source.message
        val text = plain(source.body ?: return null)
        val folder = db.folders().get(message.folderId) ?: return null
        val id = db.withTransaction {
            dao.draftOf(folder.id, message.uid)?.let { return@withTransaction it.id }
            val sender = source.identities.find { it.address.equals(message.fromAddress, ignoreCase = true) } ?: source.identities.firstOrNull()
            val new = dao.insert(
                OutgoingEntity(
                    accountId = folder.accountId, identityId = sender?.id, toList = message.toList, ccList = message.ccList,
                    bccList = message.bccList, subject = message.subject.orEmpty(), text = shortened(text, TEXT_LENGTH) ?: text,
                    inReplyTo = message.inReplyTo, referencesHeader = message.referencesHeader, changedAt = message.receivedAt.coerceAtLeast(1),
                    draftFolderId = folder.id, draftUid = message.uid, draftValidity = folder.uidValidity, uploaded = true,
                ),
            )
            takeAttachments(new, messageId)
            new
        }
        copyLoaded(id)
        return id
    }

    /** The text must be stored before, because the signature in it may change. */
    suspend fun changeSender(id: Long, identityId: Long) = db.withTransaction {
        val row = dao.get(id)?.takeIf { it.state == OutgoingState.DRAFT } ?: return@withTransaction
        val identity = db.identities().get(identityId) ?: return@withTransaction
        var text = row.text
        if (identity.accountId != row.accountId) {
            val old = db.accounts().get(row.accountId)?.signature.orEmpty()
            val new = db.accounts().get(identity.accountId)?.signature.orEmpty()
            // Without a signature so far, only the end of a new message is certainly the right place.
            text = changeSignature(text, old, new) ?: if (old.isBlank() && row.kind == OutgoingKind.NEW) text + signatureBlock(new) else text
            dao.makeStale(id)
        }
        dao.setSender(id, identity.accountId, identityId, shortened(text, TEXT_LENGTH) ?: text, clock())
        Unit
    }

    /** Loads attachments that still have to come from the server. Null: all are there. */
    suspend fun loadFiles(id: Long): MailProblem? = loading.withLock {
        var problem: MailProblem? = null
        for (attachment in dao.attachments(id)) {
            if (attachment.ready || attachment.id in busy.value) continue
            val source = attachment.sourceAttachmentId
            val failed = if (source == null) {
                MailProblem.MESSAGE_GONE
            } else {
                busy.update { it + attachment.id }
                try {
                    engine.loadAttachment(source) ?: copy(attachment)
                } finally {
                    busy.update { it - attachment.id }
                }
            }
            if (failed != null) problem = failed
        }
        problem
    }

    private val adding = MutableStateFlow<Map<Long, Int>>(emptyMap())

    /** The drafts that are getting files right now, also those whose name is not known yet. */
    val attaching: StateFlow<Map<Long, Int>> = adding

    /** From this moment on the draft waits for its files. [block] adds them. */
    fun <T> attachingTo(id: Long, scope: CoroutineScope, block: suspend () -> T): Deferred<T> {
        adding.update { it + (id to (it[id] ?: 0) + 1) }
        return scope.async(start = CoroutineStart.ATOMIC) {
            try {
                block()
            } finally {
                adding.update { now -> ((now[id] ?: 1) - 1).let { if (it > 0) now + (id to it) else now - id } }
            }
        }
    }

    /** Copies a file of another app at once, because the permission to read it ends. False: it could not be read, or the draft is gone. */
    suspend fun attach(id: Long, name: String, mimeType: String, open: () -> InputStream?): Boolean {
        val attachment = OutgoingAttachmentEntity(outgoingId = id, name = safeFileName(name), mimeType = mimeType, size = 0)
        val stored = db.withTransaction {
            if (dao.get(id)?.state == OutgoingState.DRAFT) attachment.copy(id = dao.insertAttachment(attachment)) else null
        } ?: return false
        busy.update { it + stored.id }
        val worked = try {
            store(stored, open)
        } finally {
            busy.update { it - stored.id }
        }
        if (!worked) dao.deleteAttachment(stored.id) else dao.setChanged(id, clock())
        return worked
    }

    suspend fun removeAttachment(attachment: OutgoingAttachmentEntity) {
        dao.deleteAttachment(attachment.id)
        dao.setChanged(attachment.outgoingId, clock())
        withContext(Dispatchers.IO) { files.file(attachment.outgoingId, attachment.id).delete() }
    }

    private class Source(val message: MessageEntity, val body: StoredBody?, val accountId: Long, val identities: List<IdentityEntity>, val signature: String) {
        /** Goes below the text, so that nobody passes on half a message unawares. */
        val cutMark = if (message.bodyCut) CUT_MARK else ""

        fun draft(kind: OutgoingKind, below: String): OutgoingEntity {
            val address = answeringAddress(message, identities.map { it.address })
            return OutgoingEntity(
                accountId = accountId, identityId = (identities.find { it.address == address } ?: identities.firstOrNull())?.id,
                kind = kind, sourceId = message.id, text = signatureBlock(signature) + below, changedAt = 0,
            )
        }
    }

    private suspend fun source(messageId: Long): Source? {
        engine.loadBody(messageId)
        val message = db.messages().get(messageId) ?: return null
        val accountId = db.folders().get(message.folderId)?.accountId ?: return null
        val body = withContext(Dispatchers.IO) { bodies.read(messageId) }
        return Source(message, body, accountId, db.identities().ofAccount(accountId), db.accounts().get(accountId)?.signature.orEmpty())
    }

    private suspend fun plain(body: StoredBody) = withContext(Dispatchers.Default) { plainText(body) }

    private fun day(at: Long): String {
        val locale = context.resources.configuration.locales[0]
        return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "dMMMyyyy"), locale)
            .format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))
    }

    private fun time(at: Long): String = DateFormat.getTimeFormat(context).format(Date(at))

    private fun nameOf(message: MessageEntity) = message.fromName ?: message.fromAddress ?: context.getString(R.string.unknown_sender)

    private fun intro(message: MessageEntity) = (message.sentAt ?: message.receivedAt).let {
        context.getString(R.string.quote_intro, day(it), time(it), nameOf(message))
    }

    private fun heading(message: MessageEntity): String =
        (listOf(context.getString(R.string.forward_title)) + headerLines(message, withCc = false)).joinToString("\n")

    /** Embedded images too: the text cannot show them. */
    private suspend fun takeAttachments(id: Long, messageId: Long) {
        for (attachment in db.messages().attachments(messageId)) {
            dao.insertAttachment(
                OutgoingAttachmentEntity(
                    outgoingId = id, name = safeFileName(attachment.name), mimeType = attachment.mimeType, size = attachment.size,
                    sourceAttachmentId = attachment.id,
                ),
            )
        }
    }

    private suspend fun copyLoaded(id: Long) = loading.withLock {
        for (attachment in dao.attachments(id)) {
            val source = attachment.sourceAttachmentId?.let { db.messages().attachment(it) } ?: continue
            if (!attachment.ready && source.loaded) copy(attachment)
        }
    }

    private suspend fun copy(attachment: OutgoingAttachmentEntity): MailProblem? {
        val source = attachment.sourceAttachmentId?.let { db.messages().attachment(it) } ?: return MailProblem.MESSAGE_GONE
        val file = bodies.attachment(source.messageId, source.id)
        if (!file.exists()) return MailProblem.MESSAGE_GONE
        return if (store(attachment) { file.inputStream() }) null else MailProblem.NO_SPACE
    }

    /** The file is there as a whole or not at all, and only as long as its row. */
    private suspend fun store(attachment: OutgoingAttachmentEntity, open: () -> InputStream?): Boolean = withContext(NonCancellable + Dispatchers.IO) {
        val target = files.file(attachment.outgoingId, attachment.id)
        val temporary = File(target.path + ".tmp")
        try {
            target.parentFile?.mkdirs()
            val input = open() ?: return@withContext false
            input.use { from -> temporary.outputStream().use { from.copyTo(it) } }
            if (!temporary.renameTo(target)) return@withContext false
        } catch (_: IOException) {
            return@withContext false
        } catch (_: SecurityException) {
            return@withContext false
        } finally {
            temporary.delete()
        }
        if (dao.setReady(attachment.id, target.length()) == 1) return@withContext true
        target.delete()
        if (dao.get(attachment.outgoingId) == null) files.delete(attachment.outgoingId)
        false
    }
}
