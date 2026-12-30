package com.example.globalminusone.system.ai

import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ai.AiGenerationParams
import com.example.globalminusone.data.ai.AiReasoningEffort
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.net.URI
import java.util.Locale

internal data class AiRequestCompatFlags(
    val sendStreamOptions: Boolean = true,
    val sendReasoningParams: Boolean = true,
    val sendTemperature: Boolean = true,
    val sendMaxTokens: Boolean = true,
    val useMaxCompletionTokens: Boolean = false
)

internal enum class AiRejectedParamKind {
    STREAM_OPTIONS,
    REASONING_PARAM,
    TEMPERATURE,
    MAX_COMPLETION_TOKENS_FALLBACK
}

/**
 * Provider compatibility and prompt-token guardrails:
 * 1) Relays reasoning_content only to reasoning model families that require it in tool loops.
 * 2) Narrows HTTP 400/422 retries for stream_options, reasoning_effort/enable_thinking, temperature,
 *    and max_tokens/max_completion_tokens, caching verified unsupported endpoints per baseUrl|model.
 */
internal object AiClientCompatPolicy {
    private const val MAX_REASONING_CONTENT_CHARS = 16_000
    private const val MAX_CACHED_ENDPOINTS = 64

    private val REASONING_MODEL_TOKENS = listOf(
        "deepseek-reasoner",
        "deepseek-r1",
        "deepseek-v3",
        "thinking",
        "kimi-k2",
        "qwq",
        "qvq",
        "qwen3",
        "gemini-2.5-pro-thinking",
        "glm-z1",
        "glm-4.5",
        "glm-4.6",
        "glm-4.7",
        "glm-5"
    )

    private val STREAM_OPT_EXCLUDE_KEYWORDS = listOf(
        "model_not_found",
        "does not exist",
        "context_length",
        "maximum context",
        "too many tokens",
        "token limit",
        "tool_calls",
        "tool_call_id",
        "invalid_api_key",
        "insufficient_quota",
        "rate_limit",
        "content_filter",
        "image_url",
        "vision"
    )

    private val STREAM_OPT_FIELD_KEYWORDS = listOf("stream_options", "include_usage")
    private val REASONING_FIELD_KEYWORDS = listOf("reasoning_effort", "enable_thinking", "\"reasoning\"", "'reasoning'")
    private val TEMP_FIELD_KEYWORDS = listOf("temperature")
    private val MAX_COMPLETION_TOK_KEYWORDS = listOf("max_completion_tokens")

    private val STREAM_OPT_SCHEMA_KEYWORDS = listOf(
        "unrecognized",
        "extra_forbidden",
        "unknown field",
        "unknown parameter",
        "unknown property",
        "additional properties",
        "not permitted",
        "not supported",
        "unsupported",
        "invalid"
    )

    private val cacheLock = Any()
    private val unsupportedStreamOptKeys = LinkedHashSet<String>()
    private val unsupportedParamKeys = LinkedHashSet<String>()

    fun shouldAttachReasoningContent(model: String): Boolean {
        val normalized = normalizeShortModelId(model)
        if (normalized.isEmpty()) return false
        return REASONING_MODEL_TOKENS.any { normalized.contains(it) }
    }

    fun sanitizeReasoningContentForRequest(
        model: String,
        reasoningContent: String?,
        hasToolCalls: Boolean = false
    ): String? {
        if (!reasoningContent.isNullOrBlank()) {
            if (!hasToolCalls && !shouldAttachReasoningContent(model)) return null
            return if (reasoningContent.length <= MAX_REASONING_CONTENT_CHARS) reasoningContent
            else reasoningContent.take(MAX_REASONING_CONTENT_CHARS)
        }
        return if (hasToolCalls && shouldAttachReasoningContent(model)) "" else null
    }

    fun shouldRetryWithoutStreamOptions(error: Throwable?): Boolean =
        detectRejectedParamKind(error) == AiRejectedParamKind.STREAM_OPTIONS

    fun detectRejectedParamKind(error: Throwable?): AiRejectedParamKind? {
        val msg = error?.message.orEmpty()
        if (!msg.startsWith("HTTP 400") && !msg.startsWith("HTTP 422")) return null
        val lower = msg.lowercase(Locale.ROOT)
        if (STREAM_OPT_EXCLUDE_KEYWORDS.any { lower.contains(it) }) return null
        val isSchemaErr = STREAM_OPT_SCHEMA_KEYWORDS.any { lower.contains(it) }
        return when {
            STREAM_OPT_FIELD_KEYWORDS.any { lower.contains(it) } && (isSchemaErr || lower.contains("stream_options")) ->
                AiRejectedParamKind.STREAM_OPTIONS
            MAX_COMPLETION_TOK_KEYWORDS.any { lower.contains(it) } && isSchemaErr ->
                AiRejectedParamKind.MAX_COMPLETION_TOKENS_FALLBACK
            TEMP_FIELD_KEYWORDS.any { lower.contains(it) } && isSchemaErr ->
                AiRejectedParamKind.TEMPERATURE
            REASONING_FIELD_KEYWORDS.any { lower.contains(it) } && isSchemaErr ->
                AiRejectedParamKind.REASONING_PARAM
            else -> null
        }
    }

