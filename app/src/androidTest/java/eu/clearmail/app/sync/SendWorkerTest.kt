package eu.clearmail.app.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import eu.clearmail.app.data.OutgoingEntity
import eu.clearmail.app.data.OutgoingState
import eu.clearmail.app.mail.newMessageId
import eu.clearmail.app.ui.TestApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "a@example.org"

@RunWith(AndroidJUnit4::class)
class SendWorkerTest {
    private val app = TestApp()

    @After
    fun tearDown() = app.close()

    @Test
    fun itSendsOnceThereIsANetwork() = runBlocking {
        app.use()
        val account = app.addAccount(A)
        app.db.outgoing().insert(
            OutgoingEntity(
                accountId = account, state = OutgoingState.WAITING, toList = "anna@example.org", messageIdHeader = newMessageId(A),
                sentAt = 1, sendAt = 1, changedAt = 1,
            ),
        )
        scheduleSending(app.context, 5_000)
        val manager = WorkManager.getInstance(app.context)
        val work = manager.getWorkInfosForUniqueWorkFlow("send").first { it.isNotEmpty() }.single()
        val driver = WorkManagerTestInitHelper.getTestDriver(app.context)!!
        driver.setInitialDelayMet(work.id)
        assertEquals(WorkInfo.State.ENQUEUED, manager.getWorkInfoByIdFlow(work.id).first()!!.state)
        assertTrue(app.sender.attempts.isEmpty())

        driver.setAllConstraintsMet(work.id)
        withTimeout(10_000) { manager.getWorkInfoByIdFlow(work.id).first { it!!.state == WorkInfo.State.SUCCEEDED } }
        assertEquals(1, app.sender.accepted.size)
    }
}
