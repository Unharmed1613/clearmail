package eu.clearmail.app.push

import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.mail.MailException
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.Security
import eu.clearmail.app.mail.ServerConfig
import eu.clearmail.app.sync.FakeMessage
import eu.clearmail.app.sync.TestMail
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "a@example.org"
private const val B = "b@example.org"

@RunWith(AndroidJUnit4::class)
class PushTest {
    private val mail = TestMail()
    private val db = mail.db
    private val engine = mail.engine
    private val box = mail.servers.of(A)
    private val network = MutableStateFlow<Long?>(1)
    private val host = FakePushHost()
    @Volatile private var now = 0L
    private val push = Push(db, engine, network, host, settleMillis = 200, clock = { now })
    private var account = 0L
    private lateinit var running: Job

    @After
    fun tearDown() {
        // What still runs must not find the database closed.
        runBlocking { engine.scope.coroutineContext.job.cancelAndJoin() }
        mail.close()
    }

    private fun test(connected: Boolean = true, block: suspend () -> Unit) = mail.test {
        account = mail.account(A)
        db.accounts().setPush(account, true)
        running = engine.scope.launch { push.run() }
        if (connected) awaitQuiet()
        block()
    }

    private suspend fun until(what: suspend () -> Boolean) { while (!what()) delay(20) }
    private fun fetches() = box.log.count { it.startsWith("window INBOX") }

    /** Listening, and the fetch that goes with it is over. */
    private suspend fun awaitQuiet() {
        until { box.waiting.get() == 1 && push.states.value[account] == PushState.WAITING }
        var before = -1
        until { delay(150); (fetches() == before && engine.running.value.isEmpty()).also { before = fetches() } }
        box.log.clear()
    }

    private suspend fun awaitState(state: PushState?, id: Long = account) = push.states.first { it[id] == state }
    private suspend fun open() = db.announcements().open().first().map { it.subject }

    private fun arrive(uid: Long) {
        box.inbox += FakeMessage(uid, size = 300_000)
        box.change()
    }

    @Test
    fun aNewMessageIsFetchedAtOnce() = test {
        arrive(1)
        until { open() == listOf("Subject 1") }
        awaitQuiet()
        assertEquals(1, box.waiting.get())
        assertEquals(0, host.awake.get())
    }

    @Test
    fun whatArrivesDuringAFetchIsNotMissed() = test {
        val answered = CompletableDeferred<Unit>()
        val go = CompletableDeferred<Unit>()
        var first = true
        // The inbox has been read already when the fetch goes on with the sent messages.
        box.before = { if (first && it.startsWith("window Sent")) { first = false; answered.complete(Unit); go.await() } }
        val fetch = engine.scope.launch { engine.refreshInbox(account) }
        answered.await()
        arrive(1)
        delay(500)
        go.complete(Unit)
        fetch.join()
        until { open() == listOf("Subject 1") }
    }

    @Test
    fun whatArrivesBeforeTheServerListensAgainIsNotMissed() = test {
        // Arrives after the change was reported and before the next request to wait; nothing reports it.
        box.before = { if (it.startsWith("await")) { box.before = {}; box.inbox += FakeMessage(2) } }
        arrive(1)
        until { open().size == 2 }
    }

    @Test
    fun anotherNetworkMeansAnotherConnection() = test {
        val opened = box.opened.get()
        network.value = 2
        until { box.log.any { it.startsWith("await") } }
        awaitQuiet()
        assertEquals(1, box.waiting.get())
        assertEquals(2, box.opened.get() - opened) // to wait and to fetch
        assertEquals(box.opened.get() - 1, box.closed.get())
    }

    @Test
    fun withoutANetworkNothingIsTried() = test {
        network.value = null
        awaitState(PushState.NO_CONNECTION)
        val opened = box.opened.get()
        push.retryNow()
        delay(300)
        assertEquals(opened, box.opened.get())
        assertEquals(0, box.waiting.get())
        network.value = 3
        awaitState(PushState.WAITING)
    }

    @Test
    fun eachPauseIsLongerUntilItWorksAgain() = test {
        suspend fun fail(times: Int) {
            box.failWith(MailProblem.NO_CONNECTION)
            box.change()
            repeat(times) { i ->
                until { host.timers.count { it.open } == 1 }
                if (i < times - 1) host.timeIsOver()
                until { i == times - 1 || host.timers.size > i + 1 }
            }
        }
        fail(5)
        assertEquals(listOf(10L, 20L, 40L, 80L, 160L), host.timers.map { it.millis / 1000 })
        assertEquals(PushState.NO_CONNECTION, push.states.value[account])
        box.failWith(null)
        push.retryNow()
        awaitState(PushState.WAITING)
        assertEquals(0, host.timers.count { it.open })
        host.timers.clear()
        fail(1)
        assertEquals(10_000L, host.timers.single().millis)
        until { host.awake.get() == 0 } // a fetch may still be running
    }

