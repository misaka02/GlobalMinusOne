package com.example.globalminusone.ui.panel.tools

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.ActivityStatisticsStore
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ScreenAssistantConfig
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.system.startActivitySafely
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.shared.GmoTextButton
import com.example.globalminusone.ui.panel.cards.LocalCardColors
import com.example.globalminusone.ui.panel.cards.LocalIsEditMode
import com.example.globalminusone.ui.panel.cards.ResolvedAppUsage
import com.example.globalminusone.ui.panel.cards.UsageData
import com.example.globalminusone.ui.panel.cards.loadUsageDataSnapshot
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import androidx.compose.foundation.gestures.Orientation
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.gesture.rememberPanelFlingBehavior
import com.example.globalminusone.ui.panel.gesture.shouldEnableChildHorizontalScroll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val TABULAR_USAGE_STYLE = TextStyle(fontFeatureSettings = "tnum")

@Composable
internal fun AppUsageDetailPod(
    repository: MinusOneRepository,
    onRequestClose: () -> Unit
) {
    val context = LocalContext.current
    val colors = LocalCardColors.current
    val assistantConfig by repository.collectStateSlice { it.advancedConfig.screenAssistantConfig }
    var rangeTab by remember { mutableIntStateOf(0) }
    var sortMode by remember { mutableStateOf(UsageSortMode.DURATION) }
    var showAiEntry by remember { mutableStateOf(false) }
    var expandedPkg by remember { mutableStateOf<String?>(null) }
    var refreshNonce by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    var data by remember { mutableStateOf(UsageData()) }
    val statsStore = remember(context) { ActivityStatisticsStore.get(context) }
    val counts by statsStore.counts.collectAsState()

    LaunchedEffect(context, refreshNonce) {
        refreshing = true
        try {
            runCatchingCancellable {
                statsStore.refresh()
                data = loadUsageDataSnapshot(context.applicationContext, forceRefresh = refreshNonce > 0)
            }.onFailure { err ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.OVERLAY,
                    "USAGE_SNAPSHOT_REFRESH_FAIL",
                    "${err.javaClass.simpleName}: ${err.message.orEmpty().take(120)}"
                )
            }
        } finally {
            refreshing = false
        }
    }

    val isToday = rangeTab == 0
    val rawList = if (isToday) data.todayApps else data.weekApps
    val sortedList = remember(rawList, sortMode, isToday) { sortUsageApps(rawList, sortMode, isToday) }
    val totalMs = if (isToday && data.todayMillis > 0L) data.todayMillis else sortedList.sumOf { it.foregroundMillis }
    val insights = remember(rawList, counts, isToday) {
        computeLocalUsageInsights(rawList, counts.unlocks, counts.notifications, isToday)
    }

    Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        UsageTopBarControls(
            rangeTab, sortMode, showAiEntry, refreshing, totalMs, colors.accent,
            onSelectRange = { rangeTab = it },
            onToggleSort = {
                sortMode = if (sortMode == UsageSortMode.DURATION) UsageSortMode.LAUNCHES else UsageSortMode.DURATION
            },
            onRefresh = { refreshNonce++ },
            onToggleAiEntry = { showAiEntry = !showAiEntry }
        )
        UsagePodBody(
            data = data, list = sortedList, totalMs = totalMs, isToday = isToday, counts = counts,
            insights = insights, showAiEntry = showAiEntry,
            assistantConfig = assistantConfig,
            expandedPkg = expandedPkg, accent = colors.accent,
            textPrimary = colors.textPrimary, textSecondary = colors.textSecondary,
            onTogglePkg = { pkg -> expandedPkg = if (expandedPkg == pkg) null else pkg },
            onRequestClose = onRequestClose
        )
    }
}

