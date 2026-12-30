package com.example.globalminusone.ui.panel

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.style.GmoAccentPreset
import com.example.globalminusone.data.style.OverlayChromeRadiiDp
import com.example.globalminusone.data.style.OverlayChromeTokens
import com.example.globalminusone.data.style.resolveOverlayChromeTokens
import com.example.globalminusone.theme.GmoColors
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons

/**
 * Unified overlay modal, sheet, and floating chrome surface tokens (Warm Matte Dark / Soft Light).
 * Exposes all canonical design-system fields alongside legacy compatibility aliases so existing
 * panels compile cleanly across incremental UI phases.
 */
@Immutable
internal data class PanelOverlayTokens(
    val sheetBg: Color,
    val surfaceCard: Color,
    val surfaceWell: Color,
    val surfaceControl: Color,
    val surfaceTrack: Color,
    val segActive: Color,
    val ctaPrimaryBg: Color,
    val ctaPrimaryFg: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val hairline: Color,
    val cardBorder: Color,
    val destructive: Color,
    val destructiveSoft: Color,
    val accent: Color,
    val accentSoft: Color,
    val accentRing: Color,
    val accentText: Color,
    val accentFg: Color,
    val isDark: Boolean,
    // Legacy copy-compatible aliases defaulted to the new elevation tokens.
    val elevatedSurface: Color = sheetBg,
    val cardBg: Color = surfaceCard,
    val chipBg: Color = surfaceControl,
    val inputBg: Color = surfaceWell,
    val border: Color = hairline,
    val divider: Color = hairline,
    val textDisabled: Color = textMuted,
    val handle: Color = surfaceTrack,
    val danger: Color = destructive
)

internal object PanelOverlayRadii {
    val Sheet = OverlayChromeRadiiDp.SHEET.dp
    val Card = OverlayChromeRadiiDp.CARD.dp
    val Well = OverlayChromeRadiiDp.WELL.dp
    val Control = OverlayChromeRadiiDp.CONTROL.dp
    val Chip = OverlayChromeRadiiDp.CHIP.dp
    val Pill = OverlayChromeRadiiDp.PILL.dp
    val Cta = OverlayChromeRadiiDp.CTA.dp
}

private fun OverlayChromeTokens.toComposeTokens(): PanelOverlayTokens = PanelOverlayTokens(
    sheetBg = Color(sheetBgArgb),
    surfaceCard = Color(surfaceCardArgb),
    surfaceWell = Color(surfaceWellArgb),
    surfaceControl = Color(surfaceControlArgb),
    surfaceTrack = Color(surfaceTrackArgb),
    segActive = Color(segActiveArgb),
    ctaPrimaryBg = Color(ctaPrimaryBgArgb),
    ctaPrimaryFg = Color(ctaPrimaryFgArgb),
    textPrimary = Color(textPrimaryArgb),
    textSecondary = Color(textSecondaryArgb),
    textMuted = Color(textMutedArgb),
    hairline = Color(hairlineArgb),
    cardBorder = Color(cardBorderArgb),
    destructive = Color(destructiveArgb),
    destructiveSoft = Color(destructiveSoftArgb),
    accent = Color(accent.accentArgb),
    accentSoft = Color(accent.softArgb),
    accentRing = Color(accent.ringArgb),
    accentText = Color(accent.textArgb),
    accentFg = Color(accent.fgArgb),
    isDark = isDark
)

internal fun GmoColors.toPanelOverlayTokens(): PanelOverlayTokens = PanelOverlayTokens(
    sheetBg = sheetBg,
    surfaceCard = surfaceCard,
    surfaceWell = surfaceWell,
    surfaceControl = surfaceControl,
    surfaceTrack = surfaceTrack,
    segActive = segActive,
    ctaPrimaryBg = ctaPrimaryBg,
    ctaPrimaryFg = ctaPrimaryFg,
    textPrimary = textPrimary,
    textSecondary = textSecondary,
    textMuted = textMuted,
    hairline = hairline,
    cardBorder = cardBorder,
    destructive = destructive,
    destructiveSoft = destructiveSoft,
    accent = accent,
    accentSoft = accentSoft,
    accentRing = accentRing,
    accentText = accentText,
    accentFg = accentFg,
    isDark = isDark
)

private val DarkOverlayTokensByPreset: Map<GmoAccentPreset, PanelOverlayTokens> =
    GmoAccentPreset.entries.associateWith {
        resolveOverlayChromeTokens(isDark = true, accentPreset = it).toComposeTokens()
    }

private val LightOverlayTokensByPreset: Map<GmoAccentPreset, PanelOverlayTokens> =
    GmoAccentPreset.entries.associateWith {
        resolveOverlayChromeTokens(isDark = false, accentPreset = it).toComposeTokens()
    }

/**
 * Reactive composable overlay chrome tokens backed by [GmoTheme.colors] (`LocalGmoColors`), so
 * switching the app-wide accent preset or dynamic color immediately repaints panel chrome surfaces.
 */
@Composable
@ReadOnlyComposable
internal fun currentPanelOverlayTokens(isDark: Boolean): PanelOverlayTokens {
    val live = GmoTheme.colors
    return if (live.isDark == isDark) {
        live.toPanelOverlayTokens()
    } else if (isDark) {
        DarkOverlayTokensByPreset.getValue(live.accentPreset)
    } else {
        LightOverlayTokensByPreset.getValue(live.accentPreset)
    }
}

@Composable
@ReadOnlyComposable
internal fun currentPanelOverlayTokens(palette: PanelPalette): PanelOverlayTokens =
    currentPanelOverlayTokens(isDark = palette.resolvedStyle.overlayTokens.isDark)

@Composable
internal fun PeekCanvasOverlayBar(
    label: String,
    accent: Color,
    tokens: PanelOverlayTokens,
    onRestore: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onRestore,
        modifier = modifier.padding(bottom = 14.dp),
        shape = RoundedCornerShape(999.dp),
        color = tokens.surfaceCard,
        border = BorderStroke(1.dp, tokens.accentRing),
        shadowElevation = 8.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Rounded.Visibility, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
            Text(label, color = tokens.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
