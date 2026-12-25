package eu.clearmail.app.data

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [AccountEntity::class, FolderEntity::class, MessageEntity::class, AttachmentEntity::class, PendingChange::class,
        IdentityEntity::class, OutgoingEntity::class, OutgoingAttachmentEntity::class, StaleDraft::class, Correspondent::class,
        ConversationEntity::class, ConversationRef::class, PendingMove::class, MessageText::class,
        AnnouncementEntity::class, ImageSender::class],
    version = 5,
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
    abstract fun conversations(): ConversationDao
    abstract fun moves(): MoveDao
    abstract fun search(): SearchDao
    abstract fun announcements(): AnnouncementDao
    abstract fun imageSenders(): ImageSenderDao
}
