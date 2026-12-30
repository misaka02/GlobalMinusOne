package com.example.globalminusone.ui.panel.agent

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Velocity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.resolvedModalMenuMs
import com.example.globalminusone.data.customcard.CustomCardInstallRecord
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.CrashSnapshot
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.diagnostics.RuntimeLogEntry
import com.example.globalminusone.data.diagnostics.RuntimeLogLevel
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.agent.RuntimeHealthSnapshot
import com.example.globalminusone.system.agent.SelfAgentReadTools
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.motion.MotionTokens
import com.example.globalminusone.ui.panel.PanelConfirmDialog
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val DIAGNOSTIC_LEVEL_FILTERS = listOf(RuntimeLogLevel.ERROR, RuntimeLogLevel.WARN, RuntimeLogLevel.INFO)
internal val DIAGNOSTIC_CATEGORY_FILTERS: List<RuntimeLogCategory> = RuntimeLogCategory.entries

internal fun filterRuntimeLogEntries(
    entries: List<RuntimeLogEntry>,
    filterLevel: RuntimeLogLevel?,
    filterCategory: RuntimeLogCategory?
): List<RuntimeLogEntry> = entries.asReversed().filter {
    (filterLevel == null || it.level == filterLevel) && (filterCategory == null || it.category == filterCategory)
}

internal fun resolveDiagnosticsExportFileName(nowMs: Long = System.currentTimeMillis()): String {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date(nowMs))
    return "GlobalMinusOne-diagnostics-$stamp.txt"
}

internal fun buildSanitizedDiagnosticsExportText(healthText: String): String =
    AppRuntimeLogStore.formatSanitizedReport(healthText)

internal data class DiagnosticsSnapshotState(
    val loaded: Boolean = false,
    val health: RuntimeHealthSnapshot? = null,
    val healthError: String? = null,
    val brokenCards: List<CustomCardInstallRecord> = emptyList(),
    val cardsLoadError: String? = null
)

internal fun loadDiagnosticsSnapshot(
    appContext: Context,
    repository: MinusOneRepository,
    collectHealthFn: (Context, MinusOneRepository) -> RuntimeHealthSnapshot = SelfAgentReadTools::collectHealth
): DiagnosticsSnapshotState = collectDiagnosticsSnapshot(
    collectHealthFn = { collectHealthFn(appContext, repository) },
    listInstalledCardsFn = { CustomCardPackageStore.forAppFilesDir(appContext.filesDir).listInstalled() }
)

internal fun collectDiagnosticsSnapshot(
    collectHealthFn: () -> RuntimeHealthSnapshot,
    listInstalledCardsFn: () -> List<CustomCardInstallRecord>
): DiagnosticsSnapshotState {
    var healthError: String? = null
    val health = runCatchingCancellable { collectHealthFn() }
        .onFailure { err ->
            val detail = err.message.orEmpty().ifBlank { err.javaClass.simpleName }.take(120)
            healthError = detail
            AppRuntimeLogStore.warn(RuntimeLogCategory.AI_AGENT, "DIAG_HEALTH_COLLECT_FAIL", detail)
        }
        .getOrNull()

    var cardsLoadError: String? = null
    val broken = runCatchingCancellable { listInstalledCardsFn() }
        .onFailure { err ->
            val detail = err.message.orEmpty().ifBlank { err.javaClass.simpleName }.take(120)
            cardsLoadError = detail
            AppRuntimeLogStore.warn(RuntimeLogCategory.CUSTOM_CARD, "DIAG_CARDS_LIST_FAIL", detail)
        }
        .getOrNull()
        .orEmpty()
        .filter { it.meta.lastError.isNotBlank() }

    return DiagnosticsSnapshotState(
        loaded = true,
        health = health,
        healthError = healthError,
        brokenCards = broken,
        cardsLoadError = cardsLoadError
    )
}

