package com.example.globalminusone.ui.panel.cards

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.service.overlay.isTrackableForegroundPackage
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.HardwareStatus
import com.example.globalminusone.system.InstalledAppInfo
import com.example.globalminusone.system.SystemMonitor
import com.example.globalminusone.ui.AppIcons as Icons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Calendar
import java.util.Locale
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.gesture.shouldEnableChildHorizontalScroll

internal data class ResolvedAppUsage(
    val info: InstalledAppInfo,
    val foregroundMillis: Long,
    val launchCount: Int,
    val lastUsedMs: Long,
    val hourlyMillis: List<Long> = List(24) { 0L }
)

internal data class UsageData(
    val allowed: Boolean = false,
    val loaded: Boolean = false,
    val failed: Boolean = false,
    val recent: List<InstalledAppInfo> = emptyList(),
    val todayMillis: Long = 0,
    val todayApps: List<ResolvedAppUsage> = emptyList(),
    val weekApps: List<ResolvedAppUsage> = emptyList()
)

private val usageDataMutex = Mutex()
private var cachedUsageData: UsageData? = null
private var cachedUsageAt = 0L
private var cachedUsagePermission = false

internal suspend fun loadUsageDataSnapshot(
    context: Context,
    forceRefresh: Boolean = false
): UsageData = withContext(Dispatchers.IO) {
    usageDataMutex.withLock {
        val permission = usageAccessAllowed(context)
        val now = SystemClock.elapsedRealtime()
        val cached = cachedUsageData
        if (!forceRefresh && cached != null && permission == cachedUsagePermission && now - cachedUsageAt < 30_000L) cached
        else readUsageData(context, permission).also {
            cachedUsageData = it
            cachedUsagePermission = permission
            cachedUsageAt = SystemClock.elapsedRealtime()
        }
    }
}

internal suspend fun queryLatestResumedActivity(context: Context): Pair<String, String>? = withContext(Dispatchers.IO) {
    if (!usageAccessAllowed(context)) return@withContext null
    runCatchingCancellable {
        val now = System.currentTimeMillis()
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val query = manager.queryEvents(now - 10L * 60_000L, now)
        val event = UsageEvents.Event()
        var latestPkg: String? = null
        var latestCls = ""
        var latestTs = 0L
        while (query.hasNextEvent()) {
            query.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED && event.timeStamp >= latestTs) {
                val pkg = event.packageName ?: continue
                if (isTrackableForegroundPackage(context.packageName, pkg)) {
                    latestPkg = pkg
                    latestCls = event.className.orEmpty()
                    latestTs = event.timeStamp
                }
            }
        }
        latestPkg?.let { it to latestCls }
    }.getOrNull()
}

private fun usageAccessAllowed(context: Context): Boolean {
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        appOps?.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
    } else {
        @Suppress("DEPRECATION")
        appOps?.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
    }
    return mode == AppOpsManager.MODE_ALLOWED
}

private fun readUsageData(context: Context, allowed: Boolean): UsageData {
    if (!allowed) return UsageData(loaded = true)
    return try {
        val now = System.currentTimeMillis()
        val midnight = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val summary = summarizeAppUsage(queryUsageTransitions(manager, midnight, now), midnight, now)
        val apps = AppAndIntentLauncher.getInstalledAppsSync(context).associateBy { it.packageName }
        val weekRaw = runCatching {
            manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 7L * 24 * 60 * 60 * 1000, now)
        }.getOrNull().orEmpty()
        val recentList = resolveRecentUsageList(summary.recentPackages, weekRaw, apps)
        val todayApps = summary.perApp.map { entry ->
            val info = apps[entry.packageName] ?: InstalledAppInfo(entry.packageName, entry.packageName, null)
            ResolvedAppUsage(info, entry.foregroundMillis, entry.launchCount, entry.lastUsedMs, entry.hourlyMillis)
        }
        UsageData(
            allowed = true,
            loaded = true,
            recent = recentList,
            todayMillis = summary.foregroundMillis,
            todayApps = todayApps,
            weekApps = aggregateWeekUsage(weekRaw, apps)
        )
    } catch (_: Exception) {
        UsageData(allowed = true, loaded = true, failed = true)
    }
}

