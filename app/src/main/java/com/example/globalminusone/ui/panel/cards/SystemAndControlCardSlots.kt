package com.example.globalminusone.ui.panel.cards

import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentOrientation
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.policy.FloatingPodHorizontalAnchor
import com.example.globalminusone.system.media.RadioKind
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.panel.contrastForegroundColor
import com.example.globalminusone.ui.panel.container.LocalFolderIconSizeDp
import com.example.globalminusone.ui.panel.keyboard.FloatingPodKind
import com.example.globalminusone.ui.panel.keyboard.FunctionalCardPopOutWrapper
import com.example.globalminusone.ui.panel.tools.AppUsageDetailPod
import com.example.globalminusone.ui.panel.tools.LiveSystemMonitorPod

@Composable
internal fun RenderSystemOrStatusCardSlot(
    item: ComponentItem,
    repository: MinusOneRepository,
    capabilities: CardRuntimeCapabilities,
    context: Context,
    isEditMode: Boolean,
    onBrightnessAdjusting: (Boolean) -> Unit,
    onRequestClose: () -> Unit,
    onOpenBottomNineKeyBar: () -> Unit
) {
    when (item.type) {
        ComponentType.SWITCH_WIFI -> RadioControlTileContent(
            kind = RadioKind.WIFI,
            control = capabilities.radioControl,
            authorization = capabilities.radioAuthActions,
            expandedState = { repository.isPanelExpanded },
            enabled = !isEditMode,
            onRequestClose = onRequestClose
        )
        ComponentType.SWITCH_BLUETOOTH -> RadioControlTileContent(
            kind = RadioKind.BLUETOOTH,
            control = capabilities.radioControl,
            authorization = capabilities.radioAuthActions,
            expandedState = { repository.isPanelExpanded },
            enabled = !isEditMode,
            onRequestClose = onRequestClose
        )
        ComponentType.SWITCH_TORCH,
        ComponentType.SWITCH_RINGER,
        ComponentType.SWITCH_MUTE,
        ComponentType.SWITCH_VIBRATE,
        ComponentType.SWITCH_AUTO_BRIGHTNESS,
        ComponentType.SWITCH_AUTO_ROTATE,
        ComponentType.SWITCH_KEEP_AWAKE -> SystemSwitchCard(
            item = item,
            isEditMode = isEditMode,
            controls = capabilities.switchControls,
            expandedState = { repository.isPanelExpanded }
        )
        ComponentType.SWITCH_EYE_CARE -> EyeCareSwitchCardSlot(repository = repository, isEditMode = isEditMode)
        ComponentType.SWITCH_LOCATION,
        ComponentType.SWITCH_HOTSPOT,
        ComponentType.SWITCH_NFC,
        ComponentType.SWITCH_AIRPLANE,
        ComponentType.ACTION_LOCK,
        ComponentType.ACTION_HOME,
        ComponentType.ACTION_BACK,
        ComponentType.ACTION_RECENTS,
        ComponentType.ACTION_NOTIFICATIONS,
        ComponentType.ACTION_SCREENSHOT,
        ComponentType.ACTION_VOICE_ASSIST,
        ComponentType.ACTION_WECHAT_SCAN,
        ComponentType.ACTION_REGION_SCREENSHOT,
        ComponentType.ACTION_SCREEN_ASSISTANT,
        ComponentType.ACTION_BREENO_TOUCH -> SystemActionCard(
            item = item,
            isEditMode = isEditMode,
            commands = capabilities.systemActionCommands,
            onRequestClose = onRequestClose
        )
        ComponentType.OPERATION_BAR -> OperationBarComponent(
            isEditMode = isEditMode,
            onOpenBottomNineKeyBar = onOpenBottomNineKeyBar
        )
        ComponentType.BRIGHTNESS_BAR -> BrightnessBarCardSlot(
            item = item,
            repository = repository,
            control = capabilities.brightnessControl,
            isEditMode = isEditMode,
            onBrightnessAdjusting = onBrightnessAdjusting
        )
        ComponentType.VOLUME_BAR -> VolumeBarCardSlot(
            item = item,
            repository = repository,
            control = capabilities.volumeControl,
            isEditMode = isEditMode
        )
        else -> RenderHardwareStatusCardSlot(
            item = item,
            repository = repository,
            context = context,
            isEditMode = isEditMode,
            onRequestClose = onRequestClose
        )
    }
}

@Composable
private fun EyeCareSwitchCardSlot(repository: MinusOneRepository, isEditMode: Boolean) {
    val eyeCareEnabled by repository.collectStateSlice("eye_care") { it.advancedConfig.eyeProtectionEnabled }
    SystemEyeCareCard(eyeCareEnabled, isEditMode) {
        repository.updateAdvancedConfig { it.copy(eyeProtectionEnabled = !it.eyeProtectionEnabled) }
    }
}

