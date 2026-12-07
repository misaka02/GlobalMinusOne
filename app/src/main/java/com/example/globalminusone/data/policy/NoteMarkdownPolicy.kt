package com.example.globalminusone.data.policy

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val DEFAULT_DAILY_FILENAME = "yyyy-MM-dd.md"

internal fun formatMarkdownQuickEntry(rawNote: String, timestamp: String): String {
    val clean = rawNote.trim()
    if (clean.isEmpty()) return ""
    return if ('\n' !in clean) "- [$timestamp] $clean\n" else "\n### $timestamp\n$clean\n"
}

internal fun resolveMarkdownDailyFileName(template: String, date: Date = Date()): String {
    val raw = template.trim().ifBlank { DEFAULT_DAILY_FILENAME }
    val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(date)
    val yearStr = dateStr.substring(0, 4)
    val monthStr = dateStr.substring(5, 7)
    val dayStr = dateStr.substring(8, 10)
    val expanded = raw
        .replace("YYYY-MM-DD", dateStr)
        .replace("yyyy-MM-dd", dateStr)
        .replace("yyyy", yearStr)
        .replace("YYYY", yearStr)
        .replace("MM", monthStr)
        .replace("dd", dayStr)
        .replace("DD", dayStr)
    val sanitized = expanded
        .replace("..", "")
        .replace('/', '_')
        .replace('\\', '_')
        .replace(Regex("[^A-Za-z0-9._\\-\\u4E00-\\u9FFF]"), "_")
        .replace(Regex("_{2,}"), "_")
        .trim('.', '_')
        .ifBlank { dateStr }
    return if (sanitized.lowercase(Locale.ROOT).endsWith(".md")) sanitized else "$sanitized.md"
}

internal fun formatMarkdownTemplateEntry(rawNote: String, template: String, date: Date = Date()): String {
    val clean = rawNote.trim()
    if (clean.isEmpty()) return ""
    val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(date)
    val timeStr = SimpleDateFormat("HH:mm", Locale.ROOT).format(date)
    val stamp = "$dateStr $timeStr"
    val cleanTemplate = template.trim()
    if (cleanTemplate.isEmpty()) return formatMarkdownQuickEntry(clean, stamp)
    val rendered = cleanTemplate
        .replace("{{datetime}}", stamp)
        .replace("{{date}}", dateStr)
        .replace("{{time}}", timeStr)
        .let { tpl ->
            if (tpl.contains("{{content}}")) tpl.replace("{{content}}", clean) else "$tpl $clean"
        }
    return if (rendered.endsWith('\n')) rendered else "$rendered\n"
}

internal fun shouldPrefixLeadingNewline(lastByte: Int?): Boolean =
    lastByte != null && lastByte != '\n'.code

internal fun isValidMarkdownBindingUri(rawUri: String): Boolean {
    val trimmed = rawUri.trim()
    return trimmed.startsWith("content://", ignoreCase = true) &&
        trimmed.length > "content://".length &&
        trimmed.none { it.isWhitespace() }
}

internal fun resolveNoteMarkdownUri(markdownUri: String, legacyIntentUri: String): String =
    markdownUri.trim().takeIf(::isValidMarkdownBindingUri)
        ?: legacyIntentUri.trim().takeIf(::isValidMarkdownBindingUri).orEmpty()

internal fun resolveBoundMarkdownLabel(intentUri: String, subtitle: String): String {
    if (!isValidMarkdownBindingUri(intentUri)) return ""
    val cleanSub = subtitle.trim()
    if (cleanSub.isNotEmpty()) return cleanSub
    val decoded = runCatching { java.net.URLDecoder.decode(intentUri, "UTF-8") }.getOrDefault(intentUri)
    return decoded.substringAfterLast('/').substringAfterLast(':').ifBlank { "已绑定 Markdown" }
}
