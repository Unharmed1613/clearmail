package eu.clearmail.app.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import eu.clearmail.app.ai.AiSettings
import eu.clearmail.app.ai.AiTask
import eu.clearmail.app.sync.FakeCredentials
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

private val OLD = stringSetPreferencesKey("ai_tasks")
private val OFF = stringSetPreferencesKey("ai_tasks_off")

@RunWith(AndroidJUnit4::class)
class SettingsTest {
    private val file = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "settings-${System.nanoTime()}.preferences_pb")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store = PreferenceDataStoreFactory.create(scope = scope) { file }
    private val settings = Settings(store)
    private val all = AiTask.entries.toSet()

    @After
    fun tearDown() {
        scope.cancel()
        file.delete()
    }

    private fun stored(old: Set<String>? = null, off: Set<String>? = null) = runBlocking {
        store.edit {
            it.clear()
            it[stringPreferencesKey("ai_provider")] = "CLAUDE"
            it[stringPreferencesKey("ai_url")] = "https://api.anthropic.com/v1"
            it[stringPreferencesKey("ai_model")] = "m"
            it[booleanPreferencesKey("ai_agreed")] = true
            if (old != null) it[OLD] = old
            if (off != null) it[OFF] = off
        }
        settings.ai.first()!!.tasks
    }

    @Test
    fun newTasksAreOnAndWhatWasTurnedOffStaysOff() {
        assertEquals(all, stored(old = setOf("DRAFT", "REPLY")))
        assertEquals(all - AiTask.DRAFT, stored(old = setOf("REPLY")))
        assertEquals(all - AiTask.DRAFT - AiTask.REPLY, stored(old = emptySet()))
        assertEquals(all - AiTask.SUMMARIZE, stored(off = setOf("SUMMARIZE")))
    }

    @Test
    fun aChangeAfterTheUpdateLeavesNothingOfTheOldSetting() = runBlocking {
        stored(old = setOf("REPLY"))
        AiSettings(settings, FakeCredentials()).setTask(AiTask.DRAFT, true)
        assertEquals(all, settings.ai.first()!!.tasks)
        assertFalse(OLD in store.data.first())
    }

    @Test
    fun theLanguageToTranslateToIsKept() = runBlocking {
        assertNull(settings.translateTo.first())
        settings.setTranslateTo("es")
        settings.setAi(null)
        assertEquals("es", settings.translateTo.first())
    }
}
