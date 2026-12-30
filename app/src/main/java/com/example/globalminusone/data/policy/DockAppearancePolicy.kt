@file:Suppress("MatchingDeclarationName")

package com.example.globalminusone.data.policy

import com.example.globalminusone.core.color.DARK_SURFACE_LUMINANCE_THRESHOLD
import com.example.globalminusone.core.color.isDarkSurfaceRgb
import com.example.globalminusone.core.color.perceivedLuminance
import com.example.globalminusone.core.color.withArgbAlpha
import com.example.globalminusone.data.DOCK_CORNER_RADIUS_DP_MAX
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerPosition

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
    val isDarkDock: Boolean,
    val pillBorderArgb: Long = popupBorderArgb
)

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

private const val DARK_PANEL_DOCK_TEXT_LUMINANCE_THRESHOLD: Float = 0.4f

private fun resolveDockEffectiveDark(
    alpha: Float,
    baseIsDark: Boolean,
    isDarkPanel: Boolean,
    panelTextArgb: Long
): Boolean {
    if (alpha >= 0.25f) return baseIsDark
    val panelTextLum = perceivedLuminance(panelTextArgb)
    return panelTextLum >= DARK_SURFACE_LUMINANCE_THRESHOLD ||
        (isDarkPanel && panelTextLum >= DARK_PANEL_DOCK_TEXT_LUMINANCE_THRESHOLD)
}

private const val DARK_DOCK_POPUP_SURFACE_RGB: Long = 0xFF181E27L
private const val LIGHT_DOCK_POPUP_SURFACE_RGB: Long = 0xFFF6F7F5L
private const val DARK_DOCK_BORDER_RGB: Long = 0xFF2E3847L
private const val LIGHT_DOCK_BORDER_RGB: Long = 0xFFE1E4DCL

private fun resolveDockPillArgb(alpha: Float, effectiveDark: Boolean): Long =
    if (alpha < 0.25f) {
        if (effectiveDark) 0x52181E27L else 0x66F6F7F5L
    } else {
        withArgbAlpha(if (effectiveDark) 0xFF262F3CL else 0xFFECEEE9L, alpha.coerceAtLeast(0.55f))
    }

private fun resolveDockPillBorderArgb(alpha: Float, effectiveDark: Boolean): Long =
    if (alpha < 0.25f) {
        if (effectiveDark) 0x38FFFFFFL else 0x2B141619L
    } else {
        withArgbAlpha(if (effectiveDark) DARK_DOCK_BORDER_RGB else LIGHT_DOCK_BORDER_RGB, alpha.coerceAtLeast(0.55f))
    }

fun resolveDockVisualStyle(
    theme: ThemeConfig,
    fallbackSurfaceArgb: Long,
    isDarkPanel: Boolean,
    panelTextArgb: Long
): DockVisualStyle {
    val alpha = theme.dockBgAlphaPercent.coerceIn(0, 100) / 100f
    val cornerDp = theme.dockCornerRadiusDp.coerceIn(0, DOCK_CORNER_RADIUS_DP_MAX)
    val baseRgb = (theme.dockBgColorHex ?: fallbackSurfaceArgb) and 0x00FFFFFFL
    val baseIsDark = isDarkSurfaceRgb(baseRgb)
    val effectiveDark = resolveDockEffectiveDark(alpha, baseIsDark, isDarkPanel, panelTextArgb)
    val (textPrimary, textSecondary, textDisabled) = resolveDockForegroundTriple(alpha, effectiveDark, panelTextArgb)
    val showBorder = alpha >= 0.12f
    val borderRgb = if (effectiveDark) DARK_DOCK_BORDER_RGB else LIGHT_DOCK_BORDER_RGB
    // When the dock bar itself is transparent (<25%), the quick-tools popup stays opaque and must
    // match effectiveDark polarity rather than an invisible custom dock pigment, preventing light-on-light
    // or dark-on-dark text clashes inside the popup.
    val popupBaseRgb = if (alpha < 0.25f) {
        if (effectiveDark) DARK_DOCK_POPUP_SURFACE_RGB else LIGHT_DOCK_POPUP_SURFACE_RGB
    } else {
        baseRgb
    }
    val popupBorderRgb = if (alpha < 0.25f) {
        borderRgb
    } else if (baseIsDark) {
        DARK_DOCK_BORDER_RGB
    } else {
        LIGHT_DOCK_BORDER_RGB
    }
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
        popupSurfaceArgb = withArgbAlpha(popupBaseRgb, maxOf(alpha, 0.96f)),
        popupBorderArgb = withArgbAlpha(popupBorderRgb, 1f),
        popupDividerArgb = withArgbAlpha(popupBorderRgb, 1f),
        isDarkDock = effectiveDark,
        pillBorderArgb = resolveDockPillBorderArgb(alpha, effectiveDark)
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
