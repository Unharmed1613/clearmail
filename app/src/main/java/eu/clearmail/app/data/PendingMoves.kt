package eu.clearmail.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * A message the user has moved and the server has not. Until then it keeps its folder and uid; only the lists show it at the target.
 * [targetFolderId] null: delete for good. So when the target folder disappears, this row must go too (CASCADE) and not become null.
 * [handedTo]: the folder the server was last asked to move it to, while its answer is missing. The message may lie there already.
 */
@Entity(
    tableName = "pending_moves",
    foreignKeys = [
        ForeignKey(MessageEntity::class, ["id"], ["messageId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(FolderEntity::class, ["id"], ["targetFolderId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("messageId", unique = true), Index("targetFolderId")],
)
data class PendingMove(@PrimaryKey(autoGenerate = true) val id: Long = 0, val messageId: Long, val targetFolderId: Long?, val handedTo: Long? = null)

/** Where a message lies on the server and, if a move waits, where it shall go. */
class PlaceRow(val messageId: Long, val accountId: Long, val folderId: Long, val moveId: Long?, val targetFolderId: Long?, val handedTo: Long?) {
    /** Null: deleted for good. */
    val shownFolderId get() = if (moveId == null) folderId else targetFolderId
}

class MoveRow(
    val id: Long, val messageId: Long, val folderId: Long, val uid: Long, val messageIdHeader: String?, val targetFolderId: Long?, val handedTo: Long?,
)

@Dao
interface MoveDao {
    /** Replaces earlier moves of the messages. They then have new ids. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(moves: List<PendingMove>)

    @Query("SELECT * FROM pending_moves WHERE messageId = :messageId")
    suspend fun of(messageId: Long): PendingMove?

    /** At most 500 ids. */
    @Query(
        """SELECT m.id AS messageId, f.accountId, m.folderId, p.id AS moveId, p.targetFolderId, p.handedTo FROM messages m
           JOIN folders f ON f.id = m.folderId LEFT JOIN pending_moves p ON p.messageId = m.id WHERE m.id IN (:messageIds)""",
    )
    suspend fun places(messageIds: List<Long>): List<PlaceRow>

    @Query(
        """SELECT p.id, p.messageId, m.folderId, m.uid, m.messageIdHeader, p.targetFolderId, p.handedTo FROM pending_moves p
           JOIN messages m ON m.id = p.messageId JOIN folders f ON f.id = m.folderId WHERE f.accountId = :accountId ORDER BY p.id""",
    )
    suspend fun ofAccount(accountId: Long): List<MoveRow>

    /** At most 500 ids. */
    @Query("UPDATE pending_moves SET handedTo = :folderId WHERE id IN (:ids)")
    suspend fun setHandedTo(ids: List<Long>, folderId: Long?)

    /** At most 500 ids. */
    @Query("DELETE FROM pending_moves WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)

    /** At most 500 ids. */
    @Query("DELETE FROM pending_moves WHERE messageId IN (:messageIds)")
    suspend fun forget(messageIds: List<Long>)
}
