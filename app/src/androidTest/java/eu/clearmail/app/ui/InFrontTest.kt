package eu.clearmail.app.ui

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import eu.clearmail.app.MainActivity
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Whether a message is announced depends on it, so it must not be wrong for a moment. */
@RunWith(AndroidJUnit4::class)
class InFrontTest {
    private val app = TestApp()
    private val seen = CopyOnWriteArrayList<Boolean>()

    @After fun tearDown() = app.close()

    private fun resumed(): MainActivity? {
        var found: MainActivity? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            found = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().firstOrNull()
        }
        return found
    }

    private suspend fun awaitWindow(what: (MainActivity) -> Boolean): MainActivity {
        while (true) resumed()?.takeIf(what)?.let { return it } ?: delay(50)
    }

    @Test
    fun aSecondWindowLeavesTheFirstInFront() = runBlocking(Dispatchers.Default) {
        withTimeout(30_000) {
            app.launch()
            val first = awaitWindow { true }
            val watching = launch(Dispatchers.Unconfined) { app.graph.inFront.collect { seen += it } }
            first.startActivity(Intent(app.context, MainActivity::class.java))
            val second = awaitWindow { it !== first }
            delay(1_000)
            second.finish()
            awaitWindow { it === first }
            delay(1_500)
            app.recreate()
            awaitWindow { it !== first }
            delay(500)
            assertEquals(listOf(true), seen.toList())
            app.scenario!!.close()
            while (app.graph.inFront.value) delay(50)
            watching.cancel()
        }
    }
}
