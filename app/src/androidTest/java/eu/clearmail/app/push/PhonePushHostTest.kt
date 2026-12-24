package eu.clearmail.app.push

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhonePushHostTest {
    private val host = PhonePushHost(InstrumentationRegistry.getInstrumentation().targetContext)

    @Test
    fun aTimerRunsOnceAndNotOnTheMainThread() {
        val times = AtomicInteger()
        val main = AtomicBoolean()
        val awake = AtomicBoolean()
        val done = CountDownLatch(1)
        host.startTimer(100) {
            main.set(Looper.myLooper() == Looper.getMainLooper())
            awake.set(host.isAwake)
            times.incrementAndGet()
            done.countDown()
        }.use {
            // Android gives alarms that are not exact some freedom.
            assertTrue(done.await(60, TimeUnit.SECONDS))
            Thread.sleep(300)
        }
        assertEquals(1, times.get())
        assertFalse(main.get())
        assertTrue(awake.get())
    }

    @Test
    fun timersDoNotDisturbEachOther() {
        val closed = AtomicInteger()
        val first = host.startTimer(100) { closed.incrementAndGet() }
        val done = CountDownLatch(1)
        host.startTimer(200) { done.countDown() }.use {
            first.close()
            first.close()
            assertTrue(done.await(60, TimeUnit.SECONDS))
        }
        assertEquals(0, closed.get())
    }

    @Test
    fun thePhoneMaySleepWhenNobodyNeedsItAnyMore() {
        host.maySleep()
        assertFalse(host.isAwake)
        host.stayAwake()
        host.stayAwake()
        host.maySleep()
        Thread.sleep(4_000)
        assertTrue(host.isAwake)
        host.maySleep()
        assertTrue(host.isAwake) // for a moment, in case something else begins
        Thread.sleep(4_000)
        assertFalse(host.isAwake)
        host.maySleep()
        assertFalse(host.isAwake)
    }
}