@Composable
private fun UsagePodBody(
    data: UsageData,
    list: List<ResolvedAppUsage>,
    totalMs: Long,
    isToday: Boolean,
    counts: ActivityStatisticsStore.DailyCounts,
    insights: LocalUsageInsights,
    showAiEntry: Boolean,
    assistantConfig: ScreenAssistantConfig,
    expandedPkg: String?,
    accent: Color,
    textPrimary: Color,
    textSecondary: Color,
    onTogglePkg: (String) -> Unit,
    onRequestClose: () -> Unit
) {
    val context = LocalContext.current
    when {
        !data.loaded -> Text("正在统计使用记录…", color = textSecondary, fontSize = 12.sp)
        !data.allowed -> UsagePermissionMissingView(context, textSecondary, onRequestClose)
        data.failed -> Text("使用统计读取失败，请点击右上角刷新重试。", color = textSecondary, fontSize = 12.sp)
        else -> UsageRankListBody(
            list = list, totalMs = totalMs, isToday = isToday, counts = counts,
            insights = insights, showAiEntry = showAiEntry, assistantConfig = assistantConfig,
            expandedPkg = expandedPkg, accent = accent, textPrimary = textPrimary, textSecondary = textSecondary,
            onTogglePkg = onTogglePkg, onRequestClose = onRequestClose,
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
private fun UsageTopBarControls(
    rangeTab: Int,
    sortMode: UsageSortMode,
    showAiEntry: Boolean,
    refreshing: Boolean,
    totalMs: Long,
    accent: Color,
    onSelectRange: (Int) -> Unit,
    onToggleSort: () -> Unit,
    onRefresh: () -> Unit,
    onToggleAiEntry: () -> Unit
) {
    val chipScroll = rememberScrollState()
    val isEditMode = LocalIsEditMode.current
    val canScrollChips = shouldEnableChildHorizontalScroll(!isEditMode, chipScroll.maxValue)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier.weight(1f)
                .ownPanelScrollGestures(enabled = canScrollChips, axis = PanelGestureAxis.Horizontal)
                .horizontalScroll(
                    chipScroll,
                    enabled = canScrollChips,
                    flingBehavior = rememberPanelFlingBehavior(Orientation.Horizontal)
                ),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            UsageFilterPill(label = "今日排行", selected = rangeTab == 0, onClick = { onSelectRange(0) })
            UsageFilterPill(label = "近7日", selected = rangeTab == 1, onClick = { onSelectRange(1) })
            if (rangeTab == 0) {
                UsageFilterPill(label = sortMode.label, selected = false, onClick = onToggleSort)
            }
            UsageFilterPill(
                label = if (refreshing) "刷新中" else "刷新",
                selected = false,
                enabled = !refreshing,
                onClick = onRefresh
            )
            UsageFilterPill(label = "AI入口", selected = showAiEntry, onClick = onToggleAiEntry)
        }
        Text(
            text = formatDurationLabel(totalMs),
            color = accent,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            style = TABULAR_USAGE_STYLE,
            modifier = Modifier.padding(start = 6.dp)
        )
    }
}

@Composable
private fun UsageFilterPill(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val gmo = GmoTheme.colors
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = if (selected) gmo.accentSoft else gmo.surfaceWell
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = when {
                !enabled -> gmo.textMuted
                selected -> gmo.accentText
                else -> gmo.textSecondary
            },
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun UsageOverviewCard(
    counts: ActivityStatisticsStore.DailyCounts,
    insights: LocalUsageInsights,
    isToday: Boolean,
    accent: Color,
    textPrimary: Color,
    textSecondary: Color
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = textPrimary.copy(alpha = 0.04f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                text = "今日解锁 ${counts.unlocks} 次 · 已选通知 ${counts.notifications} 条",
                color = textSecondary,
                fontSize = 10.5.sp,
                style = TABULAR_USAGE_STYLE
            )
            Text(insights.headline, color = textPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium, style = TABULAR_USAGE_STYLE)
            if (isToday && insights.hourlyTotals.any { it > 0L }) {
                Text("今日整机 24 小时活跃分布", color = textSecondary, fontSize = 10.sp)
                HourlyUsageBars(insights.hourlyTotals, accent, textSecondary)
            }
            insights.tips.forEach { tip ->
                Text("• $tip", color = textSecondary, fontSize = 10.5.sp, lineHeight = 14.sp)
            }
        }
    }
}

