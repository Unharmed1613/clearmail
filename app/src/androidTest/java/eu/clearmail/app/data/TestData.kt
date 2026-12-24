package eu.clearmail.app.data

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import eu.clearmail.app.mail.Security
import eu.clearmail.app.mail.ServerConfig

fun testDb(): MailDb =
    Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, MailDb::class.java).build()

fun accountRow(email: String) = AccountEntity(
    email = email,
    incoming = ServerConfig("imap.example.org", 993, Security.TLS, email),
    outgoing = ServerConfig("smtp.example.org", 465, Security.TLS, email),
)

fun folderRow(accountId: Long, kind: FolderKind = FolderKind.INBOX, serverId: String = kind.name) =
    FolderEntity(accountId = accountId, serverId = serverId, name = serverId, kind = kind)

fun messageRow(folderId: Long, uid: Long, receivedAt: Long = uid, subject: String? = "Subject $uid", seen: Boolean = false,
    messageId: String? = "<$uid@example.org>", references: String? = null) =
    MessageEntity(
        folderId = folderId, uid = uid, messageIdHeader = messageId, inReplyTo = null, referencesHeader = references,
        subject = subject, fromName = "Anna Berg", fromAddress = "anna@example.org", toList = "max@example.org", ccList = "",
        replyTo = "", sentAt = receivedAt, receivedAt = receivedAt, size = 1000, seen = seen, flagged = false, answered = false,
    )
