package com.example.globalminusone.data.style

import com.example.globalminusone.core.color.LIGHT_TEXT_CLASH_LUMINANCE_THRESHOLD
import com.example.globalminusone.core.color.contrastForegroundArgb
import com.example.globalminusone.core.color.isDarkSurfaceRgb
import com.example.globalminusone.core.color.isTextClashingSurface
import com.example.globalminusone.core.color.normalizeOpaqueRgbHex
import com.example.globalminusone.core.color.perceivedLuminance
import com.example.globalminusone.core.color.withArgbAlpha
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.resolveSubPanelTheme
import com.example.globalminusone.data.policy.ResolvedCardSurfaceColor
import com.example.globalminusone.data.policy.contrastTextHexForCardBg
import com.example.globalminusone.data.policy.contrastTitleHexForCardBg
import com.example.globalminusone.data.policy.resolveCardBackgroundAlphaPercent
import com.example.globalminusone.data.policy.resolveCardTextHex
import com.example.globalminusone.data.policy.resolveCardTitleHex
import com.example.globalminusone.data.policy.resolveContainerPopupBackground
import com.example.globalminusone.data.policy.resolveEffectiveThemeConfig
import com.example.globalminusone.data.policy.resolveFolderCornerRadiusDp
import com.example.globalminusone.data.policy.resolveFolderTileBackground

/**
 * Pure ARGB/dp resolved panel style (Levels 1 & 2: Global ThemeConfig -> SubPanelConfig?).
 */
data class ResolvedPanelStyle(
    val effectiveTheme: ThemeConfig,
    val panelBgTopArgb: Long,
    val panelBgBottomArgb: Long,
    val panelAlpha: Float,
    val cardBackgroundArgb: Long,
    val cardBorderArgb: Long,
    val textPrimaryArgb: Long,
    val textSecondaryArgb: Long,
    val accentArgb: Long,
    val isDark: Boolean,
    val overlayTokens: OverlayChromeTokens,
    val onAccentArgb: Long = contrastForegroundArgb(accentArgb)
)

/**
 * Pure ARGB/dp resolved page style (Level 3: PageConfig?).
 * When [pageBgColorHex] is `null`, the page transparently inherits the panel backdrop.
 */
data class ResolvedPageStyle(
    val panelStyle: ResolvedPanelStyle,
    val pageBgColorHex: Long?,
    val effectiveBackdropRgbHex: Long,
    val effectiveBackdropIsDark: Boolean
)

/**
 * Pure ARGB/dp resolved container/folder style (Level 4: Container?, supporting arbitrary nesting).
 * Propagates opaque popup backdrop polarity to transparent nested containers and child cards.
 */
data class ResolvedContainerStyle(
    val pageStyle: ResolvedPageStyle,
    val popupSurface: ResolvedCardSurfaceColor,
    val popupBgArgb: Long,
    val popupAlpha: Float,
    val tileSurface: ResolvedCardSurfaceColor?,
    val cornerRadiusDp: Int,
    val isDarkSurface: Boolean,
    val providesOpaqueHostBackdrop: Boolean,
    val hostBackdropRgbHex: Long = popupSurface.opaqueRgbHex
)

/**
 * Pure ARGB/dp resolved card style (Level 5: ComponentItem).
 */
data class ResolvedCardStyle(
    val bgOpaqueRgbHex: Long,
    val bgAlphaPercent: Int,
    val bgAlpha: Float,
    val bgArgb: Long,
    val borderArgb: Long,
    val cornerRadiusDp: Int,
    val isDarkSurface: Boolean,
    val textPrimaryArgb: Long,
    val textSecondaryArgb: Long,
    val titleArgb: Long,
    val textPlaceholderArgb: Long,
    val iconBackgroundArgb: Long,
    val trackColorArgb: Long,
    val accentArgb: Long
)

/**
 * Five-level theme and style Single Source of Truth:
 * `Global ThemeConfig -> SubPanelConfig? -> PageConfig? -> Container*(nested)? -> ComponentItem`.
 *
 * Outputs pure ARGB `Long` colors and `dp Int` dimensions so `ui/panel`, `ui/settings`
 * previews, and `service/embedded` chrome share one deterministic resolution pipeline.
 */