@Composable
private fun AiUsageEntryCard(
    apps: List<ResolvedAppUsage>, insights: LocalUsageInsights, counts: ActivityStatisticsStore.DailyCounts,
    isToday: Boolean, assistantConfig: ScreenAssistantConfig, textPrimary: Color, textSecondary: Color
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pool by com.example.globalminusone.system.ai.AiModelPoolStore.config.collectAsState()
    var loading by remember { mutableStateOf(false) }
    var includeAppNames by remember { mutableStateOf(false) }
    var showPromptPreview by remember { mutableStateOf(false) }
    var aiResult by remember { mutableStateOf<String?>(null) }
    var aiError by remember { mutableStateOf<String?>(null) }
    val destination by produceState<UsageAiDestinationPreview?>(null, assistantConfig, pool) {
        value = null
        value = withContext(Dispatchers.IO) {
            describeUsageAiDestination(context.applicationContext, assistantConfig)
        }
    }
    val prompt = remember(apps, insights, counts, isToday, includeAppNames) {
        buildExternalAiUsagePrompt(apps, insights, counts.unlocks, counts.notifications, isToday, includeAppNames)
    }
    val gmo = GmoTheme.colors
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceCard,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("可选 AI 评估入口（默认不自动联网）", color = gmo.accentText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                UsageFilterPill(
                    label = if (includeAppNames) "已含应用名" else "已匿名",
                    selected = includeAppNames,
                    onClick = { includeAppNames = !includeAppNames }
                )
            }
            Text(formatUsagePrivacyHint(includeAppNames), color = textSecondary, fontSize = 10.sp)
            Text(
                destination?.let(::formatUsageDestinationHint) ?: "目标：正在检测 AI 接口配置…",
                color = textSecondary, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            AiUsageEntryActions(
                loading = loading, canSend = canSendUsageAiEvaluation(apps.isNotEmpty(), destination),
                showPreview = showPromptPreview,
                onTogglePreview = { showPromptPreview = !showPromptPreview },
                onCopy = { copyTextWithToast(context, "UsagePrompt", prompt, "已复制使用统计摘要，可直接粘贴给外部 AI", sensitive = includeAppNames) },
                onSend = {
                    if (!loading) {
                        loading = true
                        aiError = null
                        launchUsageAiEvaluation(
                            scope = scope,
                            appContext = context.applicationContext,
                            assistantConfig = assistantConfig,
                            prompt = prompt,
                            onSuccess = { aiResult = it },
                            onError = { aiError = it },
                            onFinished = { loading = false }
                        )
                    }
                }
            )
            if (showPromptPreview) Text(prompt, color = textSecondary, fontSize = 10.sp, lineHeight = 13.5.sp)
            aiError?.let { Text(it, color = gmo.destructive, fontSize = 10.5.sp) }
            aiResult?.let { Text(it, color = textPrimary, fontSize = 11.sp, lineHeight = 15.sp) }
        }
    }
}

private fun launchUsageAiEvaluation(
    scope: CoroutineScope,
    appContext: Context,
    assistantConfig: ScreenAssistantConfig,
    prompt: String,
    onSuccess: (String) -> Unit,
    onError: (String) -> Unit,
    onFinished: () -> Unit
) {
    scope.launch {
        try {
            val outer = runCatchingCancellable {
                requestConfiguredLlmUsageEvaluation(appContext, assistantConfig, prompt)
            }
            val result = outer.getOrElse { ex ->
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.AI_AGENT,
                    "USAGE_AI_EVAL_FAIL",
                    "${ex.javaClass.simpleName}: ${ex.message.orEmpty().take(120)}"
                )
                Result.failure(ex)
            }
            result.onSuccess(onSuccess).onFailure { onError(it.message ?: "请求大模型失败") }
        } finally {
            onFinished()
        }
    }
}

