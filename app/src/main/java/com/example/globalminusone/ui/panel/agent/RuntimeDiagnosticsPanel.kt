package com.example.globalminusone.ui.panel.agent

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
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
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.customcard.CustomCardInstallRecord
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.CrashSnapshot
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.diagnostics.RuntimeLogEntry
import com.example.globalminusone.data.diagnostics.RuntimeLogLevel
import com.example.globalminusone.system.agent.RuntimeHealthSnapshot
import com.example.globalminusone.system.agent.SelfAgentReadTools
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.ui.AppIcons as Icons
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val DIAGNOSTIC_LEVEL_FILTERS = listOf(RuntimeLogLevel.ERROR, RuntimeLogLevel.WARN)
private val DIAGNOSTIC_CATEGORY_FILTERS = listOf(
    RuntimeLogCategory.OVERLAY,
    RuntimeLogCategory.STORAGE,
    RuntimeLogCategory.CUSTOM_CARD,
    RuntimeLogCategory.WEBDAV
)

internal data class DiagnosticsSnapshotState(
    val health: RuntimeHealthSnapshot? = null,
    val brokenCards: List<CustomCardInstallRecord> = emptyList()
)

internal fun loadDiagnosticsSnapshot(
    appContext: Context,
    repository: MinusOneRepository,
    collectHealthFn: (Context, MinusOneRepository) -> RuntimeHealthSnapshot = SelfAgentReadTools::collectHealth
): DiagnosticsSnapshotState {
    val health = collectHealthFn(appContext, repository)
    val broken = runCatching { CustomCardPackageStore.forAppFilesDir(appContext.filesDir).listInstalled() }
        .getOrDefault(emptyList())
        .filter { it.meta.lastError.isNotBlank() }
    return DiagnosticsSnapshotState(health = health, brokenCards = broken)
}

/** Standalone offline diagnostics & sanitized log viewer requiring zero AI API configuration. */
@Composable
internal fun RuntimeDiagnosticsPanel(
    repository: MinusOneRepository,
    onAskAiToAnalyze: (String) -> Unit,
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
    BindDiagnosticsResumeRefresh { cardRefreshNonce++ }
    val snapshot by produceState(DiagnosticsSnapshotState(), repository, entries.size, cardRefreshNonce) {
        value = withContext(Dispatchers.IO) { loadDiagnosticsSnapshot(context.applicationContext, repository) }
    }
    val healthSnapshot = snapshot.health
    val brokenCards = snapshot.brokenCards
    val healthText = remember(healthSnapshot) { healthSnapshot?.toReadableReport() ?: "正在采集运行健康度与自定义卡片状态…" }
    val filtered = remember(entries, filterLevel, filterCategory) {
        entries.asReversed().filter {
            (filterLevel == null || it.level == filterLevel) && (filterCategory == null || it.category == filterCategory)
        }
    }
    var healthExpanded by remember { mutableStateOf(false) }
    val compactSummary = remember(healthSnapshot, brokenCards.size) {
        formatDiagnosticsCompactSummary(healthSnapshot, brokenCards.size)
    }

    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = if (compact) 10.dp else 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        DiagnosticsHealthCard(
            compactSummary = compactSummary, healthText = healthText, expanded = healthExpanded,
            onToggleExpand = { healthExpanded = !healthExpanded }, onRefresh = { cardRefreshNonce++ },
            onCopyReport = {
                copyTextWithToast(context, "Diagnostics", AppRuntimeLogStore.formatSanitizedReport(healthText), "已复制脱敏诊断报告")
            },
            onAskAi = { onAskAiToAnalyze("请根据当前运行健康度与最近警告/错误日志帮我分析原因并给出修复建议。") }
        ) {
            healthSnapshot?.let {
                DiagnosticsSelfHealSection(health = it, brokenCards = brokenCards, onCardChange = { cardRefreshNonce++ })
            }
            com.example.globalminusone.ui.settings.AccessibilityKeepAliveCard(compact = true)
        }
        lastCrash?.let { CrashBannerCard(it) { launchDiagnosticsClear(context, scope, clearCrash = true) } }
        DiagnosticsFilterStrip(
            filterLevel = filterLevel, filterCategory = filterCategory,
            onSelectLevel = { filterLevel = it }, onSelectCategory = { filterCategory = it },
            onClearAll = { launchDiagnosticsClear(context, scope, clearCrash = false) }
        )
        DiagnosticsLogList(filtered = filtered, modifier = Modifier.weight(1f))
    }
}

