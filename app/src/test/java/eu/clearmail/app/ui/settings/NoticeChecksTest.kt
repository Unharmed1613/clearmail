package eu.clearmail.app.ui.settings

import eu.clearmail.app.notify.NoticeStatus
import eu.clearmail.app.push.PushState
import org.junit.Assert.assertEquals
import org.junit.Test

class NoticeChecksTest {
    private fun checks(
        allowed: Boolean = true, blocked: Set<Long> = emptySet(), restricted: Boolean = false, exempt: Boolean = true,
        push: Set<Long> = emptySet(), states: Map<Long, PushState> = emptyMap(),
    ) = checksOf(NoticeStatus(allowed, blocked), restricted, exempt, push, states)

    @Test
    fun whenAllIsWellThereIsNothing() {
        assertEquals(emptyList<NoticeCheck>(), checks())
        assertEquals(emptyList<NoticeCheck>(), checks(push = setOf(1), states = mapOf(1L to PushState.WAITING)))
    }

    @Test
    fun withoutThePermissionSingleAccountsDoNotMatter() {
        assertEquals(listOf(NoticeCheck.NOT_ALLOWED), checks(allowed = false, blocked = setOf(1)))
        assertEquals(listOf(NoticeCheck.ACCOUNT_BLOCKED), checks(blocked = setOf(1)))
    }

    @Test
    fun theBatteryMattersOnlyForPush() {
        val running = mapOf(1L to PushState.WAITING)
        assertEquals(emptyList<NoticeCheck>(), checks(exempt = false))
        assertEquals(listOf(NoticeCheck.BATTERY_LIMITS_PUSH), checks(exempt = false, push = setOf(1), states = running))
        assertEquals(listOf(NoticeCheck.BACKGROUND_RESTRICTED), checks(restricted = true, exempt = false, push = setOf(1), states = running))
    }

    @Test
    fun pushWithoutAStateDoesNotRun() {
        assertEquals(listOf(NoticeCheck.PUSH_NOT_RUNNING), checks(push = setOf(1, 2), states = mapOf(1L to PushState.WAITING)))
        assertEquals(emptyList<NoticeCheck>(), checks(push = setOf(1), states = mapOf(1L to PushState.NO_CONNECTION)))
    }
}
