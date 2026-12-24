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
 */
@Entity(
    tableName = "pending_moves",
    foreignKeys = [
        ForeignKey(MessageEntity::class, ["id"], ["messageId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(FolderEntity::class, ["id"], ["targetFolderId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("messageId", unique = true), Index("targetFolderId")],
)
data class PendingMove(@PrimaryKey(autoGenerate = true) val id: Long = 0, val messageId: Long, val targetFolderId: Long?)

@Dao
interface MoveDao {
    /** Replaces an earlier move of the message. It then has a new id. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(move: PendingMove): Long

    @Query("SELECT * FROM pending_moves WHERE messageId = :messageId")
    suspend fun of(messageId: Long): PendingMove?
}