@Composable
private fun BrightnessBarCardSlot(
    item: ComponentItem,
    repository: MinusOneRepository,
    control: BrightnessCardControl,
    isEditMode: Boolean,
    onBrightnessAdjusting: (Boolean) -> Unit
) {
    val expansionFlow: (Context) -> kotlinx.coroutines.flow.StateFlow<Boolean> = { repository.isPanelExpanded }
    FunctionalCardPopOutWrapper(
        item = item,
        podKind = FloatingPodKind.BRIGHTNESS,
        defaultTitle = "亮度",
        icon = Icons.Rounded.BrightnessMedium,
        isEditMode = isEditMode,
        horizontalAnchor = FloatingPodHorizontalAnchor.ALIGN_TRIGGER_X,
        podWidthDp = 76f,
        podHeightDp = 228f,
        showHeader = false,
        compactWidthThresholdDp = 96f,
        compactHeightThresholdDp = 96f,
        inlineContent = {
            BrightnessBarContent(
                control = control,
                panelExpansion = expansionFlow,
                onBrightnessAdjusting = onBrightnessAdjusting,
                orientation = item.orientation
            )
        },
        podContent = {
            BrightnessBarContent(
                control = control,
                panelExpansion = expansionFlow,
                onBrightnessAdjusting = onBrightnessAdjusting,
                orientation = ComponentOrientation.VERTICAL
            )
        }
    )
}

@Composable
private fun VolumeBarCardSlot(
    item: ComponentItem,
    repository: MinusOneRepository,
    control: VolumeCardControl,
    isEditMode: Boolean
) {
    val expansionFlow: (Context) -> kotlinx.coroutines.flow.StateFlow<Boolean> = { repository.isPanelExpanded }
    FunctionalCardPopOutWrapper(
        item = item,
        podKind = FloatingPodKind.VOLUME,
        defaultTitle = "音量",
        icon = Icons.Rounded.VolumeUp,
        isEditMode = isEditMode,
        horizontalAnchor = FloatingPodHorizontalAnchor.ALIGN_TRIGGER_X,
        podWidthDp = 76f,
        podHeightDp = 228f,
        showHeader = false,
        compactWidthThresholdDp = 96f,
        compactHeightThresholdDp = 96f,
        inlineContent = {
            VolumeBarContent(
                control = control,
                panelExpansion = expansionFlow,
                orientation = item.orientation
            )
        },
        podContent = {
            VolumeBarContent(
                control = control,
                panelExpansion = expansionFlow,
                orientation = ComponentOrientation.VERTICAL
            )
        }
    )
}

@Composable
private fun RenderHardwareStatusCardSlot(
    item: ComponentItem,
    repository: MinusOneRepository,
    context: Context,
    isEditMode: Boolean,
    onRequestClose: () -> Unit
) {
    when (item.type) {
        ComponentType.STAT_BATTERY_BAR -> StatDetailPopOutWrapper(
            item, FloatingPodKind.LIVE_MONITOR, "实时活动、功耗与网速",
            Icons.Rounded.BatteryStd, isEditMode, 430f,
            { StatBatteryBarComponent(orientation = item.orientation) },
            { LiveSystemMonitorPod(repository, onRequestClose) }
        )
        ComponentType.STAT_BATTERY_DETAIL -> StatDetailPopOutWrapper(
            item, FloatingPodKind.BATTERY_DETAIL, "系统实时监控",
            Icons.Rounded.BatteryStd, isEditMode, 430f,
            { StatBatteryDetailComponent() },
            { LiveSystemMonitorPod(repository, onRequestClose) }
        )
        ComponentType.STAT_RAM -> StatDetailPopOutWrapper(
            item, FloatingPodKind.LIVE_MONITOR, "实时活动、功耗与内存",
            Icons.Rounded.Storage, isEditMode, 430f,
            { StatRamComponent(orientation = item.orientation) },
            { LiveSystemMonitorPod(repository, onRequestClose) }
        )
        ComponentType.STAT_ROM -> StatDetailPopOutWrapper(
            item, FloatingPodKind.LIVE_MONITOR, "实时活动、功耗与存储",
            Icons.Rounded.Storage, isEditMode, 430f,
            { StatRomComponent(orientation = item.orientation) },
            { LiveSystemMonitorPod(repository, onRequestClose) }
        )
        ComponentType.STAT_UPTIME -> StatUptimeComponent()
        ComponentType.STAT_SCREEN_TIME -> StatDetailPopOutWrapper(
            item, FloatingPodKind.SCREEN_TIME, "应用使用排行与详情",
            Icons.Rounded.AccessTime, isEditMode, 440f,
            { StatScreenTimeComponent(onRequestClose = onRequestClose) },
            { AppUsageDetailPod(repository, onRequestClose) }
        )
        ComponentType.STAT_APP_COUNT -> RealAppCount()
        ComponentType.STAT_NOTIF_COUNT -> StatDetailPopOutWrapper(
            item, FloatingPodKind.SCREEN_TIME, "应用使用排行与通知统计",
            Icons.Rounded.Notifications, isEditMode, 440f,
            { NotificationCountContent(context) { repository.isPanelExpanded } },
            { AppUsageDetailPod(repository, onRequestClose) }
        )
        ComponentType.STAT_DATA_TRAFFIC -> StatDetailPopOutWrapper(
            item, FloatingPodKind.LIVE_MONITOR, "网速、功耗与活跃应用",
            Icons.Rounded.SwapHoriz, isEditMode, 430f,
            { RealTrafficCount() },
            { LiveSystemMonitorPod(repository, onRequestClose) }
        )
        ComponentType.STAT_UNLOCK_COUNT -> StatDetailPopOutWrapper(
            item, FloatingPodKind.SCREEN_TIME, "应用使用排行与解锁统计",
            Icons.Rounded.Lock, isEditMode, 440f,
            { UnlockCountContent(context) { repository.isPanelExpanded } },
            { AppUsageDetailPod(repository, onRequestClose) }
        )
        else -> Unit
    }
}