    fun normalizeEndpointKey(baseUrl: String): String {
        val raw = baseUrl.trim()
        if (raw.isEmpty()) return ""
        return runCatchingCancellable {
            val uri = URI(raw)
            val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
            val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
            if (scheme.isEmpty() || host.isEmpty()) {
                raw.trimEnd('/').lowercase(Locale.ROOT)
            } else {
                val portPart = if (uri.port > 0) ":${uri.port}" else ""
                val pathPart = uri.path.orEmpty().trimEnd('/')
                "$scheme://$host$portPart$pathPart"
            }
        }.getOrElse { raw.trimEnd('/').lowercase(Locale.ROOT) }
    }

    private fun streamOptionsCacheKey(baseUrl: String, model: String): String {
        val ep = normalizeEndpointKey(baseUrl)
        if (ep.isEmpty()) return ""
        val cleanModel = model.trim()
        return if (cleanModel.isEmpty()) ep else "$ep|$cleanModel"
    }

    fun shouldSendStreamOptions(baseUrl: String, model: String = ""): Boolean {
        val key = streamOptionsCacheKey(baseUrl, model)
        if (key.isEmpty()) return true
        return synchronized(cacheLock) { key !in unsupportedStreamOptKeys }
    }

    fun markStreamOptionsUnsupported(baseUrl: String, model: String = "") {
        val key = streamOptionsCacheKey(baseUrl, model)
        if (key.isEmpty()) return
        synchronized(cacheLock) { addLruKeyLocked(unsupportedStreamOptKeys, key) }
    }

    fun resolveCompatFlags(baseUrl: String, model: String): AiRequestCompatFlags {
        val key = streamOptionsCacheKey(baseUrl, model)
        val defaultUseMaxComp = prefersMaxCompletionTokens(model)
        if (key.isEmpty()) return AiRequestCompatFlags(useMaxCompletionTokens = defaultUseMaxComp)
        return synchronized(cacheLock) {
            val useMaxComp = defaultUseMaxComp &&
                "$key|${AiRejectedParamKind.MAX_COMPLETION_TOKENS_FALLBACK.name}" !in unsupportedParamKeys
            AiRequestCompatFlags(
                sendStreamOptions = key !in unsupportedStreamOptKeys,
                sendReasoningParams = "$key|${AiRejectedParamKind.REASONING_PARAM.name}" !in unsupportedParamKeys,
                sendTemperature = "$key|${AiRejectedParamKind.TEMPERATURE.name}" !in unsupportedParamKeys,
                sendMaxTokens = true,
                useMaxCompletionTokens = useMaxComp
            )
        }
    }

    fun markParamUnsupported(baseUrl: String, model: String, kind: AiRejectedParamKind) {
        if (kind == AiRejectedParamKind.STREAM_OPTIONS) {
            markStreamOptionsUnsupported(baseUrl, model)
            return
        }
        val key = streamOptionsCacheKey(baseUrl, model)
        if (key.isEmpty()) return
        synchronized(cacheLock) { addLruKeyLocked(unsupportedParamKeys, "$key|${kind.name}") }
    }

    private fun addLruKeyLocked(set: LinkedHashSet<String>, key: String) {
        set.remove(key)
        set.add(key)
        while (set.size > MAX_CACHED_ENDPOINTS) {
            val oldest = set.firstOrNull() ?: break
            set.remove(oldest)
        }
    }

    fun resetForTests() {
        synchronized(cacheLock) {
            unsupportedStreamOptKeys.clear()
            unsupportedParamKeys.clear()
        }
    }

    /**
     * Reads one line from a streaming SSE reader while enforcing both per-line and total
     * character budgets during allocation so an unbounded line cannot exhaust memory before
     * returning.
     */
    fun readBoundedSseLine(
        reader: java.io.Reader,
        remainingTotalChars: Int,
        maxLineChars: Int = 512 * 1024
    ): String? {
        val limit = minOf(remainingTotalChars, maxLineChars)
        val sb = StringBuilder()
        var sawAny = false
        while (true) {
            val ch = reader.read()
            if (ch < 0) return if (sawAny) sb.toString() else null
            sawAny = true
            if (ch == '\n'.code) return sb.toString()
            if (ch == '\r'.code) continue
            require(sb.length < limit) { "流式响应超出安全上限" }
            sb.append(ch.toChar())
        }
    }

