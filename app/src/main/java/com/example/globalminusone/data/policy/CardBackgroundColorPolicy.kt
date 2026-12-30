package com.example.globalminusone.data.policy

import com.example.globalminusone.core.color.isDarkSurfaceRgb
import com.example.globalminusone.core.color.isTextClashingSurface
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ThemeConfig

const val DEFAULT_RESTORED_CARD_BG_ALPHA_PERCENT = 92
const val SYSTEM_LIGHT_CARD_BG_HEX = 0xFFFFFFFFL
const val SYSTEM_DARK_CARD_BG_HEX = 0xFF1E222BL
const val PRESET_DARK_CARD_BG_HEX = 0xFF222630L
const val CARD_DARK_TEXT_HEX = 0xFF1F2329L
const val CARD_LIGHT_TEXT_HEX = 0xFFF5F7FAL
const val CARD_LIGHT_TITLE_HEX = 0xFFFFFFFFL

private val SYSTEM_DEFAULT_CARD_BG_RGBS = setOf(
    SYSTEM_LIGHT_CARD_BG_HEX and 0x00FFFFFFL,
    SYSTEM_DARK_CARD_BG_HEX and 0x00FFFFFFL,
    PRESET_DARK_CARD_BG_HEX and 0x00FFFFFFL
)

val CARD_BG_COLOR_PRESETS: List<Pair<String, Long>> = listOf(
    "纯白" to 0xFFFFFFFFL,
    "柔灰" to 0xFFF2F4F7L,
    "暖米" to 0xFFF7F3EAL,
    "冰蓝" to 0xFFE8F0FAL,
    "薄荷" to 0xFFEAF6EFL,
    "薰衣草" to 0xFFF2EEFAL,
    "浅樱" to 0xFFFCEEF2L,
    "石墨灰" to 0xFF1E222BL,
    "午夜蓝" to 0xFF162436L,
    "深林绿" to 0xFF182A24L,
    "暮紫" to 0xFF251E33L,
    "纯黑" to 0xFF000000L
)

fun normalizeOpaqueRgbHex(hex: Long): Long =
    com.example.globalminusone.core.color.normalizeOpaqueRgbHex(hex)

fun isDarkCardBgColor(hex: Long): Boolean = isDarkSurfaceRgb(hex)

fun isCustomCardBgHex(hex: Long): Boolean = (hex and 0x00FFFFFFL) !in SYSTEM_DEFAULT_CARD_BG_RGBS

fun parseCardBgHexInput(raw: String): Long? = parseRgbHexColor(raw)

fun isCardBgHexInputInvalid(raw: String, allowBlank: Boolean = false): Boolean =
    if (raw.isBlank()) !allowBlank else parseCardBgHexInput(raw) == null

fun formatCardBgHex(hex: Long): String = formatRgbHexColor(normalizeOpaqueRgbHex(hex))

fun contrastTextHexForCardBg(bgHex: Long): Long =
    if (isDarkCardBgColor(bgHex)) CARD_LIGHT_TEXT_HEX else CARD_DARK_TEXT_HEX

fun contrastTitleHexForCardBg(bgHex: Long): Long =
    if (isDarkCardBgColor(bgHex)) CARD_LIGHT_TITLE_HEX else CARD_DARK_TEXT_HEX

/**
 * Resolves the effective runtime [ThemeConfig] under system dark mode.
 * When [ThemeConfig.followSystemDark] is enabled:
 * - Standard system card defaults switch smoothly between light and dark.
 * - Any user-customized [ThemeConfig.defaultCardBgColorHex] is preserved instead of overwritten.
 */
fun resolveEffectiveThemeConfig(themeConfig: ThemeConfig, systemDark: Boolean): ThemeConfig {
    if (!themeConfig.followSystemDark) return themeConfig
    if (isCustomCardBgHex(themeConfig.defaultCardBgColorHex)) {
        return themeConfig.copy(isDarkMode = systemDark)
    }
    return themeConfig.copy(
        isDarkMode = systemDark,
        defaultCardBgColorHex = if (systemDark) SYSTEM_DARK_CARD_BG_HEX else SYSTEM_LIGHT_CARD_BG_HEX,
        defaultTextColorHex = if (systemDark) CARD_LIGHT_TEXT_HEX else CARD_DARK_TEXT_HEX,
        titleColorHex = if (systemDark) CARD_LIGHT_TITLE_HEX else CARD_DARK_TEXT_HEX
    )
}

/**
 * Applies a chosen global card background color, disabling [ThemeConfig.followSystemDark],
 * ensuring [ThemeConfig.cardBackground] is enabled, restoring visible opacity from 0%,
 * and adapting text/title contrast based on luminance.
 */
