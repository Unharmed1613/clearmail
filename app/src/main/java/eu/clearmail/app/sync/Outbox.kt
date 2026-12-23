package eu.clearmail.app.sync

import androidx.room.withTransaction
import eu.clearmail.app.data.CredentialStore
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.IdentityEntity
import eu.clearmail.app.data.MailDb
import eu.clearmail.app.data.OutgoingEntity
import eu.clearmail.app.data.OutgoingFiles
import eu.clearmail.app.data.OutgoingKind
import eu.clearmail.app.data.OutgoingState
import eu.clearmail.app.data.SendProblem
import eu.clearmail.app.data.Settings
import eu.clearmail.app.mail.MailAddress
import eu.clearmail.app.mail.MailException
import eu.clearmail.app.mail.MailSender
import eu.clearmail.app.mail.MailServer
import eu.clearmail.app.mail.MessageFlag
import eu.clearmail.app.mail.OutgoingFile
import eu.clearmail.app.mail.OutgoingMail
import eu.clearmail.app.mail.SendResult
import eu.clearmail.app.mail.ServerConfig
import eu.clearmail.app.mail.newMessageId
import eu.clearmail.app.mail.parseAddresses
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Makes sure that [Outbox.sendDue] runs after the delay, even if the app has been closed. Replaces what was scheduled before. */
fun interface SendScheduler {
    fun schedule(delayMillis: Long)
}

enum class SubmitError { /** Sent, waiting or deleted already. */ NOT_A_DRAFT, NO_RECIPIENT, INVALID_RECIPIENT, ATTACHMENT_NOT_READY }

/** The sender of a message: the chosen address, or the default of the account when that one is gone. */
suspend fun MailDb.senderOf(row: OutgoingEntity): IdentityEntity? {
    val identities = identities().ofAccount(row.accountId)
    return identities.find { it.id == row.identityId } ?: identities.firstOrNull()
}

/** Null: the account is gone. */
internal suspend fun MailDb.toMail(row: OutgoingEntity, files: OutgoingFiles, messageId: String, date: Long): OutgoingMail? {
    val sender = senderOf(row) ?: return null
    return OutgoingMail(
        from = MailAddress(sender.address, sender.name.ifBlank { null }),
        to = parseAddresses(row.toList).valid, cc = parseAddresses(row.ccList).valid, bcc = parseAddresses(row.bccList).valid,
        subject = row.subject, text = row.text, messageId = messageId, inReplyTo = row.inReplyTo, references = row.referencesHeader,
        date = date,
        files = outgoing().attachments(row.id).map { OutgoingFile(files.file(row.id, it.id), it.name, it.mimeType) },
    )
}

/**
 * Takes finished messages to the server, each one once. A message that may have been sent already is never sent again
 * without the user, see docs/adr/0006.
 */