private fun queryUsageTransitions(manager: UsageStatsManager, midnight: Long, now: Long): List<AppUsageTransition> {
    val query = manager.queryEvents(midnight - 24L * 3600_000L, now)
    val event = UsageEvents.Event()
    val transitions = mutableListOf<AppUsageTransition>()
    while (query.hasNextEvent()) {
        query.getNextEvent(event)
        when (event.eventType) {
            UsageEvents.Event.ACTIVITY_RESUMED ->
                transitions += AppUsageTransition(event.packageName, event.timeStamp, true, event.className)
            UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED ->
                transitions += AppUsageTransition(
                    event.packageName, event.timeStamp, false, event.className,
                    isStopEvent = event.eventType == UsageEvents.Event.ACTIVITY_STOPPED
                )
            16, 17, 26 -> transitions += AppUsageTransition(null, event.timeStamp, false)
        }
    }
    return transitions
}

private fun resolveRecentUsageList(
    recentPackages: List<String>,
    weekRaw: List<android.app.usage.UsageStats>,
    apps: Map<String, InstalledAppInfo>
): List<InstalledAppInfo> {
    val list = recentPackages.mapNotNull { apps[it] }.take(8).toMutableList()
    if (list.size >= 8) return list
    val seen = list.mapTo(HashSet()) { it.packageName }
    for (stat in weekRaw.sortedByDescending { it.lastTimeUsed }) {
        if (list.size >= 8) break
        val pkg = stat.packageName ?: continue
        if (pkg !in seen) apps[pkg]?.let { list.add(it); seen.add(pkg) }
    }
    return list
}

private fun aggregateWeekUsage(
    weekRaw: List<android.app.usage.UsageStats>,
    apps: Map<String, InstalledAppInfo>
): List<ResolvedAppUsage> {
    val weekMap = LinkedHashMap<String, Pair<Long, Long>>()
    for (stat in weekRaw) {
        val pkg = stat.packageName ?: continue
        val fg = stat.totalTimeInForeground
        if (fg <= 0L) continue
        val prev = weekMap[pkg]
        weekMap[pkg] = (prev?.first ?: 0L) + fg to maxOf(prev?.second ?: 0L, stat.lastTimeUsed)
    }
    return weekMap.entries
        .sortedByDescending { it.value.first }
        .map { (pkg, pair) -> ResolvedAppUsage(apps[pkg] ?: InstalledAppInfo(pkg, pkg, null), pair.first, 0, pair.second) }
}

@Composable
private fun rememberUsageData(): UsageData {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val expanded by remember(context) { MinusOneRepository.getInstance(context).isPanelExpanded }.collectAsState()
    var refresh by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf(UsageData()) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(context, refresh, expanded) {
        if (expanded || refresh == 0) data = loadUsageDataSnapshot(context.applicationContext)
    }
    return data
}

@Composable
private fun UsagePermissionPrompt(
    isEditMode: Boolean,
    label: String = "需授权查看最近使用",
    onRequestClose: () -> Unit = {}
) {
    val context = LocalContext.current
    TextButton(enabled = !isEditMode, onClick = {
        try {
            context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            onRequestClose()
        } catch (_: Exception) {
            Toast.makeText(context, "无法打开使用情况授权页面", Toast.LENGTH_SHORT).show()
        }
    }) { Text(label, color = LocalCardColors.current.accent, fontSize = 11.sp) }
}

@Composable
internal fun RealRecentApps(
    isEditMode: Boolean,
    onRequestClose: () -> Unit,
    onAppLaunchClose: () -> Unit = onRequestClose
) {
    val data = rememberUsageData()
    val context = LocalContext.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            !data.loaded -> Text("读取中…", color = LocalCardColors.current.textSecondary, fontSize = 11.sp)
            !data.allowed -> UsagePermissionPrompt(isEditMode, onRequestClose = onRequestClose)
            data.failed -> Text("使用记录暂不可用", color = LocalCardColors.current.textSecondary, fontSize = 11.sp)
            data.recent.isEmpty() -> Text("暂无最近使用记录", color = LocalCardColors.current.textSecondary, fontSize = 11.sp)
            else -> {
                val recentScroll = rememberScrollState()
                val recentScrollEnabled = shouldEnableChildHorizontalScroll(!isEditMode, recentScroll.maxValue)
                Row(Modifier.fillMaxSize()
                    .ownPanelScrollGestures(recentScrollEnabled, axis = PanelGestureAxis.Horizontal)
                    .horizontalScroll(recentScroll, enabled = recentScrollEnabled)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                data.recent.forEach { app ->
                    Box(Modifier.width(52.dp)) {
                        AppIconComponent(packageName = app.packageName, title = app.label, enabled = !isEditMode,
                            onClick = { if (!isEditMode) { AppAndIntentLauncher.launchApp(context, app.packageName); onAppLaunchClose() } })
                    }
                }
                }
            }
        }
    }
}

