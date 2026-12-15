package com.example.globalminusone.data.ai

import kotlinx.serialization.Serializable
import java.text.NumberFormat
import java.util.Locale

@Serializable
data class AiTokenUsage(
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val totalTokens: Int = promptTokens + completionTokens,
    val cachedTokens: Int = 0,
    val reasoningTokens: Int = 0,
    val estimated: Boolean = false
) {
    operator fun plus(other: AiTokenUsage): AiTokenUsage {
        val nextPrompt = promptTokens + other.promptTokens
        val nextCompletion = completionTokens + other.completionTokens
        val nextTotal = (totalTokens + other.totalTokens).coerceAtLeast(nextPrompt + nextCompletion)
        return AiTokenUsage(
            promptTokens = nextPrompt,
            completionTokens = nextCompletion,
            totalTokens = nextTotal,
            cachedTokens = cachedTokens + other.cachedTokens,
            reasoningTokens = reasoningTokens + other.reasoningTokens,
            estimated = estimated || other.estimated
        )
    }
}

@Serializable
enum class AiCostSource(val label: String) {
    LOCAL_FREE("本地免费"),
    LIVE_CATALOG("在线最新价"),
    CATALOG("参考目录"),
    CUSTOM("自定义单价"),
    UNKNOWN("单价未知")
}

@Serializable
enum class AiPriceConfidence(val label: String) {
    CUSTOM("自定义单价"),
    LOCAL_FREE("本地免费"),
    LIVE_CATALOG("在线最新价"),
    REFERENCE("参考估算"),
    UNKNOWN("单价未知")
}

internal fun AiPriceConfidence.toCostSource(): AiCostSource = when (this) {
    AiPriceConfidence.LOCAL_FREE -> AiCostSource.LOCAL_FREE
    AiPriceConfidence.LIVE_CATALOG -> AiCostSource.LIVE_CATALOG
    AiPriceConfidence.REFERENCE -> AiCostSource.CATALOG
    AiPriceConfidence.CUSTOM -> AiCostSource.CUSTOM
    AiPriceConfidence.UNKNOWN -> AiCostSource.UNKNOWN
}

class AiLiveModelMeta(
    val inputPerMillion: Double = 0.0,
    val outputPerMillion: Double = 0.0,
    val cacheReadPerMillion: Double? = null,
    val currencySymbol: String = "$",
    val contextLength: Int = 0,
    val supportsVision: Boolean? = null,
    val supportsTools: Boolean? = null,
    val supportsReasoning: Boolean? = null,
    val sourceLabel: String = ""
) {
    fun withSourceLabel(label: String): AiLiveModelMeta = AiLiveModelMeta(
        inputPerMillion, outputPerMillion, cacheReadPerMillion, currencySymbol,
        contextLength, supportsVision, supportsTools, supportsReasoning, label
    )
}

class AiModelPriceRate(
    val inputPerMillion: Double,
    val outputPerMillion: Double,
    val currencySymbol: String,
    val isReference: Boolean,
    val matchedLabel: String = "",
    val priceConfidence: AiPriceConfidence = if (isReference) AiPriceConfidence.REFERENCE else AiPriceConfidence.CUSTOM,
    val cacheReadPerMillion: Double? = null
)

class AiCostResult(
    val inputCost: Double,
    val outputCost: Double,
    val totalCost: Double,
    val currencySymbol: String,
    val isEstimatedPrice: Boolean,
    val priceConfidence: AiPriceConfidence = if (isEstimatedPrice) AiPriceConfidence.REFERENCE else AiPriceConfidence.CUSTOM,
    val costSource: AiCostSource = priceConfidence.toCostSource(),
    val cacheSavedCost: Double = 0.0
)

@Serializable
data class AiUsageBucket(
    val requestCount: Int = 0,
    val apiCallCount: Int = 0,
    val promptTokens: Long = 0L,
    val completionTokens: Long = 0L,
    val totalTokens: Long = 0L,
    val cachedTokens: Long = 0L,
    val reasoningTokens: Long = 0L,
    val costCny: Double = 0.0,
    val costUsd: Double = 0.0,
    val unknownPriceRequests: Int = 0,
    val freeRequests: Int = 0,
    val estimatedPriceRequests: Int = 0,
    val zeroCustomRequests: Int = 0,
    val unclassifiedRequests: Int = 0
)

