package com.example.globalminusone.system.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.ai.AiGenerationParams
import com.example.globalminusone.data.ai.AiModelOverride
import com.example.globalminusone.data.ai.AiModelPoolConfig
import com.example.globalminusone.data.ai.encodeGenerationParams
import com.example.globalminusone.data.ai.encodeModelOverride
import com.example.globalminusone.data.ai.AiModelPoolPolicy
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.ai.ResolvedAiTarget
import com.example.globalminusone.data.security.SecretCipherEnvelope
import com.example.globalminusone.data.storage.AppPrefs
import com.example.globalminusone.screenassistant.ScreenAssistantSecretStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Encrypted, state_json_v5-isolated store for shared AI provider profiles and API keys.
 * API keys live solely in AndroidKeyStore AES-256-GCM envelopes and are never exported in backups.
 */
internal object AiModelPoolStore {
    private const val TAG = "AiModelPoolStore"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "gmo_ai_model_pool_secret_v1"
    private const val KEY_CONFIG_JSON = "pool_config_json"
    private const val KEY_API_PREFIX = "api_key_"

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private val _config = MutableStateFlow(AiModelPoolConfig())
    val config: StateFlow<AiModelPoolConfig> = _config.asStateFlow()

    @Volatile
    private var loadedOnce = false
    @Volatile
    private var lastFallbackSaConfig: ScreenAssistantConfig? = null

    init {
        com.example.globalminusone.data.backup.CompanionBackupRegistry.registerPostRestoreListener { ctx ->
            if (loadedOnce) load(ctx)
        }
    }

    fun rememberFallbackSaConfig(fallbackSaConfig: ScreenAssistantConfig?) {
        if (fallbackSaConfig != null) lastFallbackSaConfig = fallbackSaConfig
    }

    private fun prefs(context: Context) = AppPrefs.open(context, AppPrefs.AI_MODEL_POOL)

    @Synchronized
    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    fun load(context: Context, fallbackSaConfig: ScreenAssistantConfig? = null): AiModelPoolConfig {
        rememberFallbackSaConfig(fallbackSaConfig)
        synchronized(lock) {
            val raw = prefs(context).getString(KEY_CONFIG_JSON, "").orEmpty()
            if (raw.isNotBlank()) {
                val parsed = runCatching { json.decodeFromString(AiModelPoolConfig.serializer(), raw) }.getOrNull()
                if (parsed != null) {
                    _config.value = parsed
                    loadedOnce = true
                    return parsed
                }
            }
            val effectiveFallback = fallbackSaConfig ?: lastFallbackSaConfig
            if (!loadedOnce && effectiveFallback != null) {
                val migrated = bootstrapFromScreenAssistant(context, effectiveFallback)
                if (migrated.profiles.isNotEmpty()) {
                    persistConfigLocked(context, migrated)
                    loadedOnce = true
                    return migrated
                }
            }
            loadedOnce = true
            return _config.value
        }
    }

    fun ensureLoaded(context: Context, fallbackSaConfig: ScreenAssistantConfig? = null): AiModelPoolConfig {
        rememberFallbackSaConfig(fallbackSaConfig)
        return if (loadedOnce) _config.value else load(context, fallbackSaConfig ?: lastFallbackSaConfig)
    }

    fun saveConfig(context: Context, next: AiModelPoolConfig) {
        synchronized(lock) {
            persistConfigLocked(context, next)
            loadedOnce = true
        }
    }

    fun updateConfig(context: Context, transform: (AiModelPoolConfig) -> AiModelPoolConfig): AiModelPoolConfig {
        synchronized(lock) {
            val cur = ensureLoaded(context)
            val next = transform(cur)
            persistConfigLocked(context, next)
            return next
        }
    }

