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
    CATALOG("参考目录"),
    CUSTOM("自定义单价"),
    UNKNOWN("单价未知")
}

@Serializable
enum class AiPriceConfidence(val label: String) {
    CUSTOM("自定义单价"),
    LOCAL_FREE("本地免费"),
    REFERENCE("参考估算"),
    UNKNOWN("单价未知")
}

internal fun AiPriceConfidence.toCostSource(): AiCostSource = when (this) {
    AiPriceConfidence.LOCAL_FREE -> AiCostSource.LOCAL_FREE
    AiPriceConfidence.REFERENCE -> AiCostSource.CATALOG
    AiPriceConfidence.CUSTOM -> AiCostSource.CUSTOM
    AiPriceConfidence.UNKNOWN -> AiCostSource.UNKNOWN
}

data class AiModelPriceRate(
    val inputPerMillion: Double,
    val outputPerMillion: Double,
    val currencySymbol: String,
    val isReference: Boolean,
    val matchedLabel: String = "",
    val priceConfidence: AiPriceConfidence = if (isReference) AiPriceConfidence.REFERENCE else AiPriceConfidence.CUSTOM
)

data class AiCostResult(
    val inputCost: Double,
    val outputCost: Double,
    val totalCost: Double,
    val currencySymbol: String,
    val isEstimatedPrice: Boolean,
    val priceConfidence: AiPriceConfidence = if (isEstimatedPrice) AiPriceConfidence.REFERENCE else AiPriceConfidence.CUSTOM,
    val costSource: AiCostSource = priceConfidence.toCostSource()
)

