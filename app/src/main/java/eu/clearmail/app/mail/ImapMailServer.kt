package eu.clearmail.app.mail

import com.fsck.k9.mail.Address
import com.fsck.k9.mail.AuthType
import com.fsck.k9.mail.BodyFactory
import com.fsck.k9.mail.ConnectionSecurity
import com.fsck.k9.mail.DefaultBodyFactory
import com.fsck.k9.mail.FetchProfile
import com.fsck.k9.mail.FolderType
import com.fsck.k9.mail.Message
import com.fsck.k9.mail.Multipart
import com.fsck.k9.mail.Part
import com.fsck.k9.mail.ServerSettings
import com.fsck.k9.mail.internet.BinaryTempFileBody
import com.fsck.k9.mail.internet.MessageExtractor
import com.fsck.k9.mail.internet.MimeBodyPart
import com.fsck.k9.mail.internet.MimeHeader
import com.fsck.k9.mail.internet.MimeUtility
import com.fsck.k9.mail.internet.Viewable
import com.fsck.k9.mail.internet.charset
import com.fsck.k9.mail.power.WakeLock
import com.fsck.k9.mail.ssl.TrustedSocketFactory
import com.fsck.k9.mail.store.imap.FetchListener
import com.fsck.k9.mail.store.imap.IdleRefreshManager
import com.fsck.k9.mail.store.imap.IdleRefreshTimeoutProvider
import com.fsck.k9.mail.store.imap.IdleRefreshTimer
import com.fsck.k9.mail.store.imap.IdleResult
import com.fsck.k9.mail.store.imap.ImapClientInfo
import com.fsck.k9.mail.store.imap.ImapFolder
import com.fsck.k9.mail.store.imap.ImapFolderIdler
import com.fsck.k9.mail.store.imap.ImapMessage
import com.fsck.k9.mail.store.imap.ImapStore
import com.fsck.k9.mail.store.imap.ImapStoreConfig
import com.fsck.k9.mail.store.imap.OpenMode
import eu.clearmail.app.data.FolderKind
import java.io.File
import java.io.IOException
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.thunderbird.core.common.mail.Flag

fun ServerConfig.toServerSettings(type: String, password: String) = ServerSettings(
    type = type,
    host = host,
    port = port,
    connectionSecurity = when (security) {
        Security.TLS -> ConnectionSecurity.SSL_TLS_REQUIRED
        Security.STARTTLS -> ConnectionSecurity.STARTTLS_REQUIRED
    },
    authenticationType = AuthType.PLAIN, // the password itself, always inside TLS
    username = username,
    password = password,
    clientCertificateAlias = null,
)

class ImapMailServerFactory(
    private val sockets: TrustedSocketFactory,
    temporaryFiles: File,
    private val appVersion: String,
) : MailServerFactory {
    init {
        // Whatever is still there was left by a crash. The folder must be used for nothing else.
        temporaryFiles.deleteRecursively()
        temporaryFiles.mkdirs()
        BinaryTempFileBody.setTempDirectory(temporaryFiles)
    }

    override fun open(config: ServerConfig, password: String): MailServer = ImapMailServer(config, password, sockets, appVersion)
}

/** So much is loaded of one text part at most. */
const val PART_BYTES = 2 * 1024 * 1024

/** So much of a message whose structure the mail core cannot read, and of all texts of a message together. */
const val WHOLE_BYTES = 10 * 1024 * 1024

/** The only place where the app speaks IMAP. Connects at the first call and keeps the connection until [close]. */
private class ImapMailServer(config: ServerConfig, password: String, sockets: TrustedSocketFactory, appVersion: String) : MailServer {
    private val openSockets = ConcurrentLinkedQueue<Socket>()
    private val rememberingSockets = object : TrustedSocketFactory {
        override fun createSocket(socket: Socket?, host: String, port: Int, clientCertificateAlias: String?): Socket {
            if (cancelling) throw IOException("cancelled")
            val new = sockets.createSocket(socket, host, port, clientCertificateAlias)
            openSockets += new
            // Cancelled in between: whoever closed the sockets may not have seen this one.
            if (cancelling) {
                new.close()
                throw IOException("cancelled")
            }
            return new
        }
    }

