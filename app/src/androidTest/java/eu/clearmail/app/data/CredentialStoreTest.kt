package eu.clearmail.app.data

import android.util.Base64
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.SecretKey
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
    private val data = PreferenceDataStoreFactory.create(scope = scope) { file }
    private val store = KeystoreCredentialStore(data, alias)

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
    fun theKeyOfTheAiStandsBesideThePasswords() = runBlocking {
        assertNull(store.aiKey())
        store.put(1, PASSWORD)
        store.putAiKey("first")
        store.putAiKey("test-key")
        assertEquals("test-key", store.aiKey())
        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains("test-key"))
        store.remove(1)
        assertEquals("test-key", store.aiKey())
        store.put(1, PASSWORD)
        store.removeAiKey()
        assertNull(store.aiKey())
        assertEquals(PASSWORD, store.get(1))
    }

    /** Written as the versions before the AI did it. */
    @Test
    fun aPasswordStoredEarlierStaysReadable() = runBlocking {
        store.put(2, "makes the key")
        val key = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(alias, null) as SecretKey
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD("1".toByteArray())
        val entry = Base64.encodeToString(cipher.iv + cipher.doFinal(PASSWORD.toByteArray()), Base64.NO_WRAP)
        data.edit { it[stringPreferencesKey("password_1")] = entry }
        assertEquals(PASSWORD, store.get(1))
        // An entry works only in its own place.
        data.edit { it[stringPreferencesKey("ai_key")] = entry }
        assertNull(store.aiKey())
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