@Composable
private fun AiUsageEntryActions(
    loading: Boolean, canSend: Boolean, showPreview: Boolean,
    onTogglePreview: () -> Unit, onCopy: () -> Unit, onSend: () -> Unit
) {
    val gmo = GmoTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        GmoTextButton(onClick = onTogglePreview, contentColor = gmo.accentText) { Text(if (showPreview) "收起摘要" else "预览摘要", fontSize = 10.5.sp) }
        GmoTextButton(onClick = onCopy, contentColor = gmo.accentText) { Text("复制摘要", fontSize = 10.5.sp) }
        GmoTextButton(enabled = !loading && canSend, contentColor = gmo.accentText, onClick = onSend) {
            Text(if (loading) "分析中…" else "发送评估", fontSize = 10.5.sp)
        }
    }
}

private fun formatUsagePrivacyHint(includeAppNames: Boolean): String =
    if (includeAppNames) "注意：已勾选附带前 10 应用名称、时长与启动次数；不含通知正文。"
    else "默认已匿名化（仅含 应用 #1..#10 时长与频次，不含真实应用名与通知正文）。"

private fun formatUsageDestinationHint(dest: UsageAiDestinationPreview): String =
    if (dest.isConfigured) "目标：${dest.providerName} · ${dest.model}（${dest.sourceLabel} · 计入「${dest.billingScopeLabel}」）"
    else "目标：尚未配置接口（${dest.sourceLabel}）"

@Composable
private fun UsagePermissionMissingView(context: Context, textSecondary: Color, onRequestClose: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("需要“使用情况访问权限”才能统计各应用前台时长与排行。", color = textSecondary, fontSize = 12.sp)
        GmoTextButton(onClick = {
            if (startActivitySafely(context, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))) {
                onRequestClose()
            }
        }) { Text("前往系统授权") }
    }
}

@Composable
private fun UsageRankListBody(
    list: List<ResolvedAppUsage>,
    totalMs: Long,
    isToday: Boolean,
    counts: ActivityStatisticsStore.DailyCounts,
    insights: LocalUsageInsights,
    showAiEntry: Boolean,
    assistantConfig: ScreenAssistantConfig,
    expandedPkg: String?,
    accent: Color,
    textPrimary: Color,
    textSecondary: Color,
    onTogglePkg: (String) -> Unit,
    onRequestClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    LazyColumn(
        state = listState,
        userScrollEnabled = true,
        flingBehavior = rememberPanelFlingBehavior(),
        modifier = modifier.ownPanelScrollGestures(
            enabled = true,
            axis = PanelGestureAxis.Vertical,
            canScrollVertically = { dy -> if (dy < 0f) listState.canScrollForward else listState.canScrollBackward }
        ),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item(key = "usage-overview") {
            UsageOverviewCard(counts, insights, isToday, accent, textPrimary, textSecondary)
        }
        if (showAiEntry) {
            item(key = "usage-ai-entry") {
                AiUsageEntryCard(list, insights, counts, isToday, assistantConfig, textPrimary, textSecondary)
            }
        }
        if (list.isEmpty()) {
            item(key = "usage-empty") {
                Text("当前周期暂无使用数据，可尝试点击上方「刷新」。", color = textSecondary, fontSize = 11.5.sp)
            }
        }
        itemsIndexed(list, key = { _, entry -> entry.info.packageName }) { idx, entry ->
            UsageAppRankRow(
                rank = idx + 1,
                entry = entry,
                totalMs = totalMs.coerceAtLeast(1L),
                isToday = isToday,
                expanded = expandedPkg == entry.info.packageName,
                accent = accent,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                onToggle = { onTogglePkg(entry.info.packageName) },
                onLaunch = { AppAndIntentLauncher.launchApp(context, entry.info.packageName); onRequestClose() },
                onOpenInfo = {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${entry.info.packageName}"))
                    if (startActivitySafely(context, intent)) onRequestClose()
                }
            )
        }
    }
}

