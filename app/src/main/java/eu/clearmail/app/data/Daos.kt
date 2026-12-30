package eu.clearmail.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.MessageFlag
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
    /** Fails when the address already exists. */
    @Insert
    suspend fun insert(account: AccountEntity): Long

    @Update
    suspend fun update(account: AccountEntity)

    @Query("SELECT * FROM accounts ORDER BY position, id")
    fun observeAll(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY position, id")
    suspend fun all(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun get(id: Long): AccountEntity?

    @Query("SELECT COUNT(*) FROM accounts WHERE email = :email")
    suspend fun count(email: String): Int

    @Query("SELECT COUNT(*) FROM accounts")
    fun count(): Flow<Int>

    /**
     * How a fetch or another sign-in went; null: well. Only the same problem in a row counts up. A rejected password is always told anew,
     * and it stays rejected until a sign-in works: no other problem says anything about it.
     */
    @Query(
        """UPDATE accounts SET problem = :problem, triedAt = :at,
           failures = CASE WHEN :problem IS NULL THEN 0 WHEN problem = :problem THEN failures + 1 ELSE 1 END,
           problemTold = CASE WHEN :problem IS NULL OR (:problem = 'SIGN_IN' AND problem IS NOT 'SIGN_IN') THEN 0 ELSE problemTold END
           WHERE id = :id AND NOT (problem IS 'SIGN_IN' AND :problem IS NOT NULL AND :problem <> 'SIGN_IN')""",
    )
    suspend fun noteResult(id: Long, problem: MailProblem?, at: Long)

    @Query("UPDATE accounts SET problemTold = 1 WHERE id = :id")
    suspend fun setProblemTold(id: Long)

    @Query("UPDATE accounts SET push = :on, pushRefused = 0 WHERE id = :id")
    suspend fun setPush(id: Long, on: Boolean)

    @Query("UPDATE accounts SET pushRefused = 1 WHERE id = :id")
    suspend fun setPushRefused(id: Long)

    @Query("UPDATE accounts SET signature = :signature WHERE id = :id")
    suspend fun setSignature(id: Long, signature: String)

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface FolderDao {
    @Insert
    suspend fun insert(folder: FolderEntity): Long

    @Query("SELECT * FROM folders WHERE id = :id")
    suspend fun get(id: Long): FolderEntity?

    @Query("SELECT * FROM folders WHERE accountId = :accountId")
    suspend fun ofAccount(accountId: Long): List<FolderEntity>

    @Query(
        """SELECT id, accountId, name, kind, complete, fetchedAt,
           (SELECT COUNT(*) FROM messages m WHERE m.folderId = folders.id AND m.seen = 0 AND m.foundAt IS NULL
              AND NOT EXISTS (SELECT 1 FROM pending_moves p WHERE p.messageId = m.id))
           + (SELECT COUNT(*) FROM pending_moves p JOIN messages m ON m.id = p.messageId WHERE p.targetFolderId = folders.id AND m.seen = 0) AS unread
           FROM folders ORDER BY name COLLATE NOCASE""",
    )
    fun withUnread(): Flow<List<FolderRow>>

    @Query("UPDATE folders SET name = :name, kind = :kind WHERE id = :id")
    suspend fun rename(id: Long, name: String, kind: FolderKind)

    @Query("UPDATE folders SET messageLimit = :limit WHERE id = :id")
    suspend fun setLimit(id: Long, limit: Int)

    @Query("UPDATE folders SET uidValidity = :uidValidity WHERE id = :id")
    suspend fun setUidValidity(id: Long, uidValidity: Long?)

    /** The next fetch then counts as the first one. */
    @Query("UPDATE folders SET newestUid = NULL WHERE id = :id")
    suspend fun forgetNewest(id: Long)

    @Query("UPDATE folders SET complete = :complete, fetchedAt = :at, newestUid = :newestUid WHERE id = :id")
    suspend fun setFetched(id: Long, complete: Boolean, at: Long, newestUid: Long)

    @Query("DELETE FROM folders WHERE id = :id")
    suspend fun delete(id: Long)
}

/** The folder a message is shown in: the one the user has moved it to, even if the server does not know yet. Deleted for good: none. */
private const val SHOWN_FOLDER = "CASE WHEN p.id IS NULL THEN m.folderId ELSE p.targetFolderId END"

/** Of a [MessageRow], from [SHOWN_MESSAGES]. */
internal const val MESSAGE_COLUMNS = """m.id, f.accountId, f.id AS folderId, m.fromName, m.fromAddress, m.subject, m.preview, m.receivedAt,
    m.seen, m.flagged, m.hasAttachments, m.toList, m.conversationId, m.messageIdHeader"""

/** Messages m with the folder f they are shown in and the move p that waits. */
internal const val SHOWN_MESSAGES = "messages m LEFT JOIN pending_moves p ON p.messageId = m.id JOIN folders f ON f.id = $SHOWN_FOLDER"

private const val ROW = "SELECT $MESSAGE_COLUMNS FROM $SHOWN_MESSAGES"

/** What a search on the server has brought stays out of the lists of its folder: between it and the others some are missing. */
private const val LISTED = "(m.foundAt IS NULL OR p.id IS NOT NULL)"

@Dao
interface MessageDao {
    @Query("SELECT id FROM messages")
    suspend fun allIds(): List<Long>

    /** The inboxes of all accounts, newest first. */
    @Query("$ROW WHERE f.kind = 'INBOX' AND $LISTED ORDER BY m.receivedAt DESC, m.uid DESC")
    fun sharedInbox(): Flow<List<MessageRow>>

    /** Without the drafts that are on the phone as well, and those about to be deleted on the server. */
    @Query(
        """$ROW WHERE m.id IN (SELECT id FROM messages WHERE folderId = :folderId UNION SELECT messageId FROM pending_moves WHERE targetFolderId = :folderId)
           AND f.id = :folderId AND $LISTED
           AND NOT EXISTS (SELECT 1 FROM stale_drafts s WHERE s.folderId = m.folderId AND s.uid = m.uid)
           AND NOT EXISTS (SELECT 1 FROM outgoing o WHERE o.draftFolderId = m.folderId AND o.draftUid = m.uid)
           ORDER BY m.receivedAt DESC, m.uid DESC""",
    )
    fun inFolder(folderId: Long): Flow<List<MessageRow>>

    /**
     * The messages of a conversation, oldest first. Those in trash, spam and drafts only when [folderId] is that folder.
     * [messageId]: also without a conversation. The same message can come from several folders.
     */
    @Query(
        """$ROW WHERE (m.conversationId = :conversationId OR m.id = :messageId)
           AND (f.kind NOT IN ('TRASH', 'SPAM', 'DRAFTS') OR f.id = :folderId) ORDER BY m.receivedAt, m.uid""",
    )
    fun ofConversation(conversationId: Long?, messageId: Long, folderId: Long?): Flow<List<MessageRow>>

    /**
     * How many messages the screen of a conversation shows, without those that have only one. Trash, spam and drafts count only
     * when [folderId] is that folder.
     */
    @Query(
        """SELECT m.conversationId, COUNT(DISTINCT COALESCE(m.messageIdHeader, m.id)) AS size
           FROM messages m LEFT JOIN pending_moves p ON p.messageId = m.id JOIN folders f ON f.id = $SHOWN_FOLDER
           WHERE m.conversationId IS NOT NULL AND (f.kind NOT IN ('TRASH', 'SPAM', 'DRAFTS') OR f.id = :folderId)
           GROUP BY m.conversationId HAVING size > 1""",
    )
    fun conversationSizes(folderId: Long?): Flow<List<ConversationSize>>

    /** A message that is there already is left alone; its id is then -1. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(messages: List<MessageEntity>): List<Long>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun get(id: Long): MessageEntity?

    @Query("SELECT * FROM messages WHERE id = :id")
    fun observe(id: Long): Flow<MessageEntity?>

    @Query("SELECT id, uid, seen, flagged, answered FROM messages WHERE folderId = :folderId")
    suspend fun flags(folderId: Long): List<LocalFlags>

    @Query("SELECT id FROM messages WHERE folderId = :folderId")
    suspend fun idsInFolder(folderId: Long): List<Long>

    @Query("SELECT m.id FROM messages m JOIN folders f ON f.id = m.folderId WHERE f.accountId = :accountId")
    suspend fun idsOfAccount(accountId: Long): List<Long>

    @Query("UPDATE messages SET seen = :seen, flagged = :flagged, answered = :answered WHERE id = :id")
    suspend fun setFlags(id: Long, seen: Boolean, flagged: Boolean, answered: Boolean)

    @Query("UPDATE messages SET seen = :value WHERE id = :id")
    suspend fun setSeen(id: Long, value: Boolean)

    @Query("UPDATE messages SET flagged = :value WHERE id = :id")
    suspend fun setFlagged(id: Long, value: Boolean)

    @Query("UPDATE messages SET answered = :value WHERE id = :id")
    suspend fun setAnswered(id: Long, value: Boolean)

    @Query("SELECT id FROM messages WHERE folderId = :folderId AND uid = :uid")
    suspend fun idOf(folderId: Long, uid: Long): Long?

    @Query("UPDATE messages SET bodyLoaded = 1, preview = :preview, hasAttachments = :hasAttachments, bodyCut = :cut WHERE id = :id")
    suspend fun setBodyLoaded(id: Long, preview: String, hasAttachments: Boolean, cut: Boolean)

    /** Of the newest [newest] messages those without a body, up to [maxSize] bytes, newest first. */
    @Query(
        """SELECT id FROM (SELECT * FROM messages WHERE folderId = :folderId ORDER BY receivedAt DESC, uid DESC LIMIT :newest)
           WHERE bodyLoaded = 0 AND size <= :maxSize ORDER BY receivedAt DESC, uid DESC""",
    )
    suspend fun withoutBody(folderId: Long, newest: Int, maxSize: Int): List<Long>

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun delete(id: Long)

    /** What a search has found belongs to the list as soon as the part of the folder that is kept in step reaches down to it. */
    @Query("UPDATE messages SET unsubscribedAt = :at WHERE id = :messageId")
    suspend fun setUnsubscribed(messageId: Long, at: Long)

    @Query("UPDATE messages SET foundAt = NULL WHERE folderId = :folderId AND uid >= :lowest AND foundAt IS NOT NULL")
    suspend fun setInStep(folderId: Long, lowest: Long)

    /** Found by a search on the server before [time], with nothing of the user's waiting. */
    @Query(
        """SELECT id FROM messages m WHERE foundAt < :time AND NOT EXISTS (SELECT 1 FROM pending_changes WHERE messageId = m.id)
           AND NOT EXISTS (SELECT 1 FROM pending_moves WHERE messageId = m.id)""",
    )
    suspend fun foundBefore(time: Long): List<Long>

    /** Where the server has put it. */
    @Query("UPDATE messages SET folderId = :folderId, uid = :uid, foundAt = NULL WHERE id = :id")
    suspend fun setPlace(id: Long, folderId: Long, uid: Long)

    @Insert
    suspend fun insertAttachments(attachments: List<AttachmentEntity>): List<Long>

    @Query("SELECT * FROM attachments WHERE messageId = :messageId ORDER BY id")
    suspend fun attachments(messageId: Long): List<AttachmentEntity>

    @Query("SELECT * FROM attachments WHERE messageId = :messageId ORDER BY id")
    fun observeAttachments(messageId: Long): Flow<List<AttachmentEntity>>

    @Query("SELECT * FROM attachments WHERE id = :id")
    suspend fun attachment(id: Long): AttachmentEntity?

    @Query("UPDATE attachments SET loaded = 1 WHERE id = :id")
    suspend fun setAttachmentLoaded(id: Long)

    @Query("DELETE FROM attachments WHERE messageId = :messageId")
    suspend fun deleteAttachments(messageId: Long)
}

class ConversationSize(val conversationId: Long, val size: Int)

data class PendingRow(val id: Long, val messageId: Long, val folderId: Long, val uid: Long, val flag: MessageFlag, val value: Boolean)

private const val PENDING = """SELECT p.id, p.messageId, m.folderId, m.uid, p.flag, p.value
    FROM pending_changes p JOIN messages m ON m.id = p.messageId JOIN folders f ON f.id = m.folderId"""

@Dao
interface PendingDao {
    /** Replaces an earlier change of the same flag. It then has a new id. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(change: PendingChange)

    @Query("$PENDING WHERE m.folderId = :folderId ORDER BY p.id")
    suspend fun inFolder(folderId: Long): List<PendingRow>

    @Query("$PENDING WHERE f.accountId = :accountId ORDER BY p.id")
    suspend fun ofAccount(accountId: Long): List<PendingRow>

    @Query("DELETE FROM pending_changes WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)
}