@Composable
internal fun RealScreenTime(isEditMode: Boolean = LocalIsEditMode.current, onRequestClose: () -> Unit = {}) {
    val data = rememberUsageData()
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().padding(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            if (data.loaded && !data.allowed) {
                UsagePermissionPrompt(isEditMode, label = "授权使用情况", onRequestClose = onRequestClose)
            } else {
                Text(
                    when {
                        !data.loaded -> "读取中…"
                        data.failed -> "记录暂不可用"
                        else -> "${data.todayMillis / 3600000}小时${data.todayMillis % 3600000 / 60000}分"
                    },
                    color = LocalCardColors.current.textPrimary,
                    fontSize = 13.sp,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
            }
            Text("今日应用前台合计", color = LocalCardColors.current.textSecondary, fontSize = 10.sp)
        }
        if (!isEditMode && data.allowed) {
            Icon(
                imageVector = Icons.Rounded.OpenInNew,
                contentDescription = "点击展开详情浮窗",
                tint = LocalCardColors.current.textSecondary.copy(alpha = 0.48f),
                modifier = Modifier.align(Alignment.TopEnd).padding(2.dp).size(11.dp)
            )
        }
    }
}

@Composable
internal fun RealAppCount() {
    val context = LocalContext.current
    var count by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(context) { count = AppAndIntentLauncher.getInstalledApps(context).size }
    StatCountComponent(count?.toString() ?: "读取中", "可启动应用", Icons.Rounded.Apps)
}

private val idleTrafficMonitorFlow = MutableStateFlow(HardwareStatus.Empty)

@Composable
internal fun RealTrafficCount() {
    val context = LocalContext.current
    val isEditMode = LocalIsEditMode.current
    val expanded by remember(context) { MinusOneRepository.getInstance(context).isPanelExpanded }.collectAsState()
    val hwFlow = remember(context, expanded) {
        if (expanded) SystemMonitor.observe(context) else idleTrafficMonitorFlow
    }
    val hw by hwFlow.collectAsState()
    var lastTotal by remember { mutableStateOf<Long?>(null) }
    val currentTotal = if (hw.totalRxBytes >= 0L && hw.totalTxBytes >= 0L) hw.totalRxBytes + hw.totalTxBytes else null
    if (currentTotal != null) lastTotal = currentTotal
    val total = currentTotal ?: lastTotal

    val headline = if (expanded && (hw.rxBytesPerSec > 0L || hw.txBytesPerSec > 0L)) {
        "↓${formatCompactRate(hw.rxBytesPerSec)} ↑${formatCompactRate(hw.txBytesPerSec)}"
    } else {
        formatTotalTraffic(total)
    }
    val subtitle = if (total != null) "网速 · 累计 ${formatTotalTraffic(total)}" else "实时网速与流量"
    Box(Modifier.fillMaxSize()) {
        StatCountComponent(headline, subtitle, Icons.Rounded.SwapHoriz)
        if (!isEditMode) {
            Icon(
                imageVector = Icons.Rounded.OpenInNew,
                contentDescription = "点击展开详情浮窗",
                tint = LocalCardColors.current.textSecondary.copy(alpha = 0.48f),
                modifier = Modifier.align(Alignment.TopEnd).padding(2.dp).size(11.dp)
            )
        }
    }
}

internal fun formatCompactRate(bytesPerSec: Long): String = when {
    bytesPerSec >= 1024L * 1024L -> String.format(Locale.ROOT, "%.1fM/s", bytesPerSec / (1024.0 * 1024.0))
    bytesPerSec >= 1024L -> "${bytesPerSec / 1024L}K/s"
    else -> "${bytesPerSec}B/s"
}

internal fun formatTotalTraffic(total: Long?): String = total?.let {
    if (it >= 1024L * 1024 * 1024) String.format(Locale.ROOT, "%.2f GB", it / (1024.0 * 1024 * 1024))
    else String.format(Locale.ROOT, "%.1f MB", it / (1024.0 * 1024))
} ?: "暂不可用"
