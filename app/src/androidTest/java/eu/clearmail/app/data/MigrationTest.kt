package eu.clearmail.app.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
}
