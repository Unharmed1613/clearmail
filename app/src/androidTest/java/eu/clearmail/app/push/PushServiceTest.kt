package eu.clearmail.app.push

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.ui.TestApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "a@example.org"

/** The real service, but with invented servers. */
@RunWith(AndroidJUnit4::class)
class PushServiceTest {
    private val app = TestApp()
    private val box = app.servers.of(A)
    private val accounts = app.db.accounts()

    @After
    fun tearDown() = app.close()

    @Suppress("DEPRECATION") // For the services of the app itself it still answers.
    private fun service() = app.context.getSystemService(ActivityManager::class.java).getRunningServices(100)
        .firstOrNull { it.service.className == PushService::class.java.name }

    private suspend fun until(what: suspend () -> Boolean) { while (!what()) delay(50) }

    @Test
    fun itRunsAsLongAsAnAccountUsesPush() = runBlocking(Dispatchers.Default) {
        app.use()
        withTimeout(40_000) {
            val a = app.addAccount(A)
            app.engine.refreshInboxes()
            assertTrue(startPush(app.context))
            delay(300)
            assertEquals(null, service())
            app.launch() // Android lets it start only with a screen
            accounts.setPush(a, true)
            assertTrue(startPush(app.context))
            assertTrue(startPush(app.context))
            until { box.waiting.get() == 1 }
            assertTrue(service()!!.foreground)
            delay(300)
            assertEquals(1, box.waiting.get())
            if (Build.VERSION.SDK_INT >= 34) {
                val info = app.context.packageManager.getServiceInfo(android.content.ComponentName(app.context, PushService::class.java), 0)
                assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE, info.foregroundServiceType)
            }
            if (app.context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
                until { app.context.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == 2 } }
            }
            accounts.setPush(a, false)
            until { service() == null && box.waiting.get() == 0 }
            accounts.setPush(a, true)
            assertTrue(startPush(app.context))
            until { box.waiting.get() == 1 }
            accounts.setPush(a, false)
            until { service() == null }
        }
    }
}