object ThemeStyleResolver {
    const val TRANSPARENT_SURFACE_ALPHA_THRESHOLD: Float = 0.25f
    private const val LIGHT_CARD_BORDER_ARGB: Long = 0xFFE5E6EBL
    private const val SECONDARY_TEXT_ON_DARK_ARGB: Long = 0xFFD0D5DDL
    private const val SECONDARY_TEXT_ON_LIGHT_ARGB: Long = 0xFF4E5969L
    private const val LIGHT_ICON_BG_RGB: Long = 0xFFF2F3F5L
    private const val LIGHT_TRACK_RGB: Long = 0xFFE5E6EBL

    fun resolveEffectiveTheme(
        mainTheme: ThemeConfig,
        subPanel: SubPanelConfig? = null,
        systemDark: Boolean = mainTheme.isDarkMode,
        isLandscape: Boolean = false,
        isLargeScreen: Boolean = false
    ): ThemeConfig {
        val scoped = subPanel?.let { resolveSubPanelTheme(mainTheme, it, isLandscape, isLargeScreen) } ?: mainTheme
        return resolveEffectiveThemeConfig(scoped, systemDark)
    }

    fun resolvePanelStyle(
        mainTheme: ThemeConfig,
        subPanel: SubPanelConfig?,
        systemDark: Boolean,
        isLandscape: Boolean = false,
        isLargeScreen: Boolean = false
    ): ResolvedPanelStyle = resolvePanelStyle(
        effectiveTheme = resolveEffectiveTheme(mainTheme, subPanel, systemDark, isLandscape, isLargeScreen)
    )

    fun resolvePanelStyle(effectiveTheme: ThemeConfig): ResolvedPanelStyle {
        val accentArgb = normalizeOpaqueRgbHex(effectiveTheme.accentColorHex)
        val baseCardRgb = normalizeOpaqueRgbHex(effectiveTheme.defaultCardBgColorHex)
        val cardAlpha = if (effectiveTheme.cardBackground) {
            effectiveTheme.cardBgAlphaPercent.coerceIn(0, 100) / 100f
        } else {
            0f
        }
        val cardBackgroundArgb = withArgbAlpha(baseCardRgb, cardAlpha)

        val baseTextRgb = normalizeOpaqueRgbHex(effectiveTheme.defaultTextColorHex)
        val textAlpha = effectiveTheme.textAlphaPercent.coerceIn(10, 100) / 100f
        val textPrimaryArgb = withArgbAlpha(baseTextRgb, textAlpha)
        val textSecondaryArgb = withArgbAlpha(baseTextRgb, (textAlpha * 0.72f).coerceIn(0.1f, 1f))

        val basePanelBg = normalizeOpaqueRgbHex(effectiveTheme.panelBgColorHex)
        val panelAlpha = effectiveTheme.panelBgAlphaPercent.coerceIn(0, 100) / 100f
        val panelBgTopArgb = if (panelAlpha <= 0f) 0x00000000L else withArgbAlpha(basePanelBg, panelAlpha)
        val panelBgBottomArgb = if (panelAlpha <= 0f) {
            0x00000000L
        } else {
            withArgbAlpha(basePanelBg, (panelAlpha * 1.03f).coerceAtMost(1f))
        }

        val maskAlpha = effectiveTheme.maskAlphaPercent.coerceIn(0, 100) / 100f
        val baseMaskRgb = normalizeOpaqueRgbHex(effectiveTheme.maskColorHex)
        val isDark = resolvePanelDarkPolarity(
            effectiveTheme = effectiveTheme,
            panelAlpha = panelAlpha,
            basePanelBg = basePanelBg,
            cardAlpha = cardAlpha,
            baseCardRgb = baseCardRgb,
            maskAlpha = maskAlpha,
            baseMaskRgb = baseMaskRgb
        )
        val cardSurfaceIsDark = if (cardAlpha >= TRANSPARENT_SURFACE_ALPHA_THRESHOLD) {
            isDarkSurfaceRgb(baseCardRgb)
        } else {
            isDark
        }
        val cardBorderArgb = cardBorderArgbForSurface(cardSurfaceIsDark)

        return ResolvedPanelStyle(
            effectiveTheme = effectiveTheme,
            panelBgTopArgb = panelBgTopArgb,
            panelBgBottomArgb = panelBgBottomArgb,
            panelAlpha = panelAlpha,
            cardBackgroundArgb = cardBackgroundArgb,
            cardBorderArgb = cardBorderArgb,
            textPrimaryArgb = textPrimaryArgb,
            textSecondaryArgb = textSecondaryArgb,
            accentArgb = accentArgb,
            isDark = isDark,
            overlayTokens = resolveOverlayChromeTokens(isDark),
            onAccentArgb = contrastForegroundArgb(accentArgb)
        )
    }

