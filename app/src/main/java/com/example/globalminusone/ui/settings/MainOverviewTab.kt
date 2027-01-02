package com.example.globalminusone.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.startActivitySafely
import com.example.globalminusone.system.update.AppUpdateManager
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.motion.MotionTokens
import com.example.globalminusone.ui.shared.GmoCompactSwitch
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.GmoSectionCaption
import com.example.globalminusone.ui.shared.GmoSectionCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    onOpenAiAgent: (Boolean) -> Unit = {},
    modalMenuMs: Int = 260
) {
    val context = LocalContext.current
    val colors = GmoTheme.colors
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
        modifier = Modifier.fillMaxSize().background(colors.sheetBg),
        contentPadding = PaddingValues(top = 4.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            OverviewServiceHeroCard(
                isServiceRunning = isServiceRunning,
                isPanelExpanded = isPanelExpanded,
                serviceEnabled = serviceEnabled,
                canDrawOverlays = permissions.canDrawOverlays,
                pendingTransition = pendingTransition,
                onToggleService = onToggleService,
                onPrimaryAction = onPrimaryAction
            )
        }
        item { OverviewAiQuickRow(onOpenChat = { onOpenAiAgent(false) }, onOpenDiagnostics = { onOpenAiAgent(true) }) }
        item {
            OverviewPermissionsHealthCard(
                permissions = permissions,
                expanded = permissionsExpanded,
                modalMenuMs = modalMenuMs,
                onToggleExpand = onTogglePermissions,
                onCollapse = onCollapsePermissions
            )
        }
        item { OverviewDailyControlsCard(repository = repository) }
        item {
            OverviewQuickUtilityGrid(
                onOpenAppearance = { onOpenTab(MainWorkspaceTab.APPEARANCE) },
                onOpenBackup = onOpenBackupTools,
                onOpenTutorial = onOpenTutorial,
                onOpenAbout = onOpenAbout,
                updateAvailableVersion = cachedUpdateVersion
            )
        }
    }
}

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
    val colors = GmoTheme.colors
    val (title, subtitle, buttonLabel) = resolveOverlayHeroLabels(
        isServiceRunning, isPanelExpanded, serviceEnabled, canDrawOverlays, pendingTransition
    )
    val isWarning = serviceEnabled && !isServiceRunning
    val bgColor = if (isWarning) colors.destructiveSoft else colors.surfaceCard
    val titleColor = if (isWarning) colors.destructive else colors.textPrimary
    val subtitleColor = if (isWarning) colors.destructive.copy(alpha = 0.82f) else colors.textSecondary
    val dotColor = when {
        isServiceRunning -> colors.accent
        isWarning -> colors.destructive
        else -> colors.textMuted
    }
    val btnBg = if (isServiceRunning) colors.ctaPrimaryBg else colors.surfaceControl
    val btnFg = if (isServiceRunning) colors.ctaPrimaryFg else colors.textPrimary

    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = GmoMetricsDp.SHEET_HORIZONTAL_PADDING.dp),
        shape = RoundedCornerShape(18.dp),
        color = bgColor
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
            HeroCardHeaderRow(dotColor, titleColor, subtitleColor, title, subtitle, serviceEnabled, onToggleService)
            HeroCardActionRow(isServiceRunning, serviceEnabled, btnBg, btnFg, titleColor, buttonLabel, onPrimaryAction, onToggleService)
        }
    }
}

@NonRestartableComposable @Composable
private fun OverviewAiQuickRow(
    onOpenChat: () -> Unit,
    onOpenDiagnostics: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = GmoMetricsDp.SHEET_HORIZONTAL_PADDING.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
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
    val colors = GmoTheme.colors
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 44.dp),
        shape = RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp),
        color = colors.surfaceCard
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
        ) {
            Icon(icon, null, Modifier.size(17.dp), tint = colors.accentText)
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
        }
    }
}

