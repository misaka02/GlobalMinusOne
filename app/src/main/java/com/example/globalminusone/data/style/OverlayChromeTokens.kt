package com.example.globalminusone.data.style

import java.util.Locale

/**
 * Single muted accent preset choice applied app-wide across panels, sheets, dialogs, and settings.
 * Exact color values mirror `docs/mockups/gmo-design-tokens.json`.
 */
enum class GmoAccentPreset(
    val storageKey: String,
    val displayName: String
) {
    MIST_BLUE(storageKey = "mistBlue", displayName = "雾蓝"),
    SAGE(storageKey = "sage", displayName = "鼠尾草绿"),
    AMBER(storageKey = "amber", displayName = "琥珀暖金");

    companion object {
        val DEFAULT: GmoAccentPreset = MIST_BLUE

        fun fromStorageKey(raw: String?): GmoAccentPreset {
            val normalized = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return when (normalized) {
                "mistblue", "mist_blue", "mist-blue" -> MIST_BLUE
                "sage" -> SAGE
                "amber" -> AMBER
                else -> DEFAULT
            }
        }
    }
}

/** Pure ARGB accent token bundle for a single polarity (dark or light). */
data class GmoAccentTokens(
    val accentArgb: Long,
    val softArgb: Long,
    val ringArgb: Long,
    val textArgb: Long,
    val fgArgb: Long
)

/**
 * Pure ARGB/dp surface and accent tokens for GlobalMinusOne (Warm Matte Dark / Soft Fog Light).
 * Zero Android View / Compose dependencies so `data/`, `service/`, `theme/`, and `ui/` share one
 * authoritative source of truth without reverse edges.
 *
 * Legacy alias properties (`elevatedSurfaceArgb`, `cardBgArgb`, `chipBgArgb`, `inputBgArgb`,
 * `borderArgb`, `dividerArgb`, `textDisabledArgb`, `handleArgb`, `dangerArgb`) are preserved for
 * zero-breakage migration across Phases B–D.
 */
data class OverlayChromeTokens(
    val sheetBgArgb: Long,
    val surfaceCardArgb: Long,
    val surfaceWellArgb: Long,
    val surfaceControlArgb: Long,
    val surfaceTrackArgb: Long,
    val segActiveArgb: Long,
    val ctaPrimaryBgArgb: Long,
    val ctaPrimaryFgArgb: Long,
    val textPrimaryArgb: Long,
    val textSecondaryArgb: Long,
    val textMutedArgb: Long,
    val hairlineArgb: Long,
    val cardBorderArgb: Long,
    val destructiveArgb: Long,
    val destructiveSoftArgb: Long,
    val accent: GmoAccentTokens,
    val accentPreset: GmoAccentPreset,
    val isDark: Boolean
) {
    // Legacy compatibility aliases backed directly by the new elevation hierarchy.
    val elevatedSurfaceArgb: Long get() = sheetBgArgb
    val cardBgArgb: Long get() = surfaceCardArgb
    val chipBgArgb: Long get() = surfaceControlArgb
    val inputBgArgb: Long get() = surfaceWellArgb
    val borderArgb: Long get() = hairlineArgb
    val dividerArgb: Long get() = hairlineArgb
    val textDisabledArgb: Long get() = textMutedArgb
    val handleArgb: Long get() = surfaceTrackArgb
    val dangerArgb: Long get() = destructiveArgb
}

/** Canonical radii and control dimensions in dp (`docs/mockups/gmo-design-tokens.json`). */
object GmoMetricsDp {
    const val SHEET_RADIUS: Int = 26
    const val CARD_RADIUS: Int = 16
    const val WELL_RADIUS: Int = 11
    const val PILL_RADIUS: Int = 8
    const val CTA_RADIUS: Int = 13
    const val SHEET_HORIZONTAL_PADDING: Int = 14
    const val SECTION_GAP: Int = 12
    const val CARD_PADDING: Int = 12
    const val SLIDER_TRACK_HEIGHT: Int = 4
    const val SLIDER_THUMB_SIZE: Int = 16
    const val SWITCH_WIDTH: Int = 38
    const val SWITCH_HEIGHT: Int = 22
    const val EDIT_DOCK_HEIGHT: Int = 52
}

object OverlayChromeRadiiDp {
    const val SHEET: Int = GmoMetricsDp.SHEET_RADIUS
    const val CARD: Int = GmoMetricsDp.CARD_RADIUS
    const val WELL: Int = GmoMetricsDp.WELL_RADIUS
    const val CONTROL: Int = 12
    const val CHIP: Int = GmoMetricsDp.WELL_RADIUS
    const val PILL: Int = GmoMetricsDp.PILL_RADIUS
    const val CTA: Int = GmoMetricsDp.CTA_RADIUS
    const val FLOATING_WINDOW_CORNER: Int = 14
    const val FLOATING_WINDOW_BORDER: Int = 1
}

private val MistBlueDarkAccent = GmoAccentTokens(
    accentArgb = 0xFF6E9BE0L,
    softArgb = 0x296E9BE0L, // rgba(110,155,224,0.16)
    ringArgb = 0x706E9BE0L, // rgba(110,155,224,0.44)
    textArgb = 0xFF97B9EAL,
    fgArgb = 0xFFFFFFFFL
)

private val MistBlueLightAccent = GmoAccentTokens(
    accentArgb = 0xFF4E82D6L,
    softArgb = 0x1F4E82D6L, // rgba(78,130,214,0.12)
    ringArgb = 0x664E82D6L, // rgba(78,130,214,0.40)
    textArgb = 0xFF3B6CC0L,
    fgArgb = 0xFFFFFFFFL
)

