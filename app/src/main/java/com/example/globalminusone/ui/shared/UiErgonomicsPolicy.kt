package com.example.globalminusone.ui.shared

internal const val ONE_HANDED_DIALOG_MAX_WIDTH_DP: Float = 600f
internal const val ONE_HANDED_DIALOG_MIN_HEIGHT_DP: Float = 520f

/**
 * Anchors modal dialogs toward the lower thumb zone on compact portrait phones, while keeping
 * tablets, landscape views, and short split-screen windows centered.
 */
internal fun shouldBottomAlignDialog(screenWidthDp: Float, screenHeightDp: Float): Boolean {
    if (!screenWidthDp.isFinite() || !screenHeightDp.isFinite()) return false
    if (screenWidthDp <= 0f || screenHeightDp <= 0f) return false
    return screenWidthDp < ONE_HANDED_DIALOG_MAX_WIDTH_DP &&
        screenHeightDp >= ONE_HANDED_DIALOG_MIN_HEIGHT_DP &&
        screenHeightDp > screenWidthDp
}

/** Computes high-density list row minimum height while scaling safely for large system font scales. */
internal fun resolveCompactRowMinHeightDp(compact: Boolean, fontScale: Float = 1f): Float {
    val safeScale = if (fontScale.isFinite()) fontScale.coerceIn(0.85f, 1.6f) else 1f
    val base = if (compact) 40f else 44f
    val scaled = if (safeScale > 1.05f) base * (1f + (safeScale - 1f) * 0.45f) else base
    return scaled.coerceIn(base, 68f)
}

/** Computes compact settings preference row minimum height while preserving comfortable touch targets. */
internal fun resolveSettingsRowMinHeightDp(hasSwitch: Boolean, fontScale: Float = 1f): Float {
    val safeScale = if (fontScale.isFinite()) fontScale.coerceIn(0.85f, 1.6f) else 1f
    val base = if (hasSwitch) 48f else 46f
    val scaled = if (safeScale > 1.05f) base * (1f + (safeScale - 1f) * 0.45f) else base
    return scaled.coerceIn(base, 68f)
}

internal const val PANEL_DIALOG_MIN_FALLBACK_HEIGHT_DP: Float = 120f
internal const val PANEL_DIALOG_SCROLLABLE_CHROME_THRESHOLD_DP: Float = 180f

/**
 * Computes safe maximum height for an overlay dialog inside the remaining viewport
 * (after status bar, navigation bar, and IME insets), preventing clipping when IME opens
 * and avoiding 0dp collapse in ultra-short split-screen + IME viewports.
 */
internal fun resolvePanelDialogMaxHeightDp(availableHeightDp: Float, screenHeightDp: Float): Float {
    val safeScreenCap = screenHeightDp.takeIf { it.isFinite() && it > 0f }?.times(0.86f)
    val safeAvailable = availableHeightDp.takeIf { it.isFinite() && it > 0f }
    if (safeAvailable == null) {
        val fallback = safeScreenCap?.let { minOf(it, PANEL_DIALOG_MIN_FALLBACK_HEIGHT_DP) }
            ?: PANEL_DIALOG_MIN_FALLBACK_HEIGHT_DP
        return fallback.coerceAtLeast(1f)
    }
    return if (safeScreenCap != null) {
        minOf(safeAvailable, safeScreenCap).coerceAtLeast(1f)
    } else {
        safeAvailable.coerceAtLeast(1f)
    }
}

/**
 * Scales the whole-card dialog scroll threshold upward at larger system font scales so
 * enlarged headers and wrapped action buttons never squash the dialog body on short viewports.
 */
internal fun resolveScrollableDialogChromeThresholdDp(fontScale: Float = 1f): Float {
    val safeScale = if (fontScale.isFinite()) fontScale.coerceIn(1f, 2.5f) else 1f
    return PANEL_DIALOG_SCROLLABLE_CHROME_THRESHOLD_DP * (1f + (safeScale - 1f) * 0.75f)
}

internal const val WORKSPACE_DIALOG_PINNED_HEADER_BASE_CHROME_DP: Float = 260f
internal const val WORKSPACE_DIALOG_PINNED_HEADER_MIN_BODY_DP: Float = 160f

internal fun shouldUseScrollableDialogChrome(
    dialogHeightDp: Float,
    fontScale: Float = 1f
): Boolean =
    dialogHeightDp.isFinite() &&
        dialogHeightDp > 0f &&
        dialogHeightDp < resolveScrollableDialogChromeThresholdDp(fontScale)

/**
 * Decides whether [WorkspaceDialogFrame] should degrade from a fixed-header + inner-scroll layout
 * to whole-card scrolling. When [hasPinnedHeader] is true, reserves room for the pinned preview/tab
 * chrome plus at least [WORKSPACE_DIALOG_PINNED_HEADER_MIN_BODY_DP] of editable body height so
 * landscape, 2.0x font scale, or open IME never crushes the body to 0dp or clips footer buttons.
 */
internal fun shouldUseScrollableWorkspaceDialogChrome(
    dialogHeightDp: Float,
    fontScale: Float = 1f,
    hasPinnedHeader: Boolean = false
): Boolean {
    if (!dialogHeightDp.isFinite() || dialogHeightDp <= 0f) return false
    if (!hasPinnedHeader) return shouldUseScrollableDialogChrome(dialogHeightDp, fontScale)
    val safeScale = if (fontScale.isFinite()) fontScale.coerceIn(1f, 2.5f) else 1f
    val requiredHeightDp = WORKSPACE_DIALOG_PINNED_HEADER_BASE_CHROME_DP * (1f + (safeScale - 1f) * 0.65f) +
        WORKSPACE_DIALOG_PINNED_HEADER_MIN_BODY_DP
    return dialogHeightDp < requiredHeightDp
}

/**
 * Computes safe maximum dialog height for settings [WorkspaceDialogFrame] inside the remaining
 * viewport (after status bar, navigation bar, and IME insets) without ever exceeding the current
 * window height on landscape or split-screen viewports.
 */
internal fun resolveWorkspaceDialogMaxHeightDp(
    screenHeightDp: Float,
    availableHeightDp: Float = screenHeightDp
): Float {
    val safeHeight = screenHeightDp.takeIf { it.isFinite() && it > 0f } ?: 640f
    val screenCap = (safeHeight * 0.84f).coerceIn(minOf(safeHeight, 180f), safeHeight).coerceAtLeast(1f)
    val safeAvailable = availableHeightDp.takeIf { it.isFinite() && it > 0f } ?: return screenCap
    return minOf(safeAvailable, screenCap).coerceAtLeast(1f)
}