    @Test
    fun noPauseIsLongerThanAQuarterOfAnHour() = test {
        box.failWith(MailProblem.NO_CONNECTION)
        box.change()
        repeat(9) { i ->
            until { host.timers.size == i + 1 }
            host.timeIsOver()
        }
        until { host.timers.size == 10 }
        assertEquals(15 * 60 * 1000L, host.timers.last().millis)
    }

    @Test
    fun manyChangesMakeFewFetches() = test {
        repeat(20) {
            box.change()
            delay(10)
        }
        awaitQuietAfter()
        assertTrue("${lastFetches}", lastFetches in 1..2)
    }

    private var lastFetches = 0
    private suspend fun awaitQuietAfter() {
        until { fetches() > 0 }
        delay(800)
        lastFetches = fetches()
    }

    @Test
    fun aRejectedPasswordIsTriedOnceUntilThereIsANewOne() = test {
        box.failWith(MailProblem.SIGN_IN)
        val opened = box.opened.get()
        box.change()
        awaitState(PushState.SIGN_IN)
        delay(500)
        push.retryNow()
        delay(300)
        assertEquals(opened, box.opened.get()) // the connection was open, only its next request was rejected
        assertEquals(MailProblem.SIGN_IN, db.accounts().get(account)!!.problem)
        box.failWith(null)
        engine.changePassword(account, "new")
        awaitState(PushState.WAITING)
    }

    @Test
    fun aServerWithoutPushDoesNotDisturbTheOthers() = test {
        mail.servers.of(B).canPush = false
        val b = mail.account(B)
        db.accounts().setPush(b, true)
        until { db.accounts().get(b)!!.pushRefused }
        until { b !in push.states.value }
        val asked = mail.servers.of(B).log.count { it.startsWith("await") }
        assertEquals(1, asked)
        assertEquals(PushState.WAITING, push.states.value[account])
        arrive(1)
        until { open() == listOf("Subject 1") }
        db.accounts().setPush(b, true)
        assertFalse(db.accounts().get(b)!!.pushRefused)
    }

    @Test
    fun withTheLastAccountItEnds() = test {
        val b = mail.account(B)
        db.accounts().setPush(b, true)
        until { mail.servers.of(B).waiting.get() == 1 }
        engine.removeAccount(b)
        until { mail.servers.of(B).waiting.get() == 0 }
        assertTrue(running.isActive)
        db.accounts().setPush(account, false)
        running.join()
        assertEquals(0, box.waiting.get())
        assertEquals(emptyMap<Long, PushState>(), push.states.value)
    }

    @Test
    fun anInboxThatIsNotKnownYetIsFetchedFirst() = mail.test {
        val server = ServerConfig("mail.example.org", 993, Security.TLS, A)
        account = engine.addAccount(eu.clearmail.app.mail.Account(email = A, incoming = server, outgoing = server), "secret")
        db.accounts().setPush(account, true)
        running = engine.scope.launch { push.run() }
        awaitState(PushState.WAITING)
    }

    @Test
    fun aServerThatHangsUpAtOnceIsNotAskedAgainAndAgain() = test {
        box.hangsUp = true
        box.change()
        repeat(4) { i ->
            until { host.timers.size == i + 1 && host.timers.last().open }
            if (i < 3) host.timeIsOver()
        }
        assertEquals(listOf(10L, 20L, 40L, 80L), host.timers.map { it.millis / 1000 })
    }

    @Test
    fun afterALongWaitThePauseIsShortAgain() = test {
        box.failWith(MailProblem.NO_CONNECTION)
        box.change()
        repeat(3) { i ->
            until { host.timers.size == i + 1 && host.timers.last().open }
            if (i < 2) host.timeIsOver()
        }
        box.failWith(null)
        host.timeIsOver()
        awaitQuiet()
        now += 10 * 60 * 1000L
        host.timers.clear()
        box.breakWaiting()
        until { host.timers.size == 1 }
        assertEquals(10_000L, host.timers.single().millis)
    }

    @Test
    fun aFetchThatFailsIsTriedAgainWhileTheServerIsStillHeard() = test {
        box.before = { if (it.startsWith("window INBOX")) throw MailException(MailProblem.NO_CONNECTION) }
        arrive(1)
        until { host.timers.size == 1 }
        host.timeIsOver()
        until { host.timers.size == 2 }
        assertEquals(listOf(10_000L, 20_000L), host.timers.map { it.millis })
        assertEquals(1, box.waiting.get())
        assertEquals(PushState.WAITING, push.states.value[account])
        box.failWith(null)
        host.timeIsOver()
        until { open() == listOf("Subject 1") }
        until { host.timers.none { it.open } }
        assertEquals(2, host.timers.size)
    }
}
