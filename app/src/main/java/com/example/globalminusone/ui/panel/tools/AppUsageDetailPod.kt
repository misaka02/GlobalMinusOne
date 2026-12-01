package com.example.globalminusone.ui.panel.tools

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.example.globalminusone.data.ActivityStatisticsStore
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.ui.panel.cards.LocalCardColors
import com.example.globalminusone.ui.panel.cards.ResolvedAppUsage
import com.example.globalminusone.ui.panel.cards.UsageData
import com.example.globalminusone.ui.panel.cards.loadUsageDataSnapshot
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun AppUsageDetailPod(onRequestClose: () -> Unit) {
    val context = LocalContext.current
    val colors = LocalCardColors.current
    var rangeTab by remember { mutableIntStateOf(0) } // 0 = 今日, 1 = 近7日
    var expandedPkg by remember { mutableStateOf<String?>(null) }
    var data by remember { mutableStateOf(UsageData()) }
    val statsStore = remember(context) { ActivityStatisticsStore.get(context) }
    val counts by statsStore.counts.collectAsState()

    LaunchedEffect(context) {
        statsStore.refresh()
        data = loadUsageDataSnapshot(context.applicationContext)
    }

    val list = if (rangeTab == 0) data.todayApps else data.weekApps
    val totalMs = list.sumOf { it.foregroundMillis }.coerceAtLeast(if (rangeTab == 0) data.todayMillis else 0L)

    Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = rangeTab == 0, onClick = { rangeTab = 0 }, label = { Text("今日精确排行", fontSize = 11.5.sp) })
            FilterChip(selected = rangeTab == 1, onClick = { rangeTab = 1 }, label = { Text("近 7 日", fontSize = 11.5.sp) })
            Spacer(Modifier.weight(1f))
            Text(
                text = formatDurationLabel(totalMs),
                color = colors.accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
        }
        Text(
            "本地计数：今日解锁 ${counts.unlocks} 次 · 已选通知 ${counts.notifications} 条",
            color = colors.textSecondary,
            fontSize = 10.5.sp,
            style = TextStyle(fontFeatureSettings = "tnum")
        )
        when {
            !data.loaded -> Text("正在统计使用记录…", color = colors.textSecondary, fontSize = 12.sp)
            !data.allowed -> UsagePermissionMissingView(context, colors.textSecondary, onRequestClose)
            list.isEmpty() -> Text("暂无使用数据", color = colors.textSecondary, fontSize = 12.sp)
            else -> UsageRankListBody(
                list = list,
                totalMs = totalMs,
                isToday = rangeTab == 0,
                expandedPkg = expandedPkg,
                accent = colors.accent,
                textPrimary = colors.textPrimary,
                textSecondary = colors.textSecondary,
                onTogglePkg = { pkg -> expandedPkg = if (expandedPkg == pkg) null else pkg },
                onRequestClose = onRequestClose,
                modifier = Modifier.fillMaxWidth().weight(1f)
            )
        }
    }
}

@Composable
private fun UsagePermissionMissingView(context: Context, textSecondary: Color, onRequestClose: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("需要“使用情况访问权限”才能统计各应用前台时长与排行。", color = textSecondary, fontSize = 12.sp)
        TextButton(onClick = {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            onRequestClose()
        }) { Text("前往系统授权") }
    }
}

@Composable
private fun UsageRankListBody(
    list: List<ResolvedAppUsage>,
    totalMs: Long,
    isToday: Boolean,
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
    val canScroll = listState.canScrollForward || listState.canScrollBackward
    LazyColumn(
        state = listState,
        modifier = modifier.ownPanelScrollGestures(canScroll, axis = PanelGestureAxis.Vertical),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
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
                onOpenInfo = { openUsageAppDetails(context, entry.info.packageName); onRequestClose() }
            )
        }
    }
}

@Composable
private fun UsageAppRankRow(
    rank: Int,
    entry: ResolvedAppUsage,
    totalMs: Long,
    isToday: Boolean,
    expanded: Boolean,
    accent: Color,
    textPrimary: Color,
    textSecondary: Color,
    onToggle: () -> Unit,
    onLaunch: () -> Unit,
    onOpenInfo: () -> Unit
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
        shape = RoundedCornerShape(10.dp),
        color = textPrimary.copy(alpha = if (expanded) 0.08f else 0.04f),
        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(onClick = onToggle)
    ) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "$rank",
                    color = if (rank <= 3) accent else textSecondary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
                val bmp = iconBmp
                if (bmp != null) {
                    Image(bmp, contentDescription = null, modifier = Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)))
                } else {
                    Box(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(accent.copy(alpha = 0.2f)))
                }
                Text(entry.info.label, color = textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    text = "${formatDurationLabel(entry.foregroundMillis)} · $pct%",
                    color = textSecondary,
                    fontSize = 11.sp,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
            }
            LinearProgressIndicator(
                progress = { (entry.foregroundMillis.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f) },
                color = accent,
                trackColor = textPrimary.copy(alpha = 0.08f),
                modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp))
            )
            if (expanded) {
                ExpandedUsageDetail(entry, isToday, accent, textSecondary, onLaunch, onOpenInfo)
            }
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
            TextButton(onClick = onLaunch) { Text("打开应用", fontSize = 11.5.sp) }
            TextButton(onClick = onOpenInfo) { Text("系统应用详情", fontSize = 11.5.sp) }
        }
    }
}

@Composable
private fun HourlyUsageBars(hourlyMillis: List<Long>, accent: Color, textSecondary: Color) {
    val peak = hourlyMillis.maxOrNull()?.coerceAtLeast(1L) ?: 1L
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().height(26.dp).padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            hourlyMillis.forEach { ms ->
                val frac = (ms.toFloat() / peak.toFloat()).coerceIn(0.08f, 1f)
                val barColor = if (ms > 0L) accent.copy(alpha = 0.85f) else textSecondary.copy(alpha = 0.16f)
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight(if (ms > 0L) frac else 0.06f)
                        .clip(RoundedCornerShape(1.dp))
                        .background(barColor)
                )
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
    val h = totalMin / 60L
    val m = totalMin % 60L
    return when {
        h > 0L -> "${h}小时${m}分"
        totalMin > 0L -> "${m}分"
        ms > 0L -> "${(ms / 1000L).coerceAtLeast(1L)}秒"
        else -> "0分"
    }
}

private fun openUsageAppDetails(context: Context, pkg: String) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