private fun formatDiagnosticsCompactSummary(health: RuntimeHealthSnapshot?, brokenCardCount: Int): String {
    health ?: return "正在采集运行健康度…"
    val svc = if (health.serviceRunning) "服务正常" else "服务未运行"
    val a11y = if (health.accessibilityConnected) "无障碍正常" else "无障碍未连"
    val cardNote = if (brokenCardCount > 0) " · ${brokenCardCount} 张异常卡片" else ""
    return "$svc · $a11y$cardNote"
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
    if (filtered.isEmpty()) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                "暂无匹配运行事件（悬浮窗/保存/卡片/同步/OCR 关键事件会自动记录在此）",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    } else {
        LazyColumn(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(filtered, key = { it.id }) { RuntimeLogEntryRow(it) }
        }
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable
@Composable
private fun DiagnosticsHealthCard(
    compactSummary: String,
    healthText: String,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onRefresh: () -> Unit,
    onCopyReport: () -> Unit,
    onAskAi: () -> Unit,
    extraContent: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onToggleExpand),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("运行体检与自修", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(compactSummary, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = onAskAi) {
                        Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(13.dp))
                        Text(" AI分析", fontSize = 11.sp)
                    }
                    Text(
                        if (expanded) "收起 ▴" else "详情 ▾",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SelectionContainer {
                        Text(
                            text = healthText,
                            style = TextStyle(
                                fontSize = 11.5.sp,
                                fontFeatureSettings = "tnum",
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onRefresh) {
                            Icon(Icons.Rounded.RestartAlt, null, Modifier.size(14.dp))
                            Text(" 重检", fontSize = 11.5.sp)
                        }
                        OutlinedButton(onClick = onCopyReport) {
                            Icon(Icons.Rounded.ContentCopy, null, Modifier.size(14.dp))
                            Text(" 复制脱敏报告", fontSize = 11.5.sp)
                        }
                    }
                    extraContent()
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun CrashBannerCard(crash: CrashSnapshot, onClear: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.error)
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
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                SelectionContainer {
                    Text(crash.summary, fontSize = 11.sp, color = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
            TextButton(onClick = onClear) { Text("清除") }
        }
    }
}

@NonRestartableComposable
@Composable
private fun DiagnosticsFilterStrip(
    filterLevel: RuntimeLogLevel?,
    filterCategory: RuntimeLogCategory?,
    onSelectLevel: (RuntimeLogLevel?) -> Unit,
    onSelectCategory: (RuntimeLogCategory?) -> Unit,
    onClearAll: () -> Unit
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        item(key = "all") {
            FilterChip(
                selected = filterLevel == null && filterCategory == null,
                onClick = { onSelectLevel(null); onSelectCategory(null) },
                label = { Text("全部", fontSize = 11.sp) }
            )
        }
        items(DIAGNOSTIC_LEVEL_FILTERS, key = { "lvl_${it.name}" }) { lvl ->
            FilterChip(
                selected = filterLevel == lvl,
                onClick = { onSelectLevel(if (filterLevel == lvl) null else lvl) },
                label = { Text(lvl.badge, fontSize = 11.sp) }
            )
        }
        items(DIAGNOSTIC_CATEGORY_FILTERS, key = { "cat_${it.name}" }) { cat ->
            FilterChip(
                selected = filterCategory == cat,
                onClick = { onSelectCategory(if (filterCategory == cat) null else cat) },
                label = { Text(cat.label, fontSize = 11.sp) }
            )
        }
        item(key = "clear") { TextButton(onClick = onClearAll) { Text("清空", fontSize = 11.sp) } }
    }
}

@Composable
private fun RuntimeLogEntryRow(entry: RuntimeLogEntry) {
    val timeStr = remember(entry.timestampMs) { SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date(entry.timestampMs)) }
    val tint = when (entry.level) {
        RuntimeLogLevel.ERROR -> MaterialTheme.colorScheme.error
        RuntimeLogLevel.WARN -> MaterialTheme.colorScheme.tertiary
        RuntimeLogLevel.INFO -> MaterialTheme.colorScheme.primary
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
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
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
            }
            SelectionContainer {
                Text(entry.message, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface)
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
    val missingPerm = !health.canDrawOverlays || !health.accessibilityConnected || !health.batteryOptIgnored
    if (!missingPerm && brokenCards.isEmpty()) return
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.tertiary)
    ) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "一键离线自修向导",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onTertiaryContainer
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
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.weight(1f)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (card.meta.enabled) {
                    SelfHealActionChip("停用") {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                CustomCardPackageStore.forAppFilesDir(context.filesDir)
                                    .updateInstallMeta(card.manifest.id) { it.copy(enabled = false) }
                            }
                            onCardChange()
                        }
                    }
                }
                SelfHealActionChip("清报错") {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            CustomCardPackageStore.forAppFilesDir(context.filesDir).recordError(card.manifest.id, "")
                        }
                        onCardChange()
                    }
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun SelfHealActionChip(label: String, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surface) {
        Text(label, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
    }
}

private fun launchDiagSettings(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { Toast.makeText(context, "无法直接跳转系统设置，请手动开启", Toast.LENGTH_SHORT).show() }
}