    private fun resolvePanelDarkPolarity(
        effectiveTheme: ThemeConfig,
        panelAlpha: Float,
        basePanelBg: Long,
        cardAlpha: Float,
        baseCardRgb: Long,
        maskAlpha: Float,
        baseMaskRgb: Long
    ): Boolean = when {
        // Opaque/semi-opaque panel backdrop governs overlay chrome polarity (fixes dark panel + light cards).
        panelAlpha >= TRANSPARENT_SURFACE_ALPHA_THRESHOLD -> isDarkSurfaceRgb(basePanelBg)
        // Transparent panel with visible card surfaces: dark mode flag or dark card pigment drives chrome.
        cardAlpha >= TRANSPARENT_SURFACE_ALPHA_THRESHOLD ->
            effectiveTheme.isDarkMode || isDarkSurfaceRgb(baseCardRgb)
        // Both panel and card surfaces are transparent: honor isDarkMode or a sufficiently opaque dark scrim.
        else -> effectiveTheme.isDarkMode ||
            (maskAlpha >= TRANSPARENT_SURFACE_ALPHA_THRESHOLD && isDarkSurfaceRgb(baseMaskRgb))
    }

    private fun cardBorderArgbForSurface(isDarkSurface: Boolean): Long =
        if (isDarkSurface) withArgbAlpha(0xFFFFFFFFL, 0.14f) else LIGHT_CARD_BORDER_ARGB

    fun resolvePageStyle(
        panelStyle: ResolvedPanelStyle,
        page: PageConfig? = null
    ): ResolvedPageStyle {
        val theme = panelStyle.effectiveTheme
        val pageBgHex = page?.bgColorHex?.let(::normalizeOpaqueRgbHex)
        val panelProvidesBackdrop = panelStyle.panelAlpha >= TRANSPARENT_SURFACE_ALPHA_THRESHOLD
        val maskAlpha = theme.maskAlphaPercent.coerceIn(0, 100) / 100f
        val maskProvidesBackdrop = maskAlpha >= TRANSPARENT_SURFACE_ALPHA_THRESHOLD
        val effectiveBackdropIsDark = when {
            pageBgHex != null -> isDarkSurfaceRgb(pageBgHex)
            panelProvidesBackdrop -> isDarkSurfaceRgb(theme.panelBgColorHex)
            else -> theme.isDarkMode || (maskProvidesBackdrop && isDarkSurfaceRgb(theme.maskColorHex))
        }
        val effectiveBackdropRgb = when {
            pageBgHex != null -> pageBgHex
            panelProvidesBackdrop -> normalizeOpaqueRgbHex(theme.panelBgColorHex)
            maskProvidesBackdrop -> normalizeOpaqueRgbHex(theme.maskColorHex)
            effectiveBackdropIsDark -> 0xFF000000L
            else -> 0xFFFFFFFFL
        }
        return ResolvedPageStyle(
            panelStyle = panelStyle,
            pageBgColorHex = pageBgHex,
            effectiveBackdropRgbHex = effectiveBackdropRgb,
            effectiveBackdropIsDark = effectiveBackdropIsDark
        )
    }

