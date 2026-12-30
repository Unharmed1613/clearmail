package eu.clearmail.app.sync

import androidx.room.withTransaction
import eu.clearmail.app.data.AccountEntity
import eu.clearmail.app.data.AnnouncementEntity
import eu.clearmail.app.data.AttachmentEntity
import eu.clearmail.app.data.BodyFiles
import eu.clearmail.app.data.ConversationLinks
import eu.clearmail.app.data.CredentialStore
import eu.clearmail.app.data.FIRST_WINDOW
import eu.clearmail.app.data.FolderEntity
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.MailDb
import eu.clearmail.app.data.MessageEntity
import eu.clearmail.app.data.IdentityEntity
import eu.clearmail.app.data.OutgoingFiles
import eu.clearmail.app.data.PendingChange
import eu.clearmail.app.data.PendingRow
import eu.clearmail.app.data.toText
import eu.clearmail.app.mail.Account
import eu.clearmail.app.mail.AttachmentInfo
import eu.clearmail.app.mail.Flags
import eu.clearmail.app.mail.LoadedBody
import eu.clearmail.app.mail.MailException
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.MailServer
import eu.clearmail.app.mail.MailServerFactory
import eu.clearmail.app.mail.MessageFlag
import eu.clearmail.app.mail.MessageHeader
import eu.clearmail.app.mail.ServerConfig
import eu.clearmail.app.mail.onOneLine
import eu.clearmail.app.mail.toMailException
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val FOLDER_LIST_AGE = 24 * 60 * 60 * 1000L
private const val HEADER_BLOCK = 50
private const val INDEX_BLOCK = 100
private const val KEEP_ANNOUNCED = 30 * 24 * 60 * 60 * 1000L
private const val KEEP_FOUND = 30 * 24 * 60 * 60 * 1000L
private const val SEND_AFTER = 4_000L
private const val PRELOAD_MESSAGES = 50
private const val PRELOAD_SIZE = 256 * 1024
private const val INLINE_IMAGES_SIZE = 5 * 1024 * 1024L

/**
 * Keeps the phone in step with the servers. The interface shows only what is in [db] and [files]; this class changes both.
 * Changes of the user count at once and wait in the tables of pending changes and moves until the server has them.
 * No request to a server ever runs inside a database transaction.
 */