/** Standalone offline diagnostics & sanitized log viewer requiring zero AI API configuration. */
@Composable
internal fun RuntimeDiagnosticsPanel(
    repository: MinusOneRepository,
    onAskAiToAnalyze: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val entries by AppRuntimeLogStore.entries.collectAsState()
    val lastCrash by AppRuntimeLogStore.lastCrash.collectAsState()
    var filterLevel by remember { mutableStateOf<RuntimeLogLevel?>(null) }
    var filterCategory by remember { mutableStateOf<RuntimeLogCategory?>(null) }
    var cardRefreshNonce by remember { mutableIntStateOf(0) }
    var exporting by remember { mutableStateOf(false) }
    BindDiagnosticsResumeRefresh { cardRefreshNonce++ }
    val snapshot by produceState(DiagnosticsSnapshotState(), repository, cardRefreshNonce) {
        value = withContext(Dispatchers.IO) { loadDiagnosticsSnapshot(context.applicationContext, repository) }
    }
    val healthSnapshot = snapshot.health
    val brokenCards = snapshot.brokenCards
    val healthText = remember(snapshot) {
        formatDiagnosticsHealthDetailText(snapshot)
    }
    val latestHealthText by rememberUpdatedState(healthText)
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            exporting = true
            try {
                val content = buildSanitizedDiagnosticsExportText(latestHealthText)
                runCatchingCancellable {
                    withContext(Dispatchers.IO) {
                        val out = context.contentResolver.openOutputStream(uri, "wt")
                            ?: error("无法写入所选文件")
                        out.bufferedWriter(Charsets.UTF_8).use { writer -> writer.write(content) }
                    }
                }.onSuccess {
                    Toast.makeText(context, "已导出脱敏诊断日志", Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    val detail = err.message.orEmpty().ifBlank { err.javaClass.simpleName }
                    AppRuntimeLogStore.warn(RuntimeLogCategory.STORAGE, "DIAG_EXPORT_FAIL", detail)
                    Toast.makeText(context, "导出失败：$detail", Toast.LENGTH_LONG).show()
                }
            } finally {
                exporting = false
            }
        }
    }
    val filtered = remember(entries, filterLevel, filterCategory) {
        filterRuntimeLogEntries(entries, filterLevel, filterCategory)
    }
    val categoryCounts = remember(entries) { entries.groupingBy { it.category }.eachCount() }
    val animMs by repository.collectStateSlice("diagnostics-anim-ms") { it.themeConfig.resolvedModalMenuMs() }
    var healthExpanded by remember { mutableStateOf(false) }
    val compactSummary = remember(snapshot, entries.size) {
        formatDiagnosticsCompactSummary(snapshot, entries.size)
    }

    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = if (compact) 10.dp else 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        DiagnosticsHealthCard(
            compactSummary = compactSummary,
            healthText = healthText,
            expanded = healthExpanded,
            animMs = animMs,
            exporting = exporting,
            onToggleExpand = { healthExpanded = !healthExpanded },
            onRefresh = { cardRefreshNonce++ },
            onCopyReport = {
                copyTextWithToast(context, "Diagnostics", buildSanitizedDiagnosticsExportText(healthText), "已复制脱敏诊断报告")
            },
            onExportReport = {
                runCatchingCancellable { exportLauncher.launch(resolveDiagnosticsExportFileName()) }.onFailure { err ->
                    val detail = err.message.orEmpty().ifBlank { err.javaClass.simpleName }
                    AppRuntimeLogStore.warn(RuntimeLogCategory.STORAGE, "DIAG_EXPORT_PICKER_FAIL", detail)
                    Toast.makeText(context, "无法打开文件保存器，可先点击“复制报告”", Toast.LENGTH_SHORT).show()
                }
            },
            onAskAi = onAskAiToAnalyze?.let { ask ->
                { ask("请根据当前运行健康度与最近警告/错误日志帮我分析原因并给出修复建议。") }
            }
        ) {
            snapshot.cardsLoadError?.let { loadErr ->
                DiagnosticsDegradedNotice(
                    message = "自定义卡片状态读取失败：$loadErr（无法确认是否存在异常卡片，可点击「重检」重试）"
                )
            }
            healthSnapshot?.let {
                DiagnosticsSelfHealSection(health = it, brokenCards = brokenCards, onCardChange = { cardRefreshNonce++ })
            }
            com.example.globalminusone.ui.shared.AccessibilityKeepAliveCard(compact = true)
        }
        lastCrash?.let { CrashBannerCard(it) { launchDiagnosticsClear(context, scope, clearCrash = true) } }
        DiagnosticsFilterStrip(
            filterLevel = filterLevel,
            filterCategory = filterCategory,
            categoryCounts = categoryCounts,
            onSelectLevel = { filterLevel = it },
            onSelectCategory = { filterCategory = it },
            onClearAll = { launchDiagnosticsClear(context, scope, clearCrash = false) }
        )
        DiagnosticsLogList(filtered = filtered, modifier = Modifier.weight(1f))
    }
}

