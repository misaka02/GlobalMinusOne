package com.example.globalminusone.data.policy

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

@Immutable
@Serializable
data class CustomSpotlightPrefix(
    val prefix: String,
    val label: String,
    val urlTemplate: String
)

internal object SpotlightCommandPolicy {
    internal data class PrefixSpec(
        val prefix: String,
        val label: String,
        val urlTemplate: String
    )

    internal data class LocalActionSpec(
        val command: String,
        val actionId: String,
        val title: String,
        val subtitle: String
    )

    const val ACTION_REGION_SHOT = "region_screenshot"
    const val ACTION_SCREEN_OCR = "screen_assistant"
    const val ACTION_LOCK_SCREEN = "lock_screen"
    const val ACTION_GO_HOME = "go_home"
    const val ACTION_OPEN_SYNC = "open_sync"
    const val ACTION_OPEN_STASH = "open_stash"
    const val ACTION_OPEN_MONITOR = "open_monitor"
    const val ACTION_OPEN_CARDS = "open_cards"
    const val ACTION_ENTER_EDIT = "enter_edit"
    const val ACTION_CLEAR_UNPINNED = "clear_unpinned"
    const val ACTION_OPEN_AGENT = "open_agent"
    const val ACTION_OPEN_DIAGNOSTICS = "open_diagnostics"

    val defaultPrefixes = listOf(
        PrefixSpec("b ", "B站搜索", "https://search.bilibili.com/all?keyword={q}"),
        PrefixSpec("gh ", "GitHub 搜索", "https://github.com/search?q={q}"),
        PrefixSpec("zh ", "知乎搜索", "https://www.zhihu.com/search?type=content&q={q}"),
        PrefixSpec("bd ", "百度搜索", "https://www.baidu.com/s?wd={q}"),
        PrefixSpec("g ", "Google 搜索", "https://www.google.com/search?q={q}"),
        PrefixSpec("w ", "维基百科", "https://zh.wikipedia.org/w/index.php?search={q}"),
        PrefixSpec("url ", "直达网址", "{raw}")
    )

    val defaultLocalActions = listOf(
        LocalActionSpec("/shot", ACTION_REGION_SHOT, "区域截屏", "唤起屏幕区域框选与识屏"),
        LocalActionSpec("/ocr", ACTION_SCREEN_OCR, "全局识屏", "立即提取当前屏幕文字与译文"),
        LocalActionSpec("/lock", ACTION_LOCK_SCREEN, "立即锁屏", "需已开启无障碍服务"),
        LocalActionSpec("/home", ACTION_GO_HOME, "返回桌面", "收起面板并回到系统桌面"),
        LocalActionSpec("/sync", ACTION_OPEN_SYNC, "备份与同步", "打开 WebDAV 端到端加密同步设置"),
        LocalActionSpec("/stash", ACTION_OPEN_STASH, "中转站", "立即弹出临时中转站浮舱"),
        LocalActionSpec("/monitor", ACTION_OPEN_MONITOR, "实时监控", "弹出功耗、网速与前台活动浮舱"),
        LocalActionSpec("/card", ACTION_OPEN_CARDS, "自定义卡片", "打开自定义卡片导入与权限管理"),
        LocalActionSpec("/edit", ACTION_ENTER_EDIT, "编辑布局", "进入当前面板布局编辑模式"),
        LocalActionSpec("/clear", ACTION_CLEAR_UNPINNED, "清理临时缓存", "清空未置顶剪贴板与中转站条目"),
        LocalActionSpec("/ai", ACTION_OPEN_AGENT, "AI 管家", "在当前浮舱打开全局负一屏 Self-Agent"),
        LocalActionSpec("/log", ACTION_OPEN_DIAGNOSTICS, "运行诊断", "查看离线体检报告、脱敏日志与崩溃快照")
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

internal fun resolveSpotlightLocalActions(rawQuery: String): List<UnifiedSearchSourceItem> {
    val clean = rawQuery.trim()
    if (!clean.startsWith("/")) return emptyList()
    val lower = clean.lowercase()
    return SpotlightCommandPolicy.defaultLocalActions
        .filter { lower == "/" || it.command.startsWith(lower) }
        .map { spec ->
            UnifiedSearchSourceItem(
                id = "act:${spec.command}",
                kind = QuickSearchResultKind.ACTION,
                title = "${spec.command} · ${spec.title}",
                subtitle = spec.subtitle,
                payload = spec.actionId,
                pinned = true
            )
        }
}

internal fun resolveSpotlightInstantItems(
    rawQuery: String,
    customPrefixes: List<CustomSpotlightPrefix> = emptyList()
): List<UnifiedSearchSourceItem> = buildList {
    addAll(resolveSpotlightLocalActions(rawQuery))
    tryEvaluateSpotlightMath(rawQuery)?.let(::add)
    tryEvaluateSpotlightConverter(rawQuery)?.let(::add)
    val mergedPrefixes = customPrefixes.map {
        SpotlightCommandPolicy.PrefixSpec(
            prefix = if (it.prefix.endsWith(' ')) it.prefix else "${it.prefix} ",
            label = it.label.ifBlank { it.prefix.trim() },
            urlTemplate = it.urlTemplate
        )
    } + SpotlightCommandPolicy.defaultPrefixes
    tryResolveSpotlightCommand(rawQuery, mergedPrefixes)?.let(::add)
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
