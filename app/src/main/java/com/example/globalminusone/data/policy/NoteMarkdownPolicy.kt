package com.example.globalminusone.data.policy

internal fun formatMarkdownQuickEntry(rawNote: String, timestamp: String): String {
    val clean = rawNote.trim()
    if (clean.isEmpty()) return ""
    return if ('\n' !in clean) "- [$timestamp] $clean\n" else "\n### $timestamp\n$clean\n"
}

internal fun shouldPrefixLeadingNewline(lastByte: Int?): Boolean =
    lastByte != null && lastByte != '\n'.code

internal fun resolveBoundMarkdownLabel(intentUri: String, subtitle: String): String {
    if (intentUri.isBlank()) return ""
    val cleanSub = subtitle.trim()
    if (cleanSub.isNotEmpty()) return cleanSub
    val decoded = runCatching { java.net.URLDecoder.decode(intentUri, "UTF-8") }.getOrDefault(intentUri)
    return decoded.substringAfterLast('/').substringAfterLast(':').ifBlank { "已绑定 Markdown" }
}
