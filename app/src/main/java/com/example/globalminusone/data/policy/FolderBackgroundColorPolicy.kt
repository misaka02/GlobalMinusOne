package com.example.globalminusone.data.policy

import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ThemeConfig

/**
 * Resolves the collapsed folder tile background color override, or `null` when neither the folder
 * item (`item.bgColorHex`) nor the global theme (`isCustomCardBgHex(theme.defaultCardBgColorHex)`)
 * customizes the card background color (in which case callers keep `palette.iconBackground`).
 */
fun resolveFolderTileBackground(
    item: ComponentItem,
    theme: ThemeConfig
): ResolvedCardSurfaceColor? {
    val hex = item.bgColorHex
        ?: theme.defaultCardBgColorHex.takeIf(::isCustomCardBgHex)
        ?: return null
    return ResolvedCardSurfaceColor(
        opaqueRgbHex = normalizeOpaqueRgbHex(hex),
        alphaPercent = resolveCardBackgroundAlphaPercent(item, theme)
    )
}

/**
 * Resolves the background color (`0xFFRRGGBB`) and alpha percentage (`0..100`) for an expanded
 * container/folder popup, honoring per-card overrides (`bgColorHex`, `bgAlphaPercent`) and
 * otherwise following global card theme settings (`defaultCardBgColorHex`, `cardBackground`,
 * `cardBgAlphaPercent`).
 */
fun resolveContainerPopupBackground(
    item: ComponentItem,
    theme: ThemeConfig
): ResolvedCardSurfaceColor = ResolvedCardSurfaceColor(
    opaqueRgbHex = normalizeOpaqueRgbHex(item.bgColorHex ?: theme.defaultCardBgColorHex),
    alphaPercent = resolveCardBackgroundAlphaPercent(item, theme)
)

/**
 * Resolves the opaque RGB background color (`0xFFRRGGBB`) for an expanded container/folder popup
 * when the container defines a per-card `bgColorHex`, or `null` to fall back to the panel card
 * background.
 */
fun resolveContainerPopupBackgroundHex(item: ComponentItem): Long? =
    item.bgColorHex?.let(::normalizeOpaqueRgbHex)

/**
 * Resolves the corner radius (dp) for collapsed folder tiles and expanded container popups,
 * honoring per-card `cornerRadiusDp` (`>= 0`) and otherwise following `theme.cardCornerRadiusDp`.
 */
fun resolveFolderCornerRadiusDp(
    item: ComponentItem,
    theme: ThemeConfig
): Int = (if (item.cornerRadiusDp >= 0) item.cornerRadiusDp else theme.cardCornerRadiusDp).coerceAtLeast(0)