    /** The mail core would go on with the next address of the server, or sign in and wait. */
    @Volatile private var cancelling = false
    private val storeConfig = object : ImapStoreConfig {
        override val logLabel = "account"
        override fun isSubscribedFoldersOnly() = false
        override fun isExpungeImmediately() = false
        override fun clientInfo() = ImapClientInfo("clearmail", appVersion)
    }
    private val store = ImapStore.create(config.toServerSettings("imap", password), storeConfig, rememberingSockets, null)

    override suspend fun folders(): List<ServerFolder> = io {
        guessKinds(store.getFolders().map { ServerFolder(it.serverId, it.name, it.type.toKind()) })
    }

    override suspend fun window(folder: String, limit: Int): FolderWindow = inFolder(folder) {
        val end = messageCount
        if (end == 0) return@inFolder FolderWindow(getUidValidity(), true, emptyMap())
        val start = max(1, end - limit + 1)
        val messages = getMessages(start, end, null, null)
        // A message without an answer has been deleted in this very moment.
        val answered = LinkedHashSet<ImapMessage>()
        val listener = object : FetchListener {
            override suspend fun onFetchResponse(message: ImapMessage, isFirstResponse: Boolean) {
                answered += message
            }
        }
        fetch(messages, FetchProfile().apply { add(FetchProfile.Item.FLAGS) }, listener, 0)
        FolderWindow(getUidValidity(), start == 1, answered.associate { it.uid.toLong() to it.readFlags() })
    }

    override suspend fun headers(folder: String, uids: List<Long>): List<MessageHeader> = inFolder(folder) {
        val profile = FetchProfile().apply {
            add(FetchProfile.Item.FLAGS)
            add(FetchProfile.Item.ENVELOPE)
        }
        fetchPresent(uids, profile).map { it.toHeader() }
    }

    override suspend fun body(folder: String, uid: Long, uidValidity: Long?): LoadedBody = inFolder(folder, uidValidity) {
        // The mail core cannot take ENVELOPE and STRUCTURE in one request.
        val headers = FetchProfile().apply { add(FetchProfile.Item.ENVELOPE) }
        val message = fetchPresent(listOf(uid), headers).singleOrNull() ?: throw MailException(MailProblem.MESSAGE_GONE)
        fetch(listOf(message), FetchProfile().apply { add(FetchProfile.Item.STRUCTURE) }, null, 0)

        val whole = message.serverExtra == null && message.body !is Multipart
        if (whole) {
            // The mail core does not read structures with a forwarded message in them: take the message as a whole.
            fetch(listOf(message), FetchProfile().apply { add(FetchProfile.Item.BODY_SANE) }, null, WHOLE_BYTES)
            message.numberParts()
        }

        try {
            readBody(message, whole)
        } finally {
            message.deleteTemporaryFiles()
        }
    }

    private suspend fun ImapFolder.readBody(message: ImapMessage, whole: Boolean): LoadedBody {
        val viewables = mutableListOf<Viewable>()
        val others = mutableListOf<Part>()
        MessageExtractor.findViewablesAndAttachments(message, viewables, others)
        var left = WHOLE_BYTES
        var cut = whole && message.size >= WHOLE_BYTES
        val text = BodyText { part ->
            if (left == 0) {
                cut = true
                return@BodyText null
            }
            val limit = minOf(left, PART_BYTES)
            if (!whole) {
                part.requireEncoding()
                fetchPart(message, part, DefaultBodyFactory(), limit)
                if (part.body == null) throw MailException(MailProblem.MESSAGE_GONE)
            }
            // The size as it was sent, before it is decoded.
            val size = (part.body as? BinaryTempFileBody)?.file?.length() ?: 0
            left -= minOf(size, limit.toLong()).toInt()
            if (size < limit) return@BodyText part.readText(cut = false)
            cut = true
            part.readText(cut = true)?.take(limit)
        }
        for (viewable in viewables) text.add(viewable)
        return LoadedBody(text.html, text.text, others.map { it.toAttachment() }, cut)
    }