@Serializable
data class AiModelUsageEntry(
    val key: String,
    val model: String,
    val providerName: String,
    val slot: AiUsageSlot,
    val currencySymbol: String = "¥",
    val bucket: AiUsageBucket = AiUsageBucket()
)

@Serializable
data class AiUsageLedgerSnapshot(
    val todayKey: String = "",
    val monthKey: String = "",
    val today: AiUsageBucket = AiUsageBucket(),
    val month: AiUsageBucket = AiUsageBucket(),
    val allTime: AiUsageBucket = AiUsageBucket(),
    val bySlot: Map<String, AiUsageBucket> = emptyMap(),
    val byModel: List<AiModelUsageEntry> = emptyList()
)

private class BuiltinPriceSpec(
    val needle: String,
    val inputPerMillion: Double,
    val outputPerMillion: Double,
    val currencySymbol: String,
    val label: String,
    val cacheReadPerMillion: Double? = null
)

/**
 * Built-in reference pricing table, live-catalog lookup bridge, and cache-aware cost accounting.
 * Priority: per-model custom > profile custom > localhost free > live synced catalog > builtin fallback > unknown.
 */
internal object AiPricingCatalog {
    @Volatile
    internal var liveMetaProvider: ((model: String, providerBaseUrl: String) -> AiLiveModelMeta?)? = null

    fun lookupLiveMeta(model: String, providerBaseUrl: String = ""): AiLiveModelMeta? =
        model.trim().takeIf { it.isNotEmpty() }?.let { liveMetaProvider?.invoke(it, providerBaseUrl) }

    private val builtinSpecs: List<BuiltinPriceSpec> by lazy {
        val raw = AiPricingCatalog::class.java.classLoader
            ?.getResourceAsStream("gmo_templates/ai_builtin_prices.tsv")
            ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            .orEmpty()
        raw.lineSequence().mapNotNull { row ->
            val p = row.trim().split('|')
            if (p.size < 5) null
            else BuiltinPriceSpec(
                p[0], p[1].toDouble(), p[2].toDouble(), p[3], "${p[4]} 参考价",
                p.getOrNull(5)?.takeIf { it.isNotEmpty() }?.toDoubleOrNull()
            )
        }.toList()
    }

    private fun Double.sanitizeNonNegative(): Double = takeIf { it.isFinite() && it >= 0.0 } ?: 0.0

    fun normalizeCurrency(raw: String?): String = if (raw?.trim() == "$") "$" else "¥"

    private fun resolveCustomRate(profile: AiProviderProfile?, model: String): AiModelPriceRate? {
        if (profile == null) return null
        val ov = findModelOverride(profile, model)
        if (ov != null) {
            val ovIn = ov.inputPricePerMillion?.sanitizeNonNegative() ?: 0.0
            val ovOut = ov.outputPricePerMillion?.sanitizeNonNegative() ?: 0.0
            val ovCache = ov.cacheReadPricePerMillion?.sanitizeNonNegative()
            if (ovIn > 0.0 || ovOut > 0.0) {
                return AiModelPriceRate(
                    inputPerMillion = ovIn,
                    outputPerMillion = ovOut,
                    currencySymbol = normalizeCurrency(ov.currencySymbol ?: profile.currencySymbol),
                    isReference = false,
                    matchedLabel = "单模型自定义单价",
                    priceConfidence = AiPriceConfidence.CUSTOM,
                    cacheReadPerMillion = ovCache
                )
            }
        }
        val safeIn = profile.inputPricePerMillion.sanitizeNonNegative()
        val safeOut = profile.outputPricePerMillion.sanitizeNonNegative()
        if (safeIn > 0.0 || safeOut > 0.0) {
            return AiModelPriceRate(
                inputPerMillion = safeIn,
                outputPerMillion = safeOut,
                currencySymbol = normalizeCurrency(profile.currencySymbol),
                isReference = false,
                matchedLabel = "自定义单价",
                priceConfidence = AiPriceConfidence.CUSTOM
            )
        }
        return null
    }

