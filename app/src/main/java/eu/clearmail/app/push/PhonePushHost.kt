package eu.clearmail.app.push

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import eu.clearmail.app.mail.PushHost
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

private const val REFRESH = 24 * 60 * 1000L
private const val TIMER = "eu.clearmail.app.PUSH_TIMER"

/** If something hangs, the phone sleeps again after this. */
private const val LONGEST_AWAKE = 10 * 60 * 1000L

/** One thing ends and the next begins a moment later. In between the phone must not fall asleep. */
private const val LINGER = 3_000L

class PhonePushHost(context: Context) : PushHost {
    private val app = context.applicationContext
    private val alarms = app.getSystemService(AlarmManager::class.java)
    private val numbers = AtomicLong()
    private val lock = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "clearmail:push").apply {
        setReferenceCounted(false) // counted here, because a count of its own does not go with a time limit
    }
    private var users = 0

    override val refreshMillis = REFRESH

    /** For tests. */
    internal val isAwake: Boolean get() = lock.isHeld

    @Synchronized
    override fun stayAwake() {
        users++
        lock.acquire(LONGEST_AWAKE)
    }

    @Synchronized
    override fun maySleep() {
        if (users == 0) return
        if (--users == 0) lock.acquire(LINGER)
    }

    @SuppressLint("WakelockTimeout")
    override fun startTimer(millis: Long, onTime: () -> Unit): AutoCloseable {
        val open = AtomicBoolean(true)
        val intent = Intent(TIMER).setPackage(app.packageName).setData(Uri.parse("clearmail:timer/${numbers.incrementAndGet()}"))
        val alarm = PendingIntent.getBroadcast(app, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, received: Intent) {
                if (!open.get()) return
                stayAwake()
                // It may use the network, which Android forbids here.
                thread(name = "push timer") {
                    try {
                        onTime()
                    } finally {
                        maySleep()
                    }
                }
            }
        }
        val filter = IntentFilter(TIMER).apply {
            addDataScheme("clearmail")
            addDataSchemeSpecificPart(intent.data!!.schemeSpecificPart, android.os.PatternMatcher.PATTERN_LITERAL)
        }
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        // Not exact: that needs a permission of its own, and a few minutes more do no harm.
        alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + millis, alarm)
        return AutoCloseable {
            if (open.getAndSet(false)) {
                alarms.cancel(alarm)
                alarm.cancel()
                app.unregisterReceiver(receiver)
            }
        }
    }
}
