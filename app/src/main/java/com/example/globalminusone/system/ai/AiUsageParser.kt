package com.example.globalminusone.system.ai

import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ai.AiCostSource
import com.example.globalminusone.data.ai.AiPricingCatalog
import com.example.globalminusone.data.ai.AiTokenUsage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Parses OpenAI-compatible token usage blocks (including streaming `stream_options` final chunks)
 * and provides CJK-aware fallback estimation when third-party relays omit `usage`.
 */
internal object AiUsageParser {
    private val lenientJson = Json { ignoreUnknownKeys = true; isLenient = true }
    private const val IMAGE_PROMPT_TOKENS_SMALL = 256
    private const val IMAGE_PROMPT_TOKENS_MEDIUM = 512
    private const val IMAGE_PROMPT_TOKENS_LARGE = 765

    fun estimateImageTokens(base64Jpeg: String?): Int {
        val len = base64Jpeg?.length ?: return 0
        if (len <= 0) return 0
        return when {
            len >= 90_000 -> IMAGE_PROMPT_TOKENS_LARGE
            len >= 32_000 -> IMAGE_PROMPT_TOKENS_MEDIUM
            else -> IMAGE_PROMPT_TOKENS_SMALL
        }
    }

    val STREAM_OPTIONS_INCLUDE_USAGE: JsonObject = buildJsonObject {
        put("include_usage", true)
    }

    fun shouldRetryWithoutStreamOptions(error: Throwable?): Boolean =
        AiClientCompatPolicy.shouldRetryWithoutStreamOptions(error)

    fun parseUsageFromJson(root: JsonObject): AiTokenUsage? {
        val usageObj = (root["usage"] as? JsonObject)
            ?: (root["x_groq"] as? JsonObject)?.get("usage") as? JsonObject
            ?: return null
        val prompt = readInt(usageObj, "prompt_tokens", "input_tokens")
        val completion = readInt(usageObj, "completion_tokens", "output_tokens")
        val total = readInt(usageObj, "total_tokens").let { raw ->
            if (raw > 0) raw else prompt + completion
        }
        if (prompt <= 0 && completion <= 0 && total <= 0) return null
        val promptDetails = usageObj["prompt_tokens_details"] as? JsonObject
            ?: usageObj["input_tokens_details"] as? JsonObject
        val completionDetails = usageObj["completion_tokens_details"] as? JsonObject
            ?: usageObj["output_tokens_details"] as? JsonObject
        val cached = (promptDetails?.let { readInt(it, "cached_tokens") } ?: 0)
            .coerceAtLeast(readInt(usageObj, "cache_read_input_tokens"))
        val reasoning = completionDetails?.let { readInt(it, "reasoning_tokens") } ?: 0
        return AiTokenUsage(
            promptTokens = prompt.coerceAtLeast(0),
            completionTokens = completion.coerceAtLeast(0),
            totalTokens = total.coerceAtLeast(0),
            cachedTokens = cached.coerceAtLeast(0),
            reasoningTokens = reasoning.coerceAtLeast(0),
            estimated = false
        )
    }

    fun estimateTokensForText(text: String): Int {
        if (text.isBlank()) return 0
        var cjk = 0
        var other = 0
        text.forEach { ch ->
            val code = ch.code
            val isCjk = code in 0x4E00..0x9FFF || code in 0x3040..0x30FF || code in 0xAC00..0xD7AF
            if (isCjk) cjk++ else other++
        }
        return ((cjk * 3 + 3) / 4 + (other + 3) / 4).coerceAtLeast(1)
    }

