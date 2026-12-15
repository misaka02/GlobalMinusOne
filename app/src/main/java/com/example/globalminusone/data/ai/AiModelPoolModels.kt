package com.example.globalminusone.data.ai

import com.example.globalminusone.data.policy.EndpointUrlPolicy
import kotlinx.serialization.Serializable
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.util.Locale

@Serializable
enum class AiUsageSlot(val label: String) {
    AGENT("AI 管家"),
    TRANSLATE("识屏翻译"),
    VISION_OCR("视觉识图 OCR"),
    USAGE_EVAL("使用统计评估")
}

enum class AiReasoningEffort(val label: String, val wireValue: String?) {
    AUTO("自动", null),
    OFF("关闭", "none"),
    LOW("低", "low"),
    MEDIUM("中", "medium"),
    HIGH("高", "high"),
    XHIGH("超高", "xhigh")
}

enum class AiHistoryContextTier(
    val label: String,
    val maxTurns: Int,
    val oldMsgMaxChars: Int,
    val recentFullMessages: Int
) {
    COMPACT("精简", 6, 1_200, 4),
    STANDARD("均衡", 14, 3_000, 6),
    EXTENDED("长文本", 24, 8_000, 10)
}

data class AiGenerationParams(
    val reasoningEffort: AiReasoningEffort = AiReasoningEffort.AUTO,
    val temperature: Double? = null,
    val maxOutputTokens: Int = 0,
    val contextTier: AiHistoryContextTier = AiHistoryContextTier.STANDARD
) {
    fun sanitized(): AiGenerationParams = copy(
        temperature = temperature?.takeIf { it.isFinite() }?.coerceIn(0.0, 2.0),
        maxOutputTokens = maxOutputTokens.coerceIn(0, 131_072)
    )
}

data class AiModelOverride(
    val supportsVision: Boolean? = null,
    val supportsTools: Boolean? = null,
    val supportsReasoning: Boolean? = null,
    val contextLength: Int = 0,
    val inputPricePerMillion: Double? = null,
    val outputPricePerMillion: Double? = null,
    val cacheReadPricePerMillion: Double? = null,
    val currencySymbol: String? = null
)

class AiEffectiveCapabilities(
    val supportsVision: Boolean,
    val supportsTools: Boolean,
    val supportsReasoning: Boolean,
    val contextLength: Int = 0
)

@Serializable
data class AiProviderProfile(
    val id: String,
    val name: String,
    val baseUrl: String,
    val models: List<String> = emptyList(),
    val selectedModel: String = "",
    val supportsVision: Boolean = false,
    val supportsTools: Boolean = true,
    val inputPricePerMillion: Double = 0.0,
    val outputPricePerMillion: Double = 0.0,
    val currencySymbol: String = "¥",
    val modelOverridesEncoded: Map<String, String> = emptyMap()
) {
    fun decodedOverrides(): Map<String, AiModelOverride> =
        modelOverridesEncoded.mapValues { (_, raw) -> decodeModelOverride(raw) }
}

@Serializable
data class AiModelPoolConfig(
    val profiles: List<AiProviderProfile> = emptyList(),
    val activeAgentProfileId: String = "",
    val activeAgentModel: String = "",
    val activeTranslateProfileId: String = "",
    val activeTranslateModel: String = "",
    val activeVisionProfileId: String = "",
    val activeVisionModel: String = "",
    val generationParamsEncoded: String = "",
    val dailyCostAlertCny: Double = 0.0,
    val dailyCostAlertUsd: Double = 0.0
) {
    val generationParams: AiGenerationParams
        get() = decodeGenerationParams(generationParamsEncoded)
}

data class AiProviderPreset(
    val id: String,
    val name: String,
    val baseUrl: String,
    val suggestedModels: List<String>,
    val supportsVision: Boolean,
    val supportsTools: Boolean
)

data class ResolvedAiTarget(
    val profile: AiProviderProfile,
    val model: String
)

internal object AiModelPoolPolicy {
    private const val INVALID_AI_URL = "AI 接口地址必须为有效的 http/https URL"
    private const val PUBLIC_AI_HTTPS = "公网 AI 接口必须使用 https://（仅本机或局域网私有地址允许 http://）"

