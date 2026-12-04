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
import androidx.compose.runtime.getValue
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
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.collectStateSlice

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
    val onToggleService: (Boolean) -> Unit = { enabled ->
        toggleMainOverlayService(context, repository, permissions.canDrawOverlays, enabled)
    }
    val onPrimaryAction: () -> Unit = {
        if (!permissions.canDrawOverlays) {
            toggleMainOverlayService(context, repository, canDrawOverlays = false, enabled = true)
        } else {
            val enabledOk = serviceEnabled || repository.updateTriggerConfig { it.copy(serviceEnabled = true) }
            if (enabledOk) {
                OverlayService.start(context, OverlayService.ACTION_OPEN_PANEL)
            } else {
                Toast.makeText(context, "保存服务开关失败，请重试", Toast.LENGTH_SHORT).show()
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            OverviewServiceHeroCard(isServiceRunning, serviceEnabled, permissions.canDrawOverlays, onToggleService, onPrimaryAction)
        }
        item {
            OverviewAiQuickRow(
                onOpenChat = { onOpenAiAgent(false) },
                onOpenDiagnostics = { onOpenAiAgent(true) }
            )
        }
        item {
            OverviewPermissionsHealthCard(permissions, permissionsExpanded, onTogglePermissions, onCollapsePermissions)
        }
        item { OverviewDailyControlsCard(repository = repository) }
        item {
            OverviewQuickUtilityGrid(
                onOpenAppearance = { onOpenTab(MainWorkspaceTab.APPEARANCE) },
                onOpenBackup = onOpenBackupTools,
                onOpenTutorial = onOpenTutorial,
                onOpenAbout = onOpenAbout
            )
        }
    }
}

private fun toggleMainOverlayService(
    context: android.content.Context,
    repository: MinusOneRepository,
    canDrawOverlays: Boolean,
    enabled: Boolean
) {
    when {
        enabled && !canDrawOverlays -> {
            Toast.makeText(context, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show()
            val pkgUri = Uri.parse("package:${context.packageName}")
            startActivitySafely(
                context = context,
                intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri),
                fallbackIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
            )
        }
        enabled -> {
            if (!repository.updateTriggerConfig { it.copy(serviceEnabled = true) }) {
                Toast.makeText(context, "保存服务开关失败，请重试", Toast.LENGTH_SHORT).show()
                return
            }
            if (OverlayService.start(context)) {
                Toast.makeText(context, "正在启动全局负一屏", Toast.LENGTH_SHORT).show()
            }
        }
        else -> {
            if (!repository.updateTriggerConfig { it.copy(serviceEnabled = false) }) {
                Toast.makeText(context, "保存服务开关失败，请重试", Toast.LENGTH_SHORT).show()
                return
            }
            OverlayService.stop(context)
            Toast.makeText(context, "已关闭全局负一屏", Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
private fun OverviewServiceHeroCard(
    isServiceRunning: Boolean,
    serviceEnabled: Boolean,
    canDrawOverlays: Boolean,
    onToggleService: (Boolean) -> Unit,
    onPrimaryAction: () -> Unit
) {
    val (title, subtitle, buttonLabel) = resolveHeroLabels(isServiceRunning, serviceEnabled, canDrawOverlays)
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

private fun resolveHeroLabels(
    isServiceRunning: Boolean,
    serviceEnabled: Boolean,
    canDrawOverlays: Boolean
): Triple<String, String, String> = when {
    isServiceRunning -> Triple("面板服务运行中", "从屏幕边缘侧滑或点击悬浮球即可呼出", "呼出负一屏面板")
    serviceEnabled && canDrawOverlays -> Triple("服务未就绪", "点击下方按钮立即拉起服务并预览", "启动并呼出面板")
    serviceEnabled -> Triple("缺少悬浮窗权限", "授予悬浮窗权限后即可正常覆盖层展示", "前往授予悬浮窗权限")
    canDrawOverlays -> Triple("面板服务已停用", "开启右上角总开关以启用全局负一屏", "启动并呼出面板")
    else -> Triple("面板服务已停用", "开启右上角总开关以启用全局负一屏", "前往授予悬浮窗权限")
}

@Composable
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

@Composable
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

@Composable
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

@Composable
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

@Composable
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
                    Text("${permissions.readyCount}/7 就绪", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = statusColor)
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
                isNotificationPolicyGranted = permissions.isNotificationPolicyGranted,
                isUsageAccessGranted = permissions.isUsageAccessGranted,
                isBatteryOptIgnored = permissions.isBatteryOptIgnored,
                onCollapse = onCollapse
            )
        }
    }
}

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

@Composable
private fun OverviewQuickUtilityGrid(
    onOpenAppearance: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenTutorial: () -> Unit,
    onOpenAbout: () -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OverviewUtilityTile(Icons.Palette, "主题与画布", "面板色板与转场动效", onOpenAppearance, Modifier.weight(1f))
            OverviewUtilityTile(Icons.Storage, "备份与恢复", "配置方案导出/导入", onOpenBackup, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OverviewUtilityTile(Icons.AutoAwesome, "使用指南", "手势与高级操作提示", onOpenTutorial, Modifier.weight(1f))
            OverviewUtilityTile(Icons.Info, "关于项目", "版本与开源声明", onOpenAbout, Modifier.weight(1f))
        }
    }
}

@Composable
private fun OverviewUtilityTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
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
            }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}
