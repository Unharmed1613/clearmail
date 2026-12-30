package eu.clearmail.app.ui.message

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.SavedStateHandle
import eu.clearmail.app.Graph
import eu.clearmail.app.compose.parseMailto
import eu.clearmail.app.compose.plainText
import eu.clearmail.app.compose.replyRecipients
import eu.clearmail.app.data.AttachmentEntity
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.ImageSender
import eu.clearmail.app.data.MessageEntity
import eu.clearmail.app.data.StoredBody
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.MessageFlag
import eu.clearmail.app.mail.Unsubscribe
import eu.clearmail.app.mail.waysToUnsubscribe
import eu.clearmail.app.reader.MailRenderer
import eu.clearmail.app.reader.Showing
import eu.clearmail.app.reader.printPage
import eu.clearmail.app.reader.showing
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AttachmentUse { OPEN, SAVE, SHARE }

sealed interface Content {
    data object Loading : Content
    class Failed(val problem: MailProblem) : Content

    /** The user wants to see only the words. */
    class AsText(val text: String) : Content

    /** [text]: when only that can be shown. [canLoadAlways]: the images of this sender can be allowed for good. */
    class Loaded(
        val showing: Showing, val images: Map<String, EmbeddedImage>, val remoteContent: Boolean, val canLoadAlways: Boolean, val text: String,
    ) : Content
}

data class MessageState(
    /** Null: not on the phone (any more). */
    val message: MessageEntity?,
    val attachments: List<AttachmentEntity>,
    val content: Content,
    val loadingAttachments: Set<Long>,
    /** There are more recipients than the sender. */
    val canReplyAll: Boolean,
    /** The way that is offered now. Null in spam and when there is none. */
    val unsubscribe: Unsubscribe?,
    val unsubscribing: Boolean,
    val unsubscribed: Boolean,
) {
    override fun toString() = "MessageState"
}

sealed interface MessageEvent {
    /** The file is on the phone and can be used. */
    class Ready(val attachment: AttachmentEntity, val use: AttachmentUse) : MessageEvent
    class AttachmentFailed(val problem: MailProblem) : MessageEvent
    class Saved(val worked: Boolean) : MessageEvent
    class Written(val draftId: Long) : MessageEvent
    class Headers(val text: String) : MessageEvent
    class Share(val subject: String, val text: String) : MessageEvent
    class Print(val title: String, val html: String, val images: Map<String, EmbeddedImage>, val remoteContent: Boolean) : MessageEvent

    /** The address of a page of the sender, unchanged. */
    class OpenPage(val url: String) : MessageEvent
    data object NotUnsubscribed : MessageEvent

    /** Without its text it cannot be forwarded. */
    data object NotOnPhone : MessageEvent
}

const val REMOTE_CONTENT = "remoteContent"
const val ORIGINAL = "original"
const val PLAIN = "plain"
const val ORIGINAL_COLORS = "originalColors"
private const val HEADERS_BYTES = 50_000
private const val PLAIN_TEXT_LENGTH = 100_000

/** How far the one request to the sender's server has come. */
private enum class DirectWay { OPEN, ASKING, REFUSED }

/** The message that is open. It lives until another one is opened, also while the phone is turned. */
class MessageModel(private val graph: Graph, val messageId: Long, private val saved: SavedStateHandle, private val scope: CoroutineScope) {
    private val content = MutableStateFlow<Content>(Content.Loading)
    private val loading = MutableStateFlow<Set<Long>>(emptySet())
    private val direct = MutableStateFlow(DirectWay.OPEN)
    private val eventChannel = Channel<MessageEvent>(Channel.BUFFERED)
    private val renderer = MailRenderer()
    private var body: StoredBody? = null

    /** The phone cannot show the HTML of this message. */
    private var failed = false

    val aid = ReadingAid(graph, messageId, scope)

    val events: Flow<MessageEvent> = eventChannel.receiveAsFlow()

    /** In the dark the message keeps the colors it was sent with. */
    val originalColors: StateFlow<Boolean> = saved.getStateFlow(ORIGINAL_COLORS, false)

