package com.example.globalminusone.ui.panel.tools

import android.content.Context
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.screenassistant.ScreenAssistantPolicy
import com.example.globalminusone.screenassistant.ScreenAssistantSecretStore
import com.example.globalminusone.screenassistant.ScreenOcrCoordinator
import com.example.globalminusone.ui.panel.cards.ResolvedAppUsage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Locale

internal enum class UsageSortMode(val label: String) {
    DURATION("按时长"),
    LAUNCHES("按启动")
}

internal data class LocalUsageInsights(
    val totalMillis: Long,
    val activeAppCount: Int,
    val totalLaunches: Int,
    val top3SharePercent: Int,
    val lateNightMillis: Long,
    val peakHour: Int?,
    val hourlyTotals: List<Long>,
    val headline: String,
    val tips: List<String>
)

private val LATE_NIGHT_HOURS = intArrayOf(23, 0, 1, 2, 3, 4)

internal fun sortUsageApps(
    apps: List<ResolvedAppUsage>,
    mode: UsageSortMode,
    isToday: Boolean
): List<ResolvedAppUsage> = when {
    !isToday || mode == UsageSortMode.DURATION -> apps.sortedByDescending { it.foregroundMillis }
    else -> apps.sortedWith(
        compareByDescending<ResolvedAppUsage> { it.launchCount }
            .thenByDescending { it.foregroundMillis }
    )
}

internal fun computeLocalUsageInsights(
    apps: List<ResolvedAppUsage>,
    unlocks: Int,
    notifications: Int,
    isToday: Boolean
): LocalUsageInsights {
    val totalMs = apps.sumOf { it.foregroundMillis }
    val totalLaunches = apps.sumOf { it.launchCount }
    val hourly = LongArray(24)
    if (isToday) {
        apps.forEach { entry ->
            entry.hourlyMillis.forEachIndexed { hour, ms ->
                if (hour in 0..23) hourly[hour] += ms
            }
        }
    }
    val top3Ms = apps.sortedByDescending { it.foregroundMillis }.take(3).sumOf { it.foregroundMillis }
    val top3Share = if (totalMs > 0L) ((top3Ms * 100.0) / totalMs).toInt().coerceIn(0, 100) else 0
    val lateNightMs = LATE_NIGHT_HOURS.sumOf { hourly[it] }
    val peakHour = hourly.indices.maxByOrNull { hourly[it] }?.takeIf { hourly[it] > 0L }
    val avgSessionMin = if (totalLaunches > 0) (totalMs / totalLaunches / 60_000L) else 0L
    val tips = buildUsageTips(totalMs, top3Share, lateNightMs, totalLaunches, avgSessionMin, unlocks, notifications, isToday)
    val peakStr = peakHour?.let { String.format(Locale.ROOT, "峰值 %02d:00", it) } ?: "无明显峰值"
    val headline = "活跃 ${apps.size} 个应用 · Top3 占 $top3Share% · $peakStr"
    return LocalUsageInsights(
        totalMillis = totalMs,
        activeAppCount = apps.size,
        totalLaunches = totalLaunches,
        top3SharePercent = top3Share,
        lateNightMillis = lateNightMs,
        peakHour = peakHour,
        hourlyTotals = hourly.toList(),
        headline = headline,
        tips = tips
    )
}

private fun buildUsageTips(
    totalMs: Long,
    top3Share: Int,
    lateNightMs: Long,
    totalLaunches: Int,
    avgSessionMin: Long,
    unlocks: Int,
    notifications: Int,
    isToday: Boolean
): List<String> {
    val tips = ArrayList<String>(3)
    if (top3Share >= 75 && totalMs >= 30 * 60_000L) {
        tips += "使用集中度较高（前 3 应用占 $top3Share%），长时段专注可适度起身活动。"
    }
    if (isToday && lateNightMs >= 30 * 60_000L) {
        tips += "深夜（23:00–05:00）累计使用 ${formatInsightMinutes(lateNightMs)}，建议开启夜间模式减少蓝光。"
    }
    if (isToday && totalLaunches >= 30 && avgSessionMin <= 2L) {
        tips += "今日切换较碎（共启动 $totalLaunches 次，单次约 ${avgSessionMin.coerceAtLeast(1L)} 分钟），可折叠非必要通知。"
    } else if (unlocks >= 60 || notifications >= 80) {
        tips += "今日解锁 $unlocks 次 / 通知 $notifications 条，可在设置中精简高频提醒。"
    }
    if (tips.isEmpty()) tips += "整体使用节奏平稳，无明显碎片化或深夜高负载特征。"
    return tips.take(3)
}

