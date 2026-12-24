package eu.clearmail.app.push

import eu.clearmail.app.mail.PushHost
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** Time passes only when a test says so. */
class FakePushHost : PushHost {
    class Timer(val millis: Long, val onTime: () -> Unit) {
        @Volatile var open = true
    }

    val timers = CopyOnWriteArrayList<Timer>()
    val awake = AtomicInteger()
    override val refreshMillis = 1_440_000L

    override fun startTimer(millis: Long, onTime: () -> Unit): AutoCloseable {
        val timer = Timer(millis, onTime).also(timers::add)
        return AutoCloseable { timer.open = false }
    }

    override fun stayAwake() {
        awake.incrementAndGet()
    }

    override fun maySleep() {
        awake.decrementAndGet()
    }

    /** The timer that is running, as if its time was over. */
    fun timeIsOver() = timers.last { it.open }.onTime()
}
