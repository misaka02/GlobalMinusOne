package com.example.globalminusone.ai

import android.content.SharedPreferences
import android.security.keystore.KeyPermanentlyInvalidatedException
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.ai.AiModelPoolConfig
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.security.SecretBox
import com.example.globalminusone.data.security.SecretCipherEnvelope
import com.example.globalminusone.data.security.isTerminalKeystoreInvalidation
import com.example.globalminusone.data.security.ScreenAssistantSecretStore
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.system.ai.getAiPoolApiKeyFromPrefs
import com.example.globalminusone.system.ai.setAiPoolApiKeyInPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import com.example.globalminusone.testsupport.MemoryPreferences

class AiSecretStoreHardeningTest {

    private class CommitTrackingPreferences(initial: Map<String, Any?> = emptyMap()) : SharedPreferences {
        private val delegate = MemoryPreferences(initial)
        var commitCount = 0
            private set
        var applyCount = 0
            private set

        override fun getAll(): MutableMap<String, *> = delegate.all
        override fun getString(key: String?, defValue: String?): String? = delegate.getString(key, defValue)
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            delegate.getStringSet(key, defValues)
        override fun getInt(key: String?, defValue: Int): Int = delegate.getInt(key, defValue)
        override fun getLong(key: String?, defValue: Long): Long = delegate.getLong(key, defValue)
        override fun getFloat(key: String?, defValue: Float): Float = delegate.getFloat(key, defValue)
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = delegate.getBoolean(key, defValue)
        override fun contains(key: String?): Boolean = delegate.contains(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor {
            val inner = delegate.edit()
            return object : SharedPreferences.Editor by inner {
                override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply { inner.putString(key, value) }
                override fun remove(key: String?): SharedPreferences.Editor = apply { inner.remove(key) }
                override fun clear(): SharedPreferences.Editor = apply { inner.clear() }
                override fun commit(): Boolean {
                    commitCount++
                    return inner.commit()
                }
                override fun apply() {
                    applyCount++
                    inner.apply()
                }
            }
        }
    }

    private class JvmAesSecretBox(private val key: SecretKey = generateAesKey()) : SecretBox {
        var failDecryptWith: Throwable? = null
        var failEncrypt: Boolean = false

        override fun encryptOrNull(raw: String): String? {
            if (raw.isEmpty()) return ""
            if (failEncrypt) return null
            return SecretCipherEnvelope.encryptWithKey(raw, key)
        }

        override fun decryptResult(stored: String): Result<String> {
            failDecryptWith?.let { return Result.failure(it) }
            if (stored.isBlank()) return Result.success("")
            return runCatching { SecretCipherEnvelope.decryptWithKey(stored, key) }
        }
    }

    @Test
    fun storesReuseSharedKeystoreBoxAndPreserveExactLegacyAliasesAndKeys() {
        assertEquals("gmo_ai_model_pool_secret_v1", AiModelPoolStore.defaultSecretBox.alias)
        assertEquals("gmo_screen_assistant_secret_v1", ScreenAssistantSecretStore.defaultSecretBox.alias)
        assertEquals("pool_config_json", AiModelPoolStore.KEY_CONFIG_JSON)
        assertEquals("api_key_", AiModelPoolStore.KEY_API_PREFIX)
        assertEquals("llm_api_key", ScreenAssistantSecretStore.KEY_LLM_API)
        assertEquals("vision_llm_api_key", ScreenAssistantSecretStore.KEY_VISION_API)
        assertEquals("custom_ocr_api_key", ScreenAssistantSecretStore.KEY_CUSTOM_OCR_KEY)

        assertTrue(isTerminalKeystoreInvalidation(KeyPermanentlyInvalidatedException("invalidated")))
        assertFalse(isTerminalKeystoreInvalidation(IOException("transient keystore ipc failure")))
        assertFalse(isTerminalKeystoreInvalidation(IllegalStateException("keystore busy")))
    }

