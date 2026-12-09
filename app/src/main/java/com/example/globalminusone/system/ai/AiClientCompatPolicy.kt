package com.example.globalminusone.system.ai

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URI
import java.util.Locale

/**
 * Provider compatibility and prompt-token guardrails:
 * 1) Only relays reasoning_content back to reasoning model families that require it in tool loops.
 * 2) Narrows HTTP 400/422 stream_options retries and caches only verified unsupported endpoints.
 */
internal object AiClientCompatPolicy {
    private const val MAX_REASONING_CONTENT_CHARS = 16_000
    private const val MAX_CACHED_ENDPOINTS = 32

    private val REASONING_MODEL_TOKENS = listOf(
        "deepseek-reasoner",
        "deepseek-r1",
        "deepseek-v3",
        "thinking",
        "kimi-k2-thinking",
        "qwq",
        "qvq",
        "gemini-2.5-pro-thinking",
        "glm-z1"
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

    private val STREAM_OPT_FIELD_KEYWORDS = listOf(
        "stream_options",
        "include_usage"
    )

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

    fun shouldAttachReasoningContent(model: String): Boolean {
        val normalized = model.trim().substringAfterLast('/').lowercase(Locale.ROOT)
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

    fun shouldRetryWithoutStreamOptions(error: Throwable?): Boolean {
        val msg = error?.message.orEmpty()
        if (!msg.startsWith("HTTP 400") && !msg.startsWith("HTTP 422")) return false
        val lower = msg.lowercase(Locale.ROOT)
        if (STREAM_OPT_EXCLUDE_KEYWORDS.any { lower.contains(it) }) return false
        val mentionsStreamOpt = STREAM_OPT_FIELD_KEYWORDS.any { lower.contains(it) }
        if (!mentionsStreamOpt) return false
        return STREAM_OPT_SCHEMA_KEYWORDS.any { lower.contains(it) } || lower.contains("stream_options")
    }

    fun normalizeEndpointKey(baseUrl: String): String {
        val raw = baseUrl.trim()
        if (raw.isEmpty()) return ""
        return runCatching {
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
        synchronized(cacheLock) {
            unsupportedStreamOptKeys.remove(key)
            unsupportedStreamOptKeys.add(key)
            while (unsupportedStreamOptKeys.size > MAX_CACHED_ENDPOINTS) {
                val oldest = unsupportedStreamOptKeys.firstOrNull() ?: break
                unsupportedStreamOptKeys.remove(oldest)
            }
        }
    }

    fun resetForTests() {
        synchronized(cacheLock) { unsupportedStreamOptKeys.clear() }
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
        val obj = runCatching { json.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: return
        extractApiErrorMessage(obj)?.let { throw IllegalStateException("模型接口错误：$it") }
    }
}
