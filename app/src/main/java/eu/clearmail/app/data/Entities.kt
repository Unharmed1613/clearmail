package eu.clearmail.app.data

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.MessageFlag
import eu.clearmail.app.mail.ServerConfig

const val FIRST_WINDOW = 200

enum class FolderKind { INBOX, DRAFTS, SENT, ARCHIVE, SPAM, TRASH, OTHER }

@Entity(tableName = "accounts", indices = [Index("email", unique = true)])
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(collate = ColumnInfo.NOCASE) val email: String,
    @Embedded(prefix = "in_") val incoming: ServerConfig,
    @Embedded(prefix = "out_") val outgoing: ServerConfig,
    val position: Int = 0,
    /** Why the last fetch failed; null when it did not. */
    val problem: MailProblem? = null,
    @ColumnInfo(defaultValue = "") val signature: String = "",
    /** New messages are announced at once and not only with the next fetch. */
    @ColumnInfo(defaultValue = "0") val push: Boolean = false,
    /** The user wants [push], but the server cannot do it. */
    @ColumnInfo(defaultValue = "0") val pushRefused: Boolean = false,
    /** So many fetches in a row have failed; the last try was at [triedAt]. */
    @ColumnInfo(defaultValue = "0") val failures: Int = 0,
    val triedAt: Long? = null,
    /** The user has been told about [problem]. */
    @ColumnInfo(defaultValue = "0") val problemTold: Boolean = false,
) {
    override fun toString() = "AccountEntity($id)"
}

@Entity(
    tableName = "folders",
    foreignKeys = [ForeignKey(AccountEntity::class, ["id"], ["accountId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("accountId", "serverId", unique = true)],
)
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: Long,
    val serverId: String,
    val name: String,
    val kind: FolderKind,
    val uidValidity: Long? = null,
    /** How many of the newest messages are kept in step with the server. */
    val messageLimit: Int = FIRST_WINDOW,
    /** No older messages on the server. */
    val complete: Boolean = false,
    /** Last successful fetch, null before the first. */
    val fetchedAt: Long? = null,
    /** The highest uid of the last fetch that went through to its end, null before the first. Whatever is above it is new. */
    val newestUid: Long? = null,
)

@Entity(
    tableName = "messages",
    foreignKeys = [ForeignKey(FolderEntity::class, ["id"], ["folderId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("folderId", "uid", unique = true), Index("receivedAt"), Index("conversationId")],
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val folderId: Long,
    val uid: Long,
    val messageIdHeader: String?,
    val inReplyTo: String?,
    val referencesHeader: String?,
    val subject: String?,
    val fromName: String?,
    val fromAddress: String?,
    val toList: String,
    val ccList: String,
    val replyTo: String,
    val sentAt: Long?,
    val receivedAt: Long,
    val size: Int,
    val preview: String? = null,
    val seen: Boolean,
    val flagged: Boolean,
    val answered: Boolean,
    val hasAttachments: Boolean = false,
    val bodyLoaded: Boolean = false,
    @ColumnInfo(defaultValue = "") val bccList: String = "",
    /** Null: not linked yet. */
    val conversationId: Long? = null,
    /** When a search on the server brought it. It lies outside the part of the folder that is kept in step; null for all others. */
    val foundAt: Long? = null,
    /** The stored text is only the beginning, because the message is huge. */
    @ColumnInfo(defaultValue = "0") val bodyCut: Boolean = false,
    /** The headers List-Unsubscribe and List-Unsubscribe-Post, for waysToUnsubscribe. Null also for messages that came before stage 6. */
    val unsubscribe: String? = null,
    val unsubscribePost: String? = null,
    /** When the sender's server has confirmed that no more will come. */
    val unsubscribedAt: Long? = null,
) {
    override fun toString() = "MessageEntity($id)"
}

@Entity(
    tableName = "attachments",
    foreignKeys = [ForeignKey(MessageEntity::class, ["id"], ["messageId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("messageId")],
)
data class AttachmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val messageId: Long,
    val section: String,
    val name: String,
    val mimeType: String,
    val encoding: String,
    val size: Long,
    val contentId: String?,
    val inline: Boolean,
    val loaded: Boolean = false,
) {
    override fun toString() = "AttachmentEntity($id)"
}

/** A flag the user has changed and the server does not have yet. */
@Entity(
    tableName = "pending_changes",
    foreignKeys = [ForeignKey(MessageEntity::class, ["id"], ["messageId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("messageId", "flag", unique = true)],
)
data class PendingChange(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val messageId: Long,
    val flag: MessageFlag,
    val value: Boolean,
)

/** What a list shows of a message. */
data class MessageRow(
    val id: Long,
    val accountId: Long,
    val folderId: Long,
    val fromName: String?,
    val fromAddress: String?,
    val subject: String?,
    val preview: String?,
    val receivedAt: Long,
    val seen: Boolean,
    val flagged: Boolean,
    val hasAttachments: Boolean,
    val toList: String,
    val conversationId: Long?,
    val messageIdHeader: String?,
) {
    override fun toString() = "MessageRow($id)"
}

data class FolderRow(
    val id: Long,
    val accountId: Long,
    val name: String,
    val kind: FolderKind,
    val complete: Boolean,
    val fetchedAt: Long?,
    val unread: Int,
)

data class LocalFlags(val id: Long, val uid: Long, val seen: Boolean, val flagged: Boolean, val answered: Boolean)
