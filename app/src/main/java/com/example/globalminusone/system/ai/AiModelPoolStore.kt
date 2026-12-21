package com.example.globalminusone.system.ai

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.ai.AiGenerationParams
import com.example.globalminusone.data.ai.AiModelOverride
import com.example.globalminusone.data.ai.AiModelPoolConfig
import com.example.globalminusone.data.ai.AiModelPoolPolicy
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.ai.ResolvedAiTarget
import com.example.globalminusone.data.ai.encodeGenerationParams
import com.example.globalminusone.data.ai.encodeModelOverride
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.security.AndroidKeyStoreSecretBox
import com.example.globalminusone.data.security.SecretBox
import com.example.globalminusone.data.storage.AppPrefs
import com.example.globalminusone.screenassistant.ScreenAssistantSecretStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/**
 * Encrypted, state_json_v5-isolated store for shared AI provider profiles and API keys.
 * API keys live solely in AndroidKeyStore AES-256-GCM envelopes and are never exported in backups.
 */
internal object AiModelPoolStore {
    private const val TAG = "AiModelPoolStore"
    internal const val KEY_ALIAS = "gmo_ai_model_pool_secret_v1"
    internal const val KEY_CONFIG_JSON = "pool_config_json"
    internal const val KEY_API_PREFIX = "api_key_"

    internal val defaultSecretBox = AndroidKeyStoreSecretBox(
        alias = KEY_ALIAS,
        logTag = TAG,
        logCategory = RuntimeLogCategory.AI_AGENT
    )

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

    internal fun resetForTest() {
        synchronized(lock) {
            _config.value = AiModelPoolConfig()
            loadedOnce = false
            lastFallbackSaConfig = null
        }
    }

    fun rememberFallbackSaConfig(fallbackSaConfig: ScreenAssistantConfig?) {
        if (fallbackSaConfig != null) lastFallbackSaConfig = fallbackSaConfig
    }

    private fun prefs(context: Context) = AppPrefs.open(context, AppPrefs.AI_MODEL_POOL)

    fun load(context: Context, fallbackSaConfig: ScreenAssistantConfig? = null): AiModelPoolConfig {
        rememberFallbackSaConfig(fallbackSaConfig)
        return loadFromPrefs(prefs(context), fallbackSaConfig) { sa ->
            bootstrapFromScreenAssistant(context, sa)
        }
    }

    internal fun loadFromPrefs(
        prefs: SharedPreferences,
        fallbackSaConfig: ScreenAssistantConfig? = null,
        bootstrapProvider: (ScreenAssistantConfig) -> AiModelPoolConfig = { AiModelPoolConfig() }
    ): AiModelPoolConfig {
        rememberFallbackSaConfig(fallbackSaConfig)
        synchronized(lock) {
            val raw = prefs.getString(KEY_CONFIG_JSON, "").orEmpty()
            if (raw.isNotBlank()) {
                val parsedResult = runCatching { json.decodeFromString(AiModelPoolConfig.serializer(), raw) }
                val parsed = parsedResult.getOrNull()
                if (parsed != null) {
                    _config.value = parsed
                    loadedOnce = true
                    return parsed
                }
                val errName = parsedResult.exceptionOrNull()?.javaClass?.simpleName ?: "DecodeError"
                runCatching { Log.w(TAG, "Failed to parse $KEY_CONFIG_JSON ($errName); preserving raw disk config") }
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.AI_AGENT,
                    "AI_POOL_PARSE_FAIL",
                    "模型池配置解析失败($errName)，已保留磁盘原数据避免 API Key 孤立"
                )
                loadedOnce = true
                return _config.value
            }
            val effectiveFallback = fallbackSaConfig ?: lastFallbackSaConfig
            if (!loadedOnce && effectiveFallback != null) {
                val migrated = bootstrapProvider(effectiveFallback)
                if (migrated.profiles.isNotEmpty()) {
                    persistConfigLocked(prefs, migrated)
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
            persistConfigLocked(prefs(context), next)
            loadedOnce = true
        }
    }

    fun updateConfig(context: Context, transform: (AiModelPoolConfig) -> AiModelPoolConfig): AiModelPoolConfig {
        synchronized(lock) {
            val cur = ensureLoaded(context)
            val next = transform(cur)
            persistConfigLocked(prefs(context), next)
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
            persistConfigLocked(prefs(context), nextCfg)
            return true
        }
    }

    fun deleteProfile(context: Context, profileId: String) {
        synchronized(lock) {
            val cur = ensureLoaded(context)
            val remaining = cur.profiles.filterNot { it.id == profileId }
            prefs(context).edit().remove(KEY_API_PREFIX + profileId).commit()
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
            persistConfigLocked(prefs(context), next)
        }
    }

    fun selectActiveModel(context: Context, slot: AiUsageSlot, profileId: String, model: String) {
        synchronized(lock) {
            val cur = ensureLoaded(context)
            persistConfigLocked(prefs(context), AiModelPoolPolicy.selectSlotModel(cur, slot, profileId, model))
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

    fun getApiKey(context: Context, profileId: String): String =
        getAiPoolApiKeyFromPrefs(prefs(context), profileId, defaultSecretBox)

    fun setApiKey(context: Context, profileId: String, rawKey: String): Boolean =
        setAiPoolApiKeyInPrefs(prefs(context), profileId, rawKey, defaultSecretBox)

    internal fun persistConfigLocked(prefs: SharedPreferences, next: AiModelPoolConfig) {
        val ok = prefs.edit()
            .putString(KEY_CONFIG_JSON, json.encodeToString(AiModelPoolConfig.serializer(), next))
            .commit()
        if (!ok) {
            AppRuntimeLogStore.warn(RuntimeLogCategory.AI_AGENT, "AI_POOL_COMMIT_FAIL", "模型池配置同步写盘失败")
        }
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

internal fun getAiPoolApiKeyFromPrefs(
    prefs: SharedPreferences,
    profileId: String,
    secretBox: SecretBox = AiModelPoolStore.defaultSecretBox
): String {
    val raw = prefs.getString(AiModelPoolStore.KEY_API_PREFIX + profileId, "").orEmpty()
    if (raw.isBlank()) return ""
    val result = secretBox.decryptResult(raw)
    if (result.isSuccess) return result.getOrNull().orEmpty()
    val errName = result.exceptionOrNull()?.javaClass?.simpleName ?: "DecryptError"
    AppRuntimeLogStore.warn(
        RuntimeLogCategory.AI_AGENT,
        "AI_KEY_DECRYPT_FAIL",
        "profileId=$profileId error=$errName"
    )
    return ""
}

internal fun setAiPoolApiKeyInPrefs(
    prefs: SharedPreferences,
    profileId: String,
    rawKey: String,
    secretBox: SecretBox = AiModelPoolStore.defaultSecretBox
): Boolean {
    val clean = rawKey.trim()
    if (clean.isEmpty()) {
        return prefs.edit().remove(AiModelPoolStore.KEY_API_PREFIX + profileId).commit()
    }
    val enc = secretBox.encryptOrNull(clean) ?: return false
    return prefs.edit().putString(AiModelPoolStore.KEY_API_PREFIX + profileId, enc).commit()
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
