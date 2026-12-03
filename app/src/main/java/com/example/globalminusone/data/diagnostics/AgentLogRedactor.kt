package com.example.globalminusone.data.diagnostics

private val BEARER_PATTERN = Regex("""(?i)\bBearer\s+[A-Za-z0-9._\-+/=]{6,}""")
private val BASIC_AUTH_PATTERN = Regex("""(?i)\bBasic\s+[A-Za-z0-9+/=]{6,}""")
private val OPENAI_KEY_PATTERN = Regex("""\bsk-[A-Za-z0-9_\-]{10,}""")
private val GEMINI_KEY_PATTERN = Regex("""\bAIza[0-9A-Za-z_\-]{20,}""")
private val GITHUB_TOKEN_PATTERN = Regex(
    """\b(?:gh[pousr]_[A-Za-z0-9_]{20,}|""" + "github_" + "pat_" + """[A-Za-z0-9_]{20,})"""
)
private val URL_CREDENTIAL_PATTERN = Regex("""(?i)(https?://)([^/\s:@]+):([^/\s@]+)@""")
private val KEY_VALUE_SECRET_PATTERN = Regex(
    """(?i)\b(api[_-]?key|apikey|token|secret|password|passphrase|authorization)\b""" +
        """(\s*[:=]\s*)(?:"([^"\r\n]{4,})"|'([^'\r\n]{4,})'|([^\s,;\]}"']{4,}))"""
)

/** Masks tokens, API keys, passwords, and basic-auth headers before logging or sharing with AI. */
internal object AgentLogRedactor {
    private const val MAX_MESSAGE_CHARS = 400
    private const val MAX_STACK_CHARS = 1200

    fun redact(raw: String, maxChars: Int = MAX_MESSAGE_CHARS): String {
        if (raw.isBlank()) return ""
        var text = raw.trim()
        text = BEARER_PATTERN.replace(text, "Bearer [REDACTED]")
        text = BASIC_AUTH_PATTERN.replace(text, "Basic [REDACTED]")
        text = OPENAI_KEY_PATTERN.replace(text, "sk-[REDACTED]")
        text = GEMINI_KEY_PATTERN.replace(text, "AIza[REDACTED]")
        text = GITHUB_TOKEN_PATTERN.replace(text, "[GITHUB_TOKEN_REDACTED]")
        text = URL_CREDENTIAL_PATTERN.replace(text) { m -> "${m.groupValues[1]}[REDACTED]@" }
        text = KEY_VALUE_SECRET_PATTERN.replace(text) { m -> "${m.groupValues[1]}${m.groupValues[2]}[REDACTED]" }
        return if (text.length > maxChars) text.take(maxChars - 1) + "…" else text
    }

    fun redactStackTrace(throwable: Throwable): String {
        val trace = throwable.stackTraceToString()
        return redact(trace, maxChars = MAX_STACK_CHARS)
    }
}
