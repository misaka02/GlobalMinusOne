package com.example.globalminusone.ui.settings

import android.app.AppOpsManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import com.example.globalminusone.data.policy.TabletAdaptiveUiPolicy
import com.example.globalminusone.data.policy.WORKSPACE_EXPANDED_CONTENT_MAX_WIDTH_DP
import com.example.globalminusone.data.policy.WorkspaceNavChromeMode
import com.example.globalminusone.data.style.GmoMetricsDp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.DisposableEffect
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.service.GlobalAccessibilityService
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.PlatformPinyinProvider
import com.example.globalminusone.ui.shared.GmoHairlineDivider

@NonRestartableComposable @Composable
internal fun EditDraftBlockingScreen(repository: MinusOneRepository, onReturnToPanel: () -> Unit) {
    BackHandler(onBack = onReturnToPanel)
    val context = LocalContext.current
    val colors = GmoTheme.colors
    Box(
        Modifier.fillMaxSize().background(colors.sheetBg).safeDrawingPadding().padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.widthIn(max = 520.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("先结束面板编辑", style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)
            Text("设置会立即保存。请先保存或放弃当前面板草稿，再修改设置。", color = colors.textSecondary)
            Button(
                onClick = {
                    if (!repository.finishPanelEdit(save = true)) {
                        android.widget.Toast.makeText(context, "保存面板草稿失败，请重试或选择放弃草稿", android.widget.Toast.LENGTH_SHORT).show()
                    }
                },
                shape = RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp),
                colors = ButtonDefaults.buttonColors(containerColor = colors.ctaPrimaryBg, contentColor = colors.ctaPrimaryFg)
            ) { Text("保存草稿并进入设置") }
            Button(
                onClick = {
                    if (!repository.finishPanelEdit(save = false)) {
                        android.widget.Toast.makeText(context, "放弃面板草稿失败，请重试", android.widget.Toast.LENGTH_SHORT).show()
                    }
                },
                shape = RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp),
                colors = ButtonDefaults.buttonColors(containerColor = colors.surfaceControl, contentColor = colors.textPrimary)
            ) { Text("放弃草稿并进入设置") }
            TextButton(onClick = onReturnToPanel) { Text("返回面板继续编辑", color = colors.accentText) }
        }
    }
}

@NonRestartableComposable @Composable
internal fun WorkspaceTopHeader(activeTab: MainWorkspaceTab, onOpenSearch: () -> Unit) {
    val colors = GmoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, top = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Text("全局负一屏", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = colors.accentText)
            Text(activeTab.label, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = colors.textPrimary)
        }
        Surface(
            onClick = onOpenSearch,
            shape = RoundedCornerShape(999.dp),
            color = colors.surfaceCard
        ) {
            Row(
                Modifier.heightIn(min = 36.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Search, "搜索设置", tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                Text("搜索设置", fontSize = 12.5.sp, color = colors.textSecondary)
            }
        }
    }
}

internal fun shouldShowBottomBarSearchButton(
    @Suppress("UNUSED_PARAMETER") topHeaderHasSearch: Boolean = true
): Boolean = true

