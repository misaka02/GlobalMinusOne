package com.example.globalminusone.ui.panel.tools

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.example.globalminusone.data.BatteryCurrentUnitMode
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.service.ActiveWindowInfo
import com.example.globalminusone.service.GlobalAccessibilityService
import com.example.globalminusone.service.overlay.isTrackableForegroundPackage
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.HardwareStatus
import com.example.globalminusone.system.SystemMonitor
import com.example.globalminusone.system.computeBatteryPowerWatts
import com.example.globalminusone.system.copyTextWithToast
import com.example.globalminusone.system.normalizeBatteryCurrentMa
import com.example.globalminusone.system.startActivitySafely
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.panel.cards.LocalCardColors
import com.example.globalminusone.ui.panel.cards.formatCompactRate
import com.example.globalminusone.ui.panel.cards.formatTotalTraffic
import com.example.globalminusone.ui.panel.cards.queryLatestResumedActivity
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.gesture.rememberPanelFlingBehavior
import com.example.globalminusone.ui.shared.GmoTextButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val TABULAR_MONITOR_STYLE = TextStyle(fontFeatureSettings = "tnum")

@Composable
internal fun LiveSystemMonitorPod(
    repository: MinusOneRepository,
    onRequestClose: () -> Unit
) {
    val context = LocalContext.current
    val colors = LocalCardColors.current
    val unitMode by repository.collectStateSlice { it.advancedConfig.batteryCurrentUnitMode }
    LaunchedEffect(unitMode) { SystemMonitor.setBatteryCurrentUnitMode(unitMode) }
    val hw by remember(context) { SystemMonitor.observe(context) }.collectAsState()
    val a11yConnected by GlobalAccessibilityService.connectedState.collectAsState()
    val recentActivities by GlobalAccessibilityService.recentActivities.collectAsState()
    val fallbackPkg by repository.currentForegroundPackage.collectAsState()
    val (pkg, className) = rememberResolvedActiveWindow(context, a11yConnected, fallbackPkg)
    val appInfo = remember(pkg) { if (pkg.isNotBlank()) AppAndIntentLauncher.peekAppInfoCached(pkg) else null }
    val bootTraffic = if (hw.totalRxBytes >= 0L && hw.totalTxBytes >= 0L) hw.totalRxBytes + hw.totalTxBytes else null

    val scroll = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .ownPanelScrollGestures(
                enabled = true,
                axis = PanelGestureAxis.Vertical,
                canScrollVertically = { dy -> if (dy < 0f) scroll.canScrollForward else scroll.canScrollBackward }
            )
            .verticalScroll(
                scroll,
                enabled = true,
                flingBehavior = rememberPanelFlingBehavior()
            )
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ActiveActivitySection(
            pkg = pkg,
            appLabel = appInfo?.label.orEmpty(),
            className = className,
            a11yConnected = a11yConnected,
            recentActivities = recentActivities,
            accent = colors.accent,
            textPrimary = colors.textPrimary,
            textSecondary = colors.textSecondary,
            onCopy = { txt -> copyTextWithToast(context, "ActiveWindow", txt, "已复制：$txt") },
            onOpenDetails = {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
                if (pkg.isNotBlank() && startActivitySafely(context, intent)) onRequestClose()
            },
            onOpenAccessibility = {
                if (startActivitySafely(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))) onRequestClose()
            }
        )
        PowerAndBatterySection(
            hw = hw, unitMode = unitMode, accent = colors.accent,
            textPrimary = colors.textPrimary, textSecondary = colors.textSecondary,
            onCycleUnitMode = {
                val modes = BatteryCurrentUnitMode.entries
                val next = modes[(modes.indexOf(unitMode) + 1) % modes.size]
                SystemMonitor.setBatteryCurrentUnitMode(next)
                repository.updateAdvancedConfig { it.copy(batteryCurrentUnitMode = next) }
            }
        )
        NetworkSpeedSection(hw, bootTraffic, colors.textPrimary, colors.textSecondary)
        MemoryAndStorageSection(hw, colors.accent, colors.textPrimary)
    }
}

