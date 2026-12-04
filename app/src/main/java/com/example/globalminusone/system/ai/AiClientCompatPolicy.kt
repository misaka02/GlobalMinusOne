package com.example.globalminusone.system.ai

import java.net.URI
import java.util.Locale

/**
 * Provider compatibility and prompt-token guardrails:
 * 1) Only relays reasoning_content back to reasoning model families that require it in tool loops.
 * 2) Narrows HTTP 400/422 stream_options retries and caches only verified unsupported endpoints.
 */
internal object AiClientCompatPolicy {
    private const val MAX_REASONING_CONTENT_CHARS = 4_000
    private const val MAX_CACHED_ENDPOINTS = 32

    private val REASONING_MODEL_TOKENS = listOf(
        "deepseek-reasoner",
        "deepseek-r1",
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

    private val STREAM_OPT_MATCH_KEYWORDS = listOf(
        "stream_options",
        "include_usage",
        "unrecognized",
        "extra_forbidden",
        "unknown field",
        "unknown parameter",
        "unknown property",
        "additional properties",
        "not permitted"
    )

    private val cacheLock = Any()
    private val unsupportedStreamOptKeys = LinkedHashSet<String>()

    fun shouldAttachReasoningContent(model: String): Boolean {
        val normalized = model.trim().substringAfterLast('/').lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return false
        return REASONING_MODEL_TOKENS.any { normalized.contains(it) }
    }

    fun sanitizeReasoningContentForRequest(model: String, reasoningContent: String?): String? {
        if (reasoningContent.isNullOrBlank() || !shouldAttachReasoningContent(model)) return null
        return if (reasoningContent.length <= MAX_REASONING_CONTENT_CHARS) reasoningContent
        else reasoningContent.take(MAX_REASONING_CONTENT_CHARS)
    }

    fun shouldRetryWithoutStreamOptions(error: Throwable?): Boolean {
        val msg = error?.message.orEmpty()
        if (!msg.startsWith("HTTP 400") && !msg.startsWith("HTTP 422")) return false
        val lower = msg.lowercase(Locale.ROOT)
        if (STREAM_OPT_EXCLUDE_KEYWORDS.any { lower.contains(it) }) return false
        return STREAM_OPT_MATCH_KEYWORDS.any { lower.contains(it) }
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
        val cleanModel = model.trim().lowercase(Locale.ROOT)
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
}
