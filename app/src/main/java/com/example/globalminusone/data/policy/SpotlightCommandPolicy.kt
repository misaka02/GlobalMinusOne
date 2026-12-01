package com.example.globalminusone.data.policy

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

internal object SpotlightCommandPolicy {
    internal data class PrefixSpec(
        val prefix: String,
        val label: String,
        val urlTemplate: String
    )

    val defaultPrefixes = listOf(
        PrefixSpec("b ", "B站搜索", "https://search.bilibili.com/all?keyword={q}"),
        PrefixSpec("gh ", "GitHub 搜索", "https://github.com/search?q={q}"),
        PrefixSpec("zh ", "知乎搜索", "https://www.zhihu.com/search?type=content&q={q}"),
        PrefixSpec("bd ", "百度搜索", "https://www.baidu.com/s?wd={q}"),
        PrefixSpec("g ", "Google 搜索", "https://www.google.com/search?q={q}"),
        PrefixSpec("w ", "维基百科", "https://zh.wikipedia.org/w/index.php?search={q}"),
        PrefixSpec("url ", "直达网址", "{raw}")
    )
}

private val MATH_EXPRESSION_CHARS = Regex("""^[0-9+\-*/×÷%().\s]+$""")
private val MATH_OPERATOR_CHAR = Regex("""[+\-*/×÷%(]""")

internal fun tryEvaluateSpotlightMath(rawQuery: String): UnifiedSearchSourceItem? {
    val trimmed = rawQuery.trim()
    if (trimmed.length < 2 || !MATH_EXPRESSION_CHARS.matches(trimmed) || !MATH_OPERATOR_CHAR.containsMatchIn(trimmed)) {
        return null
    }
    val result = QuickCalculatorEngine.evaluate(trimmed) ?: return null
    return UnifiedSearchSourceItem(
        id = "calc:live",
        kind = QuickSearchResultKind.CALC,
        title = "= $result",
        subtitle = "点按复制 $trimmed = $result",
        payload = result,
        pinned = true
    )
}

internal fun tryResolveSpotlightCommand(
    rawQuery: String,
    prefixes: List<SpotlightCommandPolicy.PrefixSpec> = SpotlightCommandPolicy.defaultPrefixes
): UnifiedSearchSourceItem? {
    val trimmedStart = rawQuery.trimStart()
    if (trimmedStart.isEmpty()) return null
    val lower = trimmedStart.lowercase()
    val spec = prefixes.firstOrNull { lower.startsWith(it.prefix.lowercase()) } ?: return null
    val body = trimmedStart.substring(spec.prefix.length).trim()
    if (body.isEmpty()) return null
    val targetUrl = if (spec.urlTemplate == "{raw}") {
        normalizeDirectUrl(body) ?: return null
    } else {
        val encoded = URLEncoder.encode(body, StandardCharsets.UTF_8.name())
        spec.urlTemplate.replace("{q}", encoded)
    }
    return UnifiedSearchSourceItem(
        id = "cmd:${spec.prefix.trim()}",
        kind = QuickSearchResultKind.COMMAND,
        title = "${spec.label}: ${body.take(28)}",
        subtitle = targetUrl,
        payload = targetUrl,
        pinned = true
    )
}

internal fun resolveSpotlightInstantItems(rawQuery: String): List<UnifiedSearchSourceItem> = buildList {
    tryEvaluateSpotlightMath(rawQuery)?.let(::add)
    tryResolveSpotlightCommand(rawQuery)?.let(::add)
}

private fun normalizeDirectUrl(rawInput: String): String? {
    val clean = rawInput.trim()
    if (clean.isEmpty() || clean.any { it.isWhitespace() }) return null
    val lower = clean.lowercase()
    return when {
        lower.startsWith("https://") || lower.startsWith("http://") -> clean
        else -> "https://$clean"
    }
}
