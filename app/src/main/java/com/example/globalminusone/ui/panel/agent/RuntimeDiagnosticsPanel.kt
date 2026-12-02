package com.example.globalminusone.ui.panel.agent

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.CrashSnapshot
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.diagnostics.RuntimeLogEntry
import com.example.globalminusone.data.diagnostics.RuntimeLogLevel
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

/** Standalone offline diagnostics & sanitized log viewer requiring zero AI API configuration. */
@Composable
internal fun RuntimeDiagnosticsPanel(
    repository: MinusOneRepository,
    onAskAiToAnalyze: (String) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val context = LocalContext.current
    val entries by AppRuntimeLogStore.entries.collectAsState()
    val lastCrash by AppRuntimeLogStore.lastCrash.collectAsState()
    var filterLevel by remember { mutableStateOf<RuntimeLogLevel?>(null) }
    var filterCategory by remember { mutableStateOf<RuntimeLogCategory?>(null) }
    val healthText = remember(repository, entries.size) { SelfAgentReadTools.collectHealth(context, repository).toReadableReport() }
    val filtered = remember(entries, filterLevel, filterCategory) {
        entries.asReversed().filter {
            (filterLevel == null || it.level == filterLevel) &&
                (filterCategory == null || it.category == filterCategory)
        }
    }

    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = if (compact) 10.dp else 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        DiagnosticsHealthCard(
            healthText = healthText,
            onCopyReport = {
                val report = AppRuntimeLogStore.formatSanitizedReport(healthText)
                copyTextWithToast(context, "Diagnostics", report, "已复制脱敏诊断报告")
            },
            onAskAi = { onAskAiToAnalyze("请根据当前运行健康度与最近警告/错误日志帮我分析原因并给出修复建议。") }
        )
        lastCrash?.let { CrashBannerCard(it) { AppRuntimeLogStore.clearLastCrash() } }
        DiagnosticsFilterStrip(
            filterLevel = filterLevel,
            filterCategory = filterCategory,
            onSelectLevel = { filterLevel = it },
            onSelectCategory = { filterCategory = it },
            onClearAll = { AppRuntimeLogStore.clearLogs(); Toast.makeText(context, "已清空运行日志缓存", Toast.LENGTH_SHORT).show() }
        )
        DiagnosticsLogList(filtered = filtered, modifier = Modifier.weight(1f))
    }
}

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

@Composable
private fun DiagnosticsHealthCard(healthText: String, onCopyReport: () -> Unit, onAskAi: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("应用运行体检（无需 AI 离线可用）", fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
            Text(healthText, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onCopyReport) {
                    Icon(Icons.Rounded.ContentCopy, null, Modifier.size(14.dp))
                    Text(" 复制脱敏报告", fontSize = 11.5.sp)
                }
                FilledTonalButton(onClick = onAskAi) {
                    Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(14.dp))
                    Text(" 交给 AI 分析", fontSize = 11.5.sp)
                }
            }
        }
    }
}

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
                Text(crash.summary, fontSize = 11.sp, color = MaterialTheme.colorScheme.onErrorContainer)
            }
            TextButton(onClick = onClear) { Text("清除") }
        }
    }
}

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
                Text(timeStr, fontSize = 10.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(entry.message, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}