    fun resolveRate(
        profile: AiProviderProfile?,
        model: String,
        liveMeta: AiLiveModelMeta? = null
    ): AiModelPriceRate {
        val custom = resolveCustomRate(profile, model)
        return when {
            custom != null -> custom
            profile != null && AiModelPoolPolicy.isLocalHostUrl(profile.baseUrl) ->
                AiModelPriceRate(0.0, 0.0, "¥", false, "本地免费", AiPriceConfidence.LOCAL_FREE, 0.0)
            else -> resolveLiveOrBuiltinRate(profile, model, liveMeta)
        }
    }

    private fun resolveLiveOrBuiltinRate(
        profile: AiProviderProfile?,
        model: String,
        liveMeta: AiLiveModelMeta?
    ): AiModelPriceRate {
        val live = liveMeta ?: lookupLiveMeta(model, profile?.baseUrl.orEmpty())
        val liveIn = live?.inputPerMillion?.sanitizeNonNegative() ?: 0.0
        val liveOut = live?.outputPerMillion?.sanitizeNonNegative() ?: 0.0
        if (live != null && (liveIn > 0.0 || liveOut > 0.0)) {
            return AiModelPriceRate(
                inputPerMillion = liveIn,
                outputPerMillion = liveOut,
                currencySymbol = normalizeCurrency(live.currencySymbol),
                isReference = true,
                matchedLabel = live.sourceLabel.ifBlank { "在线最新价" },
                priceConfidence = AiPriceConfidence.LIVE_CATALOG,
                cacheReadPerMillion = live.cacheReadPerMillion?.sanitizeNonNegative()
            )
        }
        val normalized = model.trim().substringAfterLast('/').lowercase(Locale.ROOT)
        val matched = builtinSpecs.firstOrNull { normalized.contains(it.needle) }
        return if (matched != null) {
            AiModelPriceRate(
                inputPerMillion = matched.inputPerMillion,
                outputPerMillion = matched.outputPerMillion,
                currencySymbol = matched.currencySymbol,
                isReference = true,
                matchedLabel = matched.label,
                priceConfidence = AiPriceConfidence.REFERENCE,
                cacheReadPerMillion = matched.cacheReadPerMillion
            )
        } else {
            AiModelPriceRate(
                0.0, 0.0, normalizeCurrency(profile?.currencySymbol),
                isReference = true, matchedLabel = "单价未知", priceConfidence = AiPriceConfidence.UNKNOWN
            )
        }
    }

    private fun defaultCacheReadRate(model: String, inputRate: Double): Double {
        if (inputRate <= 0.0) return 0.0
        val norm = model.trim().substringAfterLast('/').lowercase(Locale.ROOT)
        val ratio = when {
            norm.contains("claude") || norm.contains("deepseek") || norm.contains("gemini-3") || norm.contains("gpt-5") -> 0.10
            norm.contains("gemini") || norm.contains("gpt-4.1") || norm.contains("o3") || norm.contains("o4") -> 0.25
            else -> 0.50
        }
        return (inputRate * ratio).sanitizeNonNegative()
    }