    fun estimateUsageForRequest(
        messages: List<AiChatMessage>,
        reasoning: String,
        answer: String,
        toolCalls: List<AiToolCallChunk> = emptyList(),
        tools: JsonArray? = null,
        model: String = ""
    ): AiTokenUsage {
        val countReasoningInPrompt = model.isBlank() || AiClientCompatPolicy.shouldAttachReasoningContent(model)
        var promptTokens = if (!tools.isNullOrEmpty()) estimateTokensForText(tools.toString()) else 0
        messages.forEach { msg ->
            promptTokens += estimateTokensForText(msg.text)
            val sentReasoning = when {
                msg.role != "assistant" || msg.reasoningContent.isNullOrBlank() -> null
                model.isNotBlank() -> AiClientCompatPolicy.sanitizeReasoningContentForRequest(
                    model, msg.reasoningContent, msg.toolCalls.isNotEmpty()
                )
                countReasoningInPrompt -> msg.reasoningContent.take(4_000)
                else -> null
            }
            if (!sentReasoning.isNullOrBlank()) {
                promptTokens += estimateTokensForText(sentReasoning)
            }
            if (!msg.imageBase64Jpeg.isNullOrBlank()) promptTokens += estimateImageTokens(msg.imageBase64Jpeg)
            msg.toolCalls.forEach { tc ->
                promptTokens += estimateTokensForText(tc.name) + estimateTokensForText(tc.argumentsJson)
            }
        }
        var completionTokens = estimateTokensForText(reasoning) + estimateTokensForText(answer)
        toolCalls.forEach { tc ->
            completionTokens += estimateTokensForText(tc.name) + estimateTokensForText(tc.argumentsJson)
        }
        val safePrompt = promptTokens.coerceAtLeast(1)
        return AiTokenUsage(
            promptTokens = safePrompt,
            completionTokens = completionTokens.coerceAtLeast(0),
            totalTokens = safePrompt + completionTokens.coerceAtLeast(0),
            cachedTokens = 0,
            reasoningTokens = estimateTokensForText(reasoning),
            estimated = true
        )
    }

    fun parseOrEstimateFromRawJson(
        rawBody: String,
        promptText: String,
        completionText: String,
        imageCount: Int = 0
    ): AiTokenUsage {
        val parsed = runCatchingCancellable {
            val root = lenientJson.parseToJsonElement(rawBody).jsonObject
            parseUsageFromJson(root)
        }.getOrNull()
        if (parsed != null) return parsed
        val promptTok = (estimateTokensForText(promptText) + imageCount.coerceAtLeast(0) * IMAGE_PROMPT_TOKENS_LARGE)
            .coerceAtLeast(1)
        val compTok = estimateTokensForText(completionText)
        return AiTokenUsage(
            promptTokens = promptTok,
            completionTokens = compTok,
            totalTokens = promptTok + compTok,
            estimated = true
        )
    }

    fun formatCompactMessageUsage(
        usage: AiTokenUsage,
        costAmount: Double,
        currencySymbol: String,
        costEstimated: Boolean,
        costUnknown: Boolean = false,
        costSource: AiCostSource? = null
    ): String {
        val up = AiPricingCatalog.formatTokenCount(usage.promptTokens.toLong())
        val down = AiPricingCatalog.formatTokenCount(usage.completionTokens.toLong())
        val tot = AiPricingCatalog.formatTokenCount(usage.totalTokens.toLong())
        val cachePart = if (usage.cachedTokens > 0) " (缓存${AiPricingCatalog.formatTokenCount(usage.cachedTokens.toLong())})" else ""
        val isUnknown = costSource == AiCostSource.UNKNOWN || (costSource == null && costUnknown)
        val costPart = formatCompactCostPart(costAmount, currencySymbol, costEstimated, isUnknown, costSource)
        val suffix = if (usage.estimated || (costEstimated && !isUnknown && costAmount > 0.0)) " (估算)" else ""
        return "$up↑$cachePart $down↓ · $tot tok$costPart$suffix"
    }

    private fun formatCompactCostPart(
        costAmount: Double,
        currencySymbol: String,
        costEstimated: Boolean,
        isUnknown: Boolean,
        costSource: AiCostSource?
    ): String {
        val sym = AiPricingCatalog.normalizeCurrency(currencySymbol)
        val isPricedSource = costSource == AiCostSource.CUSTOM ||
            costSource == AiCostSource.CATALOG ||
            costSource == AiCostSource.LIVE_CATALOG
        return when {
            isUnknown -> " · 费用未知"
            costAmount > 0.0 -> " · ${AiPricingCatalog.formatCost(costAmount, currencySymbol)}"
            costSource == AiCostSource.LOCAL_FREE -> " · 本地免费"
            isPricedSource -> " · ${sym}0.00"
            costSource == null && !costEstimated -> " · 未分类"
            else -> ""
        }
    }

    private fun readInt(obj: JsonObject, vararg keys: String): Int {
        keys.forEach { k ->
            val v = (obj[k] as? JsonPrimitive)?.intOrNull
            if (v != null && v >= 0) return v
        }
        return 0
    }
}