    fun upsertProfile(context: Context, profile: AiProviderProfile, newApiKey: String? = null): Boolean {
        if (newApiKey != null && !setApiKey(context, profile.id, newApiKey)) return false
        synchronized(lock) {
            val cur = ensureLoaded(context)
            val cleanModels = (profile.models + profile.selectedModel).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val clean = profile.copy(
                name = profile.name.trim().ifBlank { "AI 接口" },
                baseUrl = profile.baseUrl.trim(),
                models = cleanModels,
                selectedModel = profile.selectedModel.trim().ifBlank { cleanModels.firstOrNull().orEmpty() }
            )
            val exists = cur.profiles.any { it.id == clean.id }
            val nextProfiles = if (exists) cur.profiles.map { if (it.id == clean.id) clean else it } else cur.profiles + clean
            var nextCfg = cur.copy(profiles = nextProfiles)
            if (nextCfg.activeAgentProfileId.isBlank() && clean.selectedModel.isNotBlank()) {
                nextCfg = AiModelPoolPolicy.selectSlotModel(nextCfg, AiUsageSlot.AGENT, clean.id, clean.selectedModel)
            }
            persistConfigLocked(context, nextCfg)
            return true
        }
    }

    fun deleteProfile(context: Context, profileId: String) {
        synchronized(lock) {
            val cur = ensureLoaded(context)
            val remaining = cur.profiles.filterNot { it.id == profileId }
            prefs(context).edit().remove(KEY_API_PREFIX + profileId).apply()
            val fallback = remaining.firstOrNull()
            val next = cur.copy(
                profiles = remaining,
                activeAgentProfileId = if (cur.activeAgentProfileId == profileId) fallback?.id.orEmpty() else cur.activeAgentProfileId,
                activeAgentModel = if (cur.activeAgentProfileId == profileId) fallback?.selectedModel.orEmpty() else cur.activeAgentModel,
                activeTranslateProfileId = if (cur.activeTranslateProfileId == profileId) "" else cur.activeTranslateProfileId,
                activeTranslateModel = if (cur.activeTranslateProfileId == profileId) "" else cur.activeTranslateModel,
                activeVisionProfileId = if (cur.activeVisionProfileId == profileId) "" else cur.activeVisionProfileId,
                activeVisionModel = if (cur.activeVisionProfileId == profileId) "" else cur.activeVisionModel
            )
            persistConfigLocked(context, next)
        }
    }

    fun selectActiveModel(context: Context, slot: AiUsageSlot, profileId: String, model: String) {
        synchronized(lock) {
            val cur = ensureLoaded(context)
            persistConfigLocked(context, AiModelPoolPolicy.selectSlotModel(cur, slot, profileId, model))
        }
    }

    fun resolveCredentialedTarget(
        context: Context,
        slot: AiUsageSlot,
        fallbackSaConfig: ScreenAssistantConfig? = null
    ): Pair<ResolvedAiTarget, String>? {
        val cfg = ensureLoaded(context, fallbackSaConfig)
        val target = AiModelPoolPolicy.resolveActiveTarget(cfg, slot) ?: return null
        val key = getApiKey(context, target.profile.id)
        return target to key
    }

