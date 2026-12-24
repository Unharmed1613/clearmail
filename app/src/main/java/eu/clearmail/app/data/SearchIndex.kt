package eu.clearmail.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.PrimaryKey

/** The words of a message for the search on the phone. [id] is that of the message. */
@Fts4(tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "message_text")
data class MessageText(
    @PrimaryKey @ColumnInfo(name = "rowid") val id: Long,
    val subject: String,
    val people: String,
    val body: String,
) {
    override fun toString() = "MessageText($id)"
}
