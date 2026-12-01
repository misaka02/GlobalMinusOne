package com.example.globalminusone.screenassistant

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Pure AES-GCM envelope helpers (minSdk 26+ `java.util.Base64`) kept testable on host JVM.
 */
internal object SecretCipherEnvelope {
    const val ENCRYPTED_PREFIX = "enc_v1:"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    fun isEncrypted(stored: String): Boolean {
        if (!stored.startsWith(ENCRYPTED_PREFIX)) return false
        val payload = stored.removePrefix(ENCRYPTED_PREFIX)
        val sep = payload.indexOf(':')
        if (sep <= 0 || sep >= payload.length - 1 || payload.indexOf(':', sep + 1) >= 0) return false
        return try {
            val decoder = Base64.getDecoder()
            val iv = decoder.decode(payload.substring(0, sep))
            val cipherBytes = decoder.decode(payload.substring(sep + 1))
            iv.size == GCM_IV_BYTES && cipherBytes.size >= GCM_TAG_BITS / 8
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    fun encryptWithKey(
        plain: String,
        secretKey: SecretKey,
        random: SecureRandom = SecureRandom()
    ): String {
        val iv = ByteArray(GCM_IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        val cipherBytes = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val encoder = Base64.getEncoder()
        return "$ENCRYPTED_PREFIX${encoder.encodeToString(iv)}:${encoder.encodeToString(cipherBytes)}"
    }

    fun decryptWithKey(stored: String, secretKey: SecretKey): String {
        require(isEncrypted(stored)) { "Missing encrypted envelope prefix" }
        val payload = stored.removePrefix(ENCRYPTED_PREFIX)
        val sep = payload.indexOf(':')
        require(sep > 0 && sep < payload.length - 1) { "Malformed encrypted envelope" }
        val decoder = Base64.getDecoder()
        val iv = decoder.decode(payload.substring(0, sep))
        val cipherBytes = decoder.decode(payload.substring(sep + 1))
        require(iv.size == GCM_IV_BYTES) { "Invalid GCM IV length" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
    }
}

/**
 * Local-only API key storage for Screen Assistant OCR & LLM translation.
 * Keys are encrypted with Android Keystore AES-256-GCM and kept strictly isolated from
 * `GlobalMinusOneState` so config sharing / exports never leak secrets.
 */
internal object ScreenAssistantSecretStore {
    private const val TAG = "ScreenAssistantSecret"
    private const val PREFS_NAME = "screen_assistant_secrets"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "gmo_screen_assistant_secret_v1"
    private const val KEY_LLM_API = "llm_api_key"
    private const val KEY_VISION_API = "vision_llm_api_key"
    private const val KEY_CUSTOM_OCR_KEY = "custom_ocr_api_key"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun getSecret(context: Context, keyName: String): String {
        val raw = prefs(context).getString(keyName, "").orEmpty()
        if (raw.isBlank()) return ""
        if (!SecretCipherEnvelope.isEncrypted(raw)) {
            setSecret(context, keyName, raw)
            return raw.trim()
        }
        return try {
            SecretCipherEnvelope.decryptWithKey(raw, getOrCreateKey())
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "Failed to decrypt secret for $keyName", e)
            ""
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Malformed encrypted secret for $keyName", e)
            ""
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Keystore unavailable decrypting $keyName", e)
            ""
        } catch (e: IOException) {
            Log.w(TAG, "Keystore I/O error decrypting $keyName", e)
            ""
        } catch (e: ProviderException) {
            Log.w(TAG, "Keystore provider failure decrypting $keyName", e)
            ""
        }
    }

    private fun setSecret(context: Context, keyName: String, rawKey: String): Boolean {
        val clean = rawKey.trim()
        if (clean.isEmpty()) {
            prefs(context).edit().remove(keyName).apply()
            return true
        }
        return try {
            val encrypted = SecretCipherEnvelope.encryptWithKey(clean, getOrCreateKey())
            prefs(context).edit().putString(keyName, encrypted).apply()
            true
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "Failed to encrypt secret for $keyName", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Invalid secret payload for $keyName", e)
            false
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Keystore unavailable encrypting $keyName", e)
            false
        } catch (e: IOException) {
            Log.w(TAG, "Keystore I/O error encrypting $keyName", e)
            false
        } catch (e: ProviderException) {
            Log.w(TAG, "Keystore provider failure encrypting $keyName", e)
            false
        }
    }

    fun getLlmApiKey(context: Context): String = getSecret(context, KEY_LLM_API)

    fun setLlmApiKey(context: Context, key: String): Boolean = setSecret(context, KEY_LLM_API, key)

    fun getVisionLlmApiKey(context: Context): String = getSecret(context, KEY_VISION_API)

    fun setVisionLlmApiKey(context: Context, key: String): Boolean = setSecret(context, KEY_VISION_API, key)

    fun getCustomOcrApiKey(context: Context): String = getSecret(context, KEY_CUSTOM_OCR_KEY)

    fun setCustomOcrApiKey(context: Context, key: String): Boolean = setSecret(context, KEY_CUSTOM_OCR_KEY, key)

    fun maskKey(raw: String): String {
        val clean = raw.trim()
        return when {
            clean.isEmpty() -> "未配置"
            clean.length <= 8 -> "已配置 (${clean.length}字符)"
            else -> "${clean.take(3)}••••${clean.takeLast(4)}"
        }
    }
}
