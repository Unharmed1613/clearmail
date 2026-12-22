package eu.clearmail.app.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.KeyStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

private const val PASSWORD = "Pässwört ß🎄 1234"

@RunWith(AndroidJUnit4::class)
class CredentialStoreTest {
    private val alias = "clearmail.credentials.test"
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val file = File.createTempFile("credentials", ".preferences_pb", InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
        .also { it.delete() }
    private val store = KeystoreCredentialStore(PreferenceDataStoreFactory.create(scope = scope) { file }, alias)

    private fun deleteKey() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)

    @After
    fun tearDown() {
        scope.cancel()
        file.delete()
        deleteKey()
    }

    @Test
    fun aPasswordComesBackTheSame() = runBlocking {
        store.put(1, PASSWORD)
        store.put(2, "other")
        assertEquals(PASSWORD, store.get(1))
        assertEquals("other", store.get(2))
        store.remove(1)
        assertNull(store.get(1))
        assertEquals("other", store.get(2))
    }

    @Test
    fun theFileDoesNotShowThePassword() = runBlocking {
        store.put(1, PASSWORD)
        val content = file.readBytes()
        for (part in listOf(PASSWORD, "1234")) {
            assertFalse(String(content, Charsets.ISO_8859_1).contains(String(part.toByteArray(), Charsets.ISO_8859_1)))
        }
    }

    @Test
    fun withoutTheKeyThePasswordIsMissingAndCanBeSetAgain() = runBlocking {
        store.put(1, PASSWORD)
        deleteKey()
        assertNull(store.get(1))
        store.put(2, "other")
        assertNull(store.get(1))
        store.put(1, "new")
        assertEquals("new", store.get(1))
    }
}
