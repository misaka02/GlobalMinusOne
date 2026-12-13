package com.example.globalminusone.data.security

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Shared AndroidKeyStore AES-256-GCM secret helper used by cloud sync credential stores.
 * Each store supplies its own stable [alias] so existing encrypted fields stay readable.
 */
internal class AndroidKeyStoreSecretBox(
    private val alias: String,
    private val logTag: String
) {
    private val keyLock = Any()

    private fun getOrCreateKey(): SecretKey = synchronized(keyLock) {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(alias, null) as? SecretKey
        if (existing != null) return@synchronized existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        gen.generateKey()
    }

    fun encryptOrNull(raw: String): String? {
        if (raw.isEmpty()) return ""
        return try {
            SecretCipherEnvelope.encryptWithKey(raw, getOrCreateKey())
        } catch (e: GeneralSecurityException) {
            Log.w(logTag, "Failed encrypting secret", e)
            null
        } catch (e: IllegalStateException) {
            Log.w(logTag, "Keystore unavailable", e)
            null
        } catch (e: IOException) {
            Log.w(logTag, "Keystore I/O error", e)
            null
        } catch (e: ProviderException) {
            Log.w(logTag, "Keystore provider error", e)
            null
        }
    }

    fun decryptOrEmpty(stored: String): String {
        if (stored.isBlank() || !SecretCipherEnvelope.isEncrypted(stored)) return ""
        return try {
            SecretCipherEnvelope.decryptWithKey(stored, getOrCreateKey())
        } catch (e: GeneralSecurityException) {
            Log.w(logTag, "Failed decrypting secret", e)
            ""
        } catch (e: IllegalArgumentException) {
            Log.w(logTag, "Corrupt secret envelope", e)
            ""
        } catch (e: IOException) {
            Log.w(logTag, "Keystore I/O decrypt error", e)
            ""
        } catch (e: ProviderException) {
            Log.w(logTag, "Keystore provider decrypt error", e)
            ""
        }
    }

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"

        fun putOrRemove(editor: SharedPreferences.Editor, key: String, value: String) {
            if (value.isEmpty()) editor.remove(key) else editor.putString(key, value)
        }
    }
}
