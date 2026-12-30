package eu.clearmail.app.data

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val NAME = "migration-test.db"

@RunWith(AndroidJUnit4::class)
class MigrationTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), MailDb::class.java)

    @Test
    fun fromStage1() {
        helper.createDatabase(NAME, 1).use { db ->
            for ((id, email) in listOf(1 to "a@example.org", 2 to "b@example.org")) {
                db.execSQL("INSERT INTO accounts VALUES ($id, '$email', $id, NULL, 'imap', 993, 'TLS', 'u', 'smtp', 465, 'TLS', 'u')")
            }
            db.execSQL("INSERT INTO folders VALUES (5, 1, 'INBOX', 'INBOX', 'INBOX', 7, 200, 1, 3)")
            db.execSQL(
                "INSERT INTO messages VALUES (9, 5, 1, NULL, NULL, NULL, 'Hello', NULL, NULL, '', '', '', NULL, 1, 1, NULL, 0, 0, 0, 0, 0)",
            )
        }
        helper.runMigrationsAndValidate(NAME, 2, true, MIGRATION_1_2).use { db ->
            fun rows(query: String) = db.query(query).use { cursor ->
                buildList { while (cursor.moveToNext()) add((0 until cursor.columnCount).joinToString("|") { cursor.getString(it) ?: "null" }) }
            }
            assertEquals(listOf("1|a@example.org|", "2|b@example.org|"), rows("SELECT id, email, signature FROM accounts ORDER BY id"))
            assertEquals(listOf("5|1|7"), rows("SELECT id, accountId, uidValidity FROM folders"))
            assertEquals(listOf("9|Hello|"), rows("SELECT id, subject, bccList FROM messages"))
            assertEquals(
                listOf("1||a@example.org|0", "2||b@example.org|0"),
                rows("SELECT accountId, name, address, position FROM identities ORDER BY accountId"),
            )
        }
    }

    @Test
    fun fromStage2() {
        helper.createDatabase(NAME, 2).use { db ->
            db.execSQL("INSERT INTO accounts VALUES (1, 'a@example.org', 0, NULL, 'Regards', 'imap', 993, 'TLS', 'u', 'smtp', 465, 'TLS', 'u')")
            db.execSQL("INSERT INTO identities VALUES (1, 1, 'Max', 'a@example.org', 0)")
            db.execSQL("INSERT INTO folders VALUES (5, 1, 'INBOX', 'INBOX', 'INBOX', 7, 200, 1, 3)")
            for (uid in 1..250) {
                // Every two reply to one another.
                val reference = if (uid % 2 == 0) "'<${uid - 1}@x>'" else "NULL"
                db.execSQL(
                    "INSERT INTO messages (id, folderId, uid, messageIdHeader, inReplyTo, subject, toList, ccList, replyTo, receivedAt, size, seen, " +
                        "flagged, answered, hasAttachments, bodyLoaded) VALUES ($uid, 5, $uid, '<$uid@x>', $reference, 'S', '', '', '', $uid, 1, 0, 0, 0, 0, 0)",
                )
            }
            for ((id, state) in listOf(1 to "DRAFT", 2 to "WAITING")) {
                db.execSQL(
                    "INSERT INTO outgoing (id, accountId, state, kind, toList, ccList, bccList, subject, text, changedAt, uploaded) " +
                        "VALUES ($id, 1, '$state', 'NEW', '', '', '', 'Kept', 'Text', 1, 0)",
                )
            }
        }
        helper.runMigrationsAndValidate(NAME, 3, true, MIGRATION_2_3).close()

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.databaseBuilder(context, MailDb::class.java, NAME).addMigrations(MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6).build()
        try {
            runBlocking {
                assertEquals("Regards", db.accounts().get(1)!!.signature)
                assertEquals(setOf(1L, 2L), db.outgoing().allIds().toSet())
                assertEquals(250, db.messages().allIds().size)
                suspend fun conversations() = db.messages().allIds().map { db.messages().get(it)!!.conversationId }

                // As when Android ends the app after the first block.
                val links = ConversationLinks(db)
                links.link(db.conversations().unlinkedAfter(0, 100))
                assertEquals(150, conversations().count { it == null })

                links.linkStored()
                assertEquals(0, conversations().count { it == null })
                assertEquals(125, conversations().toSet().size)
            }
        } finally {
            db.close()
            context.deleteDatabase(NAME)
        }
    }

    @Test
    fun fromStage3() {
        helper.createDatabase(NAME, 3).use { db ->
            db.execSQL("INSERT INTO accounts VALUES (1, 'a@example.org', 0, NULL, 'Regards', 'imap', 993, 'TLS', 'u', 'smtp', 465, 'TLS', 'u')")
            db.execSQL("INSERT INTO folders VALUES (5, 1, 'INBOX', 'INBOX', 'INBOX', 7, 200, 1, 3)")
            db.execSQL(
                "INSERT INTO messages (id, folderId, uid, messageIdHeader, subject, toList, ccList, replyTo, receivedAt, size, seen, flagged, " +
                    "answered, hasAttachments, bodyLoaded) VALUES (9, 5, 1, '<1@x>', 'S', '', '', '', 1, 1, 0, 0, 0, 0, 0)",
            )
            db.execSQL("INSERT INTO pending_moves (messageId, targetFolderId) VALUES (9, NULL)")
        }
        helper.runMigrationsAndValidate(NAME, 4, true, MIGRATION_3_4).use { db ->
            fun rows(query: String) = db.query(query).use { cursor ->
                buildList { while (cursor.moveToNext()) add((0 until cursor.columnCount).joinToString("|") { cursor.getString(it) ?: "null" }) }
            }
            assertEquals(listOf("1|Regards|0|0|0|null|0"), rows("SELECT id, signature, push, pushRefused, failures, triedAt, problemTold FROM accounts"))
            // Null: the next fetch takes nothing for new.
            assertEquals(listOf("5|7|3|null"), rows("SELECT id, uidValidity, fetchedAt, newestUid FROM folders"))
            assertEquals(listOf("9|S"), rows("SELECT id, subject FROM messages"))
            assertEquals(1, rows("SELECT id FROM pending_moves").size)
            assertEquals(0, rows("SELECT id FROM announcements").size)
        }
    }

    @Test
    fun fromStage4() {
        helper.createDatabase(NAME, 4).use { db ->
            db.execSQL(
                "INSERT INTO accounts (id, email, position, signature, push, in_host, in_port, in_security, in_username, out_host, out_port, " +
                    "out_security, out_username) VALUES (1, 'a@example.org', 0, 'Regards', 1, 'imap', 993, 'TLS', 'u', 'smtp', 465, 'TLS', 'u')",
            )
            db.execSQL("INSERT INTO folders VALUES (5, 1, 'INBOX', 'INBOX', 'INBOX', 7, 200, 1, 3, 9)")
            db.execSQL(
                "INSERT INTO messages (id, folderId, uid, messageIdHeader, subject, toList, ccList, replyTo, receivedAt, size, seen, flagged, " +
                    "answered, hasAttachments, bodyLoaded) VALUES (9, 5, 1, '<1@x>', 'S', '', '', '', 1, 1, 0, 0, 0, 0, 1)",
            )
            db.execSQL("INSERT INTO announcements (accountId, messageKey, messageId, state, at) VALUES (1, 'k', 9, 'WAITING', 1)")
        }
        helper.runMigrationsAndValidate(NAME, 5, true, MIGRATION_4_5).use { db ->
            fun rows(query: String) = db.query(query).use { cursor ->
                buildList { while (cursor.moveToNext()) add((0 until cursor.columnCount).joinToString("|") { cursor.getString(it) ?: "null" }) }
            }
            assertEquals(listOf("1|Regards|1"), rows("SELECT id, signature, push FROM accounts"))
            assertEquals(listOf("5|7|3|9"), rows("SELECT id, uidValidity, fetchedAt, newestUid FROM folders"))
            assertEquals(listOf("9|S|1|0"), rows("SELECT id, subject, bodyLoaded, bodyCut FROM messages"))
            assertEquals(listOf("k"), rows("SELECT messageKey FROM announcements"))
            assertEquals(0, rows("SELECT address FROM image_senders").size)
        }
    }

    @Test
    fun fromStage5() {
        helper.createDatabase(NAME, 5).use { db ->
            db.execSQL(
                "INSERT INTO accounts (id, email, position, signature, push, in_host, in_port, in_security, in_username, out_host, out_port, " +
                    "out_security, out_username) VALUES (1, 'a@example.org', 0, 'Regards', 1, 'imap', 993, 'TLS', 'u', 'smtp', 465, 'TLS', 'u')",
            )
            db.execSQL("INSERT INTO folders VALUES (5, 1, 'INBOX', 'INBOX', 'INBOX', 7, 200, 1, 3, 9)")
            db.execSQL(
                "INSERT INTO messages (id, folderId, uid, messageIdHeader, subject, toList, ccList, replyTo, receivedAt, size, seen, flagged, " +
                    "answered, hasAttachments, bodyLoaded, bodyCut) VALUES (9, 5, 1, '<1@x>', 'S', '', '', '', 1, 1, 0, 0, 0, 0, 1, 1)",
            )
            db.execSQL("INSERT INTO image_senders VALUES ('anna@example.org')")
        }
        helper.runMigrationsAndValidate(NAME, 6, true, MIGRATION_5_6).use { db ->
            fun rows(query: String) = db.query(query).use { cursor ->
                buildList { while (cursor.moveToNext()) add((0 until cursor.columnCount).joinToString("|") { cursor.getString(it) ?: "null" }) }
            }
            assertEquals(listOf("1|Regards|1"), rows("SELECT id, signature, push FROM accounts"))
            assertEquals(listOf("5|7|3|9"), rows("SELECT id, uidValidity, fetchedAt, newestUid FROM folders"))
            assertEquals(listOf("9|S|1|1|null|null|null"), rows("SELECT id, subject, bodyLoaded, bodyCut, unsubscribe, unsubscribePost, unsubscribedAt FROM messages"))
            assertEquals(listOf("anna@example.org"), rows("SELECT address FROM image_senders"))
        }
    }
}