    @Test
    fun corruptedPoolConfigIsNeverOverwrittenAndLogsWarning() {
        AppRuntimeLogStore.clearLogs()
        AiModelPoolStore.resetForTest()
        val brokenJson = "{corrupted_pool_json_keep_me"
        val prefs = CommitTrackingPreferences(
            mapOf(
                AiModelPoolStore.KEY_CONFIG_JSON to brokenJson,
                AiModelPoolStore.KEY_API_PREFIX + "existing_profile" to "enc_v1:dummy"
            )
        )
        var bootstrapCalled = false
        val loaded = AiModelPoolStore.loadFromPrefs(
            prefs = prefs,
            fallbackSaConfig = ScreenAssistantConfig(llmBaseUrl = "https://api.example.com/v1"),
            bootstrapProvider = {
                bootstrapCalled = true
                AiModelPoolConfig(
                    profiles = listOf(AiProviderProfile("migrated", "Migrated", "https://api.example.com/v1"))
                )
            }
        )

        assertFalse(bootstrapCalled)
        assertEquals(brokenJson, prefs.getString(AiModelPoolStore.KEY_CONFIG_JSON, null))
        assertEquals(0, prefs.commitCount)
        assertEquals(0, prefs.applyCount)
        assertTrue(loaded.profiles.isEmpty())

        val warn = AppRuntimeLogStore.query(category = RuntimeLogCategory.AI_AGENT, limit = 10)
            .firstOrNull { it.code == "AI_POOL_PARSE_FAIL" }
        assertTrue(warn != null)
        AppRuntimeLogStore.clearLogs()
        AiModelPoolStore.resetForTest()
    }

    @Test
    fun apiKeyDecryptFailureLogsSafeWarningWithoutLeakingPlaintextOrCiphertext() {
        AppRuntimeLogStore.clearLogs()
        val box = JvmAesSecretBox()
        val prefs = CommitTrackingPreferences()
        val secretPlaintext = "sk-super-secret-live-987654321"
        assertTrue(setAiPoolApiKeyInPrefs(prefs, "prof_ds", secretPlaintext, box))
        assertEquals(1, prefs.commitCount)
        assertEquals(0, prefs.applyCount)

        val storedCipher = prefs.getString("api_key_prof_ds", "").orEmpty()
        assertTrue(SecretCipherEnvelope.isEncrypted(storedCipher))
        assertEquals(secretPlaintext, getAiPoolApiKeyFromPrefs(prefs, "prof_ds", box))

        // Simulate Keystore decryption error -> returns empty and logs AI_KEY_DECRYPT_FAIL safely.
        box.failDecryptWith = IOException("Keystore IPC timeout")
        assertEquals("", getAiPoolApiKeyFromPrefs(prefs, "prof_ds", box))

        val warn = AppRuntimeLogStore.query(category = RuntimeLogCategory.AI_AGENT, limit = 10)
            .firstOrNull { it.code == "AI_KEY_DECRYPT_FAIL" }
        assertTrue(warn != null)
        assertTrue(warn!!.message.contains("prof_ds"))
        assertTrue(warn.message.contains("IOException"))
        assertFalse(warn.message.contains(secretPlaintext))
        assertFalse(warn.message.contains(storedCipher.take(16)))
        assertFalse(warn.message.contains("enc_v1:"))

        // persistConfigLocked and ScreenAssistantSecretStore.setSecretInPrefs both commit synchronously.
        AiModelPoolStore.persistConfigLocked(prefs, AiModelPoolConfig())
        assertEquals(2, prefs.commitCount)
        assertEquals(0, prefs.applyCount)

        val saPrefs = CommitTrackingPreferences()
        box.failDecryptWith = null
        assertTrue(ScreenAssistantSecretStore.setSecretInPrefs(saPrefs, ScreenAssistantSecretStore.KEY_LLM_API, "sk-sa-key-1234", box))
        assertEquals(1, saPrefs.commitCount)
        assertEquals(0, saPrefs.applyCount)
        assertEquals("sk-sa-key-1234", ScreenAssistantSecretStore.getSecretFromPrefs(saPrefs, ScreenAssistantSecretStore.KEY_LLM_API, box))
        AppRuntimeLogStore.clearLogs()
    }

    companion object {
        private fun generateAesKey(): SecretKey =
            KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }
}