    override suspend fun download(folder: String, uid: Long, attachment: AttachmentInfo, target: File, uidValidity: Long?) = inFolder(folder, uidValidity) {
        val part = MimeBodyPart()
        part.setHeader(MimeHeader.HEADER_CONTENT_TYPE, attachment.mimeType)
        part.setHeader(MimeHeader.HEADER_CONTENT_TRANSFER_ENCODING, attachment.encoding)
        part.serverExtra = attachment.section
        try {
            fetchPart(getMessage(uid.toString()), part, DefaultBodyFactory(), Int.MAX_VALUE)
            val body = part.body ?: throw MailException(MailProblem.MESSAGE_GONE)
            MimeUtility.decodeBody(body).use { input -> target.outputStream().use { input.copyTo(it) } }
            Unit
        } finally {
            part.deleteTemporaryFiles()
        }
    }

    override suspend fun append(folder: String, mail: OutgoingMail, draft: Boolean): Long? = inFolder(folder, mode = OpenMode.READ_WRITE) {
        val message = buildMessage(mail)
        message.uid = "new" // the mail core lists the new uid under it
        message.setFlag(Flag.SEEN, true)
        if (draft) message.setFlag(Flag.DRAFT, true)
        appendMessages(listOf(message))?.values?.firstOrNull()?.toLongOrNull()
    }

    override suspend fun find(folder: String, messageId: String): Long? =
        inFolder(folder) { getUidFromMessageId(messageId)?.toLongOrNull() }

    override suspend fun delete(folder: String, uids: List<Long>, uidValidity: Long?) {
        if (uids.isEmpty()) return
        inFolder(folder, uidValidity, OpenMode.READ_WRITE) {
            setFlags(uids.map { getMessage(it.toString()) }, setOf(Flag.DELETED), true)
            expungeOnlyUids(uids.map(Long::toString))
        }
    }

    override suspend fun move(folder: String, uids: List<Long>, target: String, uidValidity: Long?): Map<Long, Long> {
        if (uids.isEmpty()) return emptyMap()
        return inFolder(folder, uidValidity, OpenMode.READ_WRITE) {
            val moved = moveMessages(uids.map { getMessage(it.toString()) }, store.getFolder(target)).orEmpty()
            moved.entries.mapNotNull { (old, new) -> (old.toLongOrNull() ?: return@mapNotNull null) to (new.toLongOrNull() ?: return@mapNotNull null) }.toMap()
        }
    }

    override suspend fun search(folder: String, words: List<String>): SearchHits = inFolder(folder) {
        // A line break in a word would begin a command of its own.
        val clean = words.map { word -> word.filterNot(Char::isISOControl) }.filter(String::isNotBlank)
        // The server takes one text as a phrase, so each word is a request.
        val hits = clean.map { word ->
            search(word, null, setOf(Flag.DELETED), true).mapTo(HashSet()) { it.uid.toLong() } as Set<Long>
        }.reduceOrNull(Set<Long>::intersect).orEmpty()
        SearchHits(getUidValidity(), hits.sortedDescending())
    }

    override suspend fun createFolder(kind: FolderKind): Boolean = io {
        val (name, type) = when (kind) {
            FolderKind.SENT -> "Sent" to FolderType.SENT
            FolderKind.DRAFTS -> "Drafts" to FolderType.DRAFTS
            FolderKind.ARCHIVE -> "Archive" to FolderType.ARCHIVE
            FolderKind.TRASH -> "Trash" to FolderType.TRASH
            else -> throw IllegalArgumentException("$kind")
        }
        // Some servers allow new folders only below the inbox.
        listOf(name, "INBOX.$name").any { store.getFolder(it).create(type) }
    }

    override suspend fun setFlag(folder: String, uids: List<Long>, flag: MessageFlag, value: Boolean, uidValidity: Long?) {
        if (uids.isEmpty()) return
        inFolder(folder, uidValidity, OpenMode.READ_WRITE) {
            val serverFlag = when (flag) {
                MessageFlag.SEEN -> Flag.SEEN
                MessageFlag.FLAGGED -> Flag.FLAGGED
                MessageFlag.ANSWERED -> Flag.ANSWERED
            }
            setFlags(uids.map { getMessage(it.toString()) }, setOf(serverFlag), value)
        }
    }