    fun getApiKey(context: Context, profileId: String): String {
        val raw = prefs(context).getString(KEY_API_PREFIX + profileId, "").orEmpty()
        if (raw.isBlank() || !SecretCipherEnvelope.isEncrypted(raw)) return ""
        return try {
            SecretCipherEnvelope.decryptWithKey(raw, getOrCreateKey())
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "Decrypt key failed for $profileId", e); ""
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Malformed key for $profileId", e); ""
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Keystore state failed", e); ""
        } catch (e: IOException) {
            Log.w(TAG, "Keystore IO failed", e); ""
        } catch (e: ProviderException) {
            Log.w(TAG, "Keystore provider failed", e); ""
        }
    }

    fun setApiKey(context: Context, profileId: String, rawKey: String): Boolean {
        val clean = rawKey.trim()
        if (clean.isEmpty()) {
            prefs(context).edit().remove(KEY_API_PREFIX + profileId).apply()
            return true
        }
        return try {
            val enc = SecretCipherEnvelope.encryptWithKey(clean, getOrCreateKey())
            prefs(context).edit().putString(KEY_API_PREFIX + profileId, enc).apply()
            true
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "Encrypt key failed", e); false
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Keystore unavailable", e); false
        } catch (e: IOException) {
            Log.w(TAG, "Keystore IO failed", e); false
        } catch (e: ProviderException) {
            Log.w(TAG, "Keystore provider failed", e); false
        }
    }

    private fun persistConfigLocked(context: Context, next: AiModelPoolConfig) {
        prefs(context).edit().putString(KEY_CONFIG_JSON, json.encodeToString(AiModelPoolConfig.serializer(), next)).apply()
        _config.value = next
    }

    private fun bootstrapFromScreenAssistant(context: Context, sa: ScreenAssistantConfig): AiModelPoolConfig {
        val profiles = mutableListOf<AiProviderProfile>()
        val llmKey = ScreenAssistantSecretStore.getLlmApiKey(context)
        val visionKey = ScreenAssistantSecretStore.getVisionLlmApiKey(context)
        if (llmKey.isNotBlank() && sa.llmBaseUrl.isNotBlank()) {
            val id = "migrated_llm"
            val model = sa.llmModel.trim().ifBlank { "gpt-4o-mini" }
            if (setApiKey(context, id, llmKey)) {
                profiles += AiProviderProfile(
                    id, "识屏翻译迁移接口", sa.llmBaseUrl.trim(), listOf(model), model,
                    supportsVision = false, supportsTools = true
                )
            }
        }
        if (visionKey.isNotBlank() && sa.visionLlmBaseUrl.isNotBlank()) {
            val id = "migrated_vision"
            val model = sa.visionLlmModel.trim().ifBlank { "gpt-4o-mini" }
            if (setApiKey(context, id, visionKey)) {
                profiles += AiProviderProfile(
                    id, "视觉 OCR 迁移接口", sa.visionLlmBaseUrl.trim(), listOf(model), model,
                    supportsVision = true, supportsTools = true
                )
            }
        }
        val first = profiles.firstOrNull()
        val vision = profiles.firstOrNull { it.supportsVision } ?: first
        return AiModelPoolConfig(
            profiles = profiles,
            activeAgentProfileId = first?.id.orEmpty(),
            activeAgentModel = first?.selectedModel.orEmpty(),
            activeTranslateProfileId = profiles.firstOrNull { it.id == "migrated_llm" }?.id.orEmpty(),
            activeTranslateModel = profiles.firstOrNull { it.id == "migrated_llm" }?.selectedModel.orEmpty(),
            activeVisionProfileId = vision?.id.orEmpty(),
            activeVisionModel = vision?.selectedModel.orEmpty()
        )
    }
}

internal fun updateAiGenerationParams(context: Context, params: AiGenerationParams): AiModelPoolConfig =
    AiModelPoolStore.updateConfig(context) { it.copy(generationParamsEncoded = encodeGenerationParams(params)) }

internal fun updateAiDailyCostAlerts(context: Context, alertCny: Double, alertUsd: Double): AiModelPoolConfig =
    AiModelPoolStore.updateConfig(context) {
        it.copy(
            dailyCostAlertCny = alertCny.takeIf { v -> v.isFinite() && v >= 0.0 } ?: 0.0,
            dailyCostAlertUsd = alertUsd.takeIf { v -> v.isFinite() && v >= 0.0 } ?: 0.0
        )
    }

internal fun upsertAiModelOverride(
    context: Context,
    profileId: String,
    model: String,
    override: AiModelOverride?
): AiModelPoolConfig {
    val cleanModel = model.trim()
    if (cleanModel.isEmpty()) return AiModelPoolStore.ensureLoaded(context)
    return AiModelPoolStore.updateConfig(context) { cfg ->
        val nextProfiles = cfg.profiles.map { p ->
            if (p.id != profileId) p
            else {
                val map = LinkedHashMap(p.modelOverridesEncoded)
                if (override == null || isEmptyModelOverride(override)) map.remove(cleanModel)
                else map[cleanModel] = encodeModelOverride(override)
                p.copy(modelOverridesEncoded = map)
            }
        }
        cfg.copy(profiles = nextProfiles)
    }
}

private fun isEmptyModelOverride(ov: AiModelOverride): Boolean =
    ov.supportsVision == null && ov.supportsTools == null && ov.supportsReasoning == null &&
        ov.contextLength <= 0 && ov.inputPricePerMillion == null &&
        ov.outputPricePerMillion == null && ov.cacheReadPricePerMillion == null && ov.currencySymbol == null