private val SageDarkAccent = GmoAccentTokens(
    accentArgb = 0xFF5EAFA0L,
    softArgb = 0x295EAFA0L, // rgba(94,175,160,0.16)
    ringArgb = 0x705EAFA0L, // rgba(94,175,160,0.44)
    textArgb = 0xFF83C9BCL,
    fgArgb = 0xFF0C1F1CL
)

private val SageLightAccent = GmoAccentTokens(
    accentArgb = 0xFF3F9687L,
    softArgb = 0x1F3F9687L, // rgba(63,150,135,0.12)
    ringArgb = 0x663F9687L, // rgba(63,150,135,0.40)
    textArgb = 0xFF2F7A6DL,
    fgArgb = 0xFFFFFFFFL
)

private val AmberDarkAccent = GmoAccentTokens(
    accentArgb = 0xFFD9A05BL,
    softArgb = 0x29D9A05BL, // rgba(217,160,91,0.16)
    ringArgb = 0x70D9A05BL, // rgba(217,160,91,0.44)
    textArgb = 0xFFE5BA82L,
    fgArgb = 0xFF211507L
)

private val AmberLightAccent = GmoAccentTokens(
    accentArgb = 0xFFC7893DL,
    softArgb = 0x1FC7893DL, // rgba(199,137,61,0.12)
    ringArgb = 0x66C7893DL, // rgba(199,137,61,0.40)
    textArgb = 0xFFA66E29L,
    fgArgb = 0xFFFFFFFFL
)

fun resolveGmoAccentTokens(
    preset: GmoAccentPreset = GmoAccentPreset.DEFAULT,
    isDark: Boolean
): GmoAccentTokens = when (preset) {
    GmoAccentPreset.MIST_BLUE -> if (isDark) MistBlueDarkAccent else MistBlueLightAccent
    GmoAccentPreset.SAGE -> if (isDark) SageDarkAccent else SageLightAccent
    GmoAccentPreset.AMBER -> if (isDark) AmberDarkAccent else AmberLightAccent
}

private fun buildDarkOverlayChromeTokens(preset: GmoAccentPreset): OverlayChromeTokens = OverlayChromeTokens(
    sheetBgArgb = 0xFF18181BL,
    surfaceCardArgb = 0xFF26262AL,
    surfaceWellArgb = 0xFF1D1D20L,
    surfaceControlArgb = 0xFF313136L,
    surfaceTrackArgb = 0xFF3E3E44L,
    segActiveArgb = 0xFF42424AL,
    ctaPrimaryBgArgb = 0xFF313136L,
    ctaPrimaryFgArgb = 0xFFF2F2F5L,
    textPrimaryArgb = 0xFFEAEAEFL,
    textSecondaryArgb = 0xFFA2A2ABL,
    textMutedArgb = 0xFF76767FL,
    hairlineArgb = 0x0FFFFFFFL,        // rgba(255,255,255,0.06)
    cardBorderArgb = 0x00000000L,      // Dark mode: pure elevation, zero card rim
    destructiveArgb = 0xFFE06C65L,
    destructiveSoftArgb = 0x24E06C65L, // rgba(224,108,101,0.14)
    accent = resolveGmoAccentTokens(preset, isDark = true),
    accentPreset = preset,
    isDark = true
)

private fun buildLightOverlayChromeTokens(preset: GmoAccentPreset): OverlayChromeTokens = OverlayChromeTokens(
    sheetBgArgb = 0xFFF2F3F6L,
    surfaceCardArgb = 0xFFFFFFFFL,
    surfaceWellArgb = 0xFFECEEF2L,
    surfaceControlArgb = 0xFFE4E7EDL,
    surfaceTrackArgb = 0xFFD5DAE3L,
    segActiveArgb = 0xFFFFFFFFL,
    ctaPrimaryBgArgb = 0xFF23262EL,
    ctaPrimaryFgArgb = 0xFFFFFFFFL,
    textPrimaryArgb = 0xFF1D2026L,
    textSecondaryArgb = 0xFF5F6675L,
    textMutedArgb = 0xFF8A92A2L,
    hairlineArgb = 0x120F172AL,        // rgba(15,23,42,0.07)
    cardBorderArgb = 0x0A0F172AL,      // rgba(15,23,42,0.04) subtle 0.5dp light card rim
    destructiveArgb = 0xFFC84B44L,
    destructiveSoftArgb = 0x1AC84B44L, // rgba(200,75,68,0.10)
    accent = resolveGmoAccentTokens(preset, isDark = false),
    accentPreset = preset,
    isDark = false
)

private val DarkTokensByPreset: Map<GmoAccentPreset, OverlayChromeTokens> =
    GmoAccentPreset.entries.associateWith(::buildDarkOverlayChromeTokens)

private val LightTokensByPreset: Map<GmoAccentPreset, OverlayChromeTokens> =
    GmoAccentPreset.entries.associateWith(::buildLightOverlayChromeTokens)

val DarkOverlayChromeTokens: OverlayChromeTokens =
    DarkTokensByPreset.getValue(GmoAccentPreset.DEFAULT)

val LightOverlayChromeTokens: OverlayChromeTokens =
    LightTokensByPreset.getValue(GmoAccentPreset.DEFAULT)

fun resolveOverlayChromeTokens(
    isDark: Boolean,
    accentPreset: GmoAccentPreset = GmoAccentPreset.DEFAULT
): OverlayChromeTokens =
    if (isDark) DarkTokensByPreset.getValue(accentPreset) else LightTokensByPreset.getValue(accentPreset)