@Composable
private fun UsageAppRankRow(
    rank: Int, entry: ResolvedAppUsage, totalMs: Long, isToday: Boolean, expanded: Boolean,
    accent: Color, textPrimary: Color, textSecondary: Color,
    onToggle: () -> Unit, onLaunch: () -> Unit, onOpenInfo: () -> Unit
) {
    val pkg = entry.info.packageName
    var iconBmp by remember(pkg) { mutableStateOf(AppAndIntentLauncher.peekAppIconBitmap(pkg)) }
    val ctx = LocalContext.current
    LaunchedEffect(pkg) {
        if (iconBmp == null) {
            AppAndIntentLauncher.getAppInfoCached(ctx, pkg, notify = false)
            iconBmp = AppAndIntentLauncher.peekAppIconBitmap(pkg)
        }
    }
    val pct = ((entry.foregroundMillis.toDouble() / totalMs.toDouble()) * 100.0).toInt().coerceIn(0, 100)
    Surface(
        onClick = onToggle,
        shape = RoundedCornerShape(10.dp),
        color = textPrimary.copy(alpha = if (expanded) 0.08f else 0.04f),
        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
    ) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("$rank", color = if (rank <= 3) accent else textSecondary, fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold, style = TABULAR_USAGE_STYLE)
                val bmp = iconBmp
                if (bmp != null) {
                    Image(bmp, contentDescription = null, modifier = Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)))
                } else {
                    Box(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(accent.copy(alpha = 0.2f)))
                }
                Text(entry.info.label, color = textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${formatDurationLabel(entry.foregroundMillis)} · $pct%", color = textSecondary,
                    fontSize = 11.sp, style = TABULAR_USAGE_STYLE)
            }
            LinearProgressIndicator(
                progress = { (entry.foregroundMillis.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f) },
                color = accent, trackColor = textPrimary.copy(alpha = 0.08f),
                modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp))
            )
            if (expanded) ExpandedUsageDetail(entry, isToday, accent, textSecondary, onLaunch, onOpenInfo)
        }
    }
}

@Composable
private fun ExpandedUsageDetail(
    entry: ResolvedAppUsage,
    isToday: Boolean,
    accent: Color,
    textSecondary: Color,
    onLaunch: () -> Unit,
    onOpenInfo: () -> Unit
) {
    val lastText = if (entry.lastUsedMs > 0L) {
        SimpleDateFormat("MM-dd HH:mm", Locale.ROOT).format(Date(entry.lastUsedMs))
    } else "--"
    val meta = buildString {
        append("包名: ${entry.info.packageName}")
        if (isToday && entry.launchCount > 0) append(" · 启动 ${entry.launchCount} 次")
        append(" · 最后活跃 $lastText")
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(meta, color = textSecondary, fontSize = 10.5.sp)
        if (isToday) HourlyUsageBars(entry.hourlyMillis, accent, textSecondary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GmoTextButton(onClick = onLaunch, contentColor = accent) { Text("打开应用", fontSize = 11.5.sp) }
            GmoTextButton(onClick = onOpenInfo, contentColor = accent) { Text("系统应用详情", fontSize = 11.5.sp) }
        }
    }
}

@Composable
private fun HourlyUsageBars(hourlyMillis: List<Long>, accent: Color, textSecondary: Color) {
    val peak = hourlyMillis.maxOrNull()?.coerceAtLeast(1L) ?: 1L
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().height(26.dp).padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom
        ) {
            hourlyMillis.forEach { ms ->
                val frac = (ms.toFloat() / peak.toFloat()).coerceIn(0.08f, 1f)
                val barColor = if (ms > 0L) accent.copy(alpha = 0.85f) else textSecondary.copy(alpha = 0.16f)
                Box(Modifier.weight(1f).fillMaxHeight(if (ms > 0L) frac else 0.06f).clip(RoundedCornerShape(1.dp)).background(barColor))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("00:00", color = textSecondary, fontSize = 9.sp)
            Text("12:00", color = textSecondary, fontSize = 9.sp)
            Text("24:00", color = textSecondary, fontSize = 9.sp)
        }
    }
}

private fun formatDurationLabel(ms: Long): String {
    val totalMin = (ms / 60_000L).coerceAtLeast(0L)
    val h = totalMin / 60L; val m = totalMin % 60L
    return when {
        h > 0L -> "${h}小时${m}分"
        totalMin > 0L -> "${m}分"
        ms > 0L -> "${(ms / 1000L).coerceAtLeast(1L)}秒"
        else -> "0分"
    }
}