internal fun buildExternalAiUsagePrompt(
    apps: List<ResolvedAppUsage>,
    insights: LocalUsageInsights,
    unlocks: Int,
    notifications: Int,
    isToday: Boolean,
    includeAppNames: Boolean = false
): String {
    val scope = if (isToday) "今日" else "近7日"
    val totalMs = insights.totalMillis.coerceAtLeast(1L)
    val header = if (includeAppNames) {
        "请基于以下手机应用使用统计摘要（含前10应用名称），给出客观、精简的作息与专注度评估及3条可执行建议："
    } else {
        "请基于以下已匿名化的手机应用使用统计摘要（不含具体应用名称），给出客观、精简的作息与专注度评估及3条可执行建议："
    }
    return buildString {
        appendLine(header)
        appendLine("- 统计周期：$scope | 总时长：${formatInsightMinutes(insights.totalMillis)} | 活跃应用：${insights.activeAppCount} 个")
        appendLine("- 本地统计：解锁 $unlocks 次 | 通知 $notifications 条 | Top3集中度：${insights.top3SharePercent}%")
        if (isToday) {
            val peak = insights.peakHour?.let { String.format(Locale.ROOT, "%02d:00", it) } ?: "无"
            appendLine("- 今日总启动：${insights.totalLaunches} 次 | 峰值时段：$peak | 深夜(23-05点)：${formatInsightMinutes(insights.lateNightMillis)}")
        }
        appendLine("- 排行前 10 应用：")
        apps.sortedByDescending { it.foregroundMillis }.take(10).forEachIndexed { idx, app ->
            val pct = ((app.foregroundMillis * 100.0) / totalMs).toInt().coerceIn(0, 100)
            val launches = if (isToday && app.launchCount > 0) "，启动${app.launchCount}次" else ""
            val name = if (includeAppNames) app.info.label else "应用 #${idx + 1}"
            appendLine("  ${idx + 1}. $name：${formatInsightMinutes(app.foregroundMillis)}（$pct%$launches）")
        }
    }.trim()
}

internal suspend fun requestConfiguredLlmUsageEvaluation(
    context: Context,
    config: ScreenAssistantConfig,
    prompt: String
): Result<String> = withContext(Dispatchers.IO) {
    val baseUrl = config.llmBaseUrl.trim().trimEnd('/').ifBlank { "https://api.openai.com/v1" }
    val isBilibili = ScreenAssistantPolicy.isBilibiliIndexEndpoint(baseUrl)
    val rawKey = ScreenAssistantSecretStore.getLlmApiKey(context)
    val apiKey = if (isBilibili && rawKey.isBlank()) "index" else rawKey
    if (apiKey.isBlank()) {
        return@withContext Result.failure(
            IllegalStateException("尚未配置大模型 API Key（请到「设置 → 全局识屏与翻译」填写接口与密钥，或点击左侧按钮复制摘要给外部 AI）")
        )
    }
    val endpoint = if (baseUrl.endsWith("/chat/completions")) baseUrl else "$baseUrl/chat/completions"
    val model = config.llmModel.ifBlank {
        if (isBilibili) ScreenAssistantPolicy.BILIBILI_INDEX_MODEL else "gpt-4o-mini"
    }
    val payload = buildJsonObject {
        put("model", model)
        put("temperature", 0.3)
        put("messages", buildJsonArray {
            add(buildJsonObject {
                put("role", "system")
                put("content", "你是一位理性克制的数字健康助手，请用简练中文分点回答，不超过220字。")
            })
            add(buildJsonObject { put("role", "user"); put("content", prompt) })
        })
    }
    ScreenOcrCoordinator.postJsonWithAuth(endpoint, apiKey, payload.toString(), timeoutMs = 20_000).mapCatching { body ->
        val content = ScreenAssistantPolicy.stripThinkingTags(ScreenOcrCoordinator.extractOpenAiContent(body)).trim()
        content.ifBlank { error("大模型未返回有效评估文本") }
    }
}

private fun formatInsightMinutes(ms: Long): String {
    val mins = (ms / 60_000L).coerceAtLeast(0L)
    val h = mins / 60L
    val m = mins % 60L
    return if (h > 0L) "${h}小时${m}分" else "${m}分"
}
