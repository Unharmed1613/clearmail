package eu.clearmail.app.mail

import eu.clearmail.app.data.FolderKind
import java.io.File

/** What went wrong with an account. [MESSAGE_GONE] and [NO_SPACE] never become an account's problem. */
enum class MailProblem { NO_CONNECTION, SIGN_IN, CERTIFICATE, SERVER, MESSAGE_GONE, NO_SPACE }

/** [serverText] is meant for the screen only and never goes into [message]. */
class MailException(val problem: MailProblem, val serverText: String? = null, cause: Throwable? = null) :
    Exception(problem.name, cause)

enum class MessageFlag { SEEN, FLAGGED, ANSWERED }

data class ServerFolder(val serverId: String, val name: String, val kind: FolderKind)

data class Flags(val seen: Boolean, val flagged: Boolean, val answered: Boolean)

/**
 * The newest messages of a folder by uid.
 * [complete]: the window reaches the oldest message. [uidValidity] is null when the server names none.
 */
data class FolderWindow(val uidValidity: Long?, val complete: Boolean, val flags: Map<Long, Flags>)

class MessageHeader(
    val uid: Long,
    val messageId: String?,
    val inReplyTo: String?,
    val references: String?,
    val subject: String?,
    val fromName: String?,
    val fromAddress: String?,
    val to: String,
    val cc: String,
    val bcc: String,
    val replyTo: String,
    val sentAt: Long?,
    /** When the message reached the server. The list is sorted by it. */
    val receivedAt: Long,
    val size: Int,
    val flags: Flags,
    /** The header List-Unsubscribe. */
    val unsubscribe: String? = null,
    /** The header List-Unsubscribe-Post. */
    val unsubscribePost: String? = null,
)

/** [section] is the number of the part on the server. */
class AttachmentInfo(
    val section: String,
    val name: String,
    val mimeType: String,
    val encoding: String,
    val size: Long,
    val contentId: String?,
    val inline: Boolean,
)

/** [cut]: the texts are longer on the server. */
class LoadedBody(val html: String?, val text: String?, val attachments: List<AttachmentInfo>, val cut: Boolean = false)

/** [uids]: newest first. */
class SearchHits(val uidValidity: Long?, val uids: List<Long>)

/**
 * One account on its server. All functions throw [MailException] only.
 * uidValidity: what the caller knows the folder by. If the folder has been rebuilt since, its uids mean other messages: [MailProblem.MESSAGE_GONE].
 */
interface MailServer : AutoCloseable {
    suspend fun folders(): List<ServerFolder>
    suspend fun window(folder: String, limit: Int): FolderWindow
    suspend fun headers(folder: String, uids: List<Long>): List<MessageHeader>
    suspend fun body(folder: String, uid: Long, uidValidity: Long? = null): LoadedBody
    suspend fun download(folder: String, uid: Long, attachment: AttachmentInfo, target: File, uidValidity: Long? = null)
    /** Adds [mail] as a read message, with its hidden recipients. The uid, if the server tells it. */
    suspend fun append(folder: String, mail: OutgoingMail, draft: Boolean): Long?

    /** The uid of the message with this Message-ID. */
    suspend fun find(folder: String, messageId: String): Long?

    /** For good, and never touches other messages that are marked as deleted. */
    suspend fun delete(folder: String, uids: List<Long>, uidValidity: Long? = null)

    /**
     * The new uids by the old ones, as far as the server names them. A message that is not there any more is no problem.
     * On a server without MOVE a connection that breaks in the middle can leave a copy in [target].
     */
    suspend fun move(folder: String, uids: List<Long>, target: String, uidValidity: Long?): Map<Long, Long>

    /** The messages that contain all [words] somewhere, without those marked as deleted. */
    suspend fun search(folder: String, words: List<String>): SearchHits

    /** Only for sent messages, drafts, archive and trash. False: the server does not want to. */
    suspend fun createFolder(kind: FolderKind): Boolean

    suspend fun setFlag(folder: String, uids: List<Long>, flag: MessageFlag, value: Boolean, uidValidity: Long? = null)

    /**
     * Returns when something in the folder has changed. [onWaiting] runs once, when the server is listening.
     * What came before that is not reported, so fetch in [onWaiting] and never earlier.
     */
    suspend fun awaitChange(folder: String, host: PushHost, onWaiting: () -> Unit): WaitEnd
}

enum class WaitEnd { CHANGED, NOT_SUPPORTED }

/** What waiting for a server needs from the phone. */
interface PushHost {
    /** After this time the server is asked again, because servers may hang up after 30 minutes. */
    val refreshMillis: Long

    /** Also while the phone sleeps. [onTime] runs on any thread, at most once; closing prevents it. */
    fun startTimer(millis: Long, onTime: () -> Unit): AutoCloseable

    /** Counts: each call needs one of [maySleep]. */
    fun stayAwake()
    fun maySleep()
}

fun interface MailServerFactory {
    fun open(config: ServerConfig, password: String): MailServer
}