@Composable
private fun rememberResolvedActiveWindow(
    context: Context,
    a11yConnected: Boolean,
    fallbackPkg: String
): Pair<String, String> {
    val activeWin by GlobalAccessibilityService.activeWindow.collectAsState()
    var usageFallback by remember { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(a11yConnected, activeWin.packageName) {
        if (activeWin.packageName.isBlank()) {
            usageFallback = queryLatestResumedActivity(context.applicationContext)
        }
    }
    val rootPkg = remember(activeWin.packageName, a11yConnected) {
        if (!a11yConnected) null else runCatching {
            GlobalAccessibilityService.instance?.activeWindowRoot()?.packageName?.toString()
        }.getOrNull()?.takeIf { isTrackableForegroundPackage(context.packageName, it) }
    }
    val pkg = if (!a11yConnected) {
        usageFallback?.first?.ifBlank { fallbackPkg } ?: fallbackPkg
    } else {
        activeWin.packageName.ifBlank { fallbackPkg.ifBlank { rootPkg ?: usageFallback?.first.orEmpty() } }
    }
    val className = activeWin.className.ifBlank {
        if (usageFallback?.first == pkg) usageFallback?.second.orEmpty() else ""
    }
    return pkg to className
}

@NonRestartableComposable
@Composable
private fun ActiveActivitySection(
    pkg: String,
    appLabel: String,
    className: String,
    a11yConnected: Boolean,
    recentActivities: List<ActiveWindowInfo>,
    accent: Color,
    textPrimary: Color,
    textSecondary: Color,
    onCopy: (String) -> Unit,
    onOpenDetails: () -> Unit,
    onOpenAccessibility: () -> Unit
) {
    MonitorSectionCard(title = "当前活跃应用与活动", accent = accent) {
        if (!a11yConnected && pkg.isBlank()) {
            Text("辅助服务未连接，无法捕获前台应用与活动名。", color = textSecondary, fontSize = 11.5.sp)
            GmoTextButton(onClick = onOpenAccessibility, contentColor = accent) { Text("前往开启辅助服务", fontSize = 12.sp) }
        } else {
            ActiveActivityDetails(
                pkg = pkg,
                appLabel = appLabel,
                className = className,
                a11yConnected = a11yConnected,
                recentActivities = recentActivities,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                onCopy = onCopy,
                onOpenDetails = onOpenDetails,
                onOpenAccessibility = onOpenAccessibility
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun ActiveActivityDetails(
    pkg: String,
    appLabel: String,
    className: String,
    a11yConnected: Boolean,
    recentActivities: List<ActiveWindowInfo>,
    textPrimary: Color,
    textSecondary: Color,
    onCopy: (String) -> Unit,
    onOpenDetails: () -> Unit,
    onOpenAccessibility: () -> Unit
) {
    val title = if (appLabel.isNotBlank()) "$appLabel ($pkg)" else pkg.ifBlank { "等待前台窗口切换" }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = title,
            color = textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = if (className.isNotBlank()) "Activity: $className" else "Activity: 暂未捕获类名",
            color = textSecondary,
            fontSize = 11.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        val gmo = GmoTheme.colors
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (pkg.isNotBlank()) {
                GmoTextButton(onClick = { onCopy(pkg) }, contentColor = gmo.accentText) { Text("复制包名", fontSize = 11.sp) }
                if (className.isNotBlank()) {
                    GmoTextButton(onClick = { onCopy("$pkg/$className") }, contentColor = gmo.accentText) { Text("复制活动", fontSize = 11.sp) }
                }
                GmoTextButton(onClick = onOpenDetails, contentColor = gmo.accentText) { Text("应用详情", fontSize = 11.sp) }
            }
            if (!a11yConnected) GmoTextButton(onClick = onOpenAccessibility, contentColor = gmo.accentText) { Text("重连辅助服务", fontSize = 11.sp) }
        }
        if (recentActivities.isNotEmpty()) {
            RecentActivityTraceList(recentActivities, textPrimary, textSecondary, onCopy)
        }
    }
}

@Composable
private fun RecentActivityTraceList(
    recent: List<ActiveWindowInfo>,
    textPrimary: Color,
    textSecondary: Color,
    onCopy: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(textPrimary.copy(alpha = 0.04f))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text("最近切换轨迹（点击复制）", color = textSecondary, fontSize = 10.sp, fontWeight = FontWeight.Medium)
        recent.take(5).forEach { entry ->
            val label = AppAndIntentLauncher.peekAppInfoCached(entry.packageName)?.label ?: entry.packageName
            val shortCls = entry.className.substringAfterLast('.').ifBlank { "主界面" }
            val timeStr = remember(entry.updatedAtMs) {
                SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date(entry.updatedAtMs))
            }
            val copyVal = if (entry.className.isNotBlank()) "${entry.packageName}/${entry.className}" else entry.packageName
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(5.dp))
                    .clickable { onCopy(copyVal) }
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$label · $shortCls",
                    color = textPrimary,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 6.dp)
                )
                Text(timeStr, color = textSecondary, fontSize = 10.sp, style = TABULAR_MONITOR_STYLE)
            }
        }
    }
}

