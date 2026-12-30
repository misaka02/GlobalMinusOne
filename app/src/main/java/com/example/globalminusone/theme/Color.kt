package com.example.globalminusone.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.example.globalminusone.data.style.GmoAccentPreset
import com.example.globalminusone.data.style.OverlayChromeTokens
import com.example.globalminusone.data.style.resolveOverlayChromeTokens
import kotlin.math.pow

/**
 * Compose color tokens for GlobalMinusOne (Warm Matte Dark / Soft Fog Light).
 * Derived 1:1 from Layer 1 [OverlayChromeTokens] so every screen, sheet, dialog, and floating
 * workspace shares one single source of truth with zero duplicated hex literals.
 */
@Immutable
data class GmoColors(
    val isDark: Boolean,
    val accentPreset: GmoAccentPreset,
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
    val accentFg: Color
)

private fun OverlayChromeTokens.toGmoColors(): GmoColors = GmoColors(
    isDark = isDark,
    accentPreset = accentPreset,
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
    accentFg = Color(accent.fgArgb)
)

private val DarkGmoColorsByPreset: Map<GmoAccentPreset, GmoColors> =
    GmoAccentPreset.entries.associateWith { resolveOverlayChromeTokens(isDark = true, accentPreset = it).toGmoColors() }

private val LightGmoColorsByPreset: Map<GmoAccentPreset, GmoColors> =
    GmoAccentPreset.entries.associateWith { resolveOverlayChromeTokens(isDark = false, accentPreset = it).toGmoColors() }

fun resolveGmoColors(
    isDark: Boolean,
    accentPreset: GmoAccentPreset = GmoAccentPreset.DEFAULT
): GmoColors = if (isDark) {
    DarkGmoColorsByPreset.getValue(accentPreset)
} else {
    LightGmoColorsByPreset.getValue(accentPreset)
}

private const val WCAG_AA_TEXT_CONTRAST = 4.5f
private val DARK_CONTRAST_INK = Color(0xFF111318)

private fun linearizeSrgbChannel(channel: Float): Float {
    val c = channel.coerceIn(0f, 1f)
    return if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
}

private fun relativeLuminance(color: Color): Float =
    0.2126f * linearizeSrgbChannel(color.red) +
        0.7152f * linearizeSrgbChannel(color.green) +
        0.0722f * linearizeSrgbChannel(color.blue)

internal fun wcagContrastRatio(foreground: Color, background: Color): Float {
    val l1 = relativeLuminance(foreground)
    val l2 = relativeLuminance(background)
    val lighter = maxOf(l1, l2)
    val darker = minOf(l1, l2)
    return (lighter + 0.05f) / (darker + 0.05f)
}

private fun calibrateAccentTextContrast(
    candidate: Color,
    isDark: Boolean,
    surfaceCard: Color,
    surfaceWell: Color,
    fallbackText: Color
): Color {
    val minContrast = { c: Color -> minOf(wcagContrastRatio(c, surfaceCard), wcagContrastRatio(c, surfaceWell)) }
    if (minContrast(candidate) >= WCAG_AA_TEXT_CONTRAST) return candidate
    val target = if (isDark) Color.White else DARK_CONTRAST_INK
    var lo = 0f
    var hi = 1f
    var best: Color? = null
    repeat(10) {
        val mid = (lo + hi) * 0.5f
        val blended = lerp(candidate, target, mid)
        if (minContrast(blended) >= WCAG_AA_TEXT_CONTRAST) {
            best = blended
            hi = mid
        } else {
            lo = mid
        }
    }
    return best ?: if (minContrast(target) >= WCAG_AA_TEXT_CONTRAST) target else fallbackText
}

private fun calibrateAccentForegroundContrast(
    dynamicOnPrimary: Color,
    accentBg: Color
): Color {
    val opaqueCandidate = dynamicOnPrimary.copy(alpha = 1f)
    if (wcagContrastRatio(opaqueCandidate, accentBg) >= WCAG_AA_TEXT_CONTRAST) return opaqueCandidate
    val whiteRatio = wcagContrastRatio(Color.White, accentBg)
    val darkRatio = wcagContrastRatio(DARK_CONTRAST_INK, accentBg)
    return if (whiteRatio >= darkRatio) Color.White else DARK_CONTRAST_INK
}

/**
 * Harmonizes [GmoColors] accent tokens with Material You dynamic primary colors so `LocalGmoColors`
 * and `MaterialTheme.colorScheme` stay visually unified while guaranteeing WCAG AA (>= 4.5:1)
 * readability for `accentText` on card/well surfaces and `accentFg` on `accent`.
 */
fun harmonizeGmoColorsWithDynamicAccent(
    base: GmoColors,
    dynamicPrimary: Color,
    dynamicOnPrimary: Color
): GmoColors {
    val opaquePrimary = dynamicPrimary.copy(alpha = 1f)
    val safeAccentText = calibrateAccentTextContrast(
        candidate = opaquePrimary,
        isDark = base.isDark,
        surfaceCard = base.surfaceCard,
        surfaceWell = base.surfaceWell,
        fallbackText = base.textPrimary
    )
    val safeAccentFg = calibrateAccentForegroundContrast(dynamicOnPrimary, opaquePrimary)
    return base.copy(
        accent = opaquePrimary,
        accentSoft = opaquePrimary.copy(alpha = if (base.isDark) 0.22f else 0.14f),
        accentRing = opaquePrimary.copy(alpha = if (base.isDark) 0.48f else 0.36f),
        accentText = safeAccentText,
        accentFg = safeAccentFg
    )
}

val LocalGmoColors = staticCompositionLocalOf<GmoColors> {
    resolveGmoColors(isDark = true, accentPreset = GmoAccentPreset.DEFAULT)
}

object GmoTheme {
    val colors: GmoColors
        @Composable
        @ReadOnlyComposable
        get() = LocalGmoColors.current
}