    override suspend fun awaitChange(folder: String, host: PushHost, onWaiting: () -> Unit): WaitEnd {
        val timers = object : IdleRefreshManager {
            override fun startTimer(timeout: Long, callback: () -> Unit): IdleRefreshTimer {
                val timer = host.startTimer(timeout, callback)
                return object : IdleRefreshTimer {
                    override var isWaiting = true
                        private set

                    override fun cancel() {
                        isWaiting = false
                        timer.close()
                    }
                }
            }

            override fun resetTimers() = Unit
        }
        // The mail core releases it whenever it begins to wait for the server, and takes it again after that.
        val wakeLock = object : WakeLock {
            private var told = false
            override fun acquire(timeout: Long) = acquire()
            override fun acquire() = host.stayAwake()
            override fun setReferenceCounted(counted: Boolean) = Unit
            override fun release() {
                if (!told) {
                    told = true
                    onWaiting()
                }
                host.maySleep()
            }
        }
        val timeout = object : IdleRefreshTimeoutProvider {
            override val idleRefreshTimeoutMs = host.refreshMillis
        }
        host.stayAwake()
        try {
            return io {
                when (ImapFolderIdler.create(timers, wakeLock, store, folder, timeout).idle()) {
                    IdleResult.NOT_SUPPORTED -> WaitEnd.NOT_SUPPORTED
                    IdleResult.SYNC, IdleResult.STOPPED -> WaitEnd.CHANGED
                }
            }
        } finally {
            host.maySleep()
        }
    }

    override fun close() {
        store.closeAllConnections()
        closeSockets()
    }

    private fun closeSockets() {
        while (true) {
            val socket = openSockets.poll() ?: return
            try {
                socket.close()
            } catch (_: IOException) {
                // It is of no use any more either way.
            }
        }
    }

    private suspend fun <T> inFolder(
        name: String,
        uidValidity: Long? = null,
        mode: OpenMode = OpenMode.READ_ONLY,
        block: suspend ImapFolder.() -> T,
    ): T = io {
        val folder = store.getFolder(name)
        try {
            folder.open(mode)
            val now = folder.getUidValidity()
            if (uidValidity != null && now != null && now != uidValidity) throw MailException(MailProblem.MESSAGE_GONE)
            folder.block()
        } finally {
            folder.close()
        }
    }

