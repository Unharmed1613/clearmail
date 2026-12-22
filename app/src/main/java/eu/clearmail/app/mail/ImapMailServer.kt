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
import com.fsck.k9.mail.ssl.TrustedSocketFactory
import com.fsck.k9.mail.store.imap.FetchListener
import com.fsck.k9.mail.store.imap.ImapClientInfo
import com.fsck.k9.mail.store.imap.ImapFolder
import com.fsck.k9.mail.store.imap.ImapMessage
import com.fsck.k9.mail.store.imap.ImapStore
import com.fsck.k9.mail.store.imap.ImapStoreConfig
import com.fsck.k9.mail.store.imap.OpenMode
import eu.clearmail.app.data.FolderKind
import java.io.File
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
        BinaryTempFileBody.setTempDirectory(temporaryFiles)
    }

    override fun open(config: ServerConfig, password: String): MailServer = ImapMailServer(config, password, sockets, appVersion)
}

/** The only place where the app speaks IMAP. Connects at the first call and keeps the connection until [close]. */
private class ImapMailServer(config: ServerConfig, password: String, sockets: TrustedSocketFactory, appVersion: String) : MailServer {
    private val openSockets = ConcurrentLinkedQueue<Socket>()
    private val rememberingSockets = object : TrustedSocketFactory {
        override fun createSocket(socket: Socket?, host: String, port: Int, clientCertificateAlias: String?): Socket =
            sockets.createSocket(socket, host, port, clientCertificateAlias).also(openSockets::add)
    }
    private val storeConfig = object : ImapStoreConfig {
        override val logLabel = "account"
        override fun isSubscribedFoldersOnly() = false
        override fun isExpungeImmediately() = false
        override fun clientInfo() = ImapClientInfo("clearmail", appVersion)
    }
    private val store = ImapStore.create(config.toServerSettings("imap", password), storeConfig, rememberingSockets, null)

    override suspend fun folders(): List<ServerFolder> = io {
        store.getFolders().map { ServerFolder(it.serverId, it.name, it.type.toKind()) }
    }

    override suspend fun window(folder: String, limit: Int): FolderWindow = inFolder(folder) {
        val end = messageCount
        if (end == 0) return@inFolder FolderWindow(getUidValidity(), true, emptyMap())
        val start = max(1, end - limit + 1)
        val messages = getMessages(start, end, null, null)
        fetch(messages, FetchProfile().apply { add(FetchProfile.Item.FLAGS) }, null, 0)
        FolderWindow(getUidValidity(), start == 1, messages.associate { it.uid.toLong() to it.readFlags() })
    }

    override suspend fun headers(folder: String, uids: List<Long>): List<MessageHeader> = inFolder(folder) {
        val profile = FetchProfile().apply {
            add(FetchProfile.Item.FLAGS)
            add(FetchProfile.Item.ENVELOPE)
        }
        fetchPresent(uids, profile).map { it.toHeader() }
    }

    override suspend fun body(folder: String, uid: Long): LoadedBody = inFolder(folder) {
        // The mail core cannot take ENVELOPE and STRUCTURE in one request.
        val headers = FetchProfile().apply { add(FetchProfile.Item.ENVELOPE) }
        val message = fetchPresent(listOf(uid), headers).singleOrNull() ?: throw MailException(MailProblem.MESSAGE_GONE)
        fetch(listOf(message), FetchProfile().apply { add(FetchProfile.Item.STRUCTURE) }, null, 0)

        val whole = message.serverExtra == null && message.body !is Multipart
        if (whole) {
            // The mail core does not read structures with a forwarded message in them: take the message as a whole.
            fetch(listOf(message), FetchProfile().apply { add(FetchProfile.Item.BODY) }, null, 0)
            message.numberParts()
        }

        val viewables = mutableListOf<Viewable>()
        val others = mutableListOf<Part>()
        MessageExtractor.findViewablesAndAttachments(message, viewables, others)
        val text = BodyText { part ->
            if (!whole) {
                part.requireEncoding()
                fetchPart(message, part, DefaultBodyFactory(), Int.MAX_VALUE)
            }
            part.readText()
        }
        for (viewable in viewables) text.add(viewable)
        LoadedBody(text.html, text.text, others.map { it.toAttachment() })
    }