class SyncEngine(
    private val db: MailDb,
    private val files: BodyFiles,
    private val outgoingFiles: OutgoingFiles,
    private val credentials: CredentialStore,
    private val servers: MailServerFactory,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Runs in every fetch, with the connection of the fetch. Its problems with single messages do not stop the fetch. */
    var whileConnected: suspend (server: MailServer, accountId: Long) -> Unit = { _, _ -> }

    /** Runs after every fetch that went through, when the account is free again. */
    var afterFetch: suspend () -> Unit = {}

    /** Runs after the user has changed the password or the servers of an account. */
    var afterNewSignIn: suspend (accountId: Long) -> Unit = {}

    private val locks = ConcurrentHashMap<Long, Mutex>()
    private val jobs = ConcurrentHashMap<Long, Job>()
    private val finishedFetches = ConcurrentHashMap<Long, Int>()
    private val folderListAt = ConcurrentHashMap<Long, Long>()
    private val storing = Mutex()
    private val downloads = AtomicLong()
    private val links = ConversationLinks(db)

    /** For work that goes on when its screen closes. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val moves = Moves(db, files)
    private var soon: Job? = null

    /** [sendChanges] a little after the last call, so that many changes in a row share a connection. */
    @Synchronized
    fun sendSoon() {
        soon?.cancel()
        // The sending is a job of its own: the next call must not break it off.
        soon = scope.launch {
            delay(SEND_AFTER)
            scope.launch { sendChanges() }
        }
    }

    /** At once. For the moment when the app leaves the front. */
    @Synchronized
    fun sendNow() {
        soon?.cancel()
        scope.launch { sendChanges() }
    }

    private val runningAccounts = MutableStateFlow<Set<Long>>(emptySet())

    /** The accounts that are fetching right now. */
    val running: StateFlow<Set<Long>> = runningAccounts

    /** All accounts at the same time. A fetch that is already running is waited for, not repeated. */
    suspend fun refreshInboxes() = coroutineScope {
        for (account in db.accounts().all()) launch { refreshInbox(account.id) }
    }

    /** Without the accounts whose password was rejected, except now and then. False: no account could be fetched. */
    suspend fun refreshInBackground(): Boolean {
        val due = db.accounts().all().filter { dueInBackground(it.problem, it.failures, it.triedAt, clock()) }.map { it.id }.toSet()
        coroutineScope { for (id in due) launch { refreshInbox(id) } }
        return db.accounts().all().any { it.id in due && it.problem == null }
    }

    suspend fun refreshInbox(accountId: Long) {
        val before = finishedFetches[accountId]
        exclusively(accountId) {
            if (finishedFetches[accountId] != before) return@exclusively
            fetch(accountId) { server ->
                val folders = db.folders().ofAccount(accountId)
                folders.firstOrNull { it.kind == FolderKind.INBOX }?.let { syncFolder(server, it.id) }
                // The user's own replies are part of the conversations in the inbox.
                try {
                    folders.firstOrNull { it.kind == FolderKind.SENT }?.let { syncFolder(server, it.id) }
                } catch (e: MailException) {
                    if (!e.concernsMessages()) throw e
                }
            }
            finishedFetches.merge(accountId, 1, Int::plus)
        }
        fetched(accountId)
    }

    /** Only the inbox. Never joins a fetch that is already running, because that one may have asked too early to see the change. */
    suspend fun refreshAfterChange(accountId: Long) {
        exclusively(accountId) {
            fetch(accountId) { server ->
                db.folders().ofAccount(accountId).firstOrNull { it.kind == FolderKind.INBOX }?.let { syncFolder(server, it.id) }
            }
        }
        fetched(accountId)
    }

    suspend fun refreshFolder(folderId: Long) {
        val accountId = db.folders().get(folderId)?.accountId ?: return
        exclusively(accountId) { fetch(accountId) { server -> syncFolder(server, folderId) } }
        fetched(accountId)
    }

    private suspend fun fetched(accountId: Long) {
        val account = db.accounts().get(accountId)
        if (account != null && account.problem == null) afterFetch()
    }

    suspend fun loadOlder(folderId: Long) {
        val accountId = db.folders().get(folderId)?.accountId ?: return
        exclusively(accountId) { fetch(accountId) { server -> syncFolder(server, folderId, more = FIRST_WINDOW) } }
        fetched(accountId)
    }

    /** Null: the body is stored. The problem is not noted at the account. */
    suspend fun loadBody(messageId: Long): MailProblem? = attempt {
        val message = db.messages().get(messageId) ?: return MailProblem.MESSAGE_GONE
        if (message.bodyLoaded && withContext(Dispatchers.IO) { files.read(messageId) } != null) return null
        onServerOf(message) { server, folder -> loadBody(server, folder, message) }
    }

    /** Null: the file is stored whole. */
    /** The message as it lies on the server, unchanged: all of it with [section] "", only the header lines with "HEADER". */
    suspend fun loadRaw(messageId: Long, section: String, target: File): MailProblem? = attempt {
        val message = db.messages().get(messageId) ?: return MailProblem.MESSAGE_GONE
        val part = AttachmentInfo(section, "", "application/octet-stream", "8bit", 0, null, false)
        onServerOf(message) { server, folder -> server.download(folder.serverId, message.uid, part, target, folder.uidValidity) }
    }

    suspend fun loadAttachment(attachmentId: Long): MailProblem? = attempt {
        val attachment = db.messages().attachment(attachmentId) ?: return MailProblem.MESSAGE_GONE
        if (attachment.loaded && files.attachment(attachment.messageId, attachmentId).exists()) return null
        val message = db.messages().get(attachment.messageId) ?: return MailProblem.MESSAGE_GONE
        onServerOf(message) { server, folder -> loadAttachment(server, folder, message.uid, attachment) }
    }

    /** Counts at once. [sendSoon] or the next fetch takes it to the server. */
    suspend fun setFlag(messageIds: Set<Long>, flag: MessageFlag, value: Boolean) = db.withTransaction {
        for (id in messageIds) {
            if (db.messages().get(id) == null) continue
            when (flag) {
                MessageFlag.SEEN -> db.messages().setSeen(id, value)
                MessageFlag.FLAGGED -> db.messages().setFlagged(id, value)
                MessageFlag.ANSWERED -> db.messages().setAnswered(id, value)
            }
            db.pending().put(PendingChange(messageId = id, flag = flag, value = value))
        }
    }

    /**
     * Sends what is pending without fetching. What fails stays pending. An account whose password was rejected waits
     * for a fetch or a new password: providers lock accounts after too many wrong ones.
     */
    suspend fun sendChanges() {
        for (account in db.accounts().all()) {
            if (db.pending().ofAccount(account.id).isEmpty() && db.moves().ofAccount(account.id).isEmpty()) continue
            exclusively(account.id) {
                if (db.accounts().get(account.id)?.problem == MailProblem.SIGN_IN) return@exclusively
                val problem = attempt { connect(account.id) { sendPending(it, account.id) } }
                if (problem == MailProblem.SIGN_IN) db.accounts().noteResult(account.id, problem, clock())
            }
        }
    }

    /** Runs [block] with a connection of its own, also next to a fetch. Null: it went through. */
    suspend fun withConnection(accountId: Long, block: suspend (MailServer) -> Unit): MailProblem? {
        val problem = attempt { connect(accountId, block) }
        if (problem == MailProblem.SIGN_IN) db.accounts().noteResult(accountId, problem, clock())
        return problem
    }

    /** Runs [block] with a connection of its own while no fetch of the account runs. Null: it went through. */
    suspend fun onServer(accountId: Long, block: suspend (MailServer) -> Unit): MailProblem? {
        var problem: MailProblem? = MailProblem.NO_CONNECTION // stays if the work is cancelled
        exclusively(accountId) {
            if (db.accounts().get(accountId)?.problem == MailProblem.SIGN_IN) {
                problem = MailProblem.SIGN_IN
                return@exclusively
            }
            problem = attempt { connect(accountId, block) }
            if (problem == MailProblem.SIGN_IN) db.accounts().noteResult(accountId, problem, clock())
        }
        return problem
    }

    /** Fails with a constraint exception when the address already exists. */
    suspend fun addAccount(account: Account, password: String, senderName: String = ""): Long {
        val id = db.withTransaction {
            val added = db.accounts().insert(
                AccountEntity(
                    email = account.email, incoming = account.incoming, outgoing = account.outgoing,
                    position = (db.accounts().all().maxOfOrNull { it.position } ?: -1) + 1,
                ),
            )
            db.identities().insert(IdentityEntity(accountId = added, name = senderName.onOneLine(), address = account.email))
            added
        }
        try {
            credentials.put(id, password)
        } catch (e: Exception) {
            db.accounts().delete(id)
            throw e
        }
        return id
    }

    suspend fun changePassword(accountId: Long, password: String) {
        withoutFetch(accountId) {
            credentials.put(accountId, password)
            db.accounts().noteResult(accountId, null, clock())
        }
        afterNewSignIn(accountId)
    }

    /** With another host or user name it is another mailbox, so nothing of the old one may stay. [password] null: as before. */
    suspend fun changeServers(accountId: Long, incoming: ServerConfig, outgoing: ServerConfig, password: String? = null) {
        withoutFetch(accountId) {
            withContext(NonCancellable) {
                // In this order, so that the new password never goes to the old server.
                if (password != null) credentials.remove(accountId)
                storeServers(accountId, incoming, outgoing)
                if (password != null) credentials.put(accountId, password)
            }
        }
        afterNewSignIn(accountId)
    }

    private suspend fun storeServers(accountId: Long, incoming: ServerConfig, outgoing: ServerConfig) {
        deletingFiles {
            val account = db.accounts().get(accountId) ?: return@deletingFiles emptyList()
            db.accounts().update(account.copy(incoming = incoming, outgoing = outgoing, problem = null, failures = 0, problemTold = false, pushRefused = false))
            if (account.incoming.host == incoming.host && account.incoming.username == incoming.username) return@deletingFiles emptyList()
            db.messages().idsOfAccount(accountId).also {
                for (folder in db.folders().ofAccount(accountId)) db.folders().delete(folder.id)
            }
        }
        folderListAt.remove(accountId)
    }

    /** From this phone only; the server keeps everything. */
    suspend fun removeAccount(accountId: Long) = withoutFetch(accountId) {
        val outgoing = db.outgoing().idsOfAccount(accountId)
        deletingFiles { db.messages().idsOfAccount(accountId).also { db.accounts().delete(accountId) } }
        withContext(Dispatchers.IO) { outgoing.forEach(outgoingFiles::delete) }
        credentials.remove(accountId)
    }

    /** At the start of the app. */
    suspend fun tidyUp() {
        deletingFiles { db.messages().foundBefore(clock() - KEEP_FOUND).onEach { db.messages().delete(it) } }
        removeStrayFiles()
        links.linkStored()
        links.removeEmpty()
        db.announcements().deleteDoneBefore(clock() - KEEP_ANNOUNCED)
        completeIndex()
    }

    /** Adds the messages from before there was a search and removes what has no message. */
    private suspend fun completeIndex() {
        db.search().strays().chunked(ID_BLOCK).forEach { db.search().delete(it) }
        var last = 0L
        while (true) {
            val block = db.search().missingAfter(last, INDEX_BLOCK).ifEmpty { return }
            val plain = withContext(Dispatchers.IO) { block.associateWith { id -> files.read(id)?.let { plainText(it.html, it.text) }.orEmpty() } }
            db.withTransaction {
                // Whatever was stored or deleted meanwhile is already right.
                val missing = block.filter { !db.search().has(it) }.mapNotNull { db.messages().get(it) }
                db.search().put(missing.map { it.toText(plain.getValue(it.id)) })
            }
            last = block.last()
        }
    }

    /** Removes files whose message is gone, left when Android ended the app in between. */
    suspend fun removeStrayFiles() = withContext(Dispatchers.IO) {
        val stored = files.messageIds() // before the rows are read, so that a message stored meanwhile is not taken for a stray one
        val known = db.messages().allIds().toSet()
        files.delete(stored.filter { it !in known })
        db.outgoing().deleteUntouched()
        val storedOutgoing = outgoingFiles.outgoingIds()
        val knownOutgoing = db.outgoing().allIds().toSet()
        storedOutgoing.filter { it !in knownOutgoing }.forEach(outgoingFiles::delete)
    }

    private suspend fun deletingFiles(remove: suspend () -> List<Long>) = deletingFiles(db, files, remove)

    /** Ends a running fetch first, because it still works with what is about to change. */
    private suspend fun withoutFetch(accountId: Long, block: suspend () -> Unit) {
        jobs[accountId]?.cancel()
        lock(accountId).withLock { block() }
    }

    private fun lock(accountId: Long) = locks.getOrPut(accountId) { Mutex() }

    /** One fetch per account at a time, in a job of its own that [removeAccount] can end. */
    private suspend fun exclusively(accountId: Long, block: suspend () -> Unit) = lock(accountId).withLock {
        supervisorScope {
            val work = async { block() }
            jobs[accountId] = work
            try {
                work.await()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive() // only the work was cancelled, not the caller
            } finally {
                jobs.remove(accountId)
            }
        }
    }

    private inline fun attempt(block: () -> Unit): MailProblem? = try {
        block()
        null
    } catch (e: MailException) {
        e.problem
    }

    private suspend fun connect(accountId: Long, block: suspend (MailServer) -> Unit) {
        val account = db.accounts().get(accountId) ?: return
        val password = credentials.get(accountId) ?: throw MailException(MailProblem.SIGN_IN)
        servers.open(account.incoming, password).use { block(it) }
    }

    private suspend fun onServerOf(message: MessageEntity, block: suspend (MailServer, FolderEntity) -> Unit) {
        val folder = db.folders().get(message.folderId) ?: throw MailException(MailProblem.MESSAGE_GONE)
        connect(folder.accountId) { block(it, folder) }
    }

    private suspend fun fetch(accountId: Long, block: suspend (MailServer) -> Unit) {
        runningAccounts.update { it + accountId }
        try {
            val problem = attempt {
                connect(accountId) { server ->
                    sendPending(server, accountId)
                    syncFolderList(server, accountId)
                    try {
                        whileConnected(server, accountId)
                    } catch (e: MailException) {
                        if (!e.concernsMessages() && e.problem != MailProblem.NO_SPACE) throw e
                    }
                    block(server)
                }
            }
            db.accounts().noteResult(accountId, problem?.takeUnless { it == MailProblem.MESSAGE_GONE || it == MailProblem.NO_SPACE }, clock())
        } finally {
            runningAccounts.update { it - accountId }
        }
    }

    private suspend fun sendPending(server: MailServer, accountId: Long) {
        sendFlags(server, accountId)
        moves.send(server, accountId)
    }

    private suspend fun sendFlags(server: MailServer, accountId: Long) {
        val groups = db.pending().ofAccount(accountId).groupBy { Triple(it.folderId, it.flag, it.value) }
        for ((key, changes) in groups) {
            val folder = db.folders().get(key.first) ?: continue
            try {
                send(server, folder, changes)
            } catch (e: MailException) {
                if (!e.concernsMessages()) throw e
                // One bad message must not hold up the others.
                for (change in changes) {
                    try {
                        send(server, folder, listOf(change))
                    } catch (single: MailException) {
                        if (!single.concernsMessages()) throw single
                        if (single.problem == MailProblem.MESSAGE_GONE) db.pending().delete(listOf(change.id))
                    }
                }
            }
        }
    }

    /** Deletes by id: a change the user has made again meanwhile has a new one and stays. */
    private suspend fun send(server: MailServer, folder: FolderEntity, changes: List<PendingRow>) {
        for (block in changes.chunked(HEADER_BLOCK)) {
            server.setFlag(folder.serverId, block.map { it.uid }, block.first().flag, block.first().value, folder.uidValidity)
            db.pending().delete(block.map { it.id })
        }
    }

    private suspend fun syncFolderList(server: MailServer, accountId: Long) {
        val age = folderListAt[accountId]?.let { clock() - it }
        if (age != null && age in 0..FOLDER_LIST_AGE && db.folders().ofAccount(accountId).isNotEmpty()) return
        var onServer = server.folders()
        val missing = listOf(FolderKind.SENT, FolderKind.DRAFTS, FolderKind.ARCHIVE, FolderKind.TRASH).filter { kind -> onServer.none { it.kind == kind } }
        if (missing.count { createFolder(server, it) } > 0) onServer = server.folders()
        deletingFiles {
            if (db.accounts().get(accountId) == null) return@deletingFiles emptyList()
            val stored = db.folders().ofAccount(accountId).associateBy { it.serverId }
            for (folder in onServer) {
                val known = stored[folder.serverId]
                if (known == null) {
                    db.folders().insert(
                        FolderEntity(accountId = accountId, serverId = folder.serverId, name = folder.name, kind = folder.kind),
                    )
                } else if (known.name != folder.name || known.kind != folder.kind) {
                    db.folders().rename(known.id, folder.name, folder.kind)
                }
            }
            val gone = stored - onServer.map { it.serverId }.toSet()
            gone.values.flatMap { folder ->
                db.messages().idsInFolder(folder.id).also { db.folders().delete(folder.id) }
            }
        }
        folderListAt[accountId] = clock()
    }

    private suspend fun createFolder(server: MailServer, kind: FolderKind) = try {
        server.createFolder(kind)
    } catch (e: MailException) {
        if (!e.concernsMessages()) throw e
        false
    }

    /** [more]: so many more messages than before, from now on. */
    internal suspend fun syncFolder(server: MailServer, folderId: Long, more: Int = 0) {
        val folder = db.folders().get(folderId) ?: return
        val limit = folder.messageLimit + more
        val window = server.window(folder.serverId, limit)

        lateinit var plan: SyncPlan
        deletingFiles {
            // Not before the answer: without a connection, everything stays as it was.
            if (more > 0) db.folders().setLimit(folderId, limit)
            // Read after the answer has come: the user may have changed flags meanwhile.
            val local = db.messages().flags(folderId).associateBy { it.uid }
            val pending = db.pending().inFolder(folderId).groupBy({ it.uid }, { it.flag }).mapValues { it.value.toSet() }
            plan = planSync(
                folder.uidValidity, local.mapValues { Flags(it.value.seen, it.value.flagged, it.value.answered) }, pending, window,
            )
            val delete = if (plan.reset) local.values else plan.delete.map(local::getValue)
            for (message in delete) db.messages().delete(message.id)
            for ((uid, flags) in plan.flags) {
                db.messages().setFlags(local.getValue(uid).id, flags.seen, flags.flagged, flags.answered)
            }
            db.messages().setInStep(folderId, plan.lowest)
            if (window.uidValidity != null) db.folders().setUidValidity(folderId, window.uidValidity)
            // The old uids mean nothing any more, also if this fetch breaks off below.
            if (plan.reset) db.folders().forgetNewest(folderId)
            delete.map { it.id }
        }

        val stale = db.outgoing().staleUids(folderId).toSet()
        for (block in plan.fetch.filter { it !in stale }.chunked(HEADER_BLOCK)) {
            val headers = server.headers(folder.serverId, block)
            db.withTransaction {
                val ids = insert(headers.map { it.toEntity(folderId) })
                if (folder.kind == FolderKind.INBOX && !plan.reset) announce(folder, headers.zip(ids))
            }
        }
        // Only now: if the fetch breaks off, the next one still knows which messages are new.
        val newest = window.flags.keys.maxOrNull() ?: 0
        db.folders().setFetched(folderId, window.complete, clock(), if (plan.reset) newest else maxOf(newest, folder.newestUid ?: 0))

        if (folder.kind == FolderKind.INBOX) preload(server, folder.copy(uidValidity = window.uidValidity ?: folder.uidValidity))
    }

    /** Inside the transaction that stores the messages, so that none is stored without being announced. */
    private suspend fun announce(folder: FolderEntity, stored: List<Pair<MessageHeader, Long>>) {
        val new = stored.filter { (header, id) -> id != -1L && isNew(header, folder.newestUid, folder.fetchedAt) }
        db.announcements().insert(
            new.map { (header, id) ->
                AnnouncementEntity(accountId = folder.accountId, messageKey = announcementKey(header, folder.uidValidity), messageId = id, at = clock())
            },
        )
    }

    /** Inside a transaction. Returns the ids; -1 for those that were there already. */
    private suspend fun insert(messages: List<MessageEntity>): List<Long> {
        val ids = db.messages().insert(messages)
        links.link(ids.filter { it != -1L })
        db.search().put(messages.zip(ids).filter { (_, id) -> id != -1L }.map { (message, id) -> message.copy(id = id).toText("") })
        return ids
    }

    /** Messages a search on the server has found, which the phone does not know yet. */
    internal suspend fun storeFound(folderId: Long, headers: List<MessageHeader>) {
        val at = clock()
        db.withTransaction { insert(headers.map { it.toEntity(folderId).copy(foundAt = at) }) }
    }

    private suspend fun preload(server: MailServer, folder: FolderEntity) {
        for (id in db.messages().withoutBody(folder.id, PRELOAD_MESSAGES, PRELOAD_SIZE)) {
            val message = db.messages().get(id)?.takeUnless { it.bodyLoaded } ?: continue
            try {
                loadBody(server, folder, message)
            } catch (e: MailException) {
                if (!e.concernsMessages()) throw e
            }
        }
    }

    private suspend fun loadBody(server: MailServer, folder: FolderEntity, message: MessageEntity) {
        val images = store(message.id, server.body(folder.serverId, message.uid, folder.uidValidity))
        var room = INLINE_IMAGES_SIZE
        for (image in images) {
            if (image.size > room) continue
            room -= image.size
            try {
                loadAttachment(server, folder, message.uid, image)
            } catch (e: MailException) {
                // The text is there; the image can still come later.
                if (!e.concernsMessages()) return
            }
        }
    }

    /** Returns the images the HTML shows. */
    private suspend fun store(messageId: Long, body: LoadedBody): List<AttachmentEntity> = storing.withLock {
        val attachments = body.attachments.map { it.toEntity(messageId, body.html) }
        withContext(Dispatchers.IO) {
            try {
                files.write(messageId, body.html, body.text)
            } catch (e: IOException) {
                throw toMailException(e).let { if (it.problem == MailProblem.NO_CONNECTION) MailException(MailProblem.NO_SPACE, cause = e) else it }
            }
        }
        val plain = withContext(Dispatchers.Default) { plainText(body.html, body.text) }
        val preview = withContext(Dispatchers.Default) { previewOf(plain) }
        val known = db.withTransaction {
            val message = db.messages().get(messageId) ?: return@withTransaction false
            if (!message.bodyLoaded || db.messages().attachments(messageId).size != attachments.size) {
                db.messages().deleteAttachments(messageId)
                db.messages().insertAttachments(attachments)
            }
            db.messages().setBodyLoaded(messageId, preview, attachments.any { !it.inline }, body.cut)
            db.search().put(listOf(message.toText(plain)))
            true
        }
        if (!known) {
            withContext(Dispatchers.IO) { files.delete(listOf(messageId)) }
            throw MailException(MailProblem.MESSAGE_GONE)
        }
        db.messages().attachments(messageId).filter { it.inline && !it.loaded }
    }

    private suspend fun loadAttachment(server: MailServer, folder: FolderEntity, uid: Long, attachment: AttachmentEntity) {
        val target = files.attachment(attachment.messageId, attachment.id)
        // One of its own: the same file may be on its way twice.
        val temporary = File("${target.path}-${downloads.incrementAndGet()}.tmp")
        try {
            withContext(Dispatchers.IO) { target.parentFile?.mkdirs() }
            server.download(folder.serverId, uid, attachment.toInfo(), temporary, folder.uidValidity)
            withContext(Dispatchers.IO) {
                if (!temporary.renameTo(target)) throw MailException(MailProblem.NO_SPACE)
            }
        } finally {
            temporary.delete()
        }
        val known = db.withTransaction {
            db.messages().attachment(attachment.id)?.also { db.messages().setAttachmentLoaded(it.id) } != null
        }
        if (!known) {
            withContext(Dispatchers.IO) {
                target.delete()
                if (db.messages().get(attachment.messageId) == null) files.delete(listOf(attachment.messageId))
            }
            throw MailException(MailProblem.MESSAGE_GONE)
        }
    }
}