    fun resolveContainerStyle(
        container: ComponentItem,
        pageStyle: ResolvedPageStyle,
        parentContainerStyle: ResolvedContainerStyle? = null
    ): ResolvedContainerStyle {
        val theme = pageStyle.panelStyle.effectiveTheme
        val popupSurface = resolveContainerPopupBackground(container, theme)
        val clampedAlphaPercent = popupSurface.alphaPercent.coerceIn(0, 100)
        val popupAlpha = clampedAlphaPercent / 100f
        val ownOpaqueHost = popupAlpha >= TRANSPARENT_SURFACE_ALPHA_THRESHOLD
        val inheritedOpaqueHost = parentContainerStyle?.takeIf { it.providesOpaqueHostBackdrop }
        val providesOpaqueHost = ownOpaqueHost || inheritedOpaqueHost != null
        val hostBackdropRgb = when {
            ownOpaqueHost -> popupSurface.opaqueRgbHex
            inheritedOpaqueHost != null -> inheritedOpaqueHost.hostBackdropRgbHex
            else -> pageStyle.effectiveBackdropRgbHex
        }
        val isDark = when {
            ownOpaqueHost -> isDarkSurfaceRgb(popupSurface.opaqueRgbHex)
            inheritedOpaqueHost != null -> inheritedOpaqueHost.isDarkSurface
            else -> pageStyle.effectiveBackdropIsDark
        }
        val normalizedPopupSurface = popupSurface.copy(alphaPercent = clampedAlphaPercent)
        return ResolvedContainerStyle(
            pageStyle = pageStyle,
            popupSurface = normalizedPopupSurface,
            popupBgArgb = withArgbAlpha(normalizedPopupSurface.opaqueRgbHex, popupAlpha),
            popupAlpha = popupAlpha,
            tileSurface = resolveFolderTileBackground(container, theme),
            cornerRadiusDp = resolveFolderCornerRadiusDp(container, theme),
            isDarkSurface = isDark,
            providesOpaqueHostBackdrop = providesOpaqueHost,
            hostBackdropRgbHex = hostBackdropRgb
        )
    }

    private data class CardBackdropContext(
        val bgOpaqueRgbHex: Long,
        val bgAlphaPercent: Int,
        val bgAlpha: Float,
        val isDarkSurface: Boolean,
        val hasExplicitHostBackdrop: Boolean,
        val hostBackdropRgb: Long
    )

    private fun resolveCardBackdropContext(
        item: ComponentItem,
        pageStyle: ResolvedPageStyle,
        containerStyle: ResolvedContainerStyle?
    ): CardBackdropContext {
        val theme = pageStyle.panelStyle.effectiveTheme
        val rawBgHex = normalizeOpaqueRgbHex(item.bgColorHex ?: theme.defaultCardBgColorHex)
        val bgAlphaPct = resolveCardBackgroundAlphaPercent(item, theme).coerceIn(0, 100)
        val bgAlpha = bgAlphaPct / 100f
        val containerHost = containerStyle?.takeIf { it.providesOpaqueHostBackdrop }
        val hostBackdropRgb = containerHost?.hostBackdropRgbHex
            ?: pageStyle.pageBgColorHex
            ?: pageStyle.effectiveBackdropRgbHex
        val isDarkSurface = if (bgAlpha < TRANSPARENT_SURFACE_ALPHA_THRESHOLD) {
            containerHost?.isDarkSurface ?: pageStyle.effectiveBackdropIsDark
        } else {
            isDarkSurfaceRgb(rawBgHex)
        }
        return CardBackdropContext(
            bgOpaqueRgbHex = rawBgHex,
            bgAlphaPercent = bgAlphaPct,
            bgAlpha = bgAlpha,
            isDarkSurface = isDarkSurface,
            hasExplicitHostBackdrop = containerHost != null || pageStyle.pageBgColorHex != null,
            hostBackdropRgb = hostBackdropRgb
        )
    }

