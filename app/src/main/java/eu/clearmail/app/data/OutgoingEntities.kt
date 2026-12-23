package eu.clearmail.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** Android cannot read database rows over about 2 MB. */
const val TEXT_LENGTH = 400_000

/**
 * The way of a message: DRAFT, WAITING, SENDING, FILING, deleted.
 * [UNCLEAR]: the connection broke at the end, so it may have been sent. [FILING]: sent, copy not yet in "Sent".
 */
enum class OutgoingState { DRAFT, WAITING, SENDING, UNCLEAR, FAILED, FILING }

enum class OutgoingKind { NEW, REPLY, FORWARD }

enum class SendProblem { NO_CONNECTION, SIGN_IN, CERTIFICATE, SERVER, REFUSED, TOO_LARGE, FILE_MISSING }

/** A sender address of an account. The one with the lowest position is the default. */
@Entity(
    tableName = "identities",
    foreignKeys = [ForeignKey(AccountEntity::class, ["id"], ["accountId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("accountId", "address", unique = true)],
)
data class IdentityEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: Long,
    val name: String,
    @ColumnInfo(collate = ColumnInfo.NOCASE) val address: String,
    val position: Int = 0,
) {
    override fun toString() = "IdentityEntity($id)"
}

/** A message of the user, from the first letter until its copy lies in "Sent". */
@Entity(
    tableName = "outgoing",
    foreignKeys = [
        ForeignKey(AccountEntity::class, ["id"], ["accountId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(IdentityEntity::class, ["id"], ["identityId"], onDelete = ForeignKey.SET_NULL),
        ForeignKey(MessageEntity::class, ["id"], ["sourceId"], onDelete = ForeignKey.SET_NULL),
        // Not CASCADE: a folder that disappears from the server must not take an unsent message with it.
        ForeignKey(FolderEntity::class, ["id"], ["draftFolderId"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("accountId"), Index("identityId"), Index("sourceId"), Index("draftFolderId")],
)
data class OutgoingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: Long,
    /** Null: the default of the account. */
    val identityId: Long? = null,
    val state: OutgoingState = OutgoingState.DRAFT,
    val kind: OutgoingKind = OutgoingKind.NEW,
    /** The message this one answers or forwards. */
    val sourceId: Long? = null,
    val toList: String = "",
    val ccList: String = "",
    val bccList: String = "",
    val subject: String = "",
    val text: String = "",
    val inReplyTo: String? = null,
    val referencesHeader: String? = null,
    /** Given once when the user sends, and the same for every attempt. In a draft: that of an upload without an answer. */
    val messageIdHeader: String? = null,
    val sentAt: Long? = null,
    /** Not before this time. */
    val sendAt: Long? = null,
    val changedAt: Long,
    val problem: SendProblem? = null,
    val serverText: String? = null,
    /** Where the version on the server lies. */
    val draftFolderId: Long? = null,
    val draftUid: Long? = null,
    val draftValidity: Long? = null,
    /** The version on the server is the current one. */
    val uploaded: Boolean = false,
) {
    override fun toString() = "OutgoingEntity($id)"
}

@Entity(
    tableName = "outgoing_attachments",
    foreignKeys = [
        ForeignKey(OutgoingEntity::class, ["id"], ["outgoingId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(AttachmentEntity::class, ["id"], ["sourceAttachmentId"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("outgoingId"), Index("sourceAttachmentId")],
)
data class OutgoingAttachmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val outgoingId: Long,
    val name: String,
    val mimeType: String,
    val size: Long,
    /** Where the file comes from while it is not [ready]. */
    val sourceAttachmentId: Long? = null,
    /** The file is on the phone as a whole. */
    val ready: Boolean = false,
) {
    override fun toString() = "OutgoingAttachmentEntity($id)"
}

/** A draft that still has to be deleted on the server. */
@Entity(
    tableName = "stale_drafts",
    foreignKeys = [ForeignKey(FolderEntity::class, ["id"], ["folderId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("folderId")],
)
data class StaleDraft(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val folderId: Long,
    val uid: Long,
    val uidValidity: Long?,
)

/** Someone the user has written to. */
@Entity(
    tableName = "correspondents",
    primaryKeys = ["accountId", "address"],
    foreignKeys = [ForeignKey(AccountEntity::class, ["id"], ["accountId"], onDelete = ForeignKey.CASCADE)],
)
data class Correspondent(
    val accountId: Long,
    @ColumnInfo(collate = ColumnInfo.NOCASE) val address: String,
    val name: String?,
    val count: Int,
    val lastAt: Long,
) {
    override fun toString() = "Correspondent"
}

/** What a list shows of a message in the outbox or of a draft. */
data class OutgoingRow(
    val id: Long,
    val accountId: Long,
    val state: OutgoingState,
    val toList: String,
    val subject: String,
    val preview: String,
    val changedAt: Long,
    val sendAt: Long?,
    val problem: SendProblem?,
    val serverText: String?,
    val draftFolderId: Long?,
    val draftUid: Long?,
    val hasAttachments: Boolean,
) {
    override fun toString() = "OutgoingRow($id)"
}
