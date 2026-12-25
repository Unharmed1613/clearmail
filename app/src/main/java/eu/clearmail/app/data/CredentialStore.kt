package eu.clearmail.app.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

interface CredentialStore {
    suspend fun put(accountId: Long, password: String)

    /** Null: missing or no longer readable. */
    suspend fun get(accountId: Long): String?
    suspend fun remove(accountId: Long)

    /** The key for the AI provider, of which there is one at a time. */
    suspend fun putAiKey(key: String)

    /** Null: missing or no longer readable. */
    suspend fun aiKey(): String?
    suspend fun removeAiKey()
}

private const val CIPHER = "AES/GCM/NoPadding"
private const val IV_BYTES = 12
private const val TAG_BITS = 128
private const val AI_KEY = "ai_key"

/**
 * Passwords and the key of the AI provider, encrypted with a key that never leaves the Android Keystore. The key is not tied to the screen lock,
 * so that fetching works in the background.
 */
class KeystoreCredentialStore(
    private val store: DataStore<Preferences>,
    private val alias: String = "clearmail.credentials",
) : CredentialStore {
    override suspend fun put(accountId: Long, password: String) = write("password_$accountId", accountId.toString(), password)
    override suspend fun get(accountId: Long): String? = read("password_$accountId", accountId.toString())
    override suspend fun remove(accountId: Long) = delete("password_$accountId")

    override suspend fun putAiKey(key: String) = write(AI_KEY, AI_KEY, key)
    override suspend fun aiKey(): String? = read(AI_KEY, AI_KEY)
    override suspend fun removeAiKey() = delete(AI_KEY)

    /** [place] is part of the encryption, so that an entry works only where it belongs. */
    private suspend fun write(entry: String, place: String, secret: String) {
        val encrypted = withContext(Dispatchers.IO) {
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.ENCRYPT_MODE, key() ?: createKey()) // the Keystore picks a new IV each time
            cipher.updateAAD(place.toByteArray())
            Base64.encodeToString(cipher.iv + cipher.doFinal(secret.toByteArray()), Base64.NO_WRAP)
        }
        store.edit { it[stringPreferencesKey(entry)] = encrypted }
    }

    private suspend fun read(entry: String, place: String): String? {
        val encrypted = store.data.first()[stringPreferencesKey(entry)] ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val bytes = Base64.decode(encrypted, Base64.NO_WRAP)
                val cipher = Cipher.getInstance(CIPHER)
                cipher.init(Cipher.DECRYPT_MODE, key() ?: return@withContext null, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
                cipher.updateAAD(place.toByteArray())
                String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES))
            } catch (_: GeneralSecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }

    private suspend fun delete(entry: String) {
        store.edit { it.remove(stringPreferencesKey(entry)) }
    }

    private fun key(): SecretKey? =
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(alias, null) as SecretKey?

    private fun createKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }
}