class Outbox(
    private val db: MailDb,
    private val files: OutgoingFiles,
    private val credentials: CredentialStore,
    private val sender: MailSender,
    private val engine: SyncEngine,
    private val settings: Settings,
    private val scheduler: SendScheduler,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.outgoing()
    private val working = Mutex()
    private var started = false

    init {
        engine.afterFetch = { sendDue() }
        engine.afterNewSignIn = ::passwordChanged
    }

    /** Null: the message waits and can be taken back for the seconds the user has set. */
    suspend fun submit(id: Long): SubmitError? {
        val row = dao.get(id)?.takeIf { it.state == OutgoingState.DRAFT } ?: return SubmitError.NOT_A_DRAFT
        val lists = listOf(row.toList, row.ccList, row.bccList).map(::parseAddresses)
        if (lists.any { it.invalid.isNotEmpty() }) return SubmitError.INVALID_RECIPIENT
        if (lists.all { it.valid.isEmpty() }) return SubmitError.NO_RECIPIENT
        if (dao.attachments(id).any { !it.ready }) return SubmitError.ATTACHMENT_NOT_READY
        val address = db.senderOf(row)?.address ?: return SubmitError.NOT_A_DRAFT
        val wait = settings.undoSeconds.first() * 1000L
        return withContext(NonCancellable) {
            val submitted = db.withTransaction {
                val now = dao.get(id)?.takeIf { it.state == OutgoingState.DRAFT } ?: return@withTransaction false
                dao.makeStale(id)
                val time = clock()
                // An upload whose answer was lost has left this id on the server, see [removeLostDraft].
                dao.submit(id, now.messageIdHeader ?: newMessageId(address), time, time + wait) == 1
            }
            if (submitted) scheduler.schedule(wait)
            if (submitted) null else SubmitError.NOT_A_DRAFT
        }
    }

    /** True: a draft again. False: too late. */
    suspend fun undo(id: Long): Boolean = dao.takeBack(id) == 1

    /** Another attempt right now. */
    suspend fun retry(id: Long) {
        if (dao.retry(id, clock()) == 1 || dao.sendNow(id, clock()) == 1) scheduler.schedule(0)
    }

    /** What the user says about a message that may have been sent. */
    suspend fun resolve(id: Long, sendAgain: Boolean) {
        if (dao.resolve(id, if (sendAgain) OutgoingState.WAITING else OutgoingState.FILING, clock()) == 1) scheduler.schedule(0)
    }

    /** The message was sent; the user does not need its copy in "Sent". */
    suspend fun removeWithoutCopy(id: Long) {
        dao.get(id)?.takeIf { it.state == OutgoingState.FILING }?.let { finish(it) }
    }

    suspend fun passwordChanged(accountId: Long) {
        if (dao.passwordChanged(accountId) > 0) scheduler.schedule(0)
    }

    /** Sends what is due and files the copies. True: something waits for another attempt. */
    suspend fun sendDue(): Boolean = working.withLock {
        if (!started) {
            // Nothing is under way yet, so these were interrupted when Android ended the app.
            dao.interrupted()
            started = true
        }
        val unreachable = mutableSetOf<Long>()
        for (id in dao.due(clock())) {
            val accountId = dao.get(id)?.accountId ?: continue
            if (accountId in unreachable) continue
            // From here on the result has to be noted, whatever happens to the caller.
            val problem = withContext(NonCancellable) { send(id) }
            if (problem == SendProblem.NO_CONNECTION || problem == SendProblem.CERTIFICATE) unreachable += accountId
        }
        val filed = dao.accountsWith(listOf(OutgoingState.FILING, OutgoingState.UNCLEAR)).filter { it !in unreachable }
        for (accountId in filed) engine.onServer(accountId) { server -> file(server, accountId) }
        if (filed.isNotEmpty()) engine.sendChanges()
        dao.accountsWith(listOf(OutgoingState.WAITING, OutgoingState.FILING)).isNotEmpty()
    }

    private suspend fun send(id: Long): SendProblem? {
        if (dao.claim(id, clock()) == 0) return null
        val row = dao.get(id) ?: return null
        val account = db.accounts().get(row.accountId) ?: return null
        val result = attempt(row, account.outgoing)
        when (result) {
            SendResult.Sent -> dao.finish(id, OutgoingState.FILING, null, null)
            SendResult.Unclear -> dao.finish(id, OutgoingState.UNCLEAR, null, null)
            is SendResult.NotSent -> {
                val state = if (result.again) OutgoingState.WAITING else OutgoingState.FAILED
                dao.finish(id, state, result.problem, result.serverText)
                // The others would fail as well, and providers lock accounts after too many wrong passwords.
                if (result.problem == SendProblem.SIGN_IN) dao.signInFailed(row.accountId, clock())
                return result.problem
            }
        }
        return null
    }

    /** Always has a result, or the message would stay on its way for ever. */
    private suspend fun attempt(row: OutgoingEntity, config: ServerConfig): SendResult {
        val password: String?
        val mail: OutgoingMail?
        try {
            password = credentials.get(row.accountId)
            mail = db.toMail(row, files, checkNotNull(row.messageIdHeader), row.sentAt ?: clock())
        } catch (_: Exception) {
            return SendResult.NotSent(SendProblem.SERVER, true, null) // nothing has left the phone
        }
        if (password == null) return SendResult.NotSent(SendProblem.SIGN_IN, false, null)
        if (mail == null) return SendResult.NotSent(SendProblem.SERVER, false, null)
        return try {
            sender.send(config, password, mail)
        } catch (_: Exception) {
            SendResult.Unclear
        }
    }

    /** The draft can be on the server twice if the answer to an upload was lost. */
    private suspend fun removeLostDraft(server: MailServer, accountId: Long, messageId: String) {
        val folder = db.folders().ofAccount(accountId).find { it.kind == FolderKind.DRAFTS } ?: return
        try {
            server.find(folder.serverId, messageId)?.let { server.delete(folder.serverId, listOf(it), null) }
        } catch (e: MailException) {
            if (!e.concernsMessages()) throw e
        }
    }

    private suspend fun file(server: MailServer, accountId: Long) {
        val sent = sentFolder(server, accountId)
        for (row in dao.inState(accountId, OutgoingState.UNCLEAR) + dao.inState(accountId, OutgoingState.FILING)) {
            try {
                val messageId = checkNotNull(row.messageIdHeader)
                val there = sent != null && server.find(sent, messageId) != null
                if (row.state == OutgoingState.UNCLEAR) {
                    // The server keeps copies itself and has one: the message did get through.
                    if (there) {
                        removeLostDraft(server, accountId, messageId)
                        finish(row)
                    }
                    continue
                }
                if (sent != null && !there) {
                    val mail = db.toMail(row, files, messageId, row.sentAt ?: clock()) ?: continue
                    if (mail.files.all { it.file.canRead() }) server.append(sent, mail, draft = false)
                }
                removeLostDraft(server, accountId, messageId)
                finish(row)
            } catch (e: MailException) {
                if (!e.concernsMessages()) throw e
            }
        }
        engine.whileConnected(server, accountId) // its draft can go now
    }

    private suspend fun sentFolder(server: MailServer, accountId: Long): String? {
        db.folders().ofAccount(accountId).find { it.kind == FolderKind.SENT }?.let { return it.serverId }
        suspend fun onServer() = server.folders().find { it.kind == FolderKind.SENT }?.serverId
        return onServer() ?: if (server.createFolder(FolderKind.SENT)) onServer() else null
    }

    /** The message has arrived and nothing is left to do for it. */
    private suspend fun finish(row: OutgoingEntity) = withContext(NonCancellable) {
        db.withTransaction {
            if (dao.get(row.id)?.state != row.state) return@withTransaction
            dao.delete(row.id)
            if (row.kind == OutgoingKind.REPLY && row.sourceId != null) engine.setFlag(setOf(row.sourceId), MessageFlag.ANSWERED, true)
            val everyone = listOf(row.toList, row.ccList, row.bccList).flatMap { parseAddresses(it).valid }.distinctBy { it.address.lowercase() }
            for (person in everyone) db.correspondents().written(row.accountId, person.address, person.name, row.sentAt ?: clock())
        }
        withContext(Dispatchers.IO) { files.delete(row.id) }
    }
}