internal fun formatDiagnosticsCompactSummary(
    snapshot: DiagnosticsSnapshotState,
    entryCount: Int
): String {
    if (!snapshot.loaded) return "正在采集运行健康度…"
    val health = snapshot.health
    val cardNote = when {
        snapshot.cardsLoadError != null -> " · 卡片状态读取失败"
        snapshot.brokenCards.isNotEmpty() -> " · ${snapshot.brokenCards.size} 张异常卡片"
        else -> ""
    }
    if (health == null) {
        val reason = snapshot.healthError?.ifBlank { "未知异常" } ?: "未知异常"
        return "体检采集失败（$reason） · 共 $entryCount 条日志$cardNote"
    }
    val svc = if (health.serviceRunning) "服务正常" else "服务未运行"
    val a11y = if (health.accessibilityConnected) "无障碍正常" else "无障碍未连"
    return "$svc · $a11y · 共 $entryCount 条日志$cardNote"
}

internal fun formatDiagnosticsHealthDetailText(snapshot: DiagnosticsSnapshotState): String {
    if (!snapshot.loaded) return "正在采集运行健康度与自定义卡片状态…"
    val health = snapshot.health
    if (health != null) return health.toReadableReport()
    val reason = snapshot.healthError?.ifBlank { "未知异常" } ?: "未知异常"
    return "运行健康度采集失败：$reason\n请点击「重检」重试，或导出下方脱敏日志进一步排查。"
}

@NonRestartableComposable
@Composable
private fun DiagnosticsDegradedNotice(message: String) {
    val gmo = GmoTheme.colors
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.destructiveSoft,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = message,
            fontSize = 11.sp,
            color = gmo.destructive,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun BindDiagnosticsResumeRefresh(onResume: () -> Unit) {
    val latestOnResume by rememberUpdatedState(onResume)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) latestOnResume()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}

private fun launchDiagnosticsClear(context: Context, scope: kotlinx.coroutines.CoroutineScope, clearCrash: Boolean) {
    scope.launch {
        val receipt = if (clearCrash) AppRuntimeLogStore.clearLastCrashAndVerifyDisk() else AppRuntimeLogStore.clearLogsAndVerifyDisk()
        val msg = when {
            clearCrash && receipt.diskConfirmed -> "已清除上次崩溃快照"
            clearCrash -> "崩溃快照未从磁盘移除：${receipt.diskError}"
            receipt.diskConfirmed -> "已清空内存与磁盘错误日志"
            else -> "已清空内存缓存，但磁盘错误日志未确认删除：${receipt.diskError}"
        }
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }
}

@NonRestartableComposable
@Composable
private fun DiagnosticsLogList(filtered: List<RuntimeLogEntry>, modifier: Modifier = Modifier) {
    val gmo = GmoTheme.colors
    if (filtered.isEmpty()) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                "暂无匹配运行事件（悬浮窗/保存/卡片/同步/OCR 关键事件会自动记录在此）",
                fontSize = 12.sp,
                color = gmo.textSecondary
            )
        }
    } else {
        LazyColumn(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(filtered, key = { it.id }) { RuntimeLogEntryRow(it) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun DiagnosticsHealthCard(
    compactSummary: String,
    healthText: String,
    expanded: Boolean,
    animMs: Int,
    exporting: Boolean,
    onToggleExpand: () -> Unit,
    onRefresh: () -> Unit,
    onCopyReport: () -> Unit,
    onExportReport: () -> Unit,
    onAskAi: (() -> Unit)?,
    extraContent: @Composable () -> Unit
) {
    val gmo = GmoTheme.colors
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp),
        color = gmo.surfaceCard
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onToggleExpand),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("运行体检与脱敏日志", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = gmo.textPrimary)
                    Text(compactSummary, fontSize = 11.sp, color = gmo.textSecondary)
                }
                Text(
                    if (expanded) "收起详情 ▴" else "体检详情 ▾",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = gmo.accentText
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                DiagnosticsActionPill(Icons.Rounded.ContentCopy, "复制报告", onClick = onCopyReport)
                DiagnosticsActionPill(
                    Icons.Share,
                    if (exporting) "导出中…" else "导出日志",
                    enabled = !exporting,
                    onClick = onExportReport
                )
                DiagnosticsActionPill(Icons.Rounded.RestartAlt, "重检", onClick = onRefresh)
                if (onAskAi != null) {
                    DiagnosticsActionPill(Icons.Rounded.AutoAwesome, "AI分析", accent = true, onClick = onAskAi)
                }
            }
            AnimatedVisibility(
                visible = expanded,
                enter = MotionTokens.expandFadeEnter(animMs),
                exit = MotionTokens.shrinkFadeExit(animMs)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SelectionContainer {
                        Text(
                            text = healthText,
                            style = TextStyle(
                                fontSize = 11.5.sp,
                                fontFeatureSettings = "tnum",
                                color = gmo.textSecondary
                            )
                        )
                    }
                    extraContent()
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun DiagnosticsActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    accent: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val gmo = GmoTheme.colors
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = if (accent) gmo.accentSoft else gmo.surfaceControl
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, Modifier.size(13.dp), tint = if (accent) gmo.accentText else gmo.textSecondary)
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = if (accent) gmo.accentText else gmo.textPrimary)
        }
    }
}

