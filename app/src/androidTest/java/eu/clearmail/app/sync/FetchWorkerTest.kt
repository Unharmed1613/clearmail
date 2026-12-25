package eu.clearmail.app.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.MessageFlag
import eu.clearmail.app.ui.TestApp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "a@example.org"
private const val B = "b@example.org"

@RunWith(AndroidJUnit4::class)
class FetchWorkerTest {
    private val app = TestApp()
    private val manager = WorkManager.getInstance(app.context)

    @After
    fun tearDown() = app.close()

    private fun test(block: suspend () -> Unit) = runBlocking(Dispatchers.Default) {
        app.use()
        withTimeout(20_000) { block() }
    }

    private suspend fun work() = assertEquals(ListenableWorker.Result.success(), TestListenableWorkerBuilder<FetchWorker>(app.context.applicationContext).build().doWork())
    private suspend fun inbox() = app.db.messages().sharedInbox().first().map { it.subject }
    private suspend fun states(name: String) = manager.getWorkInfosForUniqueWorkFlow(name).first().map { it.state }

    @Test
    fun itFetchesAllAccounts() = test {
        app.addAccount(A)
        app.addAccount(B)
        app.servers.of(A).inbox += FakeMessage(1, "in a")
        app.servers.of(B).inbox += FakeMessage(2, "in b")
        assertNull(app.settings.backgroundFetchAt.first())
        work()
        assertEquals(listOf("in b", "in a"), inbox())
        assertNotNull(app.settings.backgroundFetchAt.first())
    }

    @Test
    fun oneThatFailsDoesNotStopTheOther() = test {
        app.addAccount(A)
        app.addAccount(B)
        app.servers.of(A).failWith(MailProblem.NO_CONNECTION)
        app.servers.of(B).inbox += FakeMessage(2, "in b")
        work()
        assertEquals(listOf("in b"), inbox())
    }

    @Test
    fun theTimeStaysWhenNoAccountCouldBeFetched() = test {
        app.addAccount(A)
        app.addAccount(B)
        app.settings.setBackgroundFetchAt(5)
        for (name in listOf(A, B)) app.servers.of(name).failWith(MailProblem.NO_CONNECTION)
        work()
        assertEquals(5L, app.settings.backgroundFetchAt.first())
        app.servers.of(B).failWith(null)
        work()
        assertTrue(app.settings.backgroundFetchAt.first()!! > 5)
    }

    @Test
    fun aRejectedPasswordIsTriedTwiceAndThenRarely() = test {
        val a = app.addAccount(A)
        val box = app.servers.of(A)
        box.failWith(MailProblem.SIGN_IN)
        repeat(4) { work() }
        assertEquals(2, box.opened.get())
        app.engine.refreshInboxes()
        assertEquals(3, box.opened.get())
        app.db.accounts().noteResult(a, MailProblem.SIGN_IN, System.currentTimeMillis() - 7 * 60 * 60 * 1000L)
        box.failWith(null)
        work()
        assertEquals(4, box.opened.get())
        val account = app.db.accounts().get(a)!!
        assertNull(account.problem)
        assertEquals(0, account.failures)
    }

    @Test
    fun onlyTheSameProblemInARowCounts() = test {
        val a = app.addAccount(A)
        suspend fun failures() = app.db.accounts().get(a)!!.failures
        repeat(3) { app.db.accounts().noteResult(a, MailProblem.NO_CONNECTION, 1) }
        assertEquals(3, failures())
        app.db.accounts().noteResult(a, MailProblem.SIGN_IN, 1)
        assertEquals(1, failures())
    }

    @Test
    fun whoEndsItLeavesNoAccountLocked() = test {
        val a = app.addAccount(A)
        val box = app.servers.of(A)
        val started = CompletableDeferred<Unit>()
        val go = CompletableDeferred<Unit>()
        box.before = { started.complete(Unit); go.await() }
        val job = app.graph.scope.launch { work() }
        started.await()
        job.cancelAndJoin()
        box.inbox += FakeMessage(1)
        go.complete(Unit)
        app.engine.refreshInbox(a)
        assertEquals(1, inbox().size)
        assertEquals(emptySet<Long>(), app.engine.running.value)
    }

    @Test
    fun itIsScheduledWhileThereIsAnAccount() = test {
        val job = app.graph.scope.launch { keepFetching(app.context, app.db) }
        assertEquals(emptyList<WorkInfo.State>(), states("fetch"))
        val a = app.addAccount(A)
        manager.getWorkInfosForUniqueWorkFlow("fetch").first { infos -> infos.any { it.state == WorkInfo.State.ENQUEUED } }
        app.engine.removeAccount(a)
        manager.getWorkInfosForUniqueWorkFlow("fetch").first { infos -> infos.none { !it.state.isFinished } }
        job.cancelAndJoin()
    }

    @Test
    fun changesWaitForANetwork() = test {
        val a = app.addAccount(A)
        app.servers.of(A).inbox += FakeMessage(1)
        app.engine.refreshInbox(a)
        val id = app.db.messages().idOf(app.db.folders().ofAccount(a).single { it.kind == FolderKind.INBOX }.id, 1)!!
        app.engine.setFlag(setOf(id), MessageFlag.SEEN, true)
        scheduleChanges(app.context)
        val work = manager.getWorkInfosForUniqueWorkFlow("changes").first { it.isNotEmpty() }.single()
        assertEquals(WorkInfo.State.ENQUEUED, work.state)
        assertEquals(false, app.servers.of(A).inbox.single().flags.seen)
        WorkManagerTestInitHelper.getTestDriver(app.context)!!.setAllConstraintsMet(work.id)
        manager.getWorkInfoByIdFlow(work.id).first { it!!.state == WorkInfo.State.SUCCEEDED }
        assertEquals(true, app.servers.of(A).inbox.single().flags.seen)
    }

    @Test
    fun withoutAConnectionARejectedPasswordStaysRejected() = test {
        val a = app.addAccount(A)
        val now = System.currentTimeMillis()
        suspend fun note(problem: MailProblem?) = app.db.accounts().noteResult(a, problem, now)
        repeat(2) { note(MailProblem.SIGN_IN) }
        app.db.accounts().setProblemTold(a)
        note(MailProblem.NO_CONNECTION)
        note(MailProblem.SERVER)
        val account = app.db.accounts().get(a)!!
        assertEquals(listOf(MailProblem.SIGN_IN, 2, true), listOf(account.problem, account.failures, account.problemTold))
        assertEquals(false, dueInBackground(account.problem, account.failures, account.triedAt, now + 1))
        note(null)
        assertNull(app.db.accounts().get(a)!!.problem)
    }
}