    val providerPresets: List<AiProviderPreset> = listOf(
        AiProviderPreset("openai", "OpenAI", "https://api.openai.com/v1", listOf("gpt-4o-mini", "gpt-4o", "gpt-4.1-mini"), true, true),
        AiProviderPreset("deepseek", "DeepSeek", "https://api.deepseek.com/v1", listOf("deepseek-chat", "deepseek-reasoner"), false, true),
        AiProviderPreset(
            "siliconflow", "硅基流动", "https://api.siliconflow.cn/v1",
            listOf("Qwen/Qwen2.5-72B-Instruct", "Qwen/Qwen2.5-VL-72B-Instruct"), true, true
        ),
        AiProviderPreset(
            "openrouter", "OpenRouter", "https://openrouter.ai/api/v1",
            listOf("openai/gpt-4o-mini", "google/gemini-2.5-flash"), true, true
        ),
        AiProviderPreset(
            "gemini", "Gemini (OpenAI兼容)", "https://generativelanguage.googleapis.com/v1beta/openai",
            listOf("gemini-2.5-flash", "gemini-2.5-pro"), true, true
        ),
        AiProviderPreset("ollama", "Ollama 本地", "http://127.0.0.1:11434/v1", listOf("qwen2.5:7b", "qwen2.5vl:7b"), true, true),
        AiProviderPreset("custom", "自定义兼容接口", "https://", emptyList(), true, true)
    )

    fun resolveChatCompletionsEndpoint(rawBaseUrl: String): String {
        val clean = rawBaseUrl.trim().trimEnd('/')
        if (clean.isEmpty()) return ""
        return if (clean.lowercase(Locale.ROOT).endsWith("/chat/completions")) clean else "$clean/chat/completions"
    }

    fun resolveModelsEndpoint(rawBaseUrl: String): String {
        val clean = rawBaseUrl.trim().trimEnd('/')
        if (clean.isEmpty()) return ""
        val lower = clean.lowercase(Locale.ROOT)
        return when {
            lower.endsWith("/chat/completions") -> clean.substring(0, clean.length - "/chat/completions".length) + "/models"
            lower.endsWith("/models") -> clean
            else -> "$clean/models"
        }
    }

    fun validateEndpointSyntactic(rawUrl: String): Result<URL> {
        val res = EndpointUrlPolicy.validateSyntactic(rawUrl, INVALID_AI_URL, PUBLIC_AI_HTTPS, trimTrailingSlash = true)
        return res.mapCatching { url ->
            require(!isBlockedMetadataHost(url.host)) { "安全限制：禁止访问云主机元数据地址" }
            url
        }
    }

