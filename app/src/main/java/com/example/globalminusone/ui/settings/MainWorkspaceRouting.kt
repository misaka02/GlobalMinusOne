package com.example.globalminusone.ui.settings

import androidx.compose.runtime.Immutable

internal enum class MainWorkspaceTab(val label: String) {
    OVERVIEW("概览"),
    TRIGGER("呼出"),
    APPEARANCE("外观"),
    TOOLS("工具")
}

internal enum class TriggerSegment(val label: String) {
    GESTURE("侧滑手势"),
    BALL("悬浮球"),
    BEHAVIOR("启动与高级")
}

internal enum class ToolsSegment(val label: String) {
    SCREEN("识屏与 OCR"),
    AI_AGENT("AI 管家"),
    EXTEND("扩展功能"),
    BACKUP("配置与备份")
}

@Immutable
internal data class OverviewPermissionStatus(
    val canDrawOverlays: Boolean,
    val isAccessibilityEnabled: Boolean,
    val isAccessibilityEnabledInSettings: Boolean,
    val isStorageGranted: Boolean,
    val canWriteSettings: Boolean,
    val isNotificationPolicyGranted: Boolean,
    val isUsageAccessGranted: Boolean,
    val isBatteryOptIgnored: Boolean
) {
    val readyCount: Int
        get() = listOf(
            canDrawOverlays, isAccessibilityEnabled, isStorageGranted,
            canWriteSettings, isNotificationPolicyGranted, isUsageAccessGranted, isBatteryOptIgnored
        ).count { it }
}

internal data class MainWorkspaceDestination(
    val tab: MainWorkspaceTab,
    val triggerSegment: TriggerSegment = TriggerSegment.GESTURE,
    val toolsSegment: ToolsSegment = ToolsSegment.SCREEN,
    val showAbout: Boolean = false,
    val expandPermissions: Boolean = false,
    val showTutorial: Boolean = false
)

/** Maps all external navigation intents, search jump targets, and legacy routes into the 4-tab workspace. */
internal fun resolveWorkspaceDestination(screen: String): MainWorkspaceDestination = when (screen) {
    "OPERATION" -> MainWorkspaceDestination(MainWorkspaceTab.TRIGGER, triggerSegment = TriggerSegment.GESTURE)
    "SB_SETTINGS" -> MainWorkspaceDestination(MainWorkspaceTab.TRIGGER, triggerSegment = TriggerSegment.BALL)
    "ADVANCE" -> MainWorkspaceDestination(MainWorkspaceTab.TRIGGER, triggerSegment = TriggerSegment.BEHAVIOR)
    "THEME" -> MainWorkspaceDestination(MainWorkspaceTab.APPEARANCE)
    "SCREEN_ASSISTANT" -> MainWorkspaceDestination(MainWorkspaceTab.TOOLS, toolsSegment = ToolsSegment.SCREEN)
    "AI_AGENT", "DIAGNOSTICS" -> MainWorkspaceDestination(MainWorkspaceTab.TOOLS, toolsSegment = ToolsSegment.AI_AGENT)
    "EXTEND", "CUSTOM_CARDS", "CUSTOM_CARDS_IMPORT" ->
        MainWorkspaceDestination(MainWorkspaceTab.TOOLS, toolsSegment = ToolsSegment.EXTEND)
    "CONFIG", "CONFIG_IMPORT_PAGE" -> MainWorkspaceDestination(MainWorkspaceTab.TOOLS, toolsSegment = ToolsSegment.BACKUP)
    "ABOUT" -> MainWorkspaceDestination(MainWorkspaceTab.OVERVIEW, showAbout = true)
    "PERMISSIONS" -> MainWorkspaceDestination(MainWorkspaceTab.OVERVIEW, expandPermissions = true)
    "TUTORIAL" -> MainWorkspaceDestination(MainWorkspaceTab.OVERVIEW, showTutorial = true)
    else -> MainWorkspaceDestination(MainWorkspaceTab.OVERVIEW)
}
