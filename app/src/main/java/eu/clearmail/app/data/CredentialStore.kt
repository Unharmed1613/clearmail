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
}

private const val CIPHER = "AES/GCM/NoPadding"
private const val IV_BYTES = 12
private const val TAG_BITS = 128

/**
 * Passwords, encrypted with a key that never leaves the Android Keystore. The key is not tied to the screen lock,
 * so that fetching works in the background.
 */
class KeystoreCredentialStore(
    private val store: DataStore<Preferences>,
    private val alias: String = "clearmail.credentials",
) : CredentialStore {
    private fun entry(accountId: Long) = stringPreferencesKey("password_$accountId")

    override suspend fun put(accountId: Long, password: String) {
        val encrypted = withContext(Dispatchers.IO) {
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.ENCRYPT_MODE, key() ?: createKey()) // the Keystore picks a new IV each time
            cipher.updateAAD(accountId.toString().toByteArray())
            Base64.encodeToString(cipher.iv + cipher.doFinal(password.toByteArray()), Base64.NO_WRAP)
        }
        store.edit { it[entry(accountId)] = encrypted }
    }

    override suspend fun get(accountId: Long): String? {
        val encrypted = store.data.first()[entry(accountId)] ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val bytes = Base64.decode(encrypted, Base64.NO_WRAP)
                val cipher = Cipher.getInstance(CIPHER)
                cipher.init(Cipher.DECRYPT_MODE, key() ?: return@withContext null, GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
                cipher.updateAAD(accountId.toString().toByteArray())
                String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES))
            } catch (_: GeneralSecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }

    override suspend fun remove(accountId: Long) {
        store.edit { it.remove(entry(accountId)) }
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
