package com.example.globalminusone.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.service.OverlayService
import com.example.globalminusone.system.startActivitySafely
import com.example.globalminusone.system.update.AppUpdateManager
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.collectStateSlice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun MainOverviewTab(
    repository: MinusOneRepository,
    isServiceRunning: Boolean,
    permissions: OverviewPermissionStatus,
    permissionsExpanded: Boolean,
    onTogglePermissions: () -> Unit,
    onCollapsePermissions: () -> Unit,
    onOpenTab: (MainWorkspaceTab) -> Unit,
    onOpenBackupTools: () -> Unit,
    onOpenTutorial: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenAiAgent: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val serviceEnabled by repository.collectStateSlice { it.triggerConfig.serviceEnabled }
    val isPanelExpanded by repository.isPanelExpanded.collectAsState()
    var pendingTransition by remember { mutableStateOf(PendingOverlayTransition.NONE) }
    var cachedUpdateVersion by remember { mutableStateOf(AppUpdateManager.hasCachedNewerVersion(context)) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { AppUpdateManager.cleanupStaleUpdateApks(context) }
        cachedUpdateVersion = AppUpdateManager.checkSilentlyIfDue(context)
    }
    LaunchedEffect(pendingTransition, isServiceRunning, isPanelExpanded) {
        val activePending = pendingTransition
        if (activePending == PendingOverlayTransition.NONE) return@LaunchedEffect
        if (evaluatePendingOverlayAck(activePending, isServiceRunning, isPanelExpanded)) {
            if (activePending == PendingOverlayTransition.STOPPING) {
                Toast.makeText(context, "已关闭全局负一屏", Toast.LENGTH_SHORT).show()
            }
            pendingTransition = PendingOverlayTransition.NONE
        } else {
            delay(3_500L)
            if (pendingTransition == activePending) {
                pendingTransition = PendingOverlayTransition.NONE
                Toast.makeText(context, resolvePendingTimeoutMessage(activePending), Toast.LENGTH_SHORT).show()
            }
        }
    }
    val onToggleService: (Boolean) -> Unit = { enabled ->
        toggleMainOverlayServiceWithAck(context, repository, permissions.canDrawOverlays, enabled) { pendingTransition = it }
    }
    val onPrimaryAction: () -> Unit = {
        requestPrimaryOverlayPanelWithAck(context, repository, permissions.canDrawOverlays, serviceEnabled) { pendingTransition = it }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            OverviewServiceHeroCard(isServiceRunning, isPanelExpanded, serviceEnabled,
                permissions.canDrawOverlays, pendingTransition, onToggleService, onPrimaryAction)
        }
        item { OverviewAiQuickRow(onOpenChat = { onOpenAiAgent(false) }, onOpenDiagnostics = { onOpenAiAgent(true) }) }
        item { OverviewPermissionsHealthCard(permissions, permissionsExpanded, onTogglePermissions, onCollapsePermissions) }
        item { OverviewDailyControlsCard(repository = repository) }
        item {
            OverviewQuickUtilityGrid(
                { onOpenTab(MainWorkspaceTab.APPEARANCE) }, onOpenBackupTools, onOpenTutorial, onOpenAbout, cachedUpdateVersion
            )
        }
    }
}

// Hero label & toggle helpers moved cleanly to OverlayEntryFeedbackHelper.kt.