    fun validateEndpointForConnect(
        rawUrl: String,
        resolver: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }
    ): Result<URL> {
        val res = EndpointUrlPolicy.validateForConnect(
            rawUrl = rawUrl,
            invalidUrlMessage = INVALID_AI_URL,
            publicHttpsMessage = PUBLIC_AI_HTTPS,
            trimTrailingSlash = true,
            resolver = resolver
        )
        return res.mapCatching { url ->
            val host = url.host.orEmpty().trim()
            require(!isBlockedMetadataHost(host)) { "安全限制：禁止访问云主机元数据地址" }
            val resolved = runCatching { resolver(host) }.getOrNull().orEmpty()
            require(resolved.none { addr -> addr.hostAddress?.startsWith("169.254.") == true }) {
                "安全限制：禁止连接 169.254.0.0/16 链路本地地址"
            }
            if (url.protocol.equals("https", ignoreCase = true) && !EndpointUrlPolicy.isLoopbackOrPrivateLiteral(host)) {
                require(resolved.isNotEmpty() && resolved.none(::isDisallowedResolvedAddress)) {
                    "安全限制：公网 HTTPS 接口禁止解析到内网或保留地址"
                }
            }
            url
        }
    }

    fun resolveActiveTarget(config: AiModelPoolConfig, slot: AiUsageSlot): ResolvedAiTarget? {
        val (prefProfileId, prefModel) = when (slot) {
            AiUsageSlot.AGENT, AiUsageSlot.USAGE_EVAL -> config.activeAgentProfileId to config.activeAgentModel
            AiUsageSlot.TRANSLATE -> config.activeTranslateProfileId to config.activeTranslateModel
            AiUsageSlot.VISION_OCR -> config.activeVisionProfileId to config.activeVisionModel
        }
        val candidates = if (slot == AiUsageSlot.VISION_OCR) {
            config.profiles.filter { profileSupportsAnyVision(it) }
        } else {
            config.profiles
        }
        val profile = candidates.firstOrNull { it.id == prefProfileId }
            ?: candidates.firstOrNull()
            ?: return null
        val model = resolveProfileModelForSlot(profile, prefModel, slot)
        if (profile.baseUrl.isBlank() || model.isBlank()) return null
        return ResolvedAiTarget(profile, model)
    }

    private fun resolveProfileModelForSlot(profile: AiProviderProfile, prefModel: String, slot: AiUsageSlot): String {
        val ordered = (listOf(prefModel, profile.selectedModel) + profile.models)
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (slot != AiUsageSlot.VISION_OCR) return ordered.firstOrNull().orEmpty()
        return ordered.firstOrNull { m -> resolveEffectiveCapabilities(profile, m).supportsVision }.orEmpty()
    }

    fun selectSlotModel(config: AiModelPoolConfig, slot: AiUsageSlot, profileId: String, model: String): AiModelPoolConfig {
        val targetProfile = config.profiles.firstOrNull { it.id == profileId }
        val cleanModel = model.trim()
        if (slot == AiUsageSlot.VISION_OCR && targetProfile != null &&
            !resolveEffectiveCapabilities(targetProfile, cleanModel).supportsVision
        ) {
            return config
        }
        val updatedProfiles = config.profiles.map { p ->
            if (p.id != profileId || cleanModel.isBlank()) p
            else {
                val nextModels = if (cleanModel in p.models) p.models else p.models + cleanModel
                p.copy(models = nextModels, selectedModel = cleanModel)
            }
        }
        return when (slot) {
            AiUsageSlot.AGENT, AiUsageSlot.USAGE_EVAL ->
                config.copy(profiles = updatedProfiles, activeAgentProfileId = profileId, activeAgentModel = cleanModel)
            AiUsageSlot.TRANSLATE ->
                config.copy(profiles = updatedProfiles, activeTranslateProfileId = profileId, activeTranslateModel = cleanModel)
            AiUsageSlot.VISION_OCR ->
                config.copy(profiles = updatedProfiles, activeVisionProfileId = profileId, activeVisionModel = cleanModel)
        }
    }

    fun buildFlatModelChoices(config: AiModelPoolConfig, slot: AiUsageSlot? = null): List<ResolvedAiTarget> {
        val source = if (slot == AiUsageSlot.VISION_OCR) config.profiles.filter { profileSupportsAnyVision(it) } else config.profiles
        return source.flatMap { p ->
            val list = (p.models + p.selectedModel).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val filtered = if (slot == AiUsageSlot.VISION_OCR) {
                list.filter { m -> resolveEffectiveCapabilities(p, m).supportsVision }
            } else {
                list
            }
            filtered.map { m -> ResolvedAiTarget(p, m) }
        }
    }

    private fun isDisallowedResolvedAddress(addr: InetAddress): Boolean {
        if (EndpointUrlPolicy.isPrivateOrLocalInetAddress(addr)) return true
        if (addr.isAnyLocalAddress || addr.isLoopbackAddress) return true
        if (addr.isLinkLocalAddress || addr.isSiteLocalAddress || addr.isMulticastAddress) return true
        val bytes = addr.address
        // Block IPv4 CGNAT 100.64.0.0/10
        return bytes.size == 4 && (bytes[0].toInt() and 0xFF) == 100 && (bytes[1].toInt() and 0xC0) == 64
    }

    private fun isBlockedMetadataHost(rawHost: String?): Boolean {
        val host = rawHost.orEmpty().trim().trimStart('[').trimEnd(']').lowercase(Locale.ROOT)
        return host.startsWith("169.254.") || host == "metadata.google.internal"
    }

    fun isLocalHostUrl(rawUrl: String): Boolean {
        val host = runCatching { URI(rawUrl.trim()).host?.lowercase(Locale.ROOT) }.getOrNull() ?: return false
        return host in LOCAL_HOST_NAMES
    }

    private val LOCAL_HOST_NAMES = setOf("localhost", "127.0.0.1", "::1", "[::1]")
}

internal fun filterModelChoices(choices: List<ResolvedAiTarget>, query: String): List<ResolvedAiTarget> {
    val q = query.trim()
    if (q.isEmpty()) return choices
    return choices.filter {
        it.model.contains(q, ignoreCase = true) ||
            it.profile.name.contains(q, ignoreCase = true) ||
            it.profile.baseUrl.contains(q, ignoreCase = true)
    }
}

internal fun encodeGenerationParams(p: AiGenerationParams): String {
    val s = p.sanitized()
    return "${s.reasoningEffort.name}|${s.temperature?.toString().orEmpty()}|${s.maxOutputTokens}|${s.contextTier.name}"
}

