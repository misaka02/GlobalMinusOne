package com.example.globalminusone.ui.panel

import androidx.compose.ui.graphics.Color
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.operations.RepositoryStateOperations
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.resolveSubPanelTheme
import com.example.globalminusone.data.policy.CARD_BG_COLOR_PRESETS
import com.example.globalminusone.data.policy.CARD_DARK_TEXT_HEX
import com.example.globalminusone.data.policy.CARD_LIGHT_TEXT_HEX
import com.example.globalminusone.data.policy.CARD_LIGHT_TITLE_HEX
import com.example.globalminusone.data.policy.DEFAULT_RESTORED_CARD_BG_ALPHA_PERCENT
import com.example.globalminusone.data.policy.PRESET_DARK_CARD_BG_HEX
import com.example.globalminusone.data.policy.ResolvedCardSurfaceColor
import com.example.globalminusone.data.policy.SYSTEM_DARK_CARD_BG_HEX
import com.example.globalminusone.data.policy.SYSTEM_LIGHT_CARD_BG_HEX
import com.example.globalminusone.data.policy.applyGlobalCardBgAlpha
import com.example.globalminusone.data.policy.applyGlobalCardBgColor
import com.example.globalminusone.data.policy.contrastTextHexForCardBg
import com.example.globalminusone.data.policy.contrastTitleHexForCardBg
import com.example.globalminusone.data.policy.formatCardBgHex
import com.example.globalminusone.data.policy.isCardBgHexInputInvalid
import com.example.globalminusone.data.policy.isDarkCardBgColor
import com.example.globalminusone.data.policy.parseCardBgHexInput
import com.example.globalminusone.data.policy.resolveCardBackgroundAlphaPercent
import com.example.globalminusone.data.policy.resolveContainerPopupBackground
import com.example.globalminusone.data.policy.resolveContainerPopupBackgroundHex
import com.example.globalminusone.data.policy.resolveEffectiveThemeConfig
import com.example.globalminusone.data.policy.resolveFolderCornerRadiusDp
import com.example.globalminusone.data.policy.resolveFolderTileBackground
import com.example.globalminusone.data.policy.resolvePerCardBgSelectionAlpha
import com.example.globalminusone.ui.panel.cards.resolveCardPalette
import com.example.globalminusone.ui.panel.editor.ComponentEditDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CardBackgroundColorRegressionTest {

    @Test
    fun globalCardColorPick_recoversFromDisabledCardBackgroundAndZeroAlpha() {
        val disabled = ThemeConfig(
            followSystemDark = true,
            cardBackground = false,
            cardBgAlphaPercent = 100,
            defaultCardBgColorHex = 0xFFFFFFFFL
        )
        val pickedDark = applyGlobalCardBgColor(disabled, 0xFF162436L)
        assertTrue(pickedDark.cardBackground)
        assertFalse(pickedDark.followSystemDark)
        assertTrue(pickedDark.isDarkMode)
        assertEquals(0xFF162436L, pickedDark.defaultCardBgColorHex)
        assertEquals(DEFAULT_RESTORED_CARD_BG_ALPHA_PERCENT, pickedDark.cardBgAlphaPercent)
        assertEquals(CARD_LIGHT_TEXT_HEX, pickedDark.defaultTextColorHex)
        assertEquals(CARD_LIGHT_TITLE_HEX, pickedDark.titleColorHex)

        val zeroAlpha = ThemeConfig(
            followSystemDark = true,
            cardBackground = true,
            cardBgAlphaPercent = 0
        )
        val pickedLight = applyGlobalCardBgColor(zeroAlpha, 0xFFE8F0FAL)
        assertTrue(pickedLight.cardBackground)
        assertFalse(pickedLight.followSystemDark)
        assertFalse(pickedLight.isDarkMode)
        assertEquals(0xFFE8F0FAL, pickedLight.defaultCardBgColorHex)
        assertEquals(DEFAULT_RESTORED_CARD_BG_ALPHA_PERCENT, pickedLight.cardBgAlphaPercent)
        assertEquals(CARD_DARK_TEXT_HEX, pickedLight.defaultTextColorHex)
        assertEquals(CARD_DARK_TEXT_HEX, pickedLight.titleColorHex)

        val visibleTheme = ThemeConfig(cardBackground = true, cardBgAlphaPercent = 78)
        assertEquals(78, applyGlobalCardBgColor(visibleTheme, 0xFFF7F3EAL).cardBgAlphaPercent)
    }

    @Test
    fun globalAlphaAndLightDarkPresets_reenableDisabledCardBackgroundWhenVisible() {
        val disabled = ThemeConfig(cardBackground = false, cardBgAlphaPercent = 0)
        val raised = applyGlobalCardBgAlpha(disabled, 65)
        assertTrue(raised.cardBackground)
        assertEquals(65, raised.cardBgAlphaPercent)

        val preset = RepositoryStateOperations.lightDarkPresetTheme(
            current = disabled,
            darkMode = false,
            cardAlpha = 100,
            panelAlpha = 0
        )
        assertTrue(preset.cardBackground)
        assertEquals(100, preset.cardBgAlphaPercent)
    }

    @Test
    fun perCardBackgroundColor_recoversVisibilityAndRespectsExplicitTransparency() {
        val card = ComponentItem(type = ComponentType.NOTE_CARD)
        val disabledGlobal = ThemeConfig(cardBackground = false, cardBgAlphaPercent = 100)
        val zeroGlobal = ThemeConfig(cardBackground = true, cardBgAlphaPercent = 0)
        val visibleGlobal = ThemeConfig(cardBackground = true, cardBgAlphaPercent = 80)

        // Uncustomized card stays transparent when global cardBackground is false.
        assertEquals(0, resolveCardBackgroundAlphaPercent(card, disabledGlobal))
        assertEquals(0, resolveCardBackgroundAlphaPercent(card, zeroGlobal))

        // Picking a per-card color recovers alpha to 92% when global or item alpha is 0.
        assertEquals(
            DEFAULT_RESTORED_CARD_BG_ALPHA_PERCENT,
            resolvePerCardBgSelectionAlpha(0xFF162436L, -1, disabledGlobal)
        )
        assertEquals(
            DEFAULT_RESTORED_CARD_BG_ALPHA_PERCENT,
            resolvePerCardBgSelectionAlpha(0xFF162436L, -1, zeroGlobal)
        )
        assertEquals(
            DEFAULT_RESTORED_CARD_BG_ALPHA_PERCENT,
            resolvePerCardBgSelectionAlpha(0xFF162436L, 0, visibleGlobal)
        )
        assertEquals(-1, resolvePerCardBgSelectionAlpha(0xFF162436L, -1, visibleGlobal))
        assertEquals(-1, resolvePerCardBgSelectionAlpha(null, -1, disabledGlobal))

        // Even with bgAlphaPercent == -1, an explicit per-card bgColorHex remains visible.
        val coloredCard = card.copy(bgColorHex = 0xFF162436L, bgAlphaPercent = -1)
        assertEquals(
            DEFAULT_RESTORED_CARD_BG_ALPHA_PERCENT,
            resolveCardBackgroundAlphaPercent(coloredCard, disabledGlobal)
        )
        assertEquals(80, resolveCardBackgroundAlphaPercent(coloredCard, visibleGlobal))

        // Explicit 0% on the card itself stays transparent.
        assertEquals(0, resolveCardBackgroundAlphaPercent(coloredCard.copy(bgAlphaPercent = 0), visibleGlobal))
    }

    @Test
    fun followSystemDark_preservesCustomCardColorAndSwitchesSystemDefaults() {
        val defaultFollow = ThemeConfig(
            followSystemDark = true,
            isDarkMode = false,
            defaultCardBgColorHex = SYSTEM_LIGHT_CARD_BG_HEX
        )
        val darkResolved = resolveEffectiveThemeConfig(defaultFollow, systemDark = true)
        assertTrue(darkResolved.isDarkMode)
        assertEquals(SYSTEM_DARK_CARD_BG_HEX, darkResolved.defaultCardBgColorHex)
        assertEquals(CARD_LIGHT_TEXT_HEX, darkResolved.defaultTextColorHex)

        val lightResolved = resolveEffectiveThemeConfig(defaultFollow, systemDark = false)
        assertFalse(lightResolved.isDarkMode)
        assertEquals(SYSTEM_LIGHT_CARD_BG_HEX, lightResolved.defaultCardBgColorHex)
        assertEquals(CARD_DARK_TEXT_HEX, lightResolved.defaultTextColorHex)

        val customFollow = ThemeConfig(
            followSystemDark = true,
            isDarkMode = false,
            defaultCardBgColorHex = 0xFFE8F0FAL,
            defaultTextColorHex = CARD_DARK_TEXT_HEX,
            titleColorHex = CARD_DARK_TEXT_HEX
        )
        val customInSystemDark = resolveEffectiveThemeConfig(customFollow, systemDark = true)
        assertEquals(0xFFE8F0FAL, customInSystemDark.defaultCardBgColorHex)
        assertEquals(CARD_DARK_TEXT_HEX, customInSystemDark.defaultTextColorHex)
        assertEquals(CARD_DARK_TEXT_HEX, customInSystemDark.titleColorHex)

        val fixedTheme = ThemeConfig(
            followSystemDark = false,
            isDarkMode = false,
            defaultCardBgColorHex = SYSTEM_LIGHT_CARD_BG_HEX
        )
        assertEquals(fixedTheme, resolveEffectiveThemeConfig(fixedTheme, systemDark = true))
    }

    @Test
    fun subPanelTheme_preservesCustomMainCardColorWhenDarkModeMatches() {
        val main = ThemeConfig(
            isDarkMode = false,
            followSystemDark = true,
            defaultCardBgColorHex = 0xFFE8F0FAL
        )
        val sub = SubPanelConfig(
            id = "sp-light",
            inheritAppearance = false,
            isDarkMode = false,
            panelBgColorHex = 0xFFF2F3F5L,
            panelBgAlphaPercent = 85
        )
        val resolved = resolveSubPanelTheme(main, sub)
        assertEquals(0xFFE8F0FAL, resolved.defaultCardBgColorHex)
    }

    @Test
    fun customHexParsingValidationAndLuminanceContrastAdaptation() {
        assertEquals(0xFF1E3A5FL, parseCardBgHexInput("#1E3A5F"))
        assertEquals(0xFF1E3A5FL, parseCardBgHexInput("1e3a5f"))
        assertEquals(0xFF000000L, parseCardBgHexInput(" #000000 "))
        assertEquals("#1E3A5F", formatCardBgHex(0x001E3A5FL))

        assertNull(parseCardBgHexInput(""))
        assertNull(parseCardBgHexInput("#123"))
        assertNull(parseCardBgHexInput("#12345"))
        assertNull(parseCardBgHexInput("#12345678"))
        assertNull(parseCardBgHexInput("#GGGGGG"))

        assertTrue(isCardBgHexInputInvalid("", allowBlank = false))
        assertFalse(isCardBgHexInputInvalid("", allowBlank = true))
        assertTrue(isCardBgHexInputInvalid("#12Z456", allowBlank = true))
        assertFalse(isCardBgHexInputInvalid("#1E3A5F", allowBlank = false))

        // True luminance check (not broken 24-bit red-channel threshold).
        assertFalse(isDarkCardBgColor(0xFF00FF00L))
        assertFalse(isDarkCardBgColor(0xFF70F0E0L))
        assertEquals(CARD_DARK_TEXT_HEX, contrastTextHexForCardBg(0xFF70F0E0L))
        assertTrue(isDarkCardBgColor(0xFF880000L))
        assertTrue(isDarkCardBgColor(0xFF162436L))
        assertEquals(CARD_LIGHT_TEXT_HEX, contrastTextHexForCardBg(0xFF880000L))
        assertEquals(CARD_LIGHT_TITLE_HEX, contrastTitleHexForCardBg(0xFF880000L))
        assertTrue(CARD_BG_COLOR_PRESETS.size >= 10)
    }

    @Test
    fun resolveCardPalette_adaptsClashingInheritedTextForPerCardCustomColor() {
        val lightTheme = ThemeConfig(
            isDarkMode = false,
            defaultCardBgColorHex = 0xFFFFFFFFL,
            defaultTextColorHex = CARD_DARK_TEXT_HEX,
            titleColorHex = CARD_DARK_TEXT_HEX
        )
        val darkCard = ComponentItem(
            type = ComponentType.NOTE_CARD,
            bgColorHex = 0xFF162436L,
            textColorHex = null
        )
        val palette = resolveCardPalette(darkCard, lightTheme)
        assertEquals(Color(CARD_LIGHT_TEXT_HEX).red, palette.textPrimary.red, 0.01f)
        assertEquals(Color(CARD_LIGHT_TITLE_HEX).red, palette.titleColor.red, 0.01f)

        // ComponentEditDraft applies & reverts bgColorHex + restored bgAlphaPercent cleanly.
        val original = ComponentItem(type = ComponentType.NOTE_CARD, bgColorHex = null, bgAlphaPercent = -1)
        val draft = ComponentEditDraft(original)
        draft.selectedBgColor = 0xFF162436L
        draft.bgAlphaPercent = DEFAULT_RESTORED_CARD_BG_ALPHA_PERCENT
        val applied = draft.applyTo(original)
        assertEquals(0xFF162436L, applied.bgColorHex)
        assertEquals(DEFAULT_RESTORED_CARD_BG_ALPHA_PERCENT, applied.bgAlphaPercent)
        assertEquals(original, draft.revertOn(applied))
    }

    @Test
    fun folderBackgroundPolicy_appliesGlobalCustomColorPerCardOverrideAndDefaultFallback() {
        val folder = ComponentItem(type = ComponentType.FOLDER, bgColorHex = null, bgAlphaPercent = -1)

        // 1. No per-card color + custom global defaultCardBgColorHex -> collapsed uses global color & resolved alpha.
        val customGlobalTheme = ThemeConfig(
            cardBackground = true,
            cardBgAlphaPercent = 76,
            defaultCardBgColorHex = 0x00E8F0FAL
        )
        assertEquals(
            ResolvedCardSurfaceColor(opaqueRgbHex = 0xFFE8F0FAL, alphaPercent = 76),
            resolveFolderTileBackground(folder, customGlobalTheme)
        )
        assertEquals(
            ResolvedCardSurfaceColor(opaqueRgbHex = 0xFFE8F0FAL, alphaPercent = 45),
            resolveFolderTileBackground(folder.copy(bgAlphaPercent = 45), customGlobalTheme)
        )
        assertEquals(
            ResolvedCardSurfaceColor(opaqueRgbHex = 0xFFE8F0FAL, alphaPercent = 0),
            resolveFolderTileBackground(folder, customGlobalTheme.copy(cardBackground = false))
        )
        assertNull(resolveContainerPopupBackgroundHex(folder))

        // 2. Per-card bgColorHex -> both collapsed tile and expanded popup prefer per-card color.
        val customFolder = folder.copy(bgColorHex = 0x00162436L, bgAlphaPercent = -1)
        assertEquals(
            ResolvedCardSurfaceColor(opaqueRgbHex = 0xFF162436L, alphaPercent = 76),
            resolveFolderTileBackground(customFolder, customGlobalTheme)
        )
        assertEquals(
            ResolvedCardSurfaceColor(opaqueRgbHex = 0xFF162436L, alphaPercent = DEFAULT_RESTORED_CARD_BG_ALPHA_PERCENT),
            resolveFolderTileBackground(customFolder, customGlobalTheme.copy(cardBackground = false))
        )
        assertEquals(0xFF162436L, resolveContainerPopupBackgroundHex(customFolder))

        // 3. Neither per-card nor custom global color -> collapsed falls back to default iconBackground (null),
        //    while expanded popup still resolves global color + alpha.
        assertNull(resolveFolderTileBackground(folder, ThemeConfig(defaultCardBgColorHex = SYSTEM_LIGHT_CARD_BG_HEX)))
        assertNull(resolveFolderTileBackground(folder, ThemeConfig(isDarkMode = true, defaultCardBgColorHex = SYSTEM_DARK_CARD_BG_HEX)))
        assertNull(resolveFolderTileBackground(folder, ThemeConfig(isDarkMode = true, defaultCardBgColorHex = PRESET_DARK_CARD_BG_HEX)))
        assertNull(resolveContainerPopupBackgroundHex(folder))
    }

    @Test
    fun folderPopupAndCornerPolicy_supportsFollowGlobalAndPerCardOverrides() {
        val globalTheme = ThemeConfig(
            cardBackground = true,
            cardBgAlphaPercent = 65,
            defaultCardBgColorHex = SYSTEM_LIGHT_CARD_BG_HEX,
            cardCornerRadiusDp = 12
        )
        val followGlobalFolder = ComponentItem(
            type = ComponentType.FOLDER,
            bgColorHex = null,
            bgAlphaPercent = -1,
            cornerRadiusDp = -1
        )

        // Follow global: popup uses global color + global alpha, corner follows global cardCornerRadiusDp.
        assertEquals(
            ResolvedCardSurfaceColor(opaqueRgbHex = SYSTEM_LIGHT_CARD_BG_HEX, alphaPercent = 65),
            resolveContainerPopupBackground(followGlobalFolder, globalTheme)
        )
        assertEquals(65, resolveCardBackgroundAlphaPercent(followGlobalFolder, globalTheme))
        assertEquals(12, resolveFolderCornerRadiusDp(followGlobalFolder, globalTheme))

        // Global cardBackground disabled -> follow-global popup and tile alpha both resolve to 0%.
        val transparentGlobal = globalTheme.copy(cardBackground = false)
        assertEquals(
            ResolvedCardSurfaceColor(opaqueRgbHex = SYSTEM_LIGHT_CARD_BG_HEX, alphaPercent = 0),
            resolveContainerPopupBackground(followGlobalFolder, transparentGlobal)
        )
        assertEquals(0, resolveCardBackgroundAlphaPercent(followGlobalFolder, transparentGlobal))

        // Independent per-card overrides: alpha, color, and corner radius each override global independently.
        val independentAlphaOnly = followGlobalFolder.copy(bgAlphaPercent = 30)
        assertEquals(
            ResolvedCardSurfaceColor(opaqueRgbHex = SYSTEM_LIGHT_CARD_BG_HEX, alphaPercent = 30),
            resolveContainerPopupBackground(independentAlphaOnly, globalTheme)
        )
        assertEquals(30, resolveCardBackgroundAlphaPercent(independentAlphaOnly, globalTheme))

        val independentAll = followGlobalFolder.copy(
            bgColorHex = 0x00162436L,
            bgAlphaPercent = 82,
            cornerRadiusDp = 24
        )
        assertEquals(
            ResolvedCardSurfaceColor(opaqueRgbHex = 0xFF162436L, alphaPercent = 82),
            resolveContainerPopupBackground(independentAll, globalTheme)
        )
        assertEquals(24, resolveFolderCornerRadiusDp(independentAll, globalTheme))

        // Per-card color with inherited alpha when global cardBackground is off -> restores visible alpha (92%).
        val independentColorWithGlobalOff = followGlobalFolder.copy(bgColorHex = 0x00162436L, bgAlphaPercent = -1)
        assertEquals(
            ResolvedCardSurfaceColor(opaqueRgbHex = 0xFF162436L, alphaPercent = DEFAULT_RESTORED_CARD_BG_ALPHA_PERCENT),
            resolveContainerPopupBackground(independentColorWithGlobalOff, transparentGlobal)
        )
    }
}