@Serializable
data class AiUsageBucket(
    val requestCount: Int = 0,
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

private data class BuiltinPriceSpec(
    val needle: String,
    val inputPerMillion: Double,
    val outputPerMillion: Double,
    val currencySymbol: String,
    val label: String
)

/**
 * Built-in reference pricing table and formatting helpers for AI model cost accounting.
 * User-configured positive rates on [AiProviderProfile] always take precedence over reference rates.
 */
internal object AiPricingCatalog {
    private val builtinSpecs: List<BuiltinPriceSpec> = listOf(
        BuiltinPriceSpec("deepseek-reasoner", 4.0, 16.0, "¥", "DeepSeek-R1 参考价"),
        BuiltinPriceSpec("deepseek-r1", 4.0, 16.0, "¥", "DeepSeek-R1 参考价"),
        BuiltinPriceSpec("deepseek-chat", 2.0, 8.0, "¥", "DeepSeek-V3 参考价"),
        BuiltinPriceSpec("deepseek-v3", 2.0, 8.0, "¥", "DeepSeek-V3 参考价"),
        BuiltinPriceSpec("gpt-4.1-mini", 0.40, 1.60, "$", "GPT-4.1 mini 参考价"),
        BuiltinPriceSpec("gpt-4.1-nano", 0.10, 0.40, "$", "GPT-4.1 nano 参考价"),
        BuiltinPriceSpec("gpt-4.1", 2.00, 8.00, "$", "GPT-4.1 参考价"),
        BuiltinPriceSpec("gpt-4o-mini", 0.15, 0.60, "$", "GPT-4o mini 参考价"),
        BuiltinPriceSpec("gpt-4o", 2.50, 10.00, "$", "GPT-4o 参考价"),
        BuiltinPriceSpec("o4-mini", 1.10, 4.40, "$", "o4-mini 参考价"),
        BuiltinPriceSpec("o3-mini", 1.10, 4.40, "$", "o3-mini 参考价"),
        BuiltinPriceSpec("gemini-2.5-pro", 1.25, 10.00, "$", "Gemini 2.5 Pro 参考价"),
        BuiltinPriceSpec("gemini-2.5-flash", 0.15, 0.60, "$", "Gemini 2.5 Flash 参考价"),
        BuiltinPriceSpec("gemini-2.0-flash", 0.10, 0.40, "$", "Gemini 2.0 Flash 参考价"),
        BuiltinPriceSpec("claude-3-7-sonnet", 3.00, 15.00, "$", "Claude 3.7 Sonnet 参考价"),
        BuiltinPriceSpec("claude-3.5-sonnet", 3.00, 15.00, "$", "Claude 3.5 Sonnet 参考价"),
        BuiltinPriceSpec("claude-sonnet-4", 3.00, 15.00, "$", "Claude Sonnet 4 参考价"),
        BuiltinPriceSpec("claude-3-5-haiku", 0.80, 4.00, "$", "Claude 3.5 Haiku 参考价"),
        BuiltinPriceSpec("claude-haiku", 0.80, 4.00, "$", "Claude Haiku 参考价"),
        BuiltinPriceSpec("qwen2.5-vl-72b", 4.0, 12.0, "¥", "Qwen2.5-VL-72B 参考价"),
        BuiltinPriceSpec("qwen2.5-72b", 4.0, 12.0, "¥", "Qwen2.5-72B 参考价"),
        BuiltinPriceSpec("qwen-max", 4.0, 12.0, "¥", "Qwen-Max 参考价"),
        BuiltinPriceSpec("qwen-plus", 0.8, 2.0, "¥", "Qwen-Plus 参考价"),
        BuiltinPriceSpec("qwen-turbo", 0.3, 0.6, "¥", "Qwen-Turbo 参考价"),
        BuiltinPriceSpec("qwen2.5-7b", 0.5, 1.0, "¥", "Qwen2.5-7B 参考价"),
        BuiltinPriceSpec("qwen2.5vl", 0.8, 2.0, "¥", "Qwen2.5-VL 参考价")
    )

    private fun Double.sanitizeNonNegative(): Double = takeIf { it.isFinite() && it >= 0.0 } ?: 0.0

    fun normalizeCurrency(raw: String?): String = if (raw?.trim() == "$") "$" else "¥"

    fun resolveRate(profile: AiProviderProfile?, model: String): AiModelPriceRate {
        val sym = normalizeCurrency(profile?.currencySymbol)
        val safeIn = profile?.inputPricePerMillion?.sanitizeNonNegative() ?: 0.0
        val safeOut = profile?.outputPricePerMillion?.sanitizeNonNegative() ?: 0.0
        if (profile != null && (safeIn > 0.0 || safeOut > 0.0)) {
            return AiModelPriceRate(
                inputPerMillion = safeIn,
                outputPerMillion = safeOut,
                currencySymbol = sym,
                isReference = false,
                matchedLabel = "自定义单价",
                priceConfidence = AiPriceConfidence.CUSTOM
            )
        }
        if (profile != null && AiModelPoolPolicy.isLocalHostUrl(profile.baseUrl)) {
            return AiModelPriceRate(
                0.0, 0.0, "¥",
                isReference = false,
                matchedLabel = "本地免费",
                priceConfidence = AiPriceConfidence.LOCAL_FREE
            )
        }
        val normalized = model.trim().substringAfterLast('/').lowercase(Locale.ROOT)
        val matched = builtinSpecs.firstOrNull { normalized.contains(it.needle) }
        if (matched != null) {
            return AiModelPriceRate(
                inputPerMillion = matched.inputPerMillion,
                outputPerMillion = matched.outputPerMillion,
                currencySymbol = matched.currencySymbol,
                isReference = true,
                matchedLabel = matched.label,
                priceConfidence = AiPriceConfidence.REFERENCE
            )
        }
        return AiModelPriceRate(
            0.0, 0.0, sym,
            isReference = true,
            matchedLabel = "单价未知",
            priceConfidence = AiPriceConfidence.UNKNOWN
        )
    }

    fun computeCost(profile: AiProviderProfile?, model: String, usage: AiTokenUsage): AiCostResult {
        val rate = resolveRate(profile, model)
        val safeInRate = rate.inputPerMillion.sanitizeNonNegative()
        val safeOutRate = rate.outputPerMillion.sanitizeNonNegative()
        val inputCost = ((usage.promptTokens.coerceAtLeast(0) / 1_000_000.0) * safeInRate).sanitizeNonNegative()
        val outputCost = ((usage.completionTokens.coerceAtLeast(0) / 1_000_000.0) * safeOutRate).sanitizeNonNegative()
        return AiCostResult(
            inputCost = inputCost,
            outputCost = outputCost,
            totalCost = (inputCost + outputCost).sanitizeNonNegative(),
            currencySymbol = rate.currencySymbol,
            isEstimatedPrice = rate.isReference,
            priceConfidence = rate.priceConfidence,
            costSource = rate.priceConfidence.toCostSource()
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
