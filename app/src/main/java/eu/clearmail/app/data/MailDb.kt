package eu.clearmail.app.data

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [AccountEntity::class, FolderEntity::class, MessageEntity::class, AttachmentEntity::class, PendingChange::class,
        IdentityEntity::class, OutgoingEntity::class, OutgoingAttachmentEntity::class, StaleDraft::class, Correspondent::class],
    version = 2,
)
abstract class MailDb : RoomDatabase() {
    abstract fun accounts(): AccountDao
    abstract fun folders(): FolderDao
    abstract fun messages(): MessageDao
    abstract fun pending(): PendingDao
    abstract fun outgoing(): OutgoingDao
    abstract fun identities(): IdentityDao
    abstract fun correspondents(): CorrespondentDao
    abstract fun suggestions(): SuggestionDao
}
