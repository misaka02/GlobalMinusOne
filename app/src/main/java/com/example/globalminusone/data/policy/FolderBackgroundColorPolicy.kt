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
 * Resolves the opaque RGB background color (`0xFFRRGGBB`) for an expanded container/folder popup
 * when the container defines a per-card `bgColorHex`, or `null` to fall back to the opaque panel
 * card background.
 */
fun resolveContainerPopupBackgroundHex(item: ComponentItem): Long? =
    item.bgColorHex?.let(::normalizeOpaqueRgbHex)