fun applyGlobalCardBgColor(current: ThemeConfig, hex: Long): ThemeConfig {
    val normalized = normalizeOpaqueRgbHex(hex)
    val dark = isDarkCardBgColor(normalized)
    val nextAlpha = if (!current.cardBackground || current.cardBgAlphaPercent <= 0) {
        DEFAULT_RESTORED_CARD_BG_ALPHA_PERCENT
    } else {
        current.cardBgAlphaPercent.coerceIn(1, 100)
    }
    return current.copy(
        isDarkMode = dark,
        followSystemDark = false,
        cardBackground = true,
        defaultCardBgColorHex = normalized,
        cardBgAlphaPercent = nextAlpha,
        defaultTextColorHex = contrastTextHexForCardBg(normalized),
        titleColorHex = contrastTitleHexForCardBg(normalized)
    )
}

/** Applies global card background opacity and automatically re-enables [ThemeConfig.cardBackground] when > 0%. */
fun applyGlobalCardBgAlpha(current: ThemeConfig, alphaPercent: Int): ThemeConfig {
    val clamped = alphaPercent.coerceIn(0, 100)
    return current.copy(
        cardBackground = if (clamped > 0) true else current.cardBackground,
        cardBgAlphaPercent = clamped
    )
}

/**
 * Resolves the effective background alpha percentage (0..100) for a rendered card/container.
 * Explicit per-card alpha always takes priority; an explicit per-card color remains visible
 * even when global card backgrounds are disabled or 0%.
 */
fun resolveCardBackgroundAlphaPercent(item: ComponentItem, theme: ThemeConfig): Int {
    if (item.bgAlphaPercent in 0..100) return item.bgAlphaPercent
    if (item.bgColorHex != null) {
        return if (theme.cardBackground && theme.cardBgAlphaPercent > 0) {
            theme.cardBgAlphaPercent.coerceIn(1, 100)
        } else {
            DEFAULT_RESTORED_CARD_BG_ALPHA_PERCENT
        }
    }
    return if (theme.cardBackground) theme.cardBgAlphaPercent.coerceIn(0, 100) else 0
}

/**
 * Resolves the updated per-card `bgAlphaPercent` when the user picks a per-card background color.
 * Keeps inherited (`-1`) when global cards are already visible, and restores to 92% when the card
 * would otherwise remain invisible (`0%` or global `cardBackground == false` / `cardBgAlphaPercent == 0`).
 */
fun resolvePerCardBgSelectionAlpha(
    selectedBgColor: Long?,
    currentItemBgAlphaPercent: Int,
    theme: ThemeConfig
): Int {
    if (selectedBgColor == null) return currentItemBgAlphaPercent
    if (currentItemBgAlphaPercent in 1..100) return currentItemBgAlphaPercent
    if (currentItemBgAlphaPercent == 0) return DEFAULT_RESTORED_CARD_BG_ALPHA_PERCENT
    val globalVisible = theme.cardBackground && theme.cardBgAlphaPercent > 0
    return if (globalVisible) currentItemBgAlphaPercent else DEFAULT_RESTORED_CARD_BG_ALPHA_PERCENT
}

/**
 * Resolved opaque RGB hex (`0xFFRRGGBB`) and alpha percentage (`0..100`) for a card/folder surface.
 */
data class ResolvedCardSurfaceColor(
    val opaqueRgbHex: Long,
    val alphaPercent: Int
)

/**
 * Resolves the effective text color for a card. When the effective card surface is opaque
 * (`bgAlpha >= 0.25f`) and the card does not override text color, automatically adapts inherited
 * text if it would clash with the card surface polarity (including global card background overrides).
 */
fun resolveCardTextHex(
    item: ComponentItem,
    theme: ThemeConfig,
    isDarkSurface: Boolean,
    bgAlpha: Float
): Long {
    item.textColorHex?.let { return it }
    val inherited = theme.defaultTextColorHex
    if (!bgAlpha.isFinite() || bgAlpha < 0.25f) return inherited
    val effectiveBgHex = item.bgColorHex ?: theme.defaultCardBgColorHex
    return if (isTextClashingSurface(inherited, isDarkSurface)) contrastTextHexForCardBg(effectiveBgHex) else inherited
}

/** Resolves the effective title color for a card, keeping high contrast on opaque card surfaces. */
fun resolveCardTitleHex(
    item: ComponentItem,
    theme: ThemeConfig,
    isDarkSurface: Boolean,
    bgAlpha: Float
): Long {
    item.textColorHex?.let { return it }
    val inherited = theme.titleColorHex ?: theme.defaultTextColorHex
    if (!bgAlpha.isFinite() || bgAlpha < 0.25f) return inherited
    val effectiveBgHex = item.bgColorHex ?: theme.defaultCardBgColorHex
    return if (isTextClashingSurface(inherited, isDarkSurface)) contrastTitleHexForCardBg(effectiveBgHex) else inherited
}
