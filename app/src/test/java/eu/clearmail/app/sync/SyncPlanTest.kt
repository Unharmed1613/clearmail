package eu.clearmail.app.sync

import eu.clearmail.app.mail.Flags
import eu.clearmail.app.mail.FolderWindow
import eu.clearmail.app.mail.MessageFlag
import org.junit.Assert.assertEquals
import org.junit.Test

private val UNREAD = Flags(seen = false, flagged = false, answered = false)
private val READ = UNREAD.copy(seen = true)

class SyncPlanTest {
    private val local = listOf(10L, 11L, 12L).associateWith { UNREAD }
    private val nothing = SyncPlan(false, emptySet(), emptyList(), emptyMap())

    private fun window(vararg uids: Long, validity: Long? = 7, complete: Boolean = true, changed: Map<Long, Flags> = emptyMap()) =
        FolderWindow(validity, complete, uids.associate { it to (changed[it] ?: UNREAD) })

    private fun plan(window: FolderWindow, local: Map<Long, Flags> = this.local, pending: Map<Long, Set<MessageFlag>> = emptyMap()) =
        planSync(7, local, pending, window)

    @Test
    fun aNewMessage() = assertEquals(nothing.copy(fetch = listOf(13)), plan(window(10, 11, 12, 13)))

    @Test
    fun newMessagesComeNewestFirst() = assertEquals(listOf(15L, 14L, 13L), plan(window(10, 11, 12, 13, 14, 15)).fetch)

    @Test
    fun deletedOnTheServer() = assertEquals(nothing.copy(delete = setOf(11)), plan(window(10, 12)))

    @Test
    fun theNewestDeletedOnTheServer() = assertEquals(setOf(12L), plan(window(10, 11, complete = false)).delete)

    @Test
    fun outsideTheWindowNothingIsDeleted() = assertEquals(nothing.copy(lowest = 11), plan(window(11, 12, complete = false)))

    @Test
    fun emptied() = assertEquals(setOf(10L, 11L, 12L), plan(window()).delete)

    @Test
    fun emptyButNotComplete() = assertEquals(nothing.copy(lowest = Long.MAX_VALUE), plan(window(complete = false)))

    @Test
    fun theWindowReachesFromItsLowestUidOrToTheEnd() {
        assertEquals(12L, plan(window(12, 13, complete = false)).lowest)
        assertEquals(Long.MIN_VALUE, plan(window(12, 13)).lowest)
    }

    @Test
    fun readElsewhere() = assertEquals(nothing.copy(flags = mapOf(11L to READ)), plan(window(10, 11, 12, changed = mapOf(11L to READ))))

    @Test
    fun readHereAndNotSentYet() {
        val plan = plan(window(10, 11, 12), local + (11L to READ), mapOf(11L to setOf(MessageFlag.SEEN)))
        assertEquals(nothing, plan)
    }

    @Test
    fun aPendingChangeKeepsOnlyItsOwnFlag() {
        val server = mapOf(11L to UNREAD.copy(flagged = true, answered = true))
        val plan = plan(window(10, 11, 12, changed = server), local + (11L to READ), mapOf(11L to setOf(MessageFlag.SEEN)))
        assertEquals(mapOf(11L to Flags(seen = true, flagged = true, answered = true)), plan.flags)
    }

    @Test
    fun answeredHereAndNotSentYet() {
        val plan = plan(window(10, 11, 12), local + (11L to UNREAD.copy(answered = true)), mapOf(11L to setOf(MessageFlag.ANSWERED)))
        assertEquals(nothing, plan)
    }

    @Test
    fun aNewValidityStartsOver() =
        assertEquals(SyncPlan(true, emptySet(), listOf(2, 1), emptyMap()), plan(window(1, 2, validity = 8)))

    @Test
    fun withoutAValidityNothingStartsOver() = assertEquals(nothing, plan(window(10, 11, 12, validity = null)))

    @Test
    fun theFirstFetchIsNoReset() =
        assertEquals(nothing.copy(fetch = listOf(2, 1)), planSync(null, emptyMap(), emptyMap(), window(1, 2)))
}