    override suspend fun download(folder: String, uid: Long, attachment: AttachmentInfo, target: File) = inFolder(folder) {
        val part = MimeBodyPart()
        part.setHeader(MimeHeader.HEADER_CONTENT_TYPE, attachment.mimeType)
        part.setHeader(MimeHeader.HEADER_CONTENT_TRANSFER_ENCODING, attachment.encoding)
        part.serverExtra = attachment.section
        fetchPart(getMessage(uid.toString()), part, DefaultBodyFactory(), Int.MAX_VALUE)
        val body = part.body ?: throw MailException(MailProblem.MESSAGE_GONE)
        MimeUtility.decodeBody(body).use { input -> target.outputStream().use { input.copyTo(it) } }
        Unit
    }

    override suspend fun setFlag(folder: String, uids: List<Long>, flag: MessageFlag, value: Boolean) {
        if (uids.isEmpty()) return
        inFolder(folder, OpenMode.READ_WRITE) {
            val serverFlag = when (flag) {
                MessageFlag.SEEN -> Flag.SEEN
                MessageFlag.FLAGGED -> Flag.FLAGGED
            }
            setFlags(uids.map { getMessage(it.toString()) }, setOf(serverFlag), value)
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
            } catch (_: java.io.IOException) {
                // It is of no use any more either way.
            }
        }
    }

    private suspend fun <T> inFolder(name: String, mode: OpenMode = OpenMode.READ_ONLY, block: suspend ImapFolder.() -> T): T = io {
        val folder = store.getFolder(name)
        try {
            folder.open(mode)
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
                closeSockets()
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
                // A change of flags at the same moment comes without the rest.
                if (message.internalDate != null || message.headers.isNotEmpty()) present += message
            }
        }
        fetch(uids.map { getMessage(it.toString()) }, profile, listener, 0)
        return present.toList()
    }
}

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

private fun String?.orNullIfBlank() = this?.trim()?.ifEmpty { null }

private fun Array<Address>?.toText() = orEmpty().joinToString(", ") {
    if (it.personal.isNullOrBlank()) it.address else "${it.personal} <${it.address}>"
}

private fun ImapMessage.toHeader(): MessageHeader {
    val sender = readable { from?.firstOrNull() }
    val sentAt = readable { sentDate?.time }
    fun raw(name: String) = readable { MimeUtility.unfold(getHeader(name).firstOrNull()) }.orNullIfBlank()
    return MessageHeader(
        uid = uid.toLong(),
        messageId = raw("Message-ID"),
        inReplyTo = raw("In-Reply-To"),
        references = raw("References"),
        subject = readable { subject }.orNullIfBlank(),
        fromName = sender?.personal.orNullIfBlank(),
        fromAddress = sender?.address.orNullIfBlank(),
        to = readable { getRecipients(Message.RecipientType.TO).toText() }.orEmpty(),
        cc = readable { getRecipients(Message.RecipientType.CC).toText() }.orEmpty(),
        replyTo = readable { replyTo.toText() }.orEmpty(),
        sentAt = sentAt,
        receivedAt = readable { internalDate?.time } ?: sentAt ?: 0,
        size = size.toInt(),
        flags = readFlags(),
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
        name = MimeUtility.unfoldAndDecode(name).orNullIfBlank() ?: if (type == "message/rfc822") "message.eml" else "",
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

private fun Part.readText(): String? {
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
            val actual = if (bytes.isUtf8()) "utf-8" else "windows-1252"
            // An HTML message may name its charset inside; the mail core looks there when the header names none.
            if (named != null || actual == "utf-8" || !isMimeType("text/html")) {
                setHeader(MimeHeader.HEADER_CONTENT_TYPE, contentType.replace(charsetParameter, "") + "; charset=$actual")
            }
        }
    }
    return MessageExtractor.getTextFromPart(this)
}

private fun ByteArray.isUtf8() = try {
    Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(this))
    true
} catch (_: CharacterCodingException) {
    false
}