    /** The mail core blocks and does not notice that it was cancelled. Closing its connection ends it. */
    private suspend fun <T> io(block: suspend () -> T): T = try {
        coroutineScope {
            val work = async(Dispatchers.IO) { block() }
            try {
                work.await()
            } catch (e: CancellationException) {
                cancelling = true
                closeSockets()
                withContext(NonCancellable) { work.join() }
                cancelling = false
                throw e
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // The closed connection of a cancelled call fails too, and that is no problem of the account.
        currentCoroutineContext().ensureActive()
        throw toMailException(e)
    }

    /** Only the messages the server still has. */
    private suspend fun ImapFolder.fetchPresent(uids: List<Long>, profile: FetchProfile): List<ImapMessage> {
        val present = LinkedHashSet<ImapMessage>()
        val listener = object : FetchListener {
            override suspend fun onFetchResponse(message: ImapMessage, isFirstResponse: Boolean) {
                message.deleteTemporaryFiles() // the mail core creates an empty body with the headers
                // A change of flags at the same moment comes without the rest.
                if (message.internalDate != null || message.headers.isNotEmpty()) present += message
            }
        }
        fetch(uids.map { getMessage(it.toString()) }, profile, listener, 0)
        return present.toList()
    }
}

private val usualNames = mapOf(
    FolderKind.SENT to listOf("sent", "sent items", "sent messages", "gesendet", "gesendete objekte", "gesendete elemente"),
    FolderKind.DRAFTS to listOf("drafts", "entwürfe"),
    FolderKind.ARCHIVE to listOf("archive", "archives", "archiv"),
    FolderKind.SPAM to listOf("spam", "junk", "junk e-mail", "junk mail", "spamverdacht", "unerwünscht"),
    FolderKind.TRASH to listOf(
        "trash", "deleted", "deleted items", "deleted messages", "papierkorb", "gelöscht", "gelöschte objekte", "gelöschte elemente",
    ),
)

/** Many servers do not say what a folder is for. Then the name decides, once for each kind. */
internal fun guessKinds(folders: List<ServerFolder>): List<ServerFolder> {
    val guessed = usualNames.filterKeys { kind -> folders.none { it.kind == kind } }.mapNotNull { (kind, names) ->
        names.firstNotNullOfOrNull { name -> folders.find { it.kind == FolderKind.OTHER && it.plainName() == name } }?.let { it.serverId to kind }
    }.toMap()
    return folders.map { it.copy(kind = guessed[it.serverId] ?: it.kind) }
}

private fun ServerFolder.plainName() = name.lowercase().removePrefix("inbox.").removePrefix("inbox/")

private fun FolderType.toKind() = when (this) {
    FolderType.INBOX -> FolderKind.INBOX
    FolderType.DRAFTS -> FolderKind.DRAFTS
    FolderType.SENT -> FolderKind.SENT
    FolderType.ARCHIVE -> FolderKind.ARCHIVE
    FolderType.SPAM -> FolderKind.SPAM
    FolderType.TRASH -> FolderKind.TRASH
    FolderType.OUTBOX, FolderType.REGULAR -> FolderKind.OTHER
}

private fun Message.readFlags() = Flags(isSet(Flag.SEEN), isSet(Flag.FLAGGED), isSet(Flag.ANSWERED))

/** Broken headers are common. One that cannot be read must not cost the whole message. */
private fun <T> readable(block: () -> T?): T? = try {
    block()
} catch (_: Exception) {
    null
}

/** The mail core puts each part it has read into a file and mostly leaves it there. */
private fun Part.deleteTemporaryFiles() {
    when (val body = body) {
        is Multipart -> body.bodyParts.forEach { it.deleteTemporaryFiles() }
        is Part -> body.deleteTemporaryFiles()
        is BinaryTempFileBody -> body.file?.delete()
    }
}

/** Android cannot read database rows over about 2 MB, so one hostile header could make the whole list unreadable. */
private const val LONGEST_TEXT = 1_000
private const val LONGEST_LIST = 64 * 1024
private const val LONGEST_WAY = 8 * 1024

private fun String?.orNullIfBlank() = this?.trim()?.ifEmpty { null }

private fun Array<Address>?.toText() = orEmpty().map { MailAddress(it.address, it.personal) }.toText()

private fun ImapMessage.toHeader(): MessageHeader {
    val sender = readable { from?.firstOrNull() }
    val sentAt = readable { sentDate?.time }
    fun raw(name: String) = readable { MimeUtility.unfold(getHeader(name).firstOrNull()) }.orNullIfBlank()
    return MessageHeader(
        uid = uid.toLong(),
        messageId = raw("Message-ID")?.take(LONGEST_TEXT),
        inReplyTo = raw("In-Reply-To")?.take(LONGEST_LIST),
        references = raw("References")?.takeLast(LONGEST_LIST), // the nearest ancestors stand last
        subject = readable { subject }.orNullIfBlank()?.take(LONGEST_TEXT),
        fromName = sender?.personal.orNullIfBlank()?.take(LONGEST_TEXT),
        fromAddress = sender?.address.orNullIfBlank()?.take(LONGEST_TEXT),
        to = readable { getRecipients(Message.RecipientType.TO).toText() }.orEmpty().take(LONGEST_LIST),
        cc = readable { getRecipients(Message.RecipientType.CC).toText() }.orEmpty().take(LONGEST_LIST),
        bcc = readable { getRecipients(Message.RecipientType.BCC).toText() }.orEmpty().take(LONGEST_LIST),
        replyTo = readable { replyTo.toText() }.orEmpty().take(LONGEST_LIST),
        sentAt = sentAt,
        receivedAt = readable { internalDate?.time } ?: sentAt ?: 0,
        size = size.toInt(),
        flags = readFlags(),
        unsubscribe = raw("List-Unsubscribe")?.takeIf { it.length <= LONGEST_WAY }, // a cut address would be a wrong one
        unsubscribePost = raw("List-Unsubscribe-Post")?.take(LONGEST_TEXT),
    )
}

/** Numbers the parts of a whole message as the server does, so that attachments can be fetched on their own later. */
private fun Message.numberParts() {
    fun number(part: Part, id: String?) {
        val body = part.body
        if (body is Multipart) {
            body.bodyParts.forEachIndexed { i, child -> number(child, if (id == null) "${i + 1}" else "$id.${i + 1}") }
        } else {
            part.serverExtra = id ?: "TEXT"
        }
    }
    number(this, null)
}

private fun Part.requireEncoding() {
    if (getHeader(MimeHeader.HEADER_CONTENT_TRANSFER_ENCODING).isEmpty()) {
        setHeader(MimeHeader.HEADER_CONTENT_TRANSFER_ENCODING, "7bit")
    }
}

private fun Part.toAttachment(): AttachmentInfo {
    val type = mimeType.lowercase()
    val name = MimeUtility.getHeaderParameter(disposition, "filename") ?: MimeUtility.getHeaderParameter(contentType, "name")
    val id = contentId?.trim('<', '>').orNullIfBlank()
    return AttachmentInfo(
        section = checkNotNull(serverExtra),
        name = MimeUtility.unfoldAndDecode(name).orNullIfBlank()?.takeLast(LONGEST_TEXT) ?: if (type == "message/rfc822") "message.eml" else "",
        mimeType = type,
        encoding = getHeader(MimeHeader.HEADER_CONTENT_TRANSFER_ENCODING).firstOrNull().orNullIfBlank() ?: "7bit",
        size = MimeUtility.getHeaderParameter(disposition, "size")?.toLongOrNull() ?: 0,
        contentId = id,
        inline = id != null && MimeUtility.getHeaderParameter(disposition, null)?.lowercase() != "attachment",
    )
}

/** Puts the readable parts of a message together: one HTML and one plain version. */
private class BodyText(private val read: suspend (Part) -> String?) {
    private val htmlParts = mutableListOf<String>()
    private val textParts = mutableListOf<String>()
    private var hasHtml = false

    val html get() = if (hasHtml) htmlParts.joinToString("\n") else null
    val text get() = if (textParts.isEmpty()) null else textParts.joinToString("\n")

    suspend fun add(viewable: Viewable) {
        when (viewable) {
            is Viewable.Html -> addHtml(read(viewable.part).orEmpty())
            is Viewable.Text -> {
                val text = read(viewable.part).orEmpty()
                textParts += text
                htmlParts += text.asHtml()
            }
            is Viewable.Alternative -> {
                val texts = viewable.text.mapNotNull { read((it as Viewable.Textual).part) }
                textParts += texts
                if (viewable.html.isEmpty()) {
                    htmlParts += texts.map { it.asHtml() }
                } else {
                    for (part in viewable.html) addHtml(read((part as Viewable.Textual).part).orEmpty())
                }
            }
            else -> Unit
        }
    }

    private fun addHtml(value: String) {
        hasHtml = true
        htmlParts += value
    }

    private fun String.asHtml() =
        "<div style=\"white-space: pre-wrap\">" + replace("&", "&amp;").replace("<", "&lt;") + "</div>"
}

private val charsetParameter = Regex(";\\s*charset\\s*=\\s*(\"[^\"]*\"|[^;\\s]*)", RegexOption.IGNORE_CASE)

/** Charsets that are often named although the text uses another one. */
private val doubtfulCharsets = setOf(null, "us-ascii", "ascii", "utf-8", "utf8")

/** [cut]: the end is missing, perhaps in the middle of an encoded character. */
private fun Part.readText(cut: Boolean): String? {
    if (body == null) return null
    val named = charset?.lowercase()
    if (named in doubtfulCharsets) {
        val input = MimeUtility.decodeBody(body)
        val bytes = try {
            input.readBytes()
        } finally {
            MimeUtility.closeInputStreamWithoutDeletingTemporaryFiles(input)
        }
        if (bytes.any { it < 0 }) {
            val actual = if (bytes.isUtf8(cut)) "utf-8" else "windows-1252"
            // An HTML message may name its charset inside; the mail core looks there when the header names none.
            if (named != null || actual == "utf-8" || !isMimeType("text/html")) {
                setHeader(MimeHeader.HEADER_CONTENT_TYPE, contentType.replace(charsetParameter, "") + "; charset=$actual")
            }
        }
    }
    return MessageExtractor.getTextFromPart(this)?.dropLast(if (cut) CUT_REST else 0)
}

/** Of "ü" as "=C3=BC" up to this many bytes or characters may be left at the end that mean nothing. */
private const val CUT_REST = 4

private fun ByteArray.isUtf8(cut: Boolean): Boolean {
    val whole = if (cut) maxOf(0, size - CUT_REST) else size
    return !Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(this, 0, whole), CharBuffer.allocate(whole), !cut).isError
}