@NonRestartableComposable @Composable
private fun OverviewServiceHeroCard(
    isServiceRunning: Boolean,
    isPanelExpanded: Boolean,
    serviceEnabled: Boolean,
    canDrawOverlays: Boolean,
    pendingTransition: PendingOverlayTransition,
    onToggleService: (Boolean) -> Unit,
    onPrimaryAction: () -> Unit
) {
    val (title, subtitle, buttonLabel) = resolveOverlayHeroLabels(
        isServiceRunning, isPanelExpanded, serviceEnabled, canDrawOverlays, pendingTransition
    )
    val bgColor = when {
        isServiceRunning -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
        serviceEnabled -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f)
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = when {
        isServiceRunning -> MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)
        serviceEnabled -> MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }
    val fgColor = when {
        isServiceRunning -> MaterialTheme.colorScheme.onPrimaryContainer
        serviceEnabled -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val dotColor = if (isServiceRunning) MaterialTheme.colorScheme.primary else fgColor.copy(alpha = 0.55f)
    val btnBg = if (isServiceRunning) MaterialTheme.colorScheme.primary else fgColor.copy(alpha = 0.14f)
    val btnFg = if (isServiceRunning) MaterialTheme.colorScheme.onPrimary else fgColor

    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(22.dp),
        color = bgColor,
        border = BorderStroke(0.8.dp, borderColor)
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            HeroCardHeaderRow(dotColor, fgColor, title, subtitle, serviceEnabled, onToggleService)
            HeroCardActionRow(isServiceRunning, serviceEnabled, btnBg, btnFg, fgColor, buttonLabel, onPrimaryAction, onToggleService)
        }
    }
}

// Shared hero label resolver moved to OverlayEntryFeedbackHelper.kt.

@NonRestartableComposable @Composable
private fun OverviewAiQuickRow(
    onOpenChat: () -> Unit,
    onOpenDiagnostics: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OverviewAiPill(Icons.Rounded.AutoAwesome, "AI 管家对话", onOpenChat, Modifier.weight(1f))
        OverviewAiPill(Icons.Rounded.Memory, "运行诊断与自修", onOpenDiagnostics, Modifier.weight(1f))
    }
}

@NonRestartableComposable @Composable
private fun OverviewAiPill(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 44.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.78f),
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
        ) {
            Icon(icon, null, Modifier.size(17.dp), tint = MaterialTheme.colorScheme.primary)
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
}

@NonRestartableComposable @Composable
private fun HeroCardHeaderRow(
    dotColor: Color,
    fgColor: Color,
    title: String,
    subtitle: String,
    serviceEnabled: Boolean,
    onToggleService: (Boolean) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(dotColor))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = fgColor)
            Text(subtitle, fontSize = 12.sp, color = fgColor.copy(alpha = 0.78f))
        }
        Switch(
            checked = serviceEnabled,
            onCheckedChange = onToggleService,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary
            )
        )
    }
}

@NonRestartableComposable @Composable
private fun HeroCardActionRow(
    isServiceRunning: Boolean,
    serviceEnabled: Boolean,
    btnBg: Color,
    btnFg: Color,
    fgColor: Color,
    buttonLabel: String,
    onPrimaryAction: () -> Unit,
    onToggleService: (Boolean) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(
            onClick = onPrimaryAction,
            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.filledTonalButtonColors(containerColor = btnBg, contentColor = btnFg)
        ) {
            Icon(if (isServiceRunning) Icons.OpenInNew else Icons.PowerSettingsNew, null, Modifier.size(17.dp))
            Spacer(Modifier.width(7.dp))
            Text(buttonLabel, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
        }
        if (serviceEnabled && !isServiceRunning) {
            TextButton(onClick = { onToggleService(false) }) { Text("关闭", color = fgColor, fontSize = 12.5.sp) }
        }
    }
}