internal fun decodeGenerationParams(raw: String): AiGenerationParams {
    if (raw.isBlank()) return AiGenerationParams()
    val parts = raw.split('|')
    val effort = parts.getOrNull(0)?.let { n -> AiReasoningEffort.entries.firstOrNull { it.name == n } } ?: AiReasoningEffort.AUTO
    val temp = parts.getOrNull(1)?.takeIf { it.isNotEmpty() }?.toDoubleOrNull()
    val maxTok = parts.getOrNull(2)?.toIntOrNull() ?: 0
    val tier = parts.getOrNull(3)?.let { n -> AiHistoryContextTier.entries.firstOrNull { it.name == n } }
        ?: AiHistoryContextTier.STANDARD
    return AiGenerationParams(effort, temp, maxTok, tier).sanitized()
}

internal fun encodeModelOverride(ov: AiModelOverride): String {
    fun b(v: Boolean?): String = when (v) { true -> "1"; false -> "0"; null -> "" }
    fun d(v: Double?): String = v?.takeIf { it.isFinite() && it >= 0.0 }?.toString().orEmpty()
    return listOf(
        b(ov.supportsVision), b(ov.supportsTools), b(ov.supportsReasoning),
        ov.contextLength.coerceAtLeast(0).toString(),
        d(ov.inputPricePerMillion), d(ov.outputPricePerMillion), d(ov.cacheReadPricePerMillion),
        ov.currencySymbol.orEmpty()
    ).joinToString("|")
}

internal fun decodeModelOverride(raw: String): AiModelOverride {
    val p = raw.split('|')
    fun b(i: Int): Boolean? = when (p.getOrNull(i)) { "1" -> true; "0" -> false; else -> null }
    fun d(i: Int): Double? = p.getOrNull(i)?.takeIf { it.isNotEmpty() }?.toDoubleOrNull()
    return AiModelOverride(
        supportsVision = b(0), supportsTools = b(1), supportsReasoning = b(2),
        contextLength = p.getOrNull(3)?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
        inputPricePerMillion = d(4), outputPricePerMillion = d(5), cacheReadPricePerMillion = d(6),
        currencySymbol = p.getOrNull(7)?.takeIf { it.isNotEmpty() }
    )
}

internal fun findModelOverride(profile: AiProviderProfile?, model: String): AiModelOverride? {
    if (profile == null || profile.modelOverridesEncoded.isEmpty()) return null
    val clean = model.trim()
    if (clean.isEmpty()) return null
    profile.modelOverridesEncoded[clean]?.let { return decodeModelOverride(it) }
    val lower = clean.lowercase(Locale.ROOT)
    val queryQualified = '/' in lower
    val short = lower.substringAfterLast('/')
    return profile.modelOverridesEncoded.entries.firstOrNull { (k, _) ->
        val kl = k.trim().lowercase(Locale.ROOT)
        val keyQualified = '/' in kl
        kl == lower || ((!queryQualified || !keyQualified) && kl.substringAfterLast('/') == short)
    }?.value?.let { decodeModelOverride(it) }
}

internal fun profileSupportsAnyVision(profile: AiProviderProfile): Boolean =
    profile.supportsVision || profile.modelOverridesEncoded.values.any { it.startsWith("1|") }

internal fun resolveEffectiveCapabilities(
    profile: AiProviderProfile?,
    model: String,
    liveMeta: AiLiveModelMeta? = null
): AiEffectiveCapabilities {
    val ov = findModelOverride(profile, model)
    val live = liveMeta ?: AiPricingCatalog.lookupLiveMeta(model, profile?.baseUrl.orEmpty())
    val vision = ov?.supportsVision ?: live?.supportsVision ?: profile?.supportsVision ?: false
    val tools = ov?.supportsTools ?: live?.supportsTools ?: profile?.supportsTools ?: true
    val reasoning = ov?.supportsReasoning ?: live?.supportsReasoning ?: isLikelyReasoningModelId(model)
    val ctx = ov?.contextLength?.takeIf { it > 0 } ?: live?.contextLength?.takeIf { it > 0 } ?: 0
    return AiEffectiveCapabilities(vision, tools, reasoning, ctx)
}

internal fun isLikelyReasoningModelId(model: String): Boolean {
    val norm = model.trim().substringAfterLast('/').lowercase(Locale.ROOT)
    if (norm.isEmpty()) return false
    return listOf(
        "deepseek-reasoner", "deepseek-r1", "thinking", "qwq", "qvq", "glm-z1",
        "o1", "o3", "o4-mini", "gpt-5", "gemini-2.5", "gemini-3",
        "claude-3-7", "claude-3.7", "claude-sonnet-4", "claude-opus-4", "claude-4",
        "qwen3", "kimi-k2"
    ).any { norm.contains(it) }
}
