@file:Suppress("MatchingDeclarationName")

package com.example.globalminusone.data.policy

import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerPosition
import kotlin.math.roundToInt

/**
 * Pure visual style resolved for [com.example.globalminusone.ui.panel.shell.PanelThumbDock]
 * and its quick-tools popup so dock frame color, opacity, and corner radius reflect user settings
 * without dropping contrast on transparent backgrounds.
 */
data class DockVisualStyle(
    val surfaceArgb: Long,
    val borderArgb: Long,
    val showBorder: Boolean,
    val shadowElevationDp: Int,
    val cornerRadiusDp: Int,
    val textPrimaryArgb: Long,
    val textSecondaryArgb: Long,
    val textDisabledArgb: Long,
    val pillBgArgb: Long,
    val popupSurfaceArgb: Long,
    val popupBorderArgb: Long,
    val popupDividerArgb: Long,
    val isDarkDock: Boolean
)

private fun dockRgbLuminance(argb: Long): Float {
    val r = ((argb ushr 16) and 0xFFL) / 255f
    val g = ((argb ushr 8) and 0xFFL) / 255f
    val b = (argb and 0xFFL) / 255f
    return 0.299f * r + 0.587f * g + 0.114f * b
}

private fun withArgbAlpha(rgbOrArgb: Long, alphaFraction: Float): Long {
    val a = (alphaFraction.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255).toLong()
    return (a shl 24) or (rgbOrArgb and 0x00FFFFFFL)
}

private fun resolveDockForegroundTriple(
    alpha: Float,
    effectiveDark: Boolean,
    panelTextArgb: Long
): Triple<Long, Long, Long> {
    if (alpha < 0.25f) {
        return Triple(
            withArgbAlpha(panelTextArgb, 1f),
            withArgbAlpha(panelTextArgb, 0.78f),
            withArgbAlpha(panelTextArgb, 0.42f)
        )
    }
    return if (effectiveDark) {
        Triple(0xFFF2F4F7L, 0xFF98A2B0L, 0xFF566070L)
    } else {
        Triple(0xFF141619L, 0xFF5A626DL, 0xFFADB5C0L)
    }
}

private fun resolveDockEffectiveDark(
    alpha: Float,
    baseIsDark: Boolean,
    isDarkPanel: Boolean,
    panelTextArgb: Long
): Boolean {
    if (alpha >= 0.25f) return baseIsDark
    val panelTextLum = dockRgbLuminance(panelTextArgb and 0x00FFFFFFL)
    return panelTextLum >= 0.5f || (isDarkPanel && panelTextLum >= 0.4f)
}

private fun resolveDockPillArgb(alpha: Float, effectiveDark: Boolean): Long =
    if (alpha < 0.25f) {
        if (effectiveDark) 0x52181E27L else 0x66F6F7F5L
    } else {
        withArgbAlpha(if (effectiveDark) 0xFF262F3CL else 0xFFECEEE9L, alpha.coerceAtLeast(0.55f))
    }

fun resolveDockVisualStyle(
    theme: ThemeConfig,
    fallbackSurfaceArgb: Long,
    isDarkPanel: Boolean,
    panelTextArgb: Long
): DockVisualStyle {
    val alpha = theme.dockBgAlphaPercent.coerceIn(0, 100) / 100f
    val cornerDp = theme.dockCornerRadiusDp.coerceIn(0, 28)
    val baseRgb = (theme.dockBgColorHex ?: fallbackSurfaceArgb) and 0x00FFFFFFL
    val baseIsDark = dockRgbLuminance(baseRgb) < 0.45f
    val effectiveDark = resolveDockEffectiveDark(alpha, baseIsDark, isDarkPanel, panelTextArgb)
    val (textPrimary, textSecondary, textDisabled) = resolveDockForegroundTriple(alpha, effectiveDark, panelTextArgb)
    val showBorder = alpha >= 0.12f
    val borderRgb = if (effectiveDark) 0xFF2E3847L else 0xFFE1E4DCL
    val baseBorderRgb = if (baseIsDark) 0xFF2E3847L else 0xFFE1E4DCL
    return DockVisualStyle(
        surfaceArgb = withArgbAlpha(baseRgb, alpha),
        borderArgb = withArgbAlpha(borderRgb, if (showBorder) alpha.coerceAtLeast(0.45f) else 0f),
        showBorder = showBorder,
        shadowElevationDp = if (alpha >= 0.35f) 4 else 0,
        cornerRadiusDp = cornerDp,
        textPrimaryArgb = textPrimary,
        textSecondaryArgb = textSecondary,
        textDisabledArgb = textDisabled,
        pillBgArgb = resolveDockPillArgb(alpha, effectiveDark),
        popupSurfaceArgb = withArgbAlpha(baseRgb, maxOf(alpha, 0.94f)),
        popupBorderArgb = withArgbAlpha(baseBorderRgb, 1f),
        popupDividerArgb = withArgbAlpha(baseBorderRgb, 1f),
        isDarkDock = effectiveDark
    )
}

fun resolvePreviewPanelOnRight(
    triggerPosition: TriggerPosition,
    defaultShowSide: ShowSideMode
): Boolean = resolvePreviewPanelAnchor(triggerPosition, defaultShowSide) == PanelAnchor.RIGHT

fun resolvePreviewPanelAnchor(
    triggerPosition: TriggerPosition,
    defaultShowSide: ShowSideMode
): PanelAnchor = when (defaultShowSide) {
    ShowSideMode.RIGHT -> PanelAnchor.RIGHT
    ShowSideMode.LEFT -> PanelAnchor.LEFT
    ShowSideMode.BOTTOM -> PanelAnchor.BOTTOM
    ShowSideMode.FOLLOW_TRIGGER -> when (triggerPosition) {
        TriggerPosition.RIGHT -> PanelAnchor.RIGHT
        TriggerPosition.BOTTOM -> PanelAnchor.BOTTOM
        else -> PanelAnchor.LEFT
    }
}