@NonRestartableComposable @Composable
private fun OverviewPermissionsHealthCard(
    permissions: OverviewPermissionStatus,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onCollapse: () -> Unit
) {
    val coreReady = permissions.canDrawOverlays && permissions.isAccessibilityEnabled
    val statusColor = if (coreReady) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
    val arrowIcon = if (expanded) Icons.KeyboardArrowUp else Icons.KeyboardArrowDown
    Column(Modifier.fillMaxWidth()) {
        Surface(
            onClick = onToggleExpand,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Security, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("运行环境与权限", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text(
                        "必选 ${permissions.coreReadyCount}/2 · 可选 ${permissions.optionalReadyCount}/5",
                        fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = statusColor
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(arrowIcon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
                OverviewQuickFixRow(permissions)
            }
        }
        AnimatedVisibility(visible = expanded, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            PermissionsChecklistContent(
                canDrawOverlays = permissions.canDrawOverlays,
                isAccessibilityEnabled = permissions.isAccessibilityEnabled,
                isAccessibilityEnabledInSettings = permissions.isAccessibilityEnabledInSettings,
                isStorageGranted = permissions.isStorageGranted,
                canWriteSettings = permissions.canWriteSettings,
                isUsageAccessGranted = permissions.isUsageAccessGranted,
                isBatteryOptIgnored = permissions.isBatteryOptIgnored,
                fileCapability = permissions.fileCapability,
                safCapability = permissions.safCapability,
                isNotificationGranted = permissions.isNotificationGranted,
                onCollapse = onCollapse
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun OverviewQuickFixRow(permissions: OverviewPermissionStatus) {
    if (permissions.canDrawOverlays && permissions.isAccessibilityEnabled && permissions.isBatteryOptIgnored) return
    val context = LocalContext.current
    val pkgUri = Uri.parse("package:${context.packageName}")
    val appDetailsIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!permissions.canDrawOverlays) {
            OverviewQuickFixChip("补齐悬浮窗") {
                startActivitySafely(context, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri), appDetailsIntent)
            }
        }
        if (!permissions.isAccessibilityEnabled) {
            OverviewQuickFixChip("开启无障碍") {
                startActivitySafely(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        if (!permissions.isBatteryOptIgnored) {
            OverviewQuickFixChip("关闭电池限制") {
                startActivitySafely(context, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri), appDetailsIntent)
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun OverviewQuickFixChip(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onErrorContainer,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

@NonRestartableComposable
@Composable
private fun OverviewDailyControlsCard(repository: MinusOneRepository) {
    val (layoutLocked, autoStartOnBoot) = repository.collectStateSlice {
        it.advancedConfig.layoutLocked to it.triggerConfig.autoStartOnBoot
    }.value
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                "常用快捷控制",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 2.dp)
            )
            PanelOpenPagePreferenceRow(repository = repository)
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), thickness = 0.6.dp, color = dividerColor)
            PreferenceSwitchItem(
                title = "锁定面板布局",
                summary = "防止误删、拖动或修改卡片样式",
                checked = layoutLocked,
                onCheckedChange = repository::setLayoutLocked
            )
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), thickness = 0.6.dp, color = dividerColor)
            PreferenceSwitchItem(
                title = "开机自动启动服务",
                summary = "重启设备后自动恢复边缘触发与悬浮球",
                checked = autoStartOnBoot,
                onCheckedChange = { checked -> repository.updateTriggerConfig { it.copy(autoStartOnBoot = checked) } }
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun OverviewQuickUtilityGrid(
    onOpenAppearance: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenTutorial: () -> Unit,
    onOpenAbout: () -> Unit,
    updateAvailableVersion: String? = null
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OverviewUtilityTile(Icons.Palette, "主题与画布", "面板色板与转场动效", onOpenAppearance, Modifier.weight(1f))
            OverviewUtilityTile(Icons.Storage, "备份与恢复", "配置方案导出/导入", onOpenBackup, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OverviewUtilityTile(Icons.AutoAwesome, "使用指南", "手势与高级操作提示", onOpenTutorial, Modifier.weight(1f))
            OverviewUtilityTile(
                Icons.Info, "关于项目",
                updateAvailableVersion?.let { "发现新版本 v$it" } ?: "版本、在线更新与声明",
                onOpenAbout, Modifier.weight(1f), showBadgeDot = updateAvailableVersion != null
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun OverviewUtilityTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showBadgeDot: Boolean = false
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                if (showBadgeDot) {
                    Box(
                        Modifier.align(Alignment.TopEnd).padding(3.dp).size(7.dp)
                            .clip(CircleShape).background(MaterialTheme.colorScheme.error)
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    subtitle, fontSize = 11.sp,
                    color = if (showBadgeDot) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}
