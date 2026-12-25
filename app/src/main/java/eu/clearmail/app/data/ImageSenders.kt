package eu.clearmail.app.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** The images in the messages of this sender are loaded without asking, except in spam. */
@Entity(tableName = "image_senders")
data class ImageSender(@PrimaryKey @ColumnInfo(collate = ColumnInfo.NOCASE) val address: String) {
    override fun toString() = "ImageSender"
}

@Dao
interface ImageSenderDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun allow(sender: ImageSender)

    @Query("DELETE FROM image_senders WHERE address = :address")
    suspend fun remove(address: String)

    @Query("SELECT EXISTS (SELECT 1 FROM image_senders WHERE address = :address)")
    suspend fun allowed(address: String): Boolean

    @Query("SELECT * FROM image_senders ORDER BY address")
    fun observeAll(): Flow<List<ImageSender>>
}