@Composable
private fun StatDetailPopOutWrapper(
    item: ComponentItem,
    podKind: FloatingPodKind,
    defaultTitle: String,
    icon: ImageVector,
    isEditMode: Boolean,
    podHeightDp: Float,
    inlineContent: @Composable () -> Unit,
    podContent: @Composable () -> Unit
) {
    FunctionalCardPopOutWrapper(
        item = item,
        podKind = podKind,
        defaultTitle = defaultTitle,
        icon = icon,
        isEditMode = isEditMode,
        horizontalAnchor = FloatingPodHorizontalAnchor.DOCK_ACTIVE_SIDE,
        podWidthDp = 336f,
        podHeightDp = podHeightDp,
        showHeader = true,
        compactWidthThresholdDp = 0f,
        compactHeightThresholdDp = 0f,
        inlineTapOpensPod = true,
        inlineContent = inlineContent,
        podContent = { podContent() }
    )
}

private data class SwitchTileMetrics(
    val circleDp: Float,
    val iconDp: Float,
    val showTitle: Boolean,
    val showSubtitle: Boolean,
    val titleGapDp: Float
)

private fun resolveSwitchTileMetrics(maxHeightDp: Float, overrideIconDp: Int?): SwitchTileMetrics {
    val isVeryCompact = maxHeightDp < 46f
    val isCompact = maxHeightDp in 46f..62f
    val circleDp = when {
        overrideIconDp != null -> minOf(
            overrideIconDp.coerceIn(24, 60).toFloat(),
            (maxHeightDp - if (isVeryCompact) 6f else 18f).coerceAtLeast(22f)
        )
        isVeryCompact -> 26f
        isCompact -> 30f
        else -> 34f
    }
    val iconDp = when {
        overrideIconDp != null -> (circleDp * 0.56f).coerceIn(14f, 34f)
        isVeryCompact -> 16f
        isCompact -> 17f
        else -> 19f
    }
    return SwitchTileMetrics(
        circleDp = circleDp,
        iconDp = iconDp,
        showTitle = !isVeryCompact,
        showSubtitle = !isVeryCompact && !isCompact,
        titleGapDp = if (isCompact) 2f else 3f
    )
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
fun SwitchTileComponent(
    title: String,
    icon: ImageVector,
    active: Boolean = false,
    subtitle: String = "",
    enabled: Boolean = !LocalIsEditMode.current,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val cardColors = LocalCardColors.current
    val circleBg = if (active) cardColors.accent else cardColors.iconBackground
    val iconTint = if (active) contrastForegroundColor(cardColors.accent) else cardColors.textPrimary
    val overrideIconDp = LocalFolderIconSizeDp.current

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(8.dp))
            .combinedClickable(enabled = enabled, onLongClick = onLongClick, onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        val metrics = resolveSwitchTileMetrics(maxHeight.value, overrideIconDp)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(metrics.circleDp.dp)
                    .clip(CircleShape)
                    .background(circleBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = iconTint,
                    modifier = Modifier.size(metrics.iconDp.dp)
                )
            }
            if (metrics.showTitle) {
                SwitchTileLabels(
                    title = title,
                    subtitle = subtitle,
                    showSubtitle = metrics.showSubtitle,
                    titleGapDp = metrics.titleGapDp,
                    cardColors = cardColors
                )
            }
        }
    }
}

@Composable
private fun SwitchTileLabels(
    title: String,
    subtitle: String,
    showSubtitle: Boolean,
    titleGapDp: Float,
    cardColors: CardColorPalette
) {
    Spacer(modifier = Modifier.height(titleGapDp.dp))
    Text(
        text = title,
        color = cardColors.textPrimary,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center
    )
    if (showSubtitle && subtitle.isNotBlank()) {
        Text(
            text = subtitle,
            color = cardColors.textSecondary,
            fontSize = 9.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun OperationBarComponent(
    isEditMode: Boolean,
    onOpenBottomNineKeyBar: () -> Unit
) {
    val cardColors = LocalCardColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp)
            .clickable(enabled = !isEditMode, onClick = onOpenBottomNineKeyBar),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = cardColors.iconBackground
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "底栏菜单",
                    tint = cardColors.textPrimary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "快捷菜单",
                    color = cardColors.textPrimary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}