/** [remove] deletes messages and returns their ids. They leave the search with them, and once they are gone, their files go too, even if the caller is cancelled. */
internal suspend fun deletingFiles(db: MailDb, files: BodyFiles, remove: suspend () -> List<Long>) = withContext(NonCancellable) {
    val removed = db.withTransaction { remove().also { ids -> ids.chunked(ID_BLOCK).forEach { db.search().delete(it) } } }
    withContext(Dispatchers.IO) { files.delete(removed) }
}

/** The server answered, but not to our liking: other messages may still work. */
internal fun MailException.concernsMessages() = problem == MailProblem.MESSAGE_GONE || problem == MailProblem.SERVER

private fun MessageHeader.toEntity(folderId: Long) = MessageEntity(
    folderId = folderId, uid = uid, messageIdHeader = messageId, inReplyTo = inReplyTo, referencesHeader = references,
    subject = subject, fromName = fromName, fromAddress = fromAddress, toList = to, ccList = cc, bccList = bcc, replyTo = replyTo,
    sentAt = sentAt, receivedAt = receivedAt, size = size, seen = flags.seen, flagged = flags.flagged, answered = flags.answered,
    unsubscribe = unsubscribe, unsubscribePost = unsubscribePost,
)

/** Inline only when the text shows it: some apps mark every attachment as inline, and then nobody would find it. */
private fun AttachmentInfo.toEntity(messageId: Long, html: String?) = AttachmentEntity(
    messageId = messageId, section = section, name = name, mimeType = mimeType, encoding = encoding, size = size,
    contentId = contentId, inline = inline && contentId != null && html?.contains("cid:$contentId") == true,
)

private fun AttachmentEntity.toInfo() = AttachmentInfo(section, name, mimeType, encoding, size, contentId, inline)