    fun extractApiErrorMessage(root: JsonObject): String? {
        val err = root["error"] ?: return null
        if (err is JsonNull) return null
        val msg = when (err) {
            is JsonPrimitive -> err.contentOrNull.orEmpty()
            is JsonObject -> listOf("message", "code", "type")
                .mapNotNull { key -> (err[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } }
                .distinct()
                .joinToString(" / ")
                .ifBlank { err.toString() }
            else -> err.toString()
        }
        return msg.trim().ifBlank { "模型接口返回错误" }.take(240)
    }

    fun checkInitialSseErrorLine(line: String, json: kotlinx.serialization.json.Json) {
        if (!line.trimStart().startsWith("{")) return
        val obj = runCatchingCancellable { json.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: return
        extractApiErrorMessage(obj)?.let { throw IllegalStateException("模型接口错误：$it") }
    }
}

internal fun normalizeShortModelId(model: String): String =
    model.trim().substringAfterLast('/').lowercase(Locale.ROOT)

internal fun isTemperatureRestrictedReasoningModel(model: String): Boolean {
    val norm = normalizeShortModelId(model)
    return norm.startsWith("o1") || norm.startsWith("o3") || norm.startsWith("o4") || norm.startsWith("gpt-5")
}

internal fun prefersMaxCompletionTokens(model: String): Boolean = isTemperatureRestrictedReasoningModel(model)

internal fun usesEnableThinkingToggle(model: String): Boolean {
    val norm = normalizeShortModelId(model)
    return norm.contains("qwen3") || norm.contains("glm-4.5") || norm.contains("glm-4.6") ||
        norm.contains("glm-4.7") || norm.contains("glm-5") || norm.contains("deepseek-v3")
}

internal fun JsonObjectBuilder.appendGenerationParamsToPayload(
    baseUrl: String,
    model: String,
    defaultTemperature: Double,
    params: AiGenerationParams,
    flags: AiRequestCompatFlags
) {
    val safe = params.sanitized()
    val effectiveTemp = safe.temperature ?: defaultTemperature.takeUnless { isTemperatureRestrictedReasoningModel(model) }
    if (flags.sendTemperature && effectiveTemp != null) {
        put("temperature", effectiveTemp)
    }
    if (flags.sendMaxTokens && safe.maxOutputTokens > 0) {
        put(if (flags.useMaxCompletionTokens) "max_completion_tokens" else "max_tokens", safe.maxOutputTokens)
    }
    if (flags.sendReasoningParams && safe.reasoningEffort != AiReasoningEffort.AUTO) {
        appendReasoningEffortParam(baseUrl, model, safe.reasoningEffort)
    }
}

private fun JsonObjectBuilder.appendReasoningEffortParam(
    baseUrl: String,
    model: String,
    effort: AiReasoningEffort
) {
    val isOpenRouter = baseUrl.contains("openrouter.ai", ignoreCase = true)
    if (effort == AiReasoningEffort.OFF) {
        when {
            isOpenRouter -> put("reasoning", buildJsonObject { put("effort", "none") })
            usesEnableThinkingToggle(model) -> put("enable_thinking", false)
            else -> put("reasoning_effort", "none")
        }
        return
    }
    val wire = effort.wireValue ?: return
    if (isOpenRouter) {
        put("reasoning", buildJsonObject { put("effort", wire) })
    } else {
        if (usesEnableThinkingToggle(model)) put("enable_thinking", true)
        put("reasoning_effort", wire)
    }
}

internal fun applyRejectedParamFallback(
    current: AiRequestCompatFlags,
    rejected: AiRejectedParamKind,
    hasExplicitTemperature: Boolean = false
): AiRequestCompatFlags? = when (rejected) {
    AiRejectedParamKind.STREAM_OPTIONS ->
        if (current.sendStreamOptions) current.copy(sendStreamOptions = false) else null
    AiRejectedParamKind.REASONING_PARAM ->
        if (current.sendReasoningParams) current.copy(sendReasoningParams = false) else null
    AiRejectedParamKind.TEMPERATURE ->
        if (current.sendTemperature && !hasExplicitTemperature) current.copy(sendTemperature = false) else null
    AiRejectedParamKind.MAX_COMPLETION_TOKENS_FALLBACK ->
        if (current.useMaxCompletionTokens) current.copy(useMaxCompletionTokens = false) else null
}