@NonRestartableComposable @Composable
private fun HeroCardHeaderRow(
    dotColor: Color,
    titleColor: Color,
    subtitleColor: Color,
    title: String,
    subtitle: String,
    serviceEnabled: Boolean,
    onToggleService: (Boolean) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(dotColor))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = titleColor)
            Text(subtitle, fontSize = 12.sp, color = subtitleColor)
        }
        GmoCompactSwitch(
            checked = serviceEnabled,
            onCheckedChange = onToggleService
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
            modifier = Modifier.weight(1f).heightIn(min = 42.dp),
            shape = RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp),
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
    modalMenuMs: Int,
    onToggleExpand: () -> Unit,
    onCollapse: () -> Unit
) {
    val colors = GmoTheme.colors
    val coreReady = permissions.canDrawOverlays && permissions.isAccessibilityEnabled
    val statusColor = if (coreReady) colors.accentText else colors.destructive
    val arrowIcon = if (expanded) Icons.KeyboardArrowUp else Icons.KeyboardArrowDown
    Column(Modifier.fillMaxWidth()) {
        Surface(
            onClick = onToggleExpand,
            modifier = Modifier.fillMaxWidth().padding(horizontal = GmoMetricsDp.SHEET_HORIZONTAL_PADDING.dp),
            shape = RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp),
            color = colors.surfaceCard
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Security, null, tint = colors.accentText, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "运行环境与权限",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "必选 ${permissions.coreReadyCount}/2 · 可检测增强 ${permissions.optionalReadyCount}/5",
                        style = GmoTypography.numericValueCompact,
                        color = statusColor
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(arrowIcon, null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
                }
                OverviewQuickFixRow(permissions)
            }
        }
        AnimatedVisibility(
            visible = expanded,
            enter = MotionTokens.expandFadeEnter(modalMenuMs),
            exit = MotionTokens.shrinkFadeExit(modalMenuMs)
        ) {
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
    val colors = GmoTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = colors.destructiveSoft
    ) {
        Text(
            text = label,
            color = colors.destructive,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun OverviewDailyControlsCard(repository: MinusOneRepository) {
    val colors = GmoTheme.colors
    val writeFeedback = rememberSettingsWriteFeedback(repository)
    val (layoutLocked, autoStartOnBoot) = repository.collectStateSlice {
        it.advancedConfig.layoutLocked to it.triggerConfig.autoStartOnBoot
    }.value
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = GmoMetricsDp.SHEET_HORIZONTAL_PADDING.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        GmoSectionCaption(title = "常用快捷控制", colors = colors)
        GmoSectionCard(
            contentPadding = PaddingValues(vertical = 4.dp),
            contentSpacing = 0.dp,
            colors = colors
        ) {
            PanelOpenPagePreferenceRow(repository = repository)
            GmoHairlineDivider(Modifier.padding(horizontal = 16.dp), colors = colors)
            PreferenceSwitchItem(
                title = "锁定面板布局",
                summary = "防止误删、拖动或修改卡片样式",
                checked = layoutLocked,
                onCheckedChange = { locked ->
                    writeFeedback.reportIfFailed(
                        saved = repository.setLayoutLocked(locked),
                        defaultMessage = if (locked) {
                            "锁定布局失败，请先保存或退出面板编辑态后重试"
                        } else {
                            "解锁布局失败，请检查存储状态后重试"
                        }
                    )
                }
            )
            GmoHairlineDivider(Modifier.padding(horizontal = 16.dp), colors = colors)
            PreferenceSwitchItem(
                title = "开机自动启动服务",
                summary = "重启后自动恢复边缘触发与悬浮球",
                checked = autoStartOnBoot,
                onCheckedChange = { checked ->
                    writeFeedback.reportIfFailed(
                        saved = repository.updateTriggerConfig { it.copy(autoStartOnBoot = checked) },
                        defaultMessage = "保存开机自启设置失败，请重试"
                    )
                }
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
    Column(
        Modifier.fillMaxWidth().padding(horizontal = GmoMetricsDp.SHEET_HORIZONTAL_PADDING.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OverviewUtilityTile(Icons.Palette, "主题与画布", "色板、强调色与动效", onOpenAppearance, Modifier.weight(1f))
            OverviewUtilityTile(Icons.Storage, "备份与恢复", "配置方案导出/导入", onOpenBackup, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OverviewUtilityTile(Icons.AutoAwesome, "使用指南", "手势与操作提示", onOpenTutorial, Modifier.weight(1f))
            OverviewUtilityTile(
                Icons.Info, "关于项目",
                updateAvailableVersion?.let { "发现新版本 v$it" } ?: "版本、更新与声明",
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
    val colors = GmoTheme.colors
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp),
        color = colors.surfaceCard
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.accentSoft),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, null, tint = colors.accentText, modifier = Modifier.size(18.dp))
                if (showBadgeDot) {
                    Box(
                        Modifier.align(Alignment.TopEnd).padding(3.dp).size(7.dp)
                            .clip(CircleShape).background(colors.destructive)
                    )
                }
            }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                Text(
                    subtitle,
                    fontSize = 11.sp,
                    color = if (showBadgeDot) colors.destructive else colors.textSecondary,
                    maxLines = 1
                )
            }
        }
    }
}