    fun resolveCardStyle(
        item: ComponentItem,
        pageStyle: ResolvedPageStyle,
        containerStyle: ResolvedContainerStyle? = null
    ): ResolvedCardStyle {
        val theme = pageStyle.panelStyle.effectiveTheme
        val ctx = resolveCardBackdropContext(item, pageStyle, containerStyle)

        val rawTextHex = resolveEffectiveCardTextHex(
            item = item,
            theme = theme,
            isDarkSurface = ctx.isDarkSurface,
            bgAlpha = ctx.bgAlpha,
            hasExplicitHostBackdrop = ctx.hasExplicitHostBackdrop,
            hostBackdropRgb = ctx.hostBackdropRgb
        )
        val rawTitleHex = resolveEffectiveCardTitleHex(
            item = item,
            theme = theme,
            isDarkSurface = ctx.isDarkSurface,
            bgAlpha = ctx.bgAlpha,
            hasExplicitHostBackdrop = ctx.hasExplicitHostBackdrop,
            hostBackdropRgb = ctx.hostBackdropRgb
        )

        val textAlpha = (if (item.textAlphaPercent in 10..100) item.textAlphaPercent else theme.textAlphaPercent)
            .coerceIn(10, 100) / 100f
        val titleAlpha = (if (item.textAlphaPercent in 10..100) item.textAlphaPercent else theme.titleAlphaPercent)
            .coerceIn(10, 100) / 100f

        val baseTextRgb = normalizeOpaqueRgbHex(rawTextHex)
        val baseTitleRgb = normalizeOpaqueRgbHex(rawTitleHex)
        val secondaryBase = when {
            item.textColorHex != null -> baseTextRgb
            perceivedLuminance(baseTextRgb) > LIGHT_TEXT_CLASH_LUMINANCE_THRESHOLD -> SECONDARY_TEXT_ON_DARK_ARGB
            else -> SECONDARY_TEXT_ON_LIGHT_ARGB
        }

        val iconBackgroundArgb = if (ctx.isDarkSurface) {
            withArgbAlpha(0xFFFFFFFFL, 0.14f)
        } else {
            withArgbAlpha(LIGHT_ICON_BG_RGB, ctx.bgAlpha.coerceAtLeast(0.55f))
        }
        val trackColorArgb = if (ctx.isDarkSurface) {
            withArgbAlpha(0xFFFFFFFFL, 0.20f)
        } else {
            withArgbAlpha(LIGHT_TRACK_RGB, ctx.bgAlpha.coerceAtLeast(0.60f))
        }
        val cornerDp = (if (item.cornerRadiusDp >= 0) item.cornerRadiusDp else theme.cardCornerRadiusDp)
            .coerceAtLeast(0)

        return ResolvedCardStyle(
            bgOpaqueRgbHex = ctx.bgOpaqueRgbHex,
            bgAlphaPercent = ctx.bgAlphaPercent,
            bgAlpha = ctx.bgAlpha,
            bgArgb = withArgbAlpha(ctx.bgOpaqueRgbHex, ctx.bgAlpha),
            borderArgb = cardBorderArgbForSurface(ctx.isDarkSurface),
            cornerRadiusDp = cornerDp,
            isDarkSurface = ctx.isDarkSurface,
            textPrimaryArgb = withArgbAlpha(baseTextRgb, textAlpha),
            textSecondaryArgb = withArgbAlpha(secondaryBase, (textAlpha * 0.82f).coerceIn(0.1f, 1f)),
            titleArgb = withArgbAlpha(baseTitleRgb, titleAlpha),
            textPlaceholderArgb = withArgbAlpha(secondaryBase, (textAlpha * 0.60f).coerceIn(0.1f, 1f)),
            iconBackgroundArgb = iconBackgroundArgb,
            trackColorArgb = trackColorArgb,
            accentArgb = normalizeOpaqueRgbHex(theme.accentColorHex)
        )
    }

    private fun resolveEffectiveCardTextHex(
        item: ComponentItem,
        theme: ThemeConfig,
        isDarkSurface: Boolean,
        bgAlpha: Float,
        hasExplicitHostBackdrop: Boolean,
        hostBackdropRgb: Long
    ): Long {
        item.textColorHex?.let { return normalizeOpaqueRgbHex(it) }
        if (bgAlpha < TRANSPARENT_SURFACE_ALPHA_THRESHOLD && hasExplicitHostBackdrop) {
            val inherited = normalizeOpaqueRgbHex(theme.defaultTextColorHex)
            return if (isTextClashingSurface(inherited, isDarkSurface)) {
                contrastTextHexForCardBg(hostBackdropRgb)
            } else {
                inherited
            }
        }
        return normalizeOpaqueRgbHex(resolveCardTextHex(item, theme, isDarkSurface, bgAlpha))
    }

    private fun resolveEffectiveCardTitleHex(
        item: ComponentItem,
        theme: ThemeConfig,
        isDarkSurface: Boolean,
        bgAlpha: Float,
        hasExplicitHostBackdrop: Boolean,
        hostBackdropRgb: Long
    ): Long {
        item.textColorHex?.let { return normalizeOpaqueRgbHex(it) }
        if (bgAlpha < TRANSPARENT_SURFACE_ALPHA_THRESHOLD && hasExplicitHostBackdrop) {
            val inherited = normalizeOpaqueRgbHex(theme.titleColorHex ?: theme.defaultTextColorHex)
            return if (isTextClashingSurface(inherited, isDarkSurface)) {
                contrastTitleHexForCardBg(hostBackdropRgb)
            } else {
                inherited
            }
        }
        return normalizeOpaqueRgbHex(resolveCardTitleHex(item, theme, isDarkSurface, bgAlpha))
    }
}
