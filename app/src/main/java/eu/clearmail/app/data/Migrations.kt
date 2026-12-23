package eu.clearmail.app.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Stage 2: writing. The statements are those of app/schemas/.../2.json. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `accounts` ADD COLUMN `signature` TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE `messages` ADD COLUMN `bccList` TEXT NOT NULL DEFAULT ''")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `identities` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `accountId` INTEGER NOT " +
                "NULL, `name` TEXT NOT NULL, `address` TEXT NOT NULL COLLATE NOCASE, `position` INTEGER NOT NULL, FOREIGN " +
                "KEY(`accountId`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_identities_accountId_address` ON `identities` (`accountId`, `address`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `outgoing` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `accountId` INTEGER NOT " +
                "NULL, `identityId` INTEGER, `state` TEXT NOT NULL, `kind` TEXT NOT NULL, `sourceId` INTEGER, `toList` TEXT NOT " +
                "NULL, `ccList` TEXT NOT NULL, `bccList` TEXT NOT NULL, `subject` TEXT NOT NULL, `text` TEXT NOT NULL, `inReplyTo` " +
                "TEXT, `referencesHeader` TEXT, `messageIdHeader` TEXT, `sentAt` INTEGER, `sendAt` INTEGER, `changedAt` INTEGER NOT " +
                "NULL, `problem` TEXT, `serverText` TEXT, `draftFolderId` INTEGER, `draftUid` INTEGER, `draftValidity` INTEGER, " +
                "`uploaded` INTEGER NOT NULL, FOREIGN KEY(`accountId`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE " +
                "CASCADE , FOREIGN KEY(`identityId`) REFERENCES `identities`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL , FOREIGN " +
                "KEY(`sourceId`) REFERENCES `messages`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL , FOREIGN KEY(`draftFolderId`) " +
                "REFERENCES `folders`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_outgoing_accountId` ON `outgoing` (`accountId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_outgoing_identityId` ON `outgoing` (`identityId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_outgoing_sourceId` ON `outgoing` (`sourceId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_outgoing_draftFolderId` ON `outgoing` (`draftFolderId`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `outgoing_attachments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `outgoingId` " +
                "INTEGER NOT NULL, `name` TEXT NOT NULL, `mimeType` TEXT NOT NULL, `size` INTEGER NOT NULL, `sourceAttachmentId` " +
                "INTEGER, `ready` INTEGER NOT NULL, FOREIGN KEY(`outgoingId`) REFERENCES `outgoing`(`id`) ON UPDATE NO ACTION ON " +
                "DELETE CASCADE , FOREIGN KEY(`sourceAttachmentId`) REFERENCES `attachments`(`id`) ON UPDATE NO ACTION ON DELETE SET " +
                "NULL )",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_outgoing_attachments_outgoingId` ON `outgoing_attachments` (`outgoingId`)")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_outgoing_attachments_sourceAttachmentId` ON `outgoing_attachments` " +
                "(`sourceAttachmentId`)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `stale_drafts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `folderId` INTEGER NOT " +
                "NULL, `uid` INTEGER NOT NULL, `uidValidity` INTEGER, FOREIGN KEY(`folderId`) REFERENCES `folders`(`id`) ON UPDATE " +
                "NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_stale_drafts_folderId` ON `stale_drafts` (`folderId`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `correspondents` (`accountId` INTEGER NOT NULL, `address` TEXT NOT NULL COLLATE NOCASE, " +
                "`name` TEXT, `count` INTEGER NOT NULL, `lastAt` INTEGER NOT NULL, PRIMARY KEY(`accountId`, `address`), FOREIGN " +
                "KEY(`accountId`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL("INSERT INTO `identities` (`accountId`, `name`, `address`, `position`) SELECT `id`, '', `email`, 0 FROM `accounts`")
    }
}