@NonRestartableComposable @Composable
internal fun WorkspaceBottomNavBar(
    activeTab: MainWorkspaceTab,
    onSelectTab: (MainWorkspaceTab) -> Unit,
    onOpenSearch: (() -> Unit)? = null
) {
    val colors = GmoTheme.colors
    val navBg = if (colors.isDark) colors.sheetBg else colors.surfaceCard
    Column(Modifier.fillMaxWidth().background(navBg)) {
        GmoHairlineDivider(colors = colors)
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MainWorkspaceTab.entries.forEach { tab ->
                WorkspaceBottomNavTabItem(
                    tab = tab,
                    selected = tab == activeTab,
                    onClick = { onSelectTab(tab) },
                    modifier = Modifier.weight(1f)
                )
            }
            if (onOpenSearch != null) {
                Box(
                    modifier = Modifier
                        .size(width = 46.dp, height = 46.dp)
                        .clip(RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp))
                        .background(colors.surfaceControl)
                        .clickable(onClick = onOpenSearch),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Search,
                        contentDescription = "搜索设置",
                        tint = colors.accentText,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@NonRestartableComposable @Composable
private fun WorkspaceBottomNavTabItem(
    tab: MainWorkspaceTab,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = GmoTheme.colors
    val icon = when (tab) {
        MainWorkspaceTab.OVERVIEW -> Icons.Dashboard
        MainWorkspaceTab.TRIGGER -> Icons.TouchApp
        MainWorkspaceTab.APPEARANCE -> Icons.Palette
        MainWorkspaceTab.TOOLS -> Icons.Tune
    }
    val contentColor = if (selected) colors.accentText else colors.textSecondary
    val bg = if (selected) colors.accentSoft else Color.Transparent
    val weight = if (selected) FontWeight.SemiBold else FontWeight.Medium
    Box(
        modifier = modifier
            .heightIn(min = 50.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Icon(icon, tab.label, tint = contentColor, modifier = Modifier.size(20.dp))
            Text(tab.label, fontSize = 11.sp, fontWeight = weight, color = contentColor)
        }
    }
}

@NonRestartableComposable @Composable
internal fun WorkspaceNavigationRail(
    activeTab: MainWorkspaceTab,
    railWidthDp: Int,
    onSelectTab: (MainWorkspaceTab) -> Unit
) {
    val colors = GmoTheme.colors
    val railBg = if (colors.isDark) colors.sheetBg else colors.surfaceCard
    Row(Modifier.fillMaxHeight()) {
        Column(
            modifier = Modifier
                .width(railWidthDp.dp)
                .fillMaxHeight()
                .background(railBg)
                .padding(horizontal = 8.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            MainWorkspaceTab.entries.forEach { tab ->
                WorkspaceBottomNavTabItem(
                    tab = tab,
                    selected = tab == activeTab,
                    onClick = { onSelectTab(tab) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        Box(Modifier.fillMaxHeight().width(1.dp).background(colors.hairline))
    }
}

@NonRestartableComposable @Composable
internal fun WorkspaceAdaptiveScaffoldHost(
    activeTab: MainWorkspaceTab,
    onSelectTab: (MainWorkspaceTab) -> Unit,
    onOpenSearch: () -> Unit,
    body: @Composable () -> Unit
) {
    BoxWithConstraints(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()
    ) {
        val adaptive = TabletAdaptiveUiPolicy.resolveWorkspaceAdaptiveLayout(maxWidth.value)
        if (adaptive.navMode == WorkspaceNavChromeMode.BOTTOM_BAR) {
            Column(Modifier.fillMaxSize()) {
                WorkspaceTopHeader(activeTab = activeTab, onOpenSearch = onOpenSearch)
                Box(Modifier.weight(1f).fillMaxWidth()) { body() }
                WorkspaceBottomNavBar(
                    activeTab = activeTab,
                    onSelectTab = onSelectTab,
                    onOpenSearch = if (shouldShowBottomBarSearchButton(topHeaderHasSearch = true)) onOpenSearch else null
                )
            }
        } else {
            val contentCapDp = (adaptive.contentMaxWidthDp ?: WORKSPACE_EXPANDED_CONTENT_MAX_WIDTH_DP).dp
            WorkspaceRailScaffold(activeTab, adaptive.railWidthDp, contentCapDp, onSelectTab, onOpenSearch, body)
        }
    }
}

@NonRestartableComposable
@Composable
private fun WorkspaceRailScaffold(
    activeTab: MainWorkspaceTab,
    railWidthDp: Int,
    contentCapDp: androidx.compose.ui.unit.Dp,
    onSelectTab: (MainWorkspaceTab) -> Unit,
    onOpenSearch: () -> Unit,
    body: @Composable () -> Unit
) {
    Row(Modifier.fillMaxSize()) {
        WorkspaceNavigationRail(
            activeTab = activeTab,
            railWidthDp = railWidthDp,
            onSelectTab = onSelectTab
        )
        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.fillMaxHeight().widthIn(max = contentCapDp).fillMaxWidth()) {
                WorkspaceTopHeader(activeTab = activeTab, onOpenSearch = onOpenSearch)
                Box(Modifier.weight(1f).fillMaxWidth()) { body() }
            }
        }
    }
}

internal fun Modifier.workspaceEscapeKeyHandler(enabled: Boolean, onEscape: () -> Unit): Modifier =
    onPreviewKeyEvent { event ->
        if (enabled && event.type == KeyEventType.KeyUp && event.key == Key.Escape) {
            onEscape()
            true
        } else {
            false
        }
    }

@Composable
internal fun WorkspaceSearchOverlay(
    query: String,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
    onSelectEntry: (SettingsSearchEntry) -> Unit
) {
    val colors = GmoTheme.colors
    val results = remember(query) { SettingsSearchIndex.search(query, PlatformPinyinProvider.instance) }
    val barBg = if (colors.isDark) colors.sheetBg else colors.surfaceCard
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().background(colors.sheetBg).safeDrawingPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        val adaptive = TabletAdaptiveUiPolicy.resolveWorkspaceAdaptiveLayout(maxWidth.value)
        val widthModifier = adaptive.contentMaxWidthDp?.let { Modifier.widthIn(max = it.dp) } ?: Modifier
        Column(Modifier.fillMaxSize().then(widthModifier).imePadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (query.isBlank()) "搜索设置" else "匹配 · ${results.size} 项",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.accentText
                )
                Text(
                    text = "底部单手输入",
                    fontSize = 11.sp,
                    color = colors.textMuted
                )
            }
            GmoHairlineDivider(colors = colors)
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 4.dp)) {
                items(results, key = { it.id }) { entry ->
                    PreferenceItem(
                        title = "${entry.title}  ·  ${entry.category}",
                        summary = entry.subtitle,
                        onClick = { onSelectEntry(entry) }
                    )
                }
            }
            GmoHairlineDivider(colors = colors)
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(barBg)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.ArrowBack, "返回", tint = colors.textPrimary)
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 42.dp)
                        .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
                        .background(colors.surfaceWell)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Search, null, tint = colors.textMuted, modifier = Modifier.size(16.dp))
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                "关键词或拼音（如 xfq、护眼、备份）",
                                fontSize = 13.sp,
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = onQueryChange,
                            singleLine = true,
                            textStyle = TextStyle(color = colors.textPrimary, fontSize = 13.5.sp),
                            cursorBrush = SolidColor(colors.accent),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (query.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .clickable { onQueryChange("") },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Close, "清空", tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun rememberOverviewPermissions(): OverviewPermissionStatus {
    val context = LocalContext.current
    val a11yConnected by GlobalAccessibilityService.connectedState.collectAsState()
    var snapshot by remember { mutableStateOf(readPermissionsSnapshot(context)) }
    LaunchedEffect(a11yConnected) {
        snapshot = readPermissionsSnapshot(context).copy(
            isAccessibilityEnabled = a11yConnected || GlobalAccessibilityService.instance != null
        )
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) snapshot = readPermissionsSnapshot(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return snapshot
}

internal data class PersistedTreeGrantInfo(
    val uriString: String,
    val isTreeUri: Boolean,
    val isReadPermission: Boolean,
    val isWritePermission: Boolean
)

internal fun resolveFileAccessCapability(
    sdkInt: Int,
    isExternalStorageManager: Boolean,
    savedSafRootUris: Set<String>,
    persistedGrants: List<PersistedTreeGrantInfo>
): FileAccessCapability {
    if (sdkInt >= Build.VERSION_CODES.R && isExternalStorageManager) {
        return FileAccessCapability.ALL_FILES
    }
    if (savedSafRootUris.isEmpty()) return FileAccessCapability.NONE
    val matched = persistedGrants.filter { it.isTreeUri && it.isReadPermission && it.uriString in savedSafRootUris }
    if (matched.isEmpty()) return FileAccessCapability.NONE
    return if (matched.any { it.isWritePermission }) {
        FileAccessCapability.SAF_READ_WRITE
    } else {
        FileAccessCapability.SAF_READ_ONLY
    }
}

private fun readPermissionsSnapshot(context: Context): OverviewPermissionStatus {
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
    val usageMode = if (appOps != null) {
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
    } else AppOpsManager.MODE_ERRORED
    val savedRoots = runCatching {
        com.example.globalminusone.data.MinusOneRepository.getInstance(context)
            .state.value.fileBrowserConfig.roots.map { it.uri }.toSet()
    }.getOrDefault(emptySet())
    val persistedGrants = runCatching {
        context.contentResolver.persistedUriPermissions.map { perm ->
            PersistedTreeGrantInfo(
                uriString = perm.uri.toString(),
                isTreeUri = DocumentsContract.isTreeUri(perm.uri),
                isReadPermission = perm.isReadPermission,
                isWritePermission = perm.isWritePermission
            )
        }
    }.getOrDefault(emptyList())
    val fileCap = resolveFileAccessCapability(
        sdkInt = Build.VERSION.SDK_INT,
        isExternalStorageManager = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager(),
        savedSafRootUris = savedRoots,
        persistedGrants = persistedGrants
    )
    val safCap = resolveFileAccessCapability(
        sdkInt = Build.VERSION_CODES.Q,
        isExternalStorageManager = false,
        savedSafRootUris = savedRoots,
        persistedGrants = persistedGrants
    )
    return OverviewPermissionStatus(
        canDrawOverlays = Settings.canDrawOverlays(context),
        isAccessibilityEnabled = GlobalAccessibilityService.instance != null,
        isAccessibilityEnabledInSettings = GlobalAccessibilityService.isEnabledInSystemSettings(context),
        isStorageGranted = fileCap != FileAccessCapability.NONE,
        canWriteSettings = Settings.System.canWrite(context),
        isUsageAccessGranted = usageMode == AppOpsManager.MODE_ALLOWED,
        isBatteryOptIgnored = pm?.isIgnoringBatteryOptimizations(context.packageName) == true,
        fileCapability = fileCap,
        safCapability = safCap,
        isNotificationGranted = com.example.globalminusone.service.overlay.hasOverlayNotificationPermission(context)
    )
}

internal fun openAppNotificationSettings(context: Context) {
    val pkgUri = android.net.Uri.parse("package:${context.packageName}")
    val appSettings = android.content.Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
    val notifIntent = android.content.Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    com.example.globalminusone.system.startActivitySafely(context, notifIntent, fallbackIntent = appSettings)
}

internal fun handleNotificationPermissionClick(
    context: Context,
    isGranted: Boolean,
    launchRuntimeRequest: (String) -> Unit
) {
    val runtimeMissing = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.POST_NOTIFICATIONS
        ) != android.content.pm.PackageManager.PERMISSION_GRANTED
    if (!isGranted && runtimeMissing) {
        launchRuntimeRequest(android.Manifest.permission.POST_NOTIFICATIONS)
    } else {
        openAppNotificationSettings(context)
    }
}

internal fun handleNotificationPermissionResult(context: Context, granted: Boolean) {
    if (granted) return
    android.widget.Toast.makeText(
        context, "未授予通知权限，可在通知设置中开启以显示常驻快捷入口", android.widget.Toast.LENGTH_LONG
    ).show()
    val activity = context as? android.app.Activity
    val shouldOpenSettings = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        activity?.shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS) == false
    if (shouldOpenSettings) openAppNotificationSettings(context)
}