@Composable
private fun PowerAndBatterySection(
    hw: HardwareStatus,
    unitMode: BatteryCurrentUnitMode,
    accent: Color,
    textPrimary: Color,
    textSecondary: Color,
    onCycleUnitMode: () -> Unit
) {
    val (currentText, powerText) = remember(hw, unitMode) { formatDisplayedPowerAndCurrent(hw, unitMode) }
    MonitorSectionCard(
        title = "实时功耗与电池",
        accent = accent,
        headerAction = { BatteryUnitModeChip(unitMode, accent, onCycleUnitMode) }
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            MetricTile("功率", powerText, textPrimary, textSecondary)
            MetricTile("电流", currentText, textPrimary, textSecondary)
            MetricTile("电量", "${hw.batteryLevel}%${if (hw.isCharging) " 充" else ""}", textPrimary, textSecondary)
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            MetricTile("电压", if (hw.batteryVoltageMv > 0) "${hw.batteryVoltageMv} mV" else "--", textPrimary, textSecondary)
            MetricTile("温度", "${hw.batteryTempCelsius} °C", textPrimary, textSecondary)
            MetricTile("状态", if (hw.isCharging) "充电中" else "放电中", textPrimary, textSecondary)
        }
    }
}

@NonRestartableComposable
@Composable
private fun BatteryUnitModeChip(
    unitMode: BatteryCurrentUnitMode,
    accent: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier.heightIn(min = 40.dp).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "单位:${unitMode.label}",
            color = accent,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(accent.copy(alpha = 0.14f))
                .padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

private fun formatDisplayedPowerAndCurrent(hw: HardwareStatus, unitMode: BatteryCurrentUnitMode): Pair<String, String> {
    val currentMa = if (hw.rawBatteryCurrent != 0) {
        normalizeBatteryCurrentMa(
            rawCurrent = hw.rawBatteryCurrent,
            isCharging = hw.isCharging,
            voltageMv = hw.batteryVoltageMv,
            mode = unitMode,
            observedPeakAbsRaw = SystemMonitor.observedPeakRawCurrent()
        )
    } else hw.batteryCurrentMa
    val powerWatts = if (hw.rawBatteryCurrent != 0) {
        computeBatteryPowerWatts(currentMa, hw.batteryVoltageMv)
    } else hw.batteryPowerWatts
    val currentText = if (currentMa == 0) "读取中/不支持" else "${if (currentMa > 0) "+" else ""}$currentMa mA"
    val powerText = if (powerWatts <= 0f) "-- W" else String.format(Locale.ROOT, "%.2f W", powerWatts)
    return currentText to powerText
}

@NonRestartableComposable
@Composable
private fun NetworkSpeedSection(hw: HardwareStatus, bootTraffic: Long?, textPrimary: Color, textSecondary: Color) {
    MonitorSectionCard(title = "实时网速与流量", accent = Color(0xFF0F766E)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            MetricTile("下行速率", "↓ ${formatCompactRate(hw.rxBytesPerSec)}", textPrimary, textSecondary)
            MetricTile("上行速率", "↑ ${formatCompactRate(hw.txBytesPerSec)}", textPrimary, textSecondary)
            MetricTile("本次开机", formatTotalTraffic(bootTraffic), textPrimary, textSecondary)
        }
    }
}

@NonRestartableComposable
@Composable
private fun MemoryAndStorageSection(hw: HardwareStatus, accent: Color, textPrimary: Color) {
    MonitorSectionCard(title = "内存与存储", accent = accent) {
        MetricProgressRow(
            label = "RAM ${hw.ramUsedGb}/${hw.ramTotalGb} GB (${hw.ramPercent}%)",
            fraction = hw.ramPercent / 100f,
            accent = accent,
            textPrimary = textPrimary
        )
        Spacer(Modifier.height(4.dp))
        MetricProgressRow(
            label = "ROM ${hw.romUsedGb}/${hw.romTotalGb} GB (${hw.romPercent}%)",
            fraction = hw.romPercent / 100f,
            accent = accent,
            textPrimary = textPrimary
        )
    }
}

@NonRestartableComposable
@Composable
private fun MonitorSectionCard(
    title: String,
    accent: Color,
    headerAction: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val gmo = GmoTheme.colors
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = gmo.surfaceCard,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, color = accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                headerAction?.invoke()
            }
            content()
        }
    }
}

@NonRestartableComposable
@Composable
private fun MetricTile(label: String, value: String, textPrimary: Color, textSecondary: Color) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(
            text = value,
            color = textPrimary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            style = TABULAR_MONITOR_STYLE
        )
        Text(label, color = textSecondary, fontSize = 10.sp, maxLines = 1)
    }
}

@NonRestartableComposable
@Composable
private fun MetricProgressRow(label: String, fraction: Float, accent: Color, textPrimary: Color) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = textPrimary, fontSize = 11.sp, style = TABULAR_MONITOR_STYLE)
        Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)).background(textPrimary.copy(alpha = 0.08f))) {
            LinearProgressIndicator(
                progress = { fraction.coerceIn(0f, 1f) },
                color = accent,
                trackColor = Color.Transparent,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
