package com.example.globalminusone.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.ports.FileAccessRequest
import com.example.globalminusone.data.style.GmoAccentPreset
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.data.style.resolveGmoAccentTokens
import com.example.globalminusone.system.startActivitySafely
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.shared.AccessibilityKeepAliveCard
import com.example.globalminusone.ui.shared.activityEntryRequestsOrNull

/** 权限入口展示系统可读状态；设备管理等无可靠检测项不伪报授权。 */
internal enum class PermissionVisualKind {
    GRANTED,
    WARNING,
    MISSING,
    SYSTEM_PAGE
}

internal fun resolvePermissionVisualKind(title: String, granted: Boolean): PermissionVisualKind = when {
    title.contains("需重开") -> PermissionVisualKind.WARNING
    title.startsWith("设备管理") || title.startsWith("后台弹出") -> PermissionVisualKind.SYSTEM_PAGE
    granted -> PermissionVisualKind.GRANTED
    else -> PermissionVisualKind.MISSING
}

@Composable
private fun StoragePermissionChecklistItems(
    context: android.content.Context,
    fileCapability: FileAccessCapability,
    safCapability: FileAccessCapability
) {
    val pkgUri = Uri.parse("package:${context.packageName}")
    resolveStoragePermissionRows(Build.VERSION.SDK_INT, fileCapability, safCapability).forEach { row ->
        PermissionCircleItem(title = row.title, icon = IconFloppy, granted = row.granted) {
            when (row.route) {
                StoragePermissionRoute.SAF_DIRECTORY_PICKER -> {
                    if (context.activityEntryRequestsOrNull()?.openFileAccess(
                            FileAccessRequest.AddDirectory(returnToSettings = true)
                        ) != true
                    ) {
                        Toast.makeText(context, "无法打开目录授权页", Toast.LENGTH_SHORT).show()
                    }
                }
                StoragePermissionRoute.MANAGE_ALL_FILES -> {
                    val primary = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkgUri)
                    startActivitySafely(context, primary, fallbackIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
                }
            }
        }
    }
}