@Composable
private fun CrashBannerCard(crash: CrashSnapshot, onClear: () -> Unit) {
    val gmo = GmoTheme.colors
    var confirmClearCrash by remember(crash.summary) { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.destructiveSoft
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "上次未捕获异常 (${crash.threadName})",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = gmo.destructive
                )
                SelectionContainer {
                    Text(crash.summary, fontSize = 11.sp, color = gmo.textPrimary)
                }
            }
            TextButton(onClick = { confirmClearCrash = true }) { Text("清除", color = gmo.destructive) }
        }
    }
    if (confirmClearCrash) {
        PanelConfirmDialog(
            spec = GmoConfirmSpec(
                title = "清除上次崩溃快照？",
                message = "清除后该次未捕获异常记录将不再显示，确定要清除吗？",
                confirmLabel = "确认清除",
                destructive = true,
                onConfirm = onClear
            ),
            onDismiss = { confirmClearCrash = false }
        )
    }
}

private val DiagnosticsHorizontalScrollIsolation = object : NestedScrollConnection {
    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource
    ): Offset = Offset(available.x, 0f)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        Velocity(available.x, 0f)
}

@Composable
private fun DiagnosticsFilterStrip(
    filterLevel: RuntimeLogLevel?,
    filterCategory: RuntimeLogCategory?,
    categoryCounts: Map<RuntimeLogCategory, Int>,
    onSelectLevel: (RuntimeLogLevel?) -> Unit,
    onSelectCategory: (RuntimeLogCategory?) -> Unit,
    onClearAll: () -> Unit
) {
    val gmo = GmoTheme.colors
    var confirmClearLogs by remember { mutableStateOf(false) }
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .nestedScroll(DiagnosticsHorizontalScrollIsolation),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        item(key = "all") {
            DiagnosticsFilterChip(
                label = "全部",
                selected = filterLevel == null && filterCategory == null,
                onClick = { onSelectLevel(null); onSelectCategory(null) }
            )
        }
        items(DIAGNOSTIC_LEVEL_FILTERS, key = { "lvl_${it.name}" }) { lvl ->
            DiagnosticsFilterChip(
                label = lvl.badge,
                selected = filterLevel == lvl,
                onClick = { onSelectLevel(if (filterLevel == lvl) null else lvl) }
            )
        }
        items(DIAGNOSTIC_CATEGORY_FILTERS, key = { "cat_${it.name}" }) { cat ->
            val count = categoryCounts[cat] ?: 0
            val label = if (count > 0) "${cat.label}($count)" else cat.label
            DiagnosticsFilterChip(
                label = label,
                selected = filterCategory == cat,
                onClick = { onSelectCategory(if (filterCategory == cat) null else cat) }
            )
        }
        item(key = "clear") { TextButton(onClick = { confirmClearLogs = true }) { Text("清空", fontSize = 11.sp, color = gmo.destructive) } }
    }
    if (confirmClearLogs) {
        PanelConfirmDialog(
            spec = GmoConfirmSpec(
                title = "清空全部运行诊断日志？",
                message = "确定要清空所有内存与本地运行日志记录吗？清空后无法恢复。",
                confirmLabel = "确认清空",
                destructive = true,
                onConfirm = onClearAll
            ),
            onDismiss = { confirmClearLogs = false }
        )
    }
}

