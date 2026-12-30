package com.example.globalminusone.system.launch

internal enum class ScreenToolKind(val controllerLabel: String, val quickActionLabel: String) {
    REGION_SCREENSHOT("区域截屏", "区域截屏"),
    SCREEN_ASSISTANT("屏幕助手", "全局识屏")
}

internal sealed interface ScreenToolPreflightDecision {
    data object Proceed : ScreenToolPreflightDecision
    data class MissingOverlayPermission(val toastMessage: String) : ScreenToolPreflightDecision
    data class MissingCaptureChannel(val toastMessage: String) : ScreenToolPreflightDecision
}

/**
 * Shared preflight gate for region screenshot and screen assistant launches across both
 * [com.example.globalminusone.system.SystemController] and
 * [com.example.globalminusone.system.AppAndIntentLauncher].
 */
internal fun evaluateScreenToolPreflight(
    kind: ScreenToolKind,
    canDrawOverlays: Boolean,
    hasAccessibilityService: Boolean,
    hasPrivilegedCapture: Boolean,
    checkOverlayFirst: Boolean = false
): ScreenToolPreflightDecision {
    val label = if (checkOverlayFirst) kind.quickActionLabel else kind.controllerLabel
    val overlayFailure = if (!canDrawOverlays) {
        ScreenToolPreflightDecision.MissingOverlayPermission("${label}需要悬浮窗权限")
    } else null
    val captureFailure = if (!hasAccessibilityService && !hasPrivilegedCapture) {
        ScreenToolPreflightDecision.MissingCaptureChannel("请先开启辅助服务以使用$label")
    } else null
    return if (checkOverlayFirst) {
        overlayFailure ?: captureFailure ?: ScreenToolPreflightDecision.Proceed
    } else {
        captureFailure ?: overlayFailure ?: ScreenToolPreflightDecision.Proceed
    }
}
