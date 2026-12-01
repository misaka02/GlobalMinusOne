package com.example.globalminusone.ui.panel.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.TrafficStats
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.service.GlobalAccessibilityService
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.HardwareStatus
import com.example.globalminusone.system.SystemMonitor
import com.example.globalminusone.ui.panel.cards.LocalCardColors
import com.example.globalminusone.ui.panel.cards.formatCompactRate
import com.example.globalminusone.ui.panel.cards.formatTotalTraffic
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
internal fun LiveSystemMonitorPod(
    repository: MinusOneRepository,
    onRequestClose: () -> Unit
) {
    val context = LocalContext.current
    val colors = LocalCardColors.current
    val hw by remember(context) { SystemMonitor.observe(context) }.collectAsState()
    val a11yConnected by GlobalAccessibilityService.connectedState.collectAsState()
    val activeWin by GlobalAccessibilityService.activeWindow.collectAsState()
    val fallbackPkg by repository.currentForegroundPackage.collectAsState()
    val pkg = if (a11yConnected) activeWin.packageName.ifBlank { fallbackPkg } else ""
    val className = if (a11yConnected) activeWin.className else ""
    val appInfo = remember(pkg) { if (pkg.isNotBlank()) AppAndIntentLauncher.peekAppInfoCached(pkg) else null }
    var bootTraffic by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(hw.rxBytesPerSec, hw.txBytesPerSec) {
        bootTraffic = withContext(Dispatchers.IO) {
            val rx = TrafficStats.getTotalRxBytes()
            val tx = TrafficStats.getTotalTxBytes()
            if (rx < 0L || tx < 0L) null else rx + tx
        }
    }

    val scroll = rememberScrollState()
    val canScroll = scroll.canScrollForward || scroll.canScrollBackward
    Column(
        modifier = Modifier
            .fillMaxSize()
            .ownPanelScrollGestures(canScroll, axis = PanelGestureAxis.Vertical)
            .verticalScroll(scroll)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ActiveActivitySection(
            pkg = pkg,
            appLabel = appInfo?.label.orEmpty(),
            className = className,
            a11yConnected = a11yConnected,
            accent = colors.accent,
            textPrimary = colors.textPrimary,
            textSecondary = colors.textSecondary,
            onCopy = { txt -> copyMonitorText(context, txt) },
            onOpenDetails = { if (pkg.isNotBlank()) { openAppDetailsSettings(context, pkg); onRequestClose() } },
            onOpenAccessibility = { openAccessibilitySettings(context); onRequestClose() }
        )
        PowerAndBatterySection(hw, colors.accent, colors.textPrimary, colors.textSecondary)
        NetworkSpeedSection(hw, bootTraffic, colors.textPrimary, colors.textSecondary)
        MemoryAndStorageSection(hw, colors.accent, colors.textPrimary)
    }
}

@Composable
private fun ActiveActivitySection(
    pkg: String,
    appLabel: String,
    className: String,
    a11yConnected: Boolean,
    accent: Color,
    textPrimary: Color,
    textSecondary: Color,
    onCopy: (String) -> Unit,
    onOpenDetails: () -> Unit,
    onOpenAccessibility: () -> Unit
) {
    MonitorSectionCard(title = "当前活跃应用与活动", accent = accent, textPrimary = textPrimary) {
        if (!a11yConnected && pkg.isBlank()) {
            Text("辅助服务未连接，无法捕获前台应用与活动名。", color = textSecondary, fontSize = 11.5.sp)
            TextButton(onClick = onOpenAccessibility) { Text("前往开启辅助服务", fontSize = 12.sp) }
        } else {
            ActiveActivityDetails(
                pkg = pkg, appLabel = appLabel, className = className, a11yConnected = a11yConnected,
                textPrimary = textPrimary, textSecondary = textSecondary,
                onCopy = onCopy, onOpenDetails = onOpenDetails, onOpenAccessibility = onOpenAccessibility
            )
        }
    }
}

@Composable
private fun ActiveActivityDetails(
    pkg: String,
    appLabel: String,
    className: String,
    a11yConnected: Boolean,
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
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (pkg.isNotBlank()) {
                val copyTarget = if (className.isNotBlank()) "$pkg/$className" else pkg
                TextButton(onClick = { onCopy(copyTarget) }) { Text("复制标识", fontSize = 11.sp) }
                TextButton(onClick = onOpenDetails) { Text("应用详情", fontSize = 11.sp) }
            }
            if (!a11yConnected) TextButton(onClick = onOpenAccessibility) { Text("重连辅助服务", fontSize = 11.sp) }
        }
    }
}

@Composable
private fun PowerAndBatterySection(hw: HardwareStatus, accent: Color, textPrimary: Color, textSecondary: Color) {
    MonitorSectionCard(title = "实时功耗与电池", accent = accent, textPrimary = textPrimary) {
        val currentText = if (hw.batteryCurrentMa == 0) "读取中/不支持"
        else "${if (hw.batteryCurrentMa > 0) "+" else ""}${hw.batteryCurrentMa} mA"
        val powerText = if (hw.batteryPowerWatts <= 0f) "-- W"
        else String.format(Locale.ROOT, "%.2f W", hw.batteryPowerWatts)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            MetricTile("功率", powerText, textPrimary, textSecondary)
            MetricTile("电流", currentText, textPrimary, textSecondary)
            MetricTile("电量", "${hw.batteryLevel}%${if (hw.isCharging) " 充" else ""}", textPrimary, textSecondary)
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            MetricTile("电压", "${hw.batteryVoltageMv} mV", textPrimary, textSecondary)
            MetricTile("温度", String.format(Locale.ROOT, "%.1f °C", hw.batteryTempCelsius), textPrimary, textSecondary)
            MetricTile("状态", if (hw.isCharging) "外接供电" else "电池放电", textPrimary, textSecondary)
        }
    }
}

@Composable
private fun NetworkSpeedSection(hw: HardwareStatus, bootTraffic: Long?, textPrimary: Color, textSecondary: Color) {
    MonitorSectionCard(title = "实时网速与流量", accent = Color(0xFF0F766E), textPrimary = textPrimary) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            MetricTile("下行速率", "↓ ${formatCompactRate(hw.rxBytesPerSec)}", textPrimary, textSecondary)
            MetricTile("上行速率", "↑ ${formatCompactRate(hw.txBytesPerSec)}", textPrimary, textSecondary)
            MetricTile("本次开机", formatTotalTraffic(bootTraffic), textPrimary, textSecondary)
        }
    }
}

@Composable
private fun MemoryAndStorageSection(hw: HardwareStatus, accent: Color, textPrimary: Color) {
    MonitorSectionCard(title = "内存与存储", accent = accent, textPrimary = textPrimary) {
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

@Composable
private fun MonitorSectionCard(
    title: String,
    accent: Color,
    textPrimary: Color,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = textPrimary.copy(alpha = 0.05f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun MetricTile(label: String, value: String, textPrimary: Color, textSecondary: Color) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(value, color = textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(label, color = textSecondary, fontSize = 10.sp, maxLines = 1)
    }
}

@Composable
private fun MetricProgressRow(label: String, fraction: Float, accent: Color, textPrimary: Color) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = textPrimary, fontSize = 11.sp)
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

private fun copyMonitorText(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("ActiveWindow", text))
    Toast.makeText(context, "已复制：$text", Toast.LENGTH_SHORT).show()
}

private fun openAppDetailsSettings(context: Context, pkg: String) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

private fun openAccessibilitySettings(context: Context) {
    runCatching {
        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