@NonRestartableComposable
@Composable
private fun DiagnosticsFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val gmo = GmoTheme.colors
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) gmo.accentSoft else gmo.surfaceWell
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) gmo.accentText else gmo.textSecondary,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun RuntimeLogEntryRow(entry: RuntimeLogEntry) {
    val gmo = GmoTheme.colors
    val timeStr = remember(entry.timestampMs) { SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date(entry.timestampMs)) }
    val tint = when (entry.level) {
        RuntimeLogLevel.ERROR -> gmo.destructive
        RuntimeLogLevel.WARN -> gmo.accentText
        RuntimeLogLevel.INFO -> gmo.accent
    }
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceCard
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 7.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "[${entry.level.badge}/${entry.category.label}] ${entry.code}",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = tint
                )
                Text(
                    timeStr,
                    style = TextStyle(
                        fontSize = 10.5.sp,
                        fontFeatureSettings = "tnum",
                        color = gmo.textMuted
                    )
                )
            }
            SelectionContainer {
                Text(entry.message, fontSize = 11.5.sp, color = gmo.textPrimary)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun DiagnosticsSelfHealSection(
    health: RuntimeHealthSnapshot,
    brokenCards: List<CustomCardInstallRecord>,
    onCardChange: () -> Unit
) {
    val context = LocalContext.current
    val gmo = GmoTheme.colors
    val missingPerm = !health.canDrawOverlays || !health.accessibilityConnected || !health.batteryOptIgnored
    if (!missingPerm && brokenCards.isEmpty()) return
    Surface(
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceWell
    ) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "一键离线自修向导",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = gmo.accentText
            )
            if (missingPerm) {
                MissingPermissionHealRow(context, health)
            }
            BrokenCardHealList(context, brokenCards, onCardChange)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@NonRestartableComposable
@Composable
private fun MissingPermissionHealRow(context: Context, health: RuntimeHealthSnapshot) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!health.canDrawOverlays) {
            SelfHealActionChip("授权悬浮窗") {
                val uri = Uri.parse("package:${context.packageName}")
                launchDiagSettings(context, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, uri))
            }
        }
        if (!health.accessibilityConnected) {
            SelfHealActionChip("开启无障碍") {
                launchDiagSettings(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        if (!health.batteryOptIgnored) {
            SelfHealActionChip("关闭电池优化") {
                launchDiagSettings(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
    }
}

@Composable
private fun BrokenCardHealList(
    context: Context,
    brokenCards: List<CustomCardInstallRecord>,
    onCardChange: () -> Unit
) {
    val scope = rememberCoroutineScope()
    brokenCards.take(3).forEach { card ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "异常卡片「${card.manifest.name}」",
                fontSize = 11.sp,
                color = GmoTheme.colors.textPrimary,
                modifier = Modifier.weight(1f)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (card.meta.enabled) {
                    SelfHealActionChip("停用") {
                        scope.launch {
                            runCatchingCancellable {
                                withContext(Dispatchers.IO) {
                                    CustomCardPackageStore.forAppFilesDir(context.filesDir)
                                        .updateInstallMeta(card.manifest.id) { it.copy(enabled = false) }
                                }
                            }.onSuccess {
                                onCardChange()
                            }.onFailure { err ->
                                AppRuntimeLogStore.warn(RuntimeLogCategory.CUSTOM_CARD, "DIAG_CARD_DISABLE_FAIL", err.message.orEmpty().take(80))
                                Toast.makeText(context, "停用卡片失败：${err.message ?: "请重试"}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                SelfHealActionChip("清报错") {
                    scope.launch {
                        runCatchingCancellable {
                            withContext(Dispatchers.IO) {
                                CustomCardPackageStore.forAppFilesDir(context.filesDir).recordError(card.manifest.id, "")
                            }
                        }.onSuccess {
                            onCardChange()
                        }.onFailure { err ->
                            AppRuntimeLogStore.warn(RuntimeLogCategory.CUSTOM_CARD, "DIAG_CARD_CLEAR_ERR_FAIL", err.message.orEmpty().take(80))
                            Toast.makeText(context, "清除报错失败：${err.message ?: "请重试"}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun SelfHealActionChip(label: String, onClick: () -> Unit) {
    val gmo = GmoTheme.colors
    Surface(onClick = onClick, shape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp), color = gmo.surfaceControl) {
        Text(
            label,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            color = gmo.textPrimary,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

private fun launchDiagSettings(context: Context, intent: Intent) {
    runCatchingCancellable { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.OVERLAY,
                "DIAG_SETTINGS_INTENT_FAIL",
                err.message.orEmpty().ifBlank { err.javaClass.simpleName }.take(80)
            )
            Toast.makeText(context, "无法直接跳转系统设置，请手动开启", Toast.LENGTH_SHORT).show()
        }
}