    /** Null until the phone's storage has answered. */
    val state: StateFlow<MessageState?> = combine(
        // A message that disappears while it is being read stays on the screen.
        graph.db.messages().observe(messageId).scan<MessageEntity?, Pair<MessageEntity?, Boolean>>(null to false) { (last, _), now -> (now ?: last) to true },
        graph.db.messages().observeAttachments(messageId).scan(emptyList<AttachmentEntity>()) { last, now -> now.ifEmpty { last } },
        content,
        combine(loading, direct, ::Pair),
        graph.db.identities().observeAll(),
    ) { (message, answered), attachments, content, (loading, direct), identities ->
        if (!answered) return@combine null
        val own = identities.filter { it.accountId == accountId() }.map { it.address }.toSet()
        val everyone = message?.let { replyRecipients(it, all = true, own) }
        MessageState(
            message, attachments.filter { !it.inline || content.lacks(it) }, content, loading,
            canReplyAll = everyone != null && everyone.to.size + everyone.cc.size > 1,
            unsubscribe = message?.takeIf { !inSpam(it) }?.let { waysToUnsubscribe(it.unsubscribe, it.unsubscribePost) }
                ?.firstOrNull { it !is Unsubscribe.Direct || direct != DirectWay.REFUSED },
            unsubscribing = direct == DirectWay.ASKING,
            unsubscribed = message?.unsubscribedAt != null,
        )
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** An embedded image that could not be loaded is offered as an attachment, or nobody would know of it. */
    private fun Content.lacks(image: AttachmentEntity) = this is Content.Loaded && image.contentId !in images

    init {
        load()
        scope.launch {
            if (graph.db.messages().get(messageId)?.seen == false) setFlag(MessageFlag.SEEN, true)
        }
    }

    /** What [use] and [setFlag] have begun outside goes on. */
    fun close() = scope.cancel()

    fun load() {
        content.value = Content.Loading
        scope.launch {
            val problem = graph.engine.loadBody(messageId)
            body = withContext(Dispatchers.IO) { graph.files.read(messageId) }
            if (body == null) content.value = Content.Failed(problem ?: MailProblem.NO_CONNECTION) else render()
        }
    }

    /** For this message and only until it is closed. */
    fun loadImages() {
        saved[REMOTE_CONTENT] = true
        scope.launch { render() }
    }

    /** Also for all other messages of this sender, until the user removes them in the settings. */
    fun loadImagesAlways() {
        scope.launch {
            val address = senderToAllow() ?: return@launch
            graph.scope.launch { graph.db.imageSenders().allow(ImageSender(address)) }.join()
            loadImages()
        }
    }

    /** Null in spam: there the address in "From" is worth nothing. */
    private suspend fun senderToAllow(): String? {
        val message = graph.db.messages().get(messageId) ?: return null
        if (inSpam(message)) return null
        return message.fromAddress?.trim()?.ifEmpty { null }
    }

    private suspend fun inSpam(message: MessageEntity): Boolean {
        val folder = graph.db.moves().places(listOf(message.id)).firstOrNull()?.shownFolderId ?: message.folderId
        return graph.db.folders().get(folder)?.kind == FolderKind.SPAM
    }

    /** The way that is offered, once the user has agreed to it. */
    fun unsubscribe() {
        when (val way = state.value?.unsubscribe) {
            null -> Unit
            is Unsubscribe.Direct -> end(way)
            is Unsubscribe.ByMail -> writing { graph.draftMaker.unsubscribe(messageId, way) }
            is Unsubscribe.OnPage -> eventChannel.trySend(MessageEvent.OpenPage(way.url))
        }
    }

    /** Goes on when the screen closes. */
    private fun end(way: Unsubscribe.Direct) {
        if (!direct.compareAndSet(DirectWay.OPEN, DirectWay.ASKING)) return
        graph.scope.launch {
            val confirmed = graph.unsubscribe.end(way)
            if (confirmed) graph.db.messages().setUnsubscribed(messageId, System.currentTimeMillis())
            direct.value = if (confirmed) DirectWay.OPEN else DirectWay.REFUSED
            if (!confirmed) eventChannel.trySend(MessageEvent.NotUnsubscribed)
        }
    }

    /** The HTML of a message that is shown as text because it is so long. For this message and only until it is closed. */
    fun showOriginal() {
        saved[ORIGINAL] = true
        scope.launch { render() }
    }

    fun toggleOriginalColors() {
        saved[ORIGINAL_COLORS] = !originalColors.value
    }

    /** Without formatting, images and links, or again as it was sent. */
    fun togglePlain() {
        saved[PLAIN] = saved.get<Boolean>(PLAIN) != true
        scope.launch { render() }
    }

    fun showingFailed() {
        failed = true
        scope.launch { render() }
    }

    private suspend fun render() {
        val body = body ?: return
        if (saved[PLAIN] ?: false) {
            content.value = Content.AsText(withContext(Dispatchers.Default) { body.plain() })
            return
        }
        val sender = senderToAllow()
        val remoteContent = saved[REMOTE_CONTENT] ?: false || sender != null && graph.db.imageSenders().allowed(sender)
        val original = saved[ORIGINAL] ?: false
        val images = graph.db.messages().attachments(messageId)
            .filter { it.contentId != null && graph.files.attachment(messageId, it.id).exists() }
            .associate { it.contentId.orEmpty() to EmbeddedImage(graph.files.attachment(messageId, it.id), it.mimeType) }
        content.value = withContext(Dispatchers.Default) {
            val showing = if (failed) Showing.Plain(canTryOriginal = false) else showing(body, original) { renderer.render(body, remoteContent) }
            Content.Loaded(showing, images, remoteContent, sender != null, if (showing is Showing.Plain) body.plain() else "")
        }
    }

    /** Empty when not even this works. */
    private fun StoredBody.plain(): String = try {
        plainText(this).trim().take(PLAIN_TEXT_LENGTH)
    } catch (_: RuntimeException) {
        ""
    } catch (_: StackOverflowError) {
        ""
    } catch (_: OutOfMemoryError) {
        ""
    }

    private var account: Long? = null
    private var writing = false

    private suspend fun accountId(): Long? = account
        ?: graph.db.messages().get(messageId)?.let { graph.db.folders().get(it.folderId)?.accountId }.also { account = it }

    fun editAsNew() = writing { graph.draftMaker.editAsNew(messageId) }

    fun forwardAsAttachment() {
        var problem: MailProblem? = null
        writing({ problem }) { graph.draftMaker.forwardAsAttachment(messageId) { problem = it } }
    }

    fun showHeaders() {
        scope.launch {
            val file = withContext(Dispatchers.IO) { File.createTempFile("headers", ".txt", graph.cacheDir) }
            try {
                val problem = graph.engine.loadRaw(messageId, "HEADER", file)
                eventChannel.send(
                    if (problem != null) MessageEvent.AttachmentFailed(problem)
                    else MessageEvent.Headers(withContext(Dispatchers.IO) { file.readText().take(HEADERS_BYTES).replace("\r\n", "\n").trim() }),
                )
            } finally {
                file.delete()
            }
        }
    }

    fun share() {
        scope.launch {
            val shared = graph.draftMaker.shareText(messageId)
            eventChannel.send(if (shared == null) MessageEvent.NotOnPhone else MessageEvent.Share(shared.first, shared.second))
        }
    }

    /** As it is on the screen: with the images that are shown there, or as words only. */
    fun print() {
        scope.launch {
            val message = graph.db.messages().get(messageId)
            val body = body
            val shown = content.value
            if (message == null || body == null) {
                eventChannel.send(MessageEvent.NotOnPhone)
                return@launch
            }
            val loaded = shown as? Content.Loaded
            val lines = graph.draftMaker.headerLines(message)
            val html = withContext(Dispatchers.Default) {
                val mail = (loaded?.showing as? Showing.Html)?.mail ?: renderer.render(StoredBody(null, body.plain()), false)
                printPage(mail, lines)
            }
            val title = message.subject?.takeIf(String::isNotBlank) ?: "clearmail"
            eventChannel.send(MessageEvent.Print(title, html, loaded?.images.orEmpty(), loaded?.remoteContent ?: false))
        }
    }

    fun reply(all: Boolean) = writing { graph.draftMaker.reply(messageId, all) }
    fun forward() = writing { graph.draftMaker.forward(messageId) }

    /** A new message to the address in a link. */
    fun write(link: String) = writing {
        parseMailto(link)?.let { graph.draftMaker.new(accountId(), it.to, it.cc, it.bcc, it.subject, it.text) }
    }

    private fun writing(problem: () -> MailProblem? = { null }, create: suspend () -> Long?) {
        if (writing) return
        writing = true
        scope.launch {
            try {
                val id = create()
                val failed = problem()
                if (failed != null) eventChannel.send(MessageEvent.AttachmentFailed(failed))
                if (id != null) eventChannel.send(MessageEvent.Written(id)) else if (failed == null) eventChannel.send(MessageEvent.NotOnPhone)
            } finally {
                writing = false
            }
        }
    }

    /** Goes on when the screen closes. */
    fun setFlag(flag: MessageFlag, value: Boolean) {
        graph.scope.launch {
            graph.engine.setFlag(setOf(messageId), flag, value)
            graph.engine.sendSoon()
        }
    }

    fun use(attachment: AttachmentEntity, use: AttachmentUse) {
        if (attachment.id in loading.value) return
        loading.update { it + attachment.id }
        scope.launch {
            try {
                val problem = graph.engine.loadAttachment(attachment.id)
                eventChannel.send(if (problem == null) MessageEvent.Ready(attachment, use) else MessageEvent.AttachmentFailed(problem))
            } finally {
                loading.update { it - attachment.id }
            }
        }
    }

    /** Copies into a file the user has chosen. What could not be written whole is removed again. */
    fun saveTo(attachmentId: Long, target: Uri, resolver: ContentResolver) {
        val source = graph.files.attachment(messageId, attachmentId)
        graph.scope.launch(Dispatchers.IO) {
            val worked = try {
                val output = resolver.openOutputStream(target, "wt") ?: throw FileNotFoundException()
                output.use { out -> source.inputStream().use { it.copyTo(out) } }
                true
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
            if (!worked) runCatching { DocumentsContract.deleteDocument(resolver, target) }
            eventChannel.trySend(MessageEvent.Saved(worked))
        }
    }
}
