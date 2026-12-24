package eu.clearmail.app.ui.list

import eu.clearmail.app.data.MessageRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun row(
    id: Long, conversation: Long? = 1, at: Long = id, name: String? = "Anna", address: String? = "${name?.lowercase()}@example.org", seen: Boolean = true,
    flagged: Boolean = false, attachments: Boolean = false, account: Long = 1, header: String? = "<$id@example.org>",
) = MessageRow(
    id = id, accountId = account, folderId = account, fromName = name, fromAddress = address, subject = "Subject $id", preview = "Preview $id",
    receivedAt = at, seen = seen, flagged = flagged, hasAttachments = attachments, toList = "", conversationId = conversation, messageIdHeader = header,
)

class ConversationsTest {
    private fun one(vararg rows: MessageRow, sizes: Map<Long, Int> = emptyMap()) = conversationsOf(rows.toList(), sizes).single()

    @Test
    fun theNewestMessageDecidesTheOrder() {
        val rows = conversationsOf(listOf(row(4, 1), row(3, 2), row(2, 3), row(1, 2)), emptyMap())
        assertEquals(listOf(1L, 2L, 3L), rows.map { it.key })
        assertEquals(listOf(4L, 3L, 2L), rows.map { it.newest.id })
        assertEquals(setOf(1L, 3L), rows[1].messageIds)
    }

    @Test
    fun oneUnreadMessageMakesTheRowUnread() {
        assertFalse(one(row(2), row(1, seen = false)).seen)
        assertTrue(one(row(2), row(1)).seen)
    }

    @Test
    fun starAndAttachmentOfAnyMessageCount() {
        val with = one(row(2), row(1, flagged = true, attachments = true))
        assertTrue(with.flagged && with.hasAttachments)
        val without = one(row(2), row(1))
        assertFalse(without.flagged || without.hasAttachments)
    }

    @Test
    fun subjectAndPreviewAreThoseOfTheNewest() = one(row(1), row(2)).newest.run {
        assertEquals("Subject 2", subject)
        assertEquals("Preview 2", preview)
    }

    @Test
    fun aMessageThatIsThereTwiceCountsOnce() {
        val row = one(row(2, header = "<x>"), row(1, header = "<x>"))
        assertEquals(1, row.size)
        assertEquals(setOf(1L, 2L), row.messageIds)
    }

    @Test
    fun theSizeAlsoCountsMessagesInOtherFolders() {
        assertEquals(5, one(row(2), row(1), sizes = mapOf(1L to 5)).size)
        assertEquals(2, one(row(2), row(1)).size)
    }

    @Test
    fun accountsAreKeptApart() {
        val rows = conversationsOf(listOf(row(2, 7, account = 2), row(1, 3, account = 1)), emptyMap())
        assertEquals(listOf(2L, 1L), rows.map { it.accountId })
    }

    @Test
    fun messagesWithoutAConversationStandAlone() {
        val rows = conversationsOf(listOf(row(2, null), row(1, null)), emptyMap())
        assertEquals(listOf(-2L, -1L), rows.map { it.key })
        assertEquals(listOf(1, 1), rows.map { it.size })
    }

    @Test
    fun peopleAreNamedOnceOldestFirst() {
        val row = one(row(4, name = "Eva"), row(3, name = "Anna B.", address = "ANNA@example.org"), row(2, name = "Ben"), row(1, name = "Anna"))
        assertEquals(listOf("Anna", "Ben", "Eva"), row.people)
        assertEquals(listOf("x@example.org"), one(row(1, name = null, address = "x@example.org")).people)
        assertEquals(listOf(""), one(row(1, name = null, address = null)).people)
    }

    @Test
    fun namesAreShortened() {
        assertEquals("Anna, Ben, Eva", namesLine(listOf("Anna", "Ben", "Eva"), "?"))
        assertEquals("Anna … Eva", namesLine(listOf("Anna", "Ben", "Carl", "Eva"), "?"))
        assertEquals("?", namesLine(listOf(""), "?"))
    }

    @Test
    fun fiveThousandMessagesAreGroupedAtOnce() {
        val rows = (5_000L downTo 1L).map { row(it, it % 1_700) }
        conversationsOf(rows, emptyMap()) // the first run also loads the classes
        val start = System.nanoTime()
        assertEquals(1_700, conversationsOf(rows, emptyMap()).size)
        assertTrue((System.nanoTime() - start) / 1_000_000 < 100)
    }

    private fun list(vararg conversations: Pair<Long, Long>) = conversations.map { (key, newest) -> single(row(newest, null)).copy(key = key) }

    @Test
    fun atTheTopNewRowsComeIntoView() {
        val before = list(1L to 1L, 2L to 2L)
        assertEquals(Position(0, 0), positionAfter(before, list(3L to 3L, 1L to 1L, 2L to 2L), 0, 0))
        assertNull(positionAfter(before, before, 0, 0))
        assertNull(positionAfter(emptyList(), before, 0, 0))
    }

    @Test
    fun aRowThatMovesUpDoesNotTakeTheReaderAlong() {
        val before = list(1L to 1L, 2L to 2L, 3L to 3L, 4L to 4L)
        assertEquals(Position(3, 0), positionAfter(before, list(3L to 9L, 1L to 1L, 2L to 2L, 4L to 4L), 2, 40))
        assertNull(positionAfter(before, list(1L to 9L, 2L to 2L, 3L to 3L, 4L to 4L), 2, 40)) // stays by itself
        assertNull(positionAfter(before, list(1L to 1L, 2L to 2L, 4L to 4L), 2, 40)) // was removed
    }
}