    fun computeCost(
        profile: AiProviderProfile?,
        model: String,
        usage: AiTokenUsage,
        liveMeta: AiLiveModelMeta? = null
    ): AiCostResult {
        val rate = resolveRate(profile, model, liveMeta)
        val safeInRate = rate.inputPerMillion.sanitizeNonNegative()
        val safeOutRate = rate.outputPerMillion.sanitizeNonNegative()
        val safePrompt = usage.promptTokens.coerceAtLeast(0)
        val safeCached = usage.cachedTokens.coerceIn(0, safePrompt)
        val uncachedPrompt = safePrompt - safeCached
        val effectiveCacheRate = (rate.cacheReadPerMillion?.sanitizeNonNegative() ?: defaultCacheReadRate(model, safeInRate))
            .coerceAtMost(safeInRate)
        val uncachedCost = ((uncachedPrompt / 1_000_000.0) * safeInRate).sanitizeNonNegative()
        val cachedCost = ((safeCached / 1_000_000.0) * effectiveCacheRate).sanitizeNonNegative()
        val inputCost = (uncachedCost + cachedCost).sanitizeNonNegative()
        val outputCost = ((usage.completionTokens.coerceAtLeast(0) / 1_000_000.0) * safeOutRate).sanitizeNonNegative()
        val cacheSaved = if (safeCached > 0 && effectiveCacheRate < safeInRate) {
            ((safeCached / 1_000_000.0) * (safeInRate - effectiveCacheRate)).sanitizeNonNegative()
        } else {
            0.0
        }
        return AiCostResult(
            inputCost = inputCost,
            outputCost = outputCost,
            totalCost = (inputCost + outputCost).sanitizeNonNegative(),
            currencySymbol = rate.currencySymbol,
            isEstimatedPrice = rate.isReference,
            priceConfidence = rate.priceConfidence,
            costSource = rate.priceConfidence.toCostSource(),
            cacheSavedCost = cacheSaved
        )
    }

    fun formatTokenCount(tokens: Long): String {
        val safe = tokens.coerceAtLeast(0L)
        return when {
            safe >= 1_000_000L -> String.format(Locale.ROOT, "%.2fM", safe / 1_000_000.0)
            safe >= 100_000L -> String.format(Locale.ROOT, "%.1fk", safe / 1_000.0)
            else -> NumberFormat.getIntegerInstance(Locale.ROOT).format(safe)
        }
    }

    fun formatCost(amount: Double, currencySymbol: String): String {
        val sym = normalizeCurrency(currencySymbol)
        val safe = amount.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        return when {
            safe == 0.0 -> "${sym}0"
            safe < 0.01 -> String.format(Locale.ROOT, "%s%.4f", sym, safe)
            else -> String.format(Locale.ROOT, "%s%.2f", sym, safe)
        }
    }

    fun formatDualCurrencyCost(costCny: Double, costUsd: Double): String {
        val parts = ArrayList<String>(2)
        val safeCny = costCny.sanitizeNonNegative()
        val safeUsd = costUsd.sanitizeNonNegative()
        if (safeCny > 0.0) parts += formatCost(safeCny, "¥")
        if (safeUsd > 0.0) parts += formatCost(safeUsd, "$")
        return if (parts.isEmpty()) "¥0" else parts.joinToString(" · ")
    }

    fun formatBucketCost(bucket: AiUsageBucket): String {
        val safeCny = bucket.costCny.sanitizeNonNegative()
        val safeUsd = bucket.costUsd.sanitizeNonNegative()
        val hasMonetary = safeCny > 0.0 || safeUsd > 0.0
        if (hasMonetary) {
            val base = formatDualCurrencyCost(safeCny, safeUsd)
            return when {
                bucket.unknownPriceRequests > 0 -> "$base + 未知(${bucket.unknownPriceRequests}次)"
                bucket.estimatedPriceRequests > 0 -> "$base(估)"
                else -> base
            }
        }
        return formatZeroCostBucket(bucket)
    }

    private fun formatZeroCostBucket(bucket: AiUsageBucket): String = when {
        bucket.requestCount <= 0 -> "--"
        bucket.unknownPriceRequests > 0 && bucket.freeRequests > 0 -> "本地免费+未知(${bucket.unknownPriceRequests}次)"
        bucket.unknownPriceRequests > 0 -> "单价未知"
        else -> {
            val parts = ArrayList<String>(3)
            if (bucket.freeRequests > 0) parts += "本地免费"
            if (bucket.zeroCustomRequests > 0) parts += "¥0.00"
            if (bucket.unclassifiedRequests > 0) parts += "未分类"
            if (parts.isEmpty()) "未分类" else parts.joinToString("+")
        }
    }
}
