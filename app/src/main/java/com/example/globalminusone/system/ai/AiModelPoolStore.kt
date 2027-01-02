package com.example.globalminusone.system.ai

import android.content.Context
import android.content.SharedPreferences
import com.example.globalminusone.core.async.runCatchingCancellable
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
import com.example.globalminusone.data.ai.findModelOverride
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.security.AndroidKeyStoreSecretBox
import com.example.globalminusone.data.security.SecretBox
import com.example.globalminusone.data.security.ScreenAssistantSecretStore
import com.example.globalminusone.data.storage.AppPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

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
    private var diskConfigCorrupt = false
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
            diskConfigCorrupt = false
            lastFallbackSaConfig = null
        }
    }

    internal fun isDiskConfigCorrupt(): Boolean = diskConfigCorrupt

    fun rememberFallbackSaConfig(fallbackSaConfig: ScreenAssistantConfig?) {
        if (fallbackSaConfig != null) lastFallbackSaConfig = fallbackSaConfig
    }

    private fun prefs(context: Context) = AppPrefs.open(context, AppPrefs.AI_MODEL_POOL)

    internal data class BootstrapMigrationBundle(
        val config: AiModelPoolConfig,
        val encryptedKeysByProfileId: Map<String, String> = emptyMap()
    )

    fun load(context: Context, fallbackSaConfig: ScreenAssistantConfig? = null): AiModelPoolConfig {
        rememberFallbackSaConfig(fallbackSaConfig)
        return loadFromPrefsWithKeys(prefs(context), fallbackSaConfig) { sa ->
            prepareBootstrapFromScreenAssistant(context, sa, defaultSecretBox)
        }
    }

    internal fun loadFromPrefs(
        prefs: SharedPreferences,
        fallbackSaConfig: ScreenAssistantConfig? = null,
        bootstrapProvider: (ScreenAssistantConfig) -> AiModelPoolConfig = { AiModelPoolConfig() }
    ): AiModelPoolConfig = loadFromPrefsWithKeys(prefs, fallbackSaConfig) { sa ->
        BootstrapMigrationBundle(bootstrapProvider(sa))
    }

    internal fun loadFromPrefsWithKeys(
        prefs: SharedPreferences,
        fallbackSaConfig: ScreenAssistantConfig? = null,
        bootstrapProvider: (ScreenAssistantConfig) -> BootstrapMigrationBundle = { BootstrapMigrationBundle(AiModelPoolConfig()) }
    ): AiModelPoolConfig {
        rememberFallbackSaConfig(fallbackSaConfig)
        synchronized(lock) {
            val raw = prefs.getString(KEY_CONFIG_JSON, "").orEmpty()
            if (raw.isNotBlank()) {
                val parsedResult = runCatchingCancellable { json.decodeFromString(AiModelPoolConfig.serializer(), raw) }
                val parsed = parsedResult.getOrNull()
                if (parsed != null) {
                    _config.value = parsed
                    diskConfigCorrupt = false
                    loadedOnce = true
                    return parsed
                }
                val errName = parsedResult.exceptionOrNull()?.javaClass?.simpleName ?: "DecodeError"
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.AI_AGENT,
                    "AI_POOL_PARSE_FAIL",
                    "模型池配置解析失败($errName)，已保留磁盘原数据并阻断盲写覆盖以防 API Key 孤立"
                )
                diskConfigCorrupt = true
                loadedOnce = true
                return _config.value
            }
            diskConfigCorrupt = false
            val effectiveFallback = fallbackSaConfig ?: lastFallbackSaConfig
            if (!loadedOnce && effectiveFallback != null) {
                val bundle = bootstrapProvider(effectiveFallback)
                if (bundle.config.profiles.isNotEmpty()) {
                    val saved = persistBootstrapBundleLocked(prefs, bundle)
                    loadedOnce = true
                    return if (saved) bundle.config else _config.value
                }
            }
            loadedOnce = true
            return _config.value
        }
    }

    private fun persistBootstrapBundleLocked(prefs: SharedPreferences, bundle: BootstrapMigrationBundle): Boolean {
        val editor = prefs.edit()
            .putString(KEY_CONFIG_JSON, json.encodeToString(AiModelPoolConfig.serializer(), bundle.config))
        bundle.encryptedKeysByProfileId.forEach { (profileId, encrypted) ->
            editor.putString(KEY_API_PREFIX + profileId, encrypted)
        }
        if (!editor.commit()) {
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.AI_AGENT,
                "AI_POOL_BOOTSTRAP_COMMIT_FAIL",
                "从识屏助手原子迁移模型池与密钥失败，未遗留孤儿密钥"
            )
            return false
        }
        diskConfigCorrupt = false
        _config.value = bundle.config
        return true
    }

    fun ensureLoaded(context: Context, fallbackSaConfig: ScreenAssistantConfig? = null): AiModelPoolConfig {
        rememberFallbackSaConfig(fallbackSaConfig)
        return if (loadedOnce) _config.value else load(context, fallbackSaConfig ?: lastFallbackSaConfig)
    }

    fun saveConfig(context: Context, next: AiModelPoolConfig, allowOverwriteCorrupt: Boolean = false): Boolean {
        synchronized(lock) {
            val saved = persistConfigLocked(prefs(context), next, allowOverwriteCorrupt = allowOverwriteCorrupt)
            if (saved) loadedOnce = true
            return saved
        }
    }

    fun updateConfig(context: Context, transform: (AiModelPoolConfig) -> AiModelPoolConfig): AiModelPoolConfig =
        updateConfigInPrefs(prefs(context), loadCurrent = { ensureLoaded(context) }, transform = transform)

    fun tryUpdateConfig(context: Context, transform: (AiModelPoolConfig) -> AiModelPoolConfig): Boolean =
        tryUpdateConfigInPrefs(prefs(context), loadCurrent = { ensureLoaded(context) }, transform = transform)

    internal fun updateConfigInPrefs(
        prefs: SharedPreferences,
        loadCurrent: () -> AiModelPoolConfig = { if (loadedOnce) _config.value else loadFromPrefs(prefs) },
        transform: (AiModelPoolConfig) -> AiModelPoolConfig
    ): AiModelPoolConfig {
        synchronized(lock) {
            val cur = loadCurrent()
            if (diskConfigCorrupt) {
                logCorruptWriteBlocked()
                return cur
            }
            val next = transform(cur)
            return if (persistConfigLocked(prefs, next)) next else _config.value
        }
    }

    internal fun tryUpdateConfigInPrefs(
        prefs: SharedPreferences,
        loadCurrent: () -> AiModelPoolConfig = { if (loadedOnce) _config.value else loadFromPrefs(prefs) },
        transform: (AiModelPoolConfig) -> AiModelPoolConfig
    ): Boolean {
        synchronized(lock) {
            val cur = loadCurrent()
            if (diskConfigCorrupt) {
                logCorruptWriteBlocked()
                return false
            }
            val next = transform(cur)
            return persistConfigLocked(prefs, next)
        }
    }

    fun upsertProfile(context: Context, profile: AiProviderProfile, newApiKey: String? = null): Boolean =
        upsertProfileInPrefs(prefs(context), profile, newApiKey, defaultSecretBox) {
            ensureLoaded(context)
        }

    internal fun upsertProfileInPrefs(
        prefs: SharedPreferences,
        profile: AiProviderProfile,
        newApiKey: String? = null,
        secretBox: SecretBox = defaultSecretBox,
        loadCurrent: () -> AiModelPoolConfig = { if (loadedOnce) _config.value else loadFromPrefs(prefs) }
    ): Boolean = synchronized(lock) {
        val cur = loadCurrent()
        if (diskConfigCorrupt) {
            logCorruptWriteBlocked()
            return@synchronized false
        }
        val clean = sanitizeProfile(profile)
        val keyUpdate = encodeOptionalApiKey(newApiKey, secretBox) ?: return@synchronized false
        val nextCfg = buildConfigAfterProfileUpsert(cur, clean)
        commitConfigWithOptionalKeyLocked(prefs, nextCfg, clean.id, keyUpdate)
    }

    private fun sanitizeProfile(profile: AiProviderProfile): AiProviderProfile {
        val cleanModels = (profile.models + profile.selectedModel).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return profile.copy(
            name = profile.name.trim().ifBlank { "AI 接口" },
            baseUrl = profile.baseUrl.trim(),
            models = cleanModels,
            selectedModel = profile.selectedModel.trim().ifBlank { cleanModels.firstOrNull().orEmpty() }
        )
    }

    private fun encodeOptionalApiKey(newApiKey: String?, secretBox: SecretBox): ApiKeyUpdate? {
        if (newApiKey == null) return ApiKeyUpdate.Unchanged
        val cleanKey = newApiKey.trim()
        if (cleanKey.isEmpty()) return ApiKeyUpdate.Remove
        val encrypted = secretBox.encryptOrNull(cleanKey) ?: return null
        return ApiKeyUpdate.Set(encrypted)
    }

    private fun buildConfigAfterProfileUpsert(cur: AiModelPoolConfig, clean: AiProviderProfile): AiModelPoolConfig {
        val exists = cur.profiles.any { it.id == clean.id }
        val nextProfiles = if (exists) cur.profiles.map { if (it.id == clean.id) clean else it } else cur.profiles + clean
        val nextCfg = cur.copy(profiles = nextProfiles)
        return if (nextCfg.activeAgentProfileId.isBlank() && clean.selectedModel.isNotBlank()) {
            AiModelPoolPolicy.selectSlotModel(nextCfg, AiUsageSlot.AGENT, clean.id, clean.selectedModel)
        } else {
            nextCfg
        }
    }

    private fun commitConfigWithOptionalKeyLocked(
        prefs: SharedPreferences,
        nextCfg: AiModelPoolConfig,
        profileId: String,
        keyUpdate: ApiKeyUpdate
    ): Boolean {
        val editor = prefs.edit()
            .putString(KEY_CONFIG_JSON, json.encodeToString(AiModelPoolConfig.serializer(), nextCfg))
        when (keyUpdate) {
            ApiKeyUpdate.Unchanged -> Unit
            ApiKeyUpdate.Remove -> editor.remove(KEY_API_PREFIX + profileId)
            is ApiKeyUpdate.Set -> editor.putString(KEY_API_PREFIX + profileId, keyUpdate.encrypted)
        }
        if (!editor.commit()) {
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.AI_AGENT,
                "AI_POOL_COMMIT_FAIL",
                "模型池接口与密钥原子落盘失败，已保留原状态"
            )
            return false
        }
        _config.value = nextCfg
        return true
    }

    private sealed interface ApiKeyUpdate {
        data object Unchanged : ApiKeyUpdate
        data object Remove : ApiKeyUpdate
        data class Set(val encrypted: String) : ApiKeyUpdate
    }

    fun deleteProfile(context: Context, profileId: String): Boolean {
        synchronized(lock) {
            val cur = ensureLoaded(context)
            if (diskConfigCorrupt) {
                logCorruptWriteBlocked()
                return false
            }
            val next = buildConfigAfterProfileDelete(cur, profileId)
            val p = prefs(context)
            val ok = p.edit()
                .putString(KEY_CONFIG_JSON, json.encodeToString(AiModelPoolConfig.serializer(), next))
                .remove(KEY_API_PREFIX + profileId)
                .commit()
            if (!ok) {
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.AI_AGENT,
                    "AI_POOL_COMMIT_FAIL",
                    "删除接口配置与密钥原子落盘失败($profileId)，已保留原状态"
                )
                return false
            }
            _config.value = next
            return true
        }
    }

    private fun buildConfigAfterProfileDelete(cur: AiModelPoolConfig, profileId: String): AiModelPoolConfig {
        val remaining = cur.profiles.filterNot { it.id == profileId }
        val fallback = remaining.firstOrNull()
        val agentRemoved = cur.activeAgentProfileId == profileId
        val translateRemoved = cur.activeTranslateProfileId == profileId
        val visionRemoved = cur.activeVisionProfileId == profileId
        return cur.copy(
            profiles = remaining,
            activeAgentProfileId = if (agentRemoved) fallback?.id.orEmpty() else cur.activeAgentProfileId,
            activeAgentModel = if (agentRemoved) fallback?.selectedModel.orEmpty() else cur.activeAgentModel,
            activeTranslateProfileId = if (translateRemoved) "" else cur.activeTranslateProfileId,
            activeTranslateModel = if (translateRemoved) "" else cur.activeTranslateModel,
            activeVisionProfileId = if (visionRemoved) "" else cur.activeVisionProfileId,
            activeVisionModel = if (visionRemoved) "" else cur.activeVisionModel
        )
    }

    fun selectActiveModel(context: Context, slot: AiUsageSlot, profileId: String, model: String): Boolean {
        synchronized(lock) {
            val cur = ensureLoaded(context)
            return persistConfigLocked(prefs(context), AiModelPoolPolicy.selectSlotModel(cur, slot, profileId, model))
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

    fun setApiKey(context: Context, profileId: String, rawKey: String): Boolean = synchronized(lock) {
        setAiPoolApiKeyInPrefs(prefs(context), profileId, rawKey, defaultSecretBox)
    }

    internal fun persistConfigLocked(
        prefs: SharedPreferences,
        next: AiModelPoolConfig,
        allowOverwriteCorrupt: Boolean = false
    ): Boolean {
        if (diskConfigCorrupt && !allowOverwriteCorrupt) {
            logCorruptWriteBlocked()
            return false
        }
        val ok = prefs.edit()
            .putString(KEY_CONFIG_JSON, json.encodeToString(AiModelPoolConfig.serializer(), next))
            .commit()
        if (!ok) {
            AppRuntimeLogStore.warn(RuntimeLogCategory.AI_AGENT, "AI_POOL_COMMIT_FAIL", "模型池配置同步写盘失败，已保留原内存配置")
            return false
        }
        diskConfigCorrupt = false
        _config.value = next
        return true
    }

    private fun logCorruptWriteBlocked() {
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.AI_AGENT,
            "AI_POOL_CORRUPT_WRITE_BLOCKED",
            "模型池磁盘配置已损坏，已拒绝覆盖写盘以防历史配置与 API Key 丢失"
        )
    }

    internal fun prepareBootstrapBundle(
        sa: ScreenAssistantConfig,
        llmKey: String,
        visionKey: String,
        secretBox: SecretBox = defaultSecretBox
    ): BootstrapMigrationBundle {
        val profiles = mutableListOf<AiProviderProfile>()
        val encryptedKeys = linkedMapOf<String, String>()
        val cleanLlmKey = llmKey.trim()
        if (cleanLlmKey.isNotEmpty() && sa.llmBaseUrl.isNotBlank()) {
            val id = "migrated_llm"
            val model = sa.llmModel.trim().ifBlank { "gpt-4o-mini" }
            val enc = secretBox.encryptOrNull(cleanLlmKey)
            if (enc != null) {
                encryptedKeys[id] = enc
                profiles += AiProviderProfile(
                    id, "识屏翻译迁移接口", sa.llmBaseUrl.trim(), listOf(model), model,
                    supportsVision = false, supportsTools = true
                )
            }
        }
        val cleanVisionKey = visionKey.trim()
        if (cleanVisionKey.isNotEmpty() && sa.visionLlmBaseUrl.isNotBlank()) {
            val id = "migrated_vision"
            val model = sa.visionLlmModel.trim().ifBlank { "gpt-4o-mini" }
            val enc = secretBox.encryptOrNull(cleanVisionKey)
            if (enc != null) {
                encryptedKeys[id] = enc
                profiles += AiProviderProfile(
                    id, "视觉 OCR 迁移接口", sa.visionLlmBaseUrl.trim(), listOf(model), model,
                    supportsVision = true, supportsTools = true
                )
            }
        }
        val first = profiles.firstOrNull()
        val vision = profiles.firstOrNull { it.supportsVision } ?: first
        val cfg = AiModelPoolConfig(
            profiles = profiles,
            activeAgentProfileId = first?.id.orEmpty(),
            activeAgentModel = first?.selectedModel.orEmpty(),
            activeTranslateProfileId = profiles.firstOrNull { it.id == "migrated_llm" }?.id.orEmpty(),
            activeTranslateModel = profiles.firstOrNull { it.id == "migrated_llm" }?.selectedModel.orEmpty(),
            activeVisionProfileId = vision?.id.orEmpty(),
            activeVisionModel = vision?.selectedModel.orEmpty()
        )
        return BootstrapMigrationBundle(cfg, encryptedKeys)
    }

    private fun prepareBootstrapFromScreenAssistant(
        context: Context,
        sa: ScreenAssistantConfig,
        secretBox: SecretBox
    ): BootstrapMigrationBundle = prepareBootstrapBundle(
        sa = sa,
        llmKey = ScreenAssistantSecretStore.getLlmApiKey(context),
        visionKey = ScreenAssistantSecretStore.getVisionLlmApiKey(context),
        secretBox = secretBox
    )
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
    transformAiGenerationParams(context) { params }

internal fun transformAiGenerationParams(
    context: Context,
    transform: (AiGenerationParams) -> AiGenerationParams
): AiModelPoolConfig = AiModelPoolStore.updateConfig(context) { cfg ->
    applyGenerationParamsTransform(cfg, transform)
}

internal fun applyGenerationParamsTransform(
    cfg: AiModelPoolConfig,
    transform: (AiGenerationParams) -> AiGenerationParams
): AiModelPoolConfig {
    val next = transform(cfg.generationParams)
    return if (next == cfg.generationParams) cfg
    else cfg.copy(generationParamsEncoded = encodeGenerationParams(next))
}

internal fun updateAiDailyCostAlerts(context: Context, alertCny: Double, alertUsd: Double): AiModelPoolConfig =
    AiModelPoolStore.updateConfig(context) {
        it.copy(
            dailyCostAlertCny = alertCny.takeIf { v -> v.isFinite() && v >= 0.0 } ?: 0.0,
            dailyCostAlertUsd = alertUsd.takeIf { v -> v.isFinite() && v >= 0.0 } ?: 0.0
        )
    }

internal fun saveAiDailyCostAlerts(context: Context, alertCny: Double, alertUsd: Double): Boolean {
    val safeCny = alertCny.takeIf { v -> v.isFinite() && v >= 0.0 } ?: 0.0
    val safeUsd = alertUsd.takeIf { v -> v.isFinite() && v >= 0.0 } ?: 0.0
    return AiModelPoolStore.tryUpdateConfig(context) { cur ->
        cur.copy(dailyCostAlertCny = safeCny, dailyCostAlertUsd = safeUsd)
    }
}

internal fun upsertAiModelOverride(
    context: Context,
    profileId: String,
    model: String,
    override: AiModelOverride?
): AiModelPoolConfig = transformAiModelOverride(context, profileId, model) { override }

internal fun transformAiModelOverride(
    context: Context,
    profileId: String,
    model: String,
    transform: (AiModelOverride) -> AiModelOverride?
): AiModelPoolConfig {
    val cleanModel = model.trim()
    if (cleanModel.isEmpty()) return AiModelPoolStore.ensureLoaded(context)
    return AiModelPoolStore.updateConfig(context) { cfg ->
        applyModelOverrideTransform(cfg, profileId, cleanModel, transform)
    }
}

internal fun applyModelOverrideTransform(
    cfg: AiModelPoolConfig,
    profileId: String,
    cleanModel: String,
    transform: (AiModelOverride) -> AiModelOverride?
): AiModelPoolConfig {
    val nextProfiles = cfg.profiles.map { p ->
        if (p.id != profileId) p
        else {
            val base = findModelOverride(p, cleanModel) ?: AiModelOverride()
            val updated = transform(base)
            val map = LinkedHashMap(p.modelOverridesEncoded)
            if (updated == null || isEmptyModelOverride(updated)) map.remove(cleanModel)
            else map[cleanModel] = encodeModelOverride(updated)
            p.copy(modelOverridesEncoded = map)
        }
    }
    return cfg.copy(profiles = nextProfiles)
}

/**
 * Application-lifetime single-threaded FIFO serial writer for AI model pool config mutations.
 * Detached from composable scopes so onDispose flush saves are never cancelled on overlay exit,
 * and rapid sequential taps merge strictly in order against the latest persisted config.
 */
internal class AiModelPoolSerialWriter(
    private val executor: ExecutorService = defaultExecutor()
) {
    fun <T> submit(action: () -> T): Future<T> = executor.submit<T> {
        runCatchingCancellable(action).onFailure { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.AI_AGENT,
                "AI_POOL_SERIAL_WRITE_FAIL",
                "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
            )
        }.getOrThrow()
    }

    companion object {
        private fun defaultExecutor(): ExecutorService =
            ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS, LinkedBlockingQueue()) { r ->
                Thread(r, "gmo-ai-pool-io").apply { isDaemon = true }
            }.apply { allowCoreThreadTimeOut(true) }
    }
}

internal val defaultAiModelPoolWriter = AiModelPoolSerialWriter()

internal fun enqueueAiGenerationParamsUpdate(
    context: Context,
    transform: (AiGenerationParams) -> AiGenerationParams
): Future<AiModelPoolConfig> {
    val appCtx = context.applicationContext
    return defaultAiModelPoolWriter.submit { transformAiGenerationParams(appCtx, transform) }
}

internal fun enqueueAiModelOverrideUpdate(
    context: Context,
    profileId: String,
    model: String,
    transform: (AiModelOverride) -> AiModelOverride?
): Future<AiModelPoolConfig> {
    val appCtx = context.applicationContext
    return defaultAiModelPoolWriter.submit { transformAiModelOverride(appCtx, profileId, model, transform) }
}

private fun isEmptyModelOverride(ov: AiModelOverride): Boolean =
    ov.supportsVision == null && ov.supportsTools == null && ov.supportsReasoning == null &&
        ov.contextLength <= 0 && ov.inputPricePerMillion == null &&
        ov.outputPricePerMillion == null && ov.cacheReadPricePerMillion == null && ov.currencySymbol == null