@Composable
internal fun PermissionsChecklistContent(
    canDrawOverlays: Boolean,
    isAccessibilityEnabled: Boolean,
    isAccessibilityEnabledInSettings: Boolean,
    isStorageGranted: Boolean,
    canWriteSettings: Boolean,
    isUsageAccessGranted: Boolean,
    isBatteryOptIgnored: Boolean,
    onCollapse: () -> Unit,
    fileCapability: FileAccessCapability =
        if (isStorageGranted) FileAccessCapability.ALL_FILES else FileAccessCapability.NONE,
    safCapability: FileAccessCapability = fileCapability.takeIf {
        it == FileAccessCapability.SAF_READ_ONLY || it == FileAccessCapability.SAF_READ_WRITE
    } ?: FileAccessCapability.NONE,
    isNotificationGranted: Boolean = true
) {
    val context = LocalContext.current
    val colors = GmoTheme.colors
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        handleNotificationPermissionResult(context, granted)
    }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = GmoMetricsDp.SHEET_HORIZONTAL_PADDING.dp, vertical = 4.dp),
        shape = RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp),
        color = colors.surfaceCard
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                text = "必选核心权限",
                style = GmoTypography.sectionCaption,
                color = colors.accentText,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
            )
            PermissionCircleItem(
                title = if (!isAccessibilityEnabled && isAccessibilityEnabledInSettings) "辅助(需重开)" else "辅助服务",
                icon = IconAccessibility,
                granted = isAccessibilityEnabled,
                onClick = {
                    if (!isAccessibilityEnabled && isAccessibilityEnabledInSettings) {
                        Toast.makeText(context, "系统已开启但服务被后台断开，请关闭后再重新开启一次", Toast.LENGTH_LONG).show()
                    }
                    try {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    } catch (_: Exception) {
                        Toast.makeText(context, "无法打开辅助服务设置", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            PermissionCircleItem(
                title = "悬浮窗",
                icon = IconOverlayWindow,
                granted = canDrawOverlays,
                onClick = {
                    try {
                        context.startActivity(
                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                        )
                    } catch (_: Exception) {
                        Toast.makeText(context, "无法打开悬浮窗设置", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            Text(
                text = "按需增强权限（共 5 项可检测；存储权限 2 选 1 即可）",
                style = GmoTypography.sectionCaption,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 6.dp)
            )
            StoragePermissionChecklistItems(context, fileCapability, safCapability)
            PermissionCircleItem(
                title = "修改系统设置",
                icon = Icons.Settings,
                granted = canWriteSettings,
                onClick = {
                    try {
                        context.startActivity(
                            Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))
                        )
                    } catch (_: Exception) {
                        Toast.makeText(context, "无法打开修改系统设置页", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            PermissionCircleItem(
                title = "使用情况访问",
                icon = IconBarChart,
                granted = isUsageAccessGranted,
                onClick = {
                    try {
                        context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                    } catch (_: Exception) {
                        Toast.makeText(context, "无法打开使用数据访问设置", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            PermissionCircleItem(
                title = "电池优化白名单",
                icon = Icons.BatteryStd,
                granted = isBatteryOptIgnored,
                onClick = {
                    try {
                        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    } catch (_: Exception) {
                        Toast.makeText(context, "无法打开电池优化设置", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            PermissionCircleItem(
                title = "常驻通知（快捷呼出）",
                icon = Icons.Notifications,
                granted = isNotificationGranted,
                onClick = { handleNotificationPermissionClick(context, isNotificationGranted) { notificationLauncher.launch(it) } }
            )
            Text(
                text = "系统级手动确认项（系统不开放状态读取，不计入上方计数）",
                style = GmoTypography.sectionCaption,
                color = colors.textMuted,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 6.dp)
            )
            PermissionCircleItem(
                title = "设备管理（锁屏备用）",
                icon = IconPhoneAndroid,
                granted = false,
                visualKindOverride = PermissionVisualKind.SYSTEM_PAGE,
                onClick = {
                    try {
                        context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                    } catch (_: Exception) {
                        Toast.makeText(context, "无法打开设备管理设置", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            PermissionCircleItem(
                title = "后台弹出界面（ColorOS）",
                icon = IconProhibited,
                granted = false,
                visualKindOverride = PermissionVisualKind.SYSTEM_PAGE,
                onClick = {
                    try {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                        )
                    } catch (_: Exception) {
                        Toast.makeText(context, "无法打开应用详情设置", Toast.LENGTH_SHORT).show()
                    }
                }
            )

            AccessibilityKeepAliveCard(
                modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
                compact = true
            )
            TextButton(
                onClick = onCollapse,
                modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp)
            ) {
                Text("收起权限列表", color = colors.textSecondary)
            }
        }
    }
}

private data class PermissionBadgeSpec(
    val iconTint: Color,
    val iconBg: Color,
    val pillBg: Color,
    val pillFg: Color,
    val statusText: String,
    val statusIcon: ImageVector,
    val subtitle: String
)

@Composable
private fun PermissionCircleItem(
    title: String,
    icon: ImageVector,
    granted: Boolean,
    visualKindOverride: PermissionVisualKind? = null,
    onClick: () -> Unit
) {
    val colors = GmoTheme.colors
    val visualKind = visualKindOverride ?: resolvePermissionVisualKind(title, granted)
    val sage = resolveGmoAccentTokens(GmoAccentPreset.SAGE, isDark = colors.isDark)
    val amber = resolveGmoAccentTokens(GmoAccentPreset.AMBER, isDark = colors.isDark)

    val spec = when (visualKind) {
        PermissionVisualKind.GRANTED -> PermissionBadgeSpec(
            iconTint = Color(sage.accentArgb),
            iconBg = Color(sage.softArgb),
            pillBg = Color(sage.softArgb),
            pillFg = Color(sage.textArgb),
            statusText = "已授权",
            statusIcon = Icons.CheckCircle,
            subtitle = "已授权 · 点击管理"
        )
        PermissionVisualKind.WARNING -> PermissionBadgeSpec(
            iconTint = Color(amber.accentArgb),
            iconBg = Color(amber.softArgb),
            pillBg = Color(amber.softArgb),
            pillFg = Color(amber.textArgb),
            statusText = "需重开",
            statusIcon = Icons.Warning,
            subtitle = "连接中断 · 点击重新开启"
        )
        PermissionVisualKind.MISSING -> PermissionBadgeSpec(
            iconTint = colors.destructive,
            iconBg = colors.destructiveSoft,
            pillBg = colors.destructiveSoft,
            pillFg = colors.destructive,
            statusText = "未授权",
            statusIcon = Icons.Close,
            subtitle = "未授权 · 点击按需设置"
        )
        PermissionVisualKind.SYSTEM_PAGE -> PermissionBadgeSpec(
            iconTint = colors.textSecondary,
            iconBg = colors.surfaceControl,
            pillBg = colors.surfaceControl,
            pillFg = colors.textSecondary,
            statusText = "系统页",
            statusIcon = Icons.Info,
            subtitle = "需在系统设置中手动确认"
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
            .background(colors.surfaceWell)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(spec.iconBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = spec.iconTint,
                modifier = Modifier.size(18.dp)
            )
        }
        Column(modifier = Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(
                title.removeSuffix("»"),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                color = colors.textPrimary
            )
            Text(
                spec.subtitle,
                fontSize = 11.5.sp,
                color = colors.textSecondary
            )
        }
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(spec.pillBg)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                spec.statusIcon,
                contentDescription = null,
                tint = spec.pillFg,
                modifier = Modifier.size(12.dp)
            )
            Text(
                text = spec.statusText,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = spec.pillFg
            )
        }
        Spacer(Modifier.width(4.dp))
        Icon(
            Icons.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.textMuted,
            modifier = Modifier.size(17.dp)
        )
    }
    Spacer(Modifier.height(6.dp))
}
