package com.example.globalminusone.data.security

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.storage.AppPrefs
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Local-only API key storage for Screen Assistant OCR & LLM translation.
 * Keys are encrypted with Android Keystore AES-256-GCM and kept strictly isolated from
 * `GlobalMinusOneState` so config sharing / exports never leak secrets.
 * Lives in `data/security` so both `screenassistant/` and `system/ai/` can access it cleanly.
 */
internal object ScreenAssistantSecretStore {
    private const val TAG = "ScreenAssistantSecret"
    internal const val KEY_ALIAS = "gmo_screen_assistant_secret_v1"
    internal const val KEY_LLM_API = "llm_api_key"
    internal const val KEY_VISION_API = "vision_llm_api_key"
    internal const val KEY_CUSTOM_OCR_KEY = "custom_ocr_api_key"

    internal val defaultSecretBox = AndroidKeyStoreSecretBox(
        alias = KEY_ALIAS,
        logTag = TAG,
        logCategory = RuntimeLogCategory.OCR
    )

    private fun prefs(context: Context) = AppPrefs.open(context, AppPrefs.SCREEN_ASSISTANT_SECRETS)

    private fun getSecret(context: Context, keyName: String): String =
        getSecretFromPrefs(prefs(context), keyName, defaultSecretBox)

    internal fun getSecretFromPrefs(
        prefs: SharedPreferences,
        keyName: String,
        secretBox: SecretBox = defaultSecretBox
    ): String {
        val raw = prefs.getString(keyName, "").orEmpty()
        if (raw.isBlank()) return ""
        if (!SecretCipherEnvelope.isEncrypted(raw)) {
            val migrated = setSecretInPrefs(prefs, keyName, raw, secretBox)
            if (!migrated) {
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.OCR,
                    "SA_SECRET_MIGRATION_FAIL",
                    "明文密钥加密迁移失败(key=$keyName)，已保留原值待下次重试"
                )
            }
            return raw.trim()
        }
        return secretBox.decryptResult(raw).getOrNull().orEmpty()
    }

    private fun setSecret(context: Context, keyName: String, rawKey: String): Boolean =
        setSecretInPrefs(prefs(context), keyName, rawKey, defaultSecretBox)

    internal fun setSecretInPrefs(
        prefs: SharedPreferences,
        keyName: String,
        rawKey: String,
        secretBox: SecretBox = defaultSecretBox
    ): Boolean {
        val clean = rawKey.trim()
        if (clean.isEmpty()) {
            return prefs.edit().remove(keyName).commit()
        }
        val encrypted = secretBox.encryptOrNull(clean) ?: return false
        return prefs.edit().putString(keyName, encrypted).commit()
    }

    fun getLlmApiKey(context: Context): String = getSecret(context, KEY_LLM_API)

    fun setLlmApiKey(context: Context, key: String): Boolean = setSecret(context, KEY_LLM_API, key)

    fun getVisionLlmApiKey(context: Context): String = getSecret(context, KEY_VISION_API)

    fun setVisionLlmApiKey(context: Context, key: String): Boolean = setSecret(context, KEY_VISION_API, key)

    fun getCustomOcrApiKey(context: Context): String = getSecret(context, KEY_CUSTOM_OCR_KEY)

    fun setCustomOcrApiKey(context: Context, key: String): Boolean = setSecret(context, KEY_CUSTOM_OCR_KEY, key)

    private val writePool = ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS, LinkedBlockingQueue()) { r ->
        Thread(r, "gmo-sa-secret-io").apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    fun enqueueWrite(context: Context, writeBlock: (Context) -> Boolean, onDoneMain: (Boolean) -> Unit) {
        val app = context.applicationContext
        writePool.execute {
            val saved = runCatchingCancellable { writeBlock(app) }.getOrElse { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.OCR,
                    "SA_SECRET_WRITE_FAIL",
                    err.message ?: err.javaClass.simpleName
                )
                false
            }
            mainHandler.post { onDoneMain(saved) }
        }
    }

    fun maskKey(raw: String): String {
        val clean = raw.trim()
        return when {
            clean.isEmpty() -> "未配置"
            clean.length <= 8 -> "已配置 (${clean.length}字符)"
            else -> "${clean.take(3)}••••${clean.takeLast(4)}"
        }
    }
}
