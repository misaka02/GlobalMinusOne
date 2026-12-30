package com.example.globalminusone.data

import com.example.globalminusone.core.color.DARK_SURFACE_LUMINANCE_THRESHOLD
import com.example.globalminusone.core.color.isDarkSurfaceRgb
import com.example.globalminusone.core.color.isTextClashingSurface
import com.example.globalminusone.core.color.perceivedLuminance
import com.example.globalminusone.core.color.wcagContrastRatio
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.isDarkCardBgColor
import com.example.globalminusone.data.policy.resolveDockVisualStyle
import com.example.globalminusone.data.policy.resolvePreviewPanelAnchor
import com.example.globalminusone.data.policy.resolvePreviewPanelOnRight
import com.example.globalminusone.data.style.ThemeStyleResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeStyleResolverTest {

    @Test
    fun fiveLevelInheritance_resolvesGlobalSubPanelPageContainerAndComponent() {
        val globalTheme = ThemeConfig(
            isDarkMode = false,
            followSystemDark = true,
            defaultCardBgColorHex = 0xFFFFFFFFL,
            cardBackground = true,
            cardBgAlphaPercent = 90,
            defaultTextColorHex = 0xFF1F2329L,
            accentColorHex = 0xFF2196F3L,
            cardCornerRadiusDp = 12
        )
        val subPanel = SubPanelConfig(
            id = "sp-1",
            inheritAppearance = false,
            themeOverride = ThemeConfig(
                isDarkMode = true,
                followSystemDark = false,
                defaultCardBgColorHex = 0xFF18202CL,
                cardBackground = true,
                cardBgAlphaPercent = 85,
                defaultTextColorHex = 0xFFF5F7FAL,
                accentColorHex = 0xFF10B981L,
                cardCornerRadiusDp = 16
            )
        )
        val pageWithBg = PageConfig(id = "p-1", name = "测试页", bgColorHex = 0xFFF4F6FAL)
        val container = ComponentItem(
            id = "folder-1",
            type = ComponentType.FOLDER,
            bgColorHex = 0xFF1E222BL,
            bgAlphaPercent = 95,
            cornerRadiusDp = 20
        )
        val childCard = ComponentItem(
            id = "card-1",
            type = ComponentType.NOTE_CARD,
            bgColorHex = 0xFFEAF6EFL,
            bgAlphaPercent = 100,
            cornerRadiusDp = -1
        )

        val panelStyle = ThemeStyleResolver.resolvePanelStyle(globalTheme, subPanel, systemDark = false)
        assertTrue(panelStyle.isDark)
        assertEquals(0xFF10B981L, panelStyle.accentArgb)

        val pageStyle = ThemeStyleResolver.resolvePageStyle(panelStyle, pageWithBg)
        assertEquals(0xFFF4F6FAL, pageStyle.pageBgColorHex)
        assertFalse(pageStyle.effectiveBackdropIsDark)

        val containerStyle = ThemeStyleResolver.resolveContainerStyle(container, pageStyle)
        assertTrue(containerStyle.providesOpaqueHostBackdrop)
        assertTrue(containerStyle.isDarkSurface)
        assertEquals(20, containerStyle.cornerRadiusDp)

        val cardStyle = ThemeStyleResolver.resolveCardStyle(childCard, pageStyle, containerStyle)
        assertFalse("Opaque light child overrides dark container backdrop", cardStyle.isDarkSurface)
        assertEquals(16, cardStyle.cornerRadiusDp)
        assertTrue(
            "Light card surface must adapt light inherited sub-panel text to dark readable text",
            perceivedLuminance(cardStyle.textPrimaryArgb) < 0.35f
        )
    }

    @Test
    fun nullPageBgColorHex_transparentlyInheritsPanelBackdrop() {
        val lightPanel = ThemeStyleResolver.resolvePanelStyle(
            ThemeConfig(
                isDarkMode = false,
                defaultCardBgColorHex = 0xFFFFFFFFL,
                panelBgColorHex = 0xFFF2F4F7L,
                panelBgAlphaPercent = 80,
                maskColorHex = 0xFF000000L
            )
        )
        val pageStyle = ThemeStyleResolver.resolvePageStyle(lightPanel, PageConfig(id = "p-null", name = "测试页", bgColorHex = null))
        assertNull(pageStyle.pageBgColorHex)
        assertEquals(0xFFF2F4F7L, pageStyle.effectiveBackdropRgbHex)
        assertFalse(pageStyle.effectiveBackdropIsDark)

        // When panel backdrop is transparent and mask alpha is below threshold, light mode stays light (no polarity split)
        val clearPanelNoScrim = ThemeStyleResolver.resolvePanelStyle(
            ThemeConfig(
                isDarkMode = false,
                defaultCardBgColorHex = 0xFFFFFFFFL,
                panelBgAlphaPercent = 0,
                maskColorHex = 0xFF000000L,
                maskAlphaPercent = 0
            )
        )
        val clearPageNoScrim = ThemeStyleResolver.resolvePageStyle(
            clearPanelNoScrim,
            PageConfig(id = "p-clear-light", name = "无遮罩页", bgColorHex = null)
        )
        assertNull(clearPageNoScrim.pageBgColorHex)
        assertFalse(clearPanelNoScrim.isDark)
        assertFalse(clearPageNoScrim.effectiveBackdropIsDark)

        // When panel backdrop is transparent and dark scrim meets threshold (>= 25%), page polarity follows dark scrim
        val clearPanelHeavyScrim = ThemeStyleResolver.resolvePanelStyle(
            ThemeConfig(
                isDarkMode = false,
                defaultCardBgColorHex = 0xFFFFFFFFL,
                panelBgAlphaPercent = 0,
                maskColorHex = 0xFF000000L,
                maskAlphaPercent = 60
            )
        )
        val clearPageHeavyScrim = ThemeStyleResolver.resolvePageStyle(
            clearPanelHeavyScrim,
            PageConfig(id = "p-clear-dark", name = "深遮罩页", bgColorHex = null)
        )
        assertNull(clearPageHeavyScrim.pageBgColorHex)
        assertTrue(clearPageHeavyScrim.effectiveBackdropIsDark)
        assertEquals(0xFF000000L, clearPageHeavyScrim.effectiveBackdropRgbHex)
    }

    @Test
    fun transparentPanelNoScrim_keepsPanelAndPagePolarityAlignedForTransparentCards() {
        val lightNoScrimTheme = ThemeConfig(
            isDarkMode = false,
            cardBackground = false,
            panelBgAlphaPercent = 0,
            maskAlphaPercent = 0,
            maskColorHex = 0xFF000000L,
            defaultTextColorHex = 0xFF1F2329L
        )
        val panelStyle = ThemeStyleResolver.resolvePanelStyle(lightNoScrimTheme)
        val pageStyle = ThemeStyleResolver.resolvePageStyle(panelStyle, PageConfig(id = "p-0", name = "页", bgColorHex = null))
        val transparentCard = ThemeStyleResolver.resolveCardStyle(
            ComponentItem(id = "c-0", type = ComponentType.NOTE_CARD, bgAlphaPercent = 0),
            pageStyle
        )
        assertFalse("Transparent panel with 0% scrim in light mode must stay light", panelStyle.isDark)
        assertFalse("Page backdrop must not split to dark when maskAlpha < 25%", pageStyle.effectiveBackdropIsDark)
        assertFalse("Transparent card inherits light polarity without splitting", transparentCard.isDarkSurface)

        val darkNoScrimTheme = lightNoScrimTheme.copy(isDarkMode = true)
        val darkPanelStyle = ThemeStyleResolver.resolvePanelStyle(darkNoScrimTheme)
        val darkPageStyle = ThemeStyleResolver.resolvePageStyle(darkPanelStyle, PageConfig(id = "p-1", name = "暗页", bgColorHex = null))
        assertTrue(darkPanelStyle.isDark)
        assertTrue(darkPageStyle.effectiveBackdropIsDark)
    }

    @Test
    fun opaqueGlobalCardBgClashingWithDefaultText_fallsBackToReadableContrast() {
        val darkPanelLightGlobalCardsWithLightText = ThemeConfig(
            isDarkMode = true,
            panelBgColorHex = 0xFF14171DL,
            panelBgAlphaPercent = 90,
            cardBackground = true,
            cardBgAlphaPercent = 100,
            defaultCardBgColorHex = 0xFFFFFFFFL,
            defaultTextColorHex = 0xFFF5F7FAL,
            titleColorHex = 0xFFFFFFFFL
        )
        val panelStyle = ThemeStyleResolver.resolvePanelStyle(darkPanelLightGlobalCardsWithLightText)
        val pageStyle = ThemeStyleResolver.resolvePageStyle(panelStyle, null)
        val inheritedCard = ComponentItem(id = "global-card", type = ComponentType.NOTE_CARD, bgColorHex = null)
        val resolved = ThemeStyleResolver.resolveCardStyle(inheritedCard, pageStyle)
        assertFalse(resolved.isDarkSurface)
        assertTrue(
            "Opaque light global card bg must flip clashing light default text to dark",
            perceivedLuminance(resolved.textPrimaryArgb) < 0.35f
        )
        assertTrue(
            "Opaque light global card bg must flip clashing light default title to dark",
            perceivedLuminance(resolved.titleArgb) < 0.35f
        )
        assertTrue(wcagContrastRatio(resolved.textPrimaryArgb, 0xFFFFFFFFL) >= 7f)

        // Explicit per-card text override is always preserved
        val explicitTextCard = inheritedCard.copy(textColorHex = 0xFF38BDF8L)
        val explicitResolved = ThemeStyleResolver.resolveCardStyle(explicitTextCard, pageStyle)
        assertEquals(0x0038BDF8L, explicitResolved.textPrimaryArgb and 0x00FFFFFFL)
        assertEquals(0x0038BDF8L, explicitResolved.titleArgb and 0x00FFFFFFL)
    }

    @Test
    fun cardTitleOverrideAndAlphaClamping_honorsExplicitTitleAndClampsOutOfBoundsAlpha() {
        val customTitleTheme = ThemeConfig(
            isDarkMode = false,
            cardBackground = true,
            cardBgAlphaPercent = 100,
            defaultCardBgColorHex = 0xFFFFFFFFL,
            defaultTextColorHex = 0xFF1F2329L,
            titleColorHex = 0xFF1565C0L,
            textAlphaPercent = 5,     // below min 10 -> clamps to 10%
            titleAlphaPercent = 180   // above max 100 -> clamps to 100%
        )
        val pageStyle = ThemeStyleResolver.resolvePageStyle(ThemeStyleResolver.resolvePanelStyle(customTitleTheme), null)
        val inheritedCard = ThemeStyleResolver.resolveCardStyle(
            ComponentItem(id = "c-title", type = ComponentType.NOTE_CARD),
            pageStyle
        )
        assertEquals(0x001565C0L, inheritedCard.titleArgb and 0x00FFFFFFL)
        assertEquals(26L, (inheritedCard.textPrimaryArgb ushr 24) and 0xFFL) // round(0.10 * 255) = 26
        assertEquals(255L, (inheritedCard.titleArgb ushr 24) and 0xFFL)

        // Valid per-card textAlphaPercent (50%) overrides both text and title alpha
        val halfAlphaCard = ThemeStyleResolver.resolveCardStyle(
            ComponentItem(id = "c-half", type = ComponentType.NOTE_CARD, textAlphaPercent = 50),
            pageStyle
        )
        assertEquals(128L, (halfAlphaCard.textPrimaryArgb ushr 24) and 0xFFL)
        assertEquals(128L, (halfAlphaCard.titleArgb ushr 24) and 0xFFL)

        // Out-of-range per-card textAlphaPercent (e.g. 5 or 200) falls back to clamped theme alphas
        val dirtyItemAlphaCard = ThemeStyleResolver.resolveCardStyle(
            ComponentItem(id = "c-dirty-a", type = ComponentType.NOTE_CARD, textAlphaPercent = 5),
            pageStyle
        )
        assertEquals(26L, (dirtyItemAlphaCard.textPrimaryArgb ushr 24) and 0xFFL)
        assertEquals(255L, (dirtyItemAlphaCard.titleArgb ushr 24) and 0xFFL)
    }

    @Test
    fun dockAppearancePolicy_resolvesOpaqueTransparentThresholdsClampingAndPreviewAnchor() {
        // Opaque dock follows dockBgColorHex (or fallbackSurfaceArgb when null)
        val opaqueDarkTheme = ThemeConfig(dockBgColorHex = 0xFF181E27L, dockBgAlphaPercent = 90, dockCornerRadiusDp = 16)
        val opaqueDark = resolveDockVisualStyle(opaqueDarkTheme, fallbackSurfaceArgb = 0xFFFFFFFFL, isDarkPanel = false, panelTextArgb = 0xFF1F2329L)
        assertTrue(opaqueDark.isDarkDock)
        assertTrue(opaqueDark.showBorder)
        assertEquals(4, opaqueDark.shadowElevationDp)
        assertEquals(16, opaqueDark.cornerRadiusDp)
        assertEquals(0xFFF2F4F7L, opaqueDark.textPrimaryArgb)
        assertTrue(((opaqueDark.popupSurfaceArgb ushr 24) and 0xFFL) >= 240L) // >= 94%

        val nullFallbackLight = resolveDockVisualStyle(
            ThemeConfig(dockBgColorHex = null, dockBgAlphaPercent = 80, dockCornerRadiusDp = 999),
            fallbackSurfaceArgb = 0xFFF6F7F5L,
            isDarkPanel = true,
            panelTextArgb = 0xFFFFFFFFL
        )
        assertFalse(nullFallbackLight.isDarkDock)
        assertEquals(DOCK_CORNER_RADIUS_DP_MAX, nullFallbackLight.cornerRadiusDp)
        assertEquals(0xFF141619L, nullFallbackLight.textPrimaryArgb)

        // Transparent dock (< 25% alpha) calibrates polarity from panel text luminance using unified 0.48f threshold
        val transparentDockTheme = ThemeConfig(dockBgColorHex = 0xFFFFFFFFL, dockBgAlphaPercent = 10, dockCornerRadiusDp = -8)
        val transparentLightText = resolveDockVisualStyle(transparentDockTheme, 0xFFFFFFFFL, isDarkPanel = false, panelTextArgb = 0xFF7D7D7DL)
        assertTrue("Mid-gray 0x7D7D7D (>= 0.48f) must classify transparent dock as dark", transparentLightText.isDarkDock)
        assertFalse("10% alpha (< 12%) hides dock border", transparentLightText.showBorder)
        assertEquals(0, transparentLightText.shadowElevationDp)
        assertEquals(0, transparentLightText.cornerRadiusDp)
        assertEquals(0xFF7D7D7DL, transparentLightText.textPrimaryArgb)

        val transparentDarkTextOnLight = resolveDockVisualStyle(transparentDockTheme, 0xFF181E27L, isDarkPanel = false, panelTextArgb = 0xFF1F2329L)
        assertFalse(transparentDarkTextOnLight.isDarkDock)

        val transparentBorderThreshold = resolveDockVisualStyle(
            ThemeConfig(dockBgColorHex = 0xFFFFFFFFL, dockBgAlphaPercent = 12),
            0xFFFFFFFFL,
            isDarkPanel = false,
            panelTextArgb = 0xFF1F2329L
        )
        assertTrue("12% alpha enables dock border", transparentBorderThreshold.showBorder)
        assertEquals(0, transparentBorderThreshold.shadowElevationDp)

        val shadowThreshold = resolveDockVisualStyle(
            ThemeConfig(dockBgColorHex = 0xFFFFFFFFL, dockBgAlphaPercent = 35),
            0xFFFFFFFFL,
            isDarkPanel = false,
            panelTextArgb = 0xFF1F2329L
        )
        assertEquals(4, shadowThreshold.shadowElevationDp)

        // Preview panel anchor & side resolution
        assertEquals(PanelAnchor.RIGHT, resolvePreviewPanelAnchor(TriggerPosition.LEFT, ShowSideMode.RIGHT))
        assertEquals(PanelAnchor.LEFT, resolvePreviewPanelAnchor(TriggerPosition.RIGHT, ShowSideMode.LEFT))
        assertEquals(PanelAnchor.BOTTOM, resolvePreviewPanelAnchor(TriggerPosition.LEFT, ShowSideMode.BOTTOM))
        assertEquals(PanelAnchor.RIGHT, resolvePreviewPanelAnchor(TriggerPosition.RIGHT, ShowSideMode.FOLLOW_TRIGGER))
        assertEquals(PanelAnchor.BOTTOM, resolvePreviewPanelAnchor(TriggerPosition.BOTTOM, ShowSideMode.FOLLOW_TRIGGER))
        assertEquals(PanelAnchor.LEFT, resolvePreviewPanelAnchor(TriggerPosition.LEFT, ShowSideMode.FOLLOW_TRIGGER))
        assertTrue(resolvePreviewPanelOnRight(TriggerPosition.RIGHT, ShowSideMode.FOLLOW_TRIGGER))
        assertFalse(resolvePreviewPanelOnRight(TriggerPosition.LEFT, ShowSideMode.FOLLOW_TRIGGER))
    }

    @Test
    fun opaqueContainerWithHighTransparencyChildCard_fallsBackToContainerHostContrast() {
        val lightGlobalTheme = ThemeConfig(
            isDarkMode = false,
            defaultCardBgColorHex = 0xFFFFFFFFL,
            defaultTextColorHex = 0xFF1F2329L,
            titleColorHex = 0xFF1F2329L,
            cardBackground = true,
            cardBgAlphaPercent = 90
        )
        val panelStyle = ThemeStyleResolver.resolvePanelStyle(lightGlobalTheme)
        val pageStyle = ThemeStyleResolver.resolvePageStyle(panelStyle, PageConfig(id = "p1", name = "测试页", bgColorHex = null))
        val darkOpaqueContainer = ComponentItem(
            id = "c-dark",
            type = ComponentType.FOLDER,
            bgColorHex = 0xFF141820L,
            bgAlphaPercent = 96
        )
        val containerStyle = ThemeStyleResolver.resolveContainerStyle(darkOpaqueContainer, pageStyle)
        assertTrue(containerStyle.providesOpaqueHostBackdrop)
        assertTrue(containerStyle.isDarkSurface)

        // High-transparency child card (bgAlpha = 0.10 < 0.25) with no text override
        val transparentChild = ComponentItem(
            id = "child-t",
            type = ComponentType.NOTE_CARD,
            bgAlphaPercent = 10
        )
        val childStyle = ThemeStyleResolver.resolveCardStyle(transparentChild, pageStyle, containerStyle)
        assertTrue(childStyle.isDarkSurface)
        assertTrue(
            "Dark inherited text must flip to light contrast on opaque dark container, got lum=${perceivedLuminance(childStyle.textPrimaryArgb)}",
            perceivedLuminance(childStyle.textPrimaryArgb) > 0.75f
        )
        assertTrue(perceivedLuminance(childStyle.titleArgb) > 0.75f)

        // Explicit user text color override is always preserved even on transparent child
        val customTextChild = transparentChild.copy(textColorHex = 0xFF38BDF8L)
        val customStyle = ThemeStyleResolver.resolveCardStyle(customTextChild, pageStyle, containerStyle)
        assertEquals(0x0038BDF8L, customStyle.textPrimaryArgb and 0x00FFFFFFL)
    }

    @Test
    fun outOfBoundsAlphaAndNegativeCornerRadius_areClampedSafely() {
        val dirtyTheme = ThemeConfig(
            defaultCardBgColorHex = 0x123456757575L, // mid-gray 0x757575 -> dark under 0.48f
            cardBackground = true,
            cardBgAlphaPercent = 999,
            panelBgColorHex = 0xFF20242CL,
            panelBgAlphaPercent = -40,
            textAlphaPercent = -100,
            titleAlphaPercent = 400,
            cardCornerRadiusDp = -12
        )
        val panelStyle = ThemeStyleResolver.resolvePanelStyle(dirtyTheme)
        assertTrue("Mid-gray 0x757575 resolves dark uniformly", panelStyle.isDark)
        assertEquals(0f, panelStyle.panelAlpha, 0.0001f)
        assertEquals(0x00000000L, panelStyle.panelBgTopArgb)
        assertEquals(0xFFL, (panelStyle.cardBackgroundArgb ushr 24) and 0xFFL)

        val pageStyle = ThemeStyleResolver.resolvePageStyle(panelStyle, null)
        val dirtyCard = ComponentItem(
            id = "dirty-card",
            type = ComponentType.APP_ICON,
            bgAlphaPercent = 250,
            textAlphaPercent = 500,
            cornerRadiusDp = -5
        )
        val cardStyle = ThemeStyleResolver.resolveCardStyle(dirtyCard, pageStyle)
        assertEquals(100, cardStyle.bgAlphaPercent)
        assertEquals(1f, cardStyle.bgAlpha, 0.0001f)
        assertEquals(0, cardStyle.cornerRadiusDp)
    }

    @Test
    fun unifiedLuminanceThreshold_resolvesMidGrayIdenticallyAcrossPanelDockContainerAndCard() {
        val darkMidGray = 0xFF757575L // BT.601 luminance ~= 0.4588 < 0.48f
        val lightMidGray = 0xFF7D7D7DL // BT.601 luminance ~= 0.4902 >= 0.48f
        val brightCyan = 0xFF00FFFFL // 24-bit integer < 0x808080 but luminance ~= 0.701 >= 0.48f

        assertTrue(perceivedLuminance(darkMidGray) < DARK_SURFACE_LUMINANCE_THRESHOLD)
        assertTrue(perceivedLuminance(lightMidGray) >= DARK_SURFACE_LUMINANCE_THRESHOLD)
        assertTrue(perceivedLuminance(brightCyan) >= DARK_SURFACE_LUMINANCE_THRESHOLD)

        val darkMidTheme = ThemeConfig(
            isDarkMode = false,
            panelBgColorHex = darkMidGray,
            panelBgAlphaPercent = 90,
            defaultCardBgColorHex = darkMidGray,
            dockBgColorHex = darkMidGray,
            dockBgAlphaPercent = 90
        )
        val darkPanel = ThemeStyleResolver.resolvePanelStyle(darkMidTheme)
        val darkPage = ThemeStyleResolver.resolvePageStyle(darkPanel, null)
        val darkFolder = ThemeStyleResolver.resolveContainerStyle(
            ComponentItem(id = "f-mid-dark", type = ComponentType.FOLDER, bgColorHex = darkMidGray, bgAlphaPercent = 90),
            darkPage
        )
        val darkCard = ThemeStyleResolver.resolveCardStyle(
            ComponentItem(id = "c-mid-dark", type = ComponentType.NOTE_CARD, bgColorHex = darkMidGray, bgAlphaPercent = 90),
            darkPage
        )
        val darkDock = resolveDockVisualStyle(darkMidTheme, darkPanel.overlayTokens.elevatedSurfaceArgb, darkPanel.isDark, darkPanel.textPrimaryArgb)
        assertTrue(isDarkSurfaceRgb(darkMidGray))
        assertTrue(isDarkCardBgColor(darkMidGray))
        assertTrue(darkPanel.isDark)
        assertTrue(darkPage.effectiveBackdropIsDark)
        assertTrue(darkFolder.isDarkSurface)
        assertTrue(darkCard.isDarkSurface)
        assertTrue(darkDock.isDarkDock)

        val lightMidTheme = ThemeConfig(
            isDarkMode = false,
            panelBgColorHex = lightMidGray,
            panelBgAlphaPercent = 90,
            defaultCardBgColorHex = lightMidGray,
            dockBgColorHex = lightMidGray,
            dockBgAlphaPercent = 90
        )
        val lightPanel = ThemeStyleResolver.resolvePanelStyle(lightMidTheme)
        val lightPage = ThemeStyleResolver.resolvePageStyle(lightPanel, null)
        val lightFolder = ThemeStyleResolver.resolveContainerStyle(
            ComponentItem(id = "f-mid-light", type = ComponentType.FOLDER, bgColorHex = lightMidGray, bgAlphaPercent = 90),
            lightPage
        )
        val lightCard = ThemeStyleResolver.resolveCardStyle(
            ComponentItem(id = "c-mid-light", type = ComponentType.NOTE_CARD, bgColorHex = lightMidGray, bgAlphaPercent = 90),
            lightPage
        )
        val lightDock = resolveDockVisualStyle(lightMidTheme, lightPanel.overlayTokens.elevatedSurfaceArgb, lightPanel.isDark, lightPanel.textPrimaryArgb)
        assertFalse(isDarkSurfaceRgb(lightMidGray))
        assertFalse(isDarkCardBgColor(lightMidGray))
        assertFalse(lightPanel.isDark)
        assertFalse(lightPage.effectiveBackdropIsDark)
        assertFalse(lightFolder.isDarkSurface)
        assertFalse(lightCard.isDarkSurface)
        assertFalse(lightDock.isDarkDock)

        assertFalse("Bright cyan must classify as light by luminance, never raw 24-bit integer", isDarkSurfaceRgb(brightCyan))
        assertTrue(isTextClashingSurface(0xFF757575L, isDarkSurface = true))
        assertFalse(isTextClashingSurface(0xFF7D7D7DL, isDarkSurface = true))
    }

    @Test
    fun darkPanelWithLightCards_setsDarkChromeWhilePreservingLightCardSurfaceAndBorder() {
        val darkPanelLightCards = ThemeConfig(
            isDarkMode = false,
            panelBgColorHex = 0xFF14171DL,
            panelBgAlphaPercent = 85,
            cardBackground = true,
            cardBgAlphaPercent = 100,
            defaultCardBgColorHex = 0xFFFFFFFFL,
            defaultTextColorHex = 0xFF1F2329L
        )
        val panelStyle = ThemeStyleResolver.resolvePanelStyle(darkPanelLightCards)
        assertTrue("Dark panel backdrop must set panelStyle.isDark = true", panelStyle.isDark)
        assertTrue("Overlay chrome tokens must stay dark on dark panel", panelStyle.overlayTokens.isDark)
        assertEquals(0xFFE5E6EBL, panelStyle.cardBorderArgb)

        val pageStyle = ThemeStyleResolver.resolvePageStyle(panelStyle, null)
        val lightCard = ThemeStyleResolver.resolveCardStyle(
            ComponentItem(id = "light-card", type = ComponentType.NOTE_CARD),
            pageStyle
        )
        assertFalse("Opaque light card stays light even on dark panel", lightCard.isDarkSurface)
        assertEquals(0xFFE5E6EBL, lightCard.borderArgb)
    }

    @Test
    fun disabledOrTransparentCardBackground_calibratesChromeFromDarkModeAndMaskOpacity() {
        val darkNoCardBg = ThemeConfig(
            isDarkMode = true,
            cardBackground = false,
            defaultCardBgColorHex = 0xFFFFFFFFL,
            panelBgAlphaPercent = 0,
            maskColorHex = 0xFF000000L,
            maskAlphaPercent = 20
        )
        assertTrue(ThemeStyleResolver.resolvePanelStyle(darkNoCardBg).isDark)
        assertTrue(ThemeStyleResolver.resolvePanelStyle(darkNoCardBg).overlayTokens.isDark)

        val lightSubtleMask = darkNoCardBg.copy(isDarkMode = false, maskAlphaPercent = 20)
        assertFalse(ThemeStyleResolver.resolvePanelStyle(lightSubtleMask).isDark)

        val lightHeavyDarkMask = darkNoCardBg.copy(isDarkMode = false, maskAlphaPercent = 60)
        assertTrue(ThemeStyleResolver.resolvePanelStyle(lightHeavyDarkMask).isDark)

        val lightHeavyCyanMask = lightHeavyDarkMask.copy(maskColorHex = 0xFF00FFFFL)
        assertFalse(ThemeStyleResolver.resolvePanelStyle(lightHeavyCyanMask).isDark)
    }

    @Test
    fun multiLevelNestedContainers_propagateOpaqueParentBackdropThroughTransparentChildContainer() {
        val lightTheme = ThemeConfig(
            isDarkMode = false,
            defaultCardBgColorHex = 0xFFFFFFFFL,
            defaultTextColorHex = 0xFF1F2329L,
            titleColorHex = 0xFF1F2329L,
            cardBackground = true,
            cardBgAlphaPercent = 90
        )
        val panelStyle = ThemeStyleResolver.resolvePanelStyle(lightTheme)
        val lightPage = ThemeStyleResolver.resolvePageStyle(panelStyle, PageConfig(id = "p-light", name = "亮页", bgColorHex = 0xFFF5F7FAL))

        val darkOuterFolder = ComponentItem(
            id = "outer-dark",
            type = ComponentType.FOLDER,
            bgColorHex = 0xFF141820L,
            bgAlphaPercent = 96
        )
        val outerStyle = ThemeStyleResolver.resolveContainerStyle(darkOuterFolder, lightPage)
        assertTrue(outerStyle.isDarkSurface)
        assertTrue(outerStyle.providesOpaqueHostBackdrop)

        val transparentInnerFolder = ComponentItem(
            id = "inner-transparent",
            type = ComponentType.FOLDER,
            bgAlphaPercent = 0
        )
        val innerStyle = ThemeStyleResolver.resolveContainerStyle(transparentInnerFolder, lightPage, outerStyle)
        assertTrue("Transparent child folder inherits opaque dark parent backdrop", innerStyle.isDarkSurface)
        assertTrue(innerStyle.providesOpaqueHostBackdrop)
        assertEquals(0xFF141820L, innerStyle.hostBackdropRgbHex)

        val transparentLeaf = ComponentItem(
            id = "leaf-transparent",
            type = ComponentType.NOTE_CARD,
            bgAlphaPercent = 0
        )
        val leafStyle = ThemeStyleResolver.resolveCardStyle(transparentLeaf, lightPage, innerStyle)
        assertTrue(leafStyle.isDarkSurface)
        assertTrue(
            "Dark inherited text must flip to high-contrast light text inside nested dark folder",
            perceivedLuminance(leafStyle.textPrimaryArgb) > 0.75f
        )
        assertTrue(wcagContrastRatio(leafStyle.textPrimaryArgb, 0xFF141820L) >= 7f)

        // Reverse direction: Dark page -> Opaque Light Folder -> Transparent Inner Folder -> Transparent Leaf
        val darkTheme = ThemeConfig(
            isDarkMode = true,
            defaultCardBgColorHex = 0xFF1E222BL,
            defaultTextColorHex = 0xFFF5F7FAL,
            titleColorHex = 0xFFFFFFFFL
        )
        val darkPanelStyle = ThemeStyleResolver.resolvePanelStyle(darkTheme)
        val darkPage = ThemeStyleResolver.resolvePageStyle(darkPanelStyle, PageConfig(id = "p-dark", name = "暗页", bgColorHex = 0xFF101319L))
        val lightOuterStyle = ThemeStyleResolver.resolveContainerStyle(
            ComponentItem(id = "outer-light", type = ComponentType.FOLDER, bgColorHex = 0xFFF7F8FAL, bgAlphaPercent = 96),
            darkPage
        )
        val lightInnerStyle = ThemeStyleResolver.resolveContainerStyle(transparentInnerFolder, darkPage, lightOuterStyle)
        val lightLeafStyle = ThemeStyleResolver.resolveCardStyle(transparentLeaf, darkPage, lightInnerStyle)
        assertFalse(lightInnerStyle.isDarkSurface)
        assertFalse(lightLeafStyle.isDarkSurface)
        assertTrue(perceivedLuminance(lightLeafStyle.textPrimaryArgb) < 0.25f)
        assertTrue(wcagContrastRatio(lightLeafStyle.textPrimaryArgb, 0xFFF7F8FAL) >= 7f)
    }

    @Test
    fun extremeAndNegativeDirtyColorAndAlphaInputs_areSanitizedWithoutOverflow() {
        val extremeTheme = ThemeConfig(
            isDarkMode = false,
            panelBgColorHex = -0x123456789ABCL,
            panelBgAlphaPercent = Int.MAX_VALUE,
            defaultCardBgColorHex = -1L,
            cardBackground = true,
            cardBgAlphaPercent = Int.MIN_VALUE,
            defaultTextColorHex = 0L,
            textAlphaPercent = Int.MIN_VALUE,
            titleAlphaPercent = Int.MAX_VALUE,
            maskColorHex = -0xFF000001L,
            maskAlphaPercent = Int.MAX_VALUE,
            cardCornerRadiusDp = Int.MIN_VALUE,
            accentColorHex = -0x55AA55L
        )
        val panel = ThemeStyleResolver.resolvePanelStyle(extremeTheme)
        val page = ThemeStyleResolver.resolvePageStyle(panel, PageConfig(id = "p-dirty", name = "脏页", bgColorHex = -0x10101010L))
        val card = ThemeStyleResolver.resolveCardStyle(
            ComponentItem(
                id = "c-dirty",
                type = ComponentType.NOTE_CARD,
                bgColorHex = -0x7F7F7F7FL,
                bgAlphaPercent = Int.MAX_VALUE,
                textAlphaPercent = Int.MIN_VALUE,
                cornerRadiusDp = Int.MIN_VALUE
            ),
            page
        )
        assertEquals(1f, panel.panelAlpha, 0.0001f)
        assertEquals(255L, (panel.panelBgTopArgb ushr 24) and 0xFFL)
        // Out-of-range item & theme cardBgAlphaPercent fall back cleanly to 92% default (0.92f).
        assertEquals(92, card.bgAlphaPercent)
        assertEquals(0.92f, card.bgAlpha, 0.0001f)
        assertEquals(0, card.cornerRadiusDp)
        assertTrue(wcagContrastRatio(card.textPrimaryArgb, card.bgOpaqueRgbHex).isFinite())
    }

    @Test
    fun backdropAndDockThresholds_flipExactlyAtPairBoundaries25_12_35() {
        // 1. Panel / Card / Mask dominance threshold at 24% vs 25% (TRANSPARENT_SURFACE_ALPHA_THRESHOLD = 0.25f)
        val panelBase = ThemeConfig(
            isDarkMode = false,
            panelBgColorHex = 0xFF101218L,
            cardBackground = false,
            maskAlphaPercent = 0
        )
        assertFalse(ThemeStyleResolver.resolvePanelStyle(panelBase.copy(panelBgAlphaPercent = 24)).isDark)
        assertTrue(ThemeStyleResolver.resolvePanelStyle(panelBase.copy(panelBgAlphaPercent = 25)).isDark)

        val cardBase = ThemeConfig(
            isDarkMode = false,
            panelBgAlphaPercent = 0,
            cardBackground = true,
            defaultCardBgColorHex = 0xFF101218L,
            maskAlphaPercent = 0
        )
        assertFalse(ThemeStyleResolver.resolvePanelStyle(cardBase.copy(cardBgAlphaPercent = 24)).isDark)
        assertTrue(ThemeStyleResolver.resolvePanelStyle(cardBase.copy(cardBgAlphaPercent = 25)).isDark)

        val maskBase = ThemeConfig(
            isDarkMode = false,
            panelBgAlphaPercent = 0,
            cardBackground = false,
            maskColorHex = 0xFF000000L
        )
        assertFalse(ThemeStyleResolver.resolvePanelStyle(maskBase.copy(maskAlphaPercent = 24)).isDark)
        assertTrue(ThemeStyleResolver.resolvePanelStyle(maskBase.copy(maskAlphaPercent = 25)).isDark)

        // 2. Dock border threshold at 11% vs 12%
        val dockBase = ThemeConfig(isDarkMode = false, dockBgColorHex = 0xFF101218L)
        val dock11 = resolveDockVisualStyle(dockBase.copy(dockBgAlphaPercent = 11), 0xFFFFFFFFL, isDarkPanel = false, panelTextArgb = 0xFF1F2329L)
        val dock12 = resolveDockVisualStyle(dockBase.copy(dockBgAlphaPercent = 12), 0xFFFFFFFFL, isDarkPanel = false, panelTextArgb = 0xFF1F2329L)
        assertFalse("dockBgAlpha=11% (<12%) hides dock border", dock11.showBorder)
        assertTrue("dockBgAlpha=12% (>=12%) shows dock border", dock12.showBorder)

        // 3. Dock polarity & popup surface threshold at 24% vs 25%
        val dock24 = resolveDockVisualStyle(dockBase.copy(dockBgAlphaPercent = 24), 0xFFFFFFFFL, isDarkPanel = false, panelTextArgb = 0xFF1F2329L)
        val dock25 = resolveDockVisualStyle(dockBase.copy(dockBgAlphaPercent = 25), 0xFFFFFFFFL, isDarkPanel = false, panelTextArgb = 0xFF1F2329L)
        assertFalse("dockBgAlpha=24% (<25%) keeps light panel polarity", dock24.isDarkDock)
        assertTrue("dockBgAlpha=25% (>=25%) adopts dark dock pigment", dock25.isDarkDock)

        // 4. Dock shadow elevation threshold at 34% vs 35%
        val dock34 = resolveDockVisualStyle(dockBase.copy(dockBgAlphaPercent = 34), 0xFFFFFFFFL, isDarkPanel = false, panelTextArgb = 0xFF1F2329L)
        val dock35 = resolveDockVisualStyle(dockBase.copy(dockBgAlphaPercent = 35), 0xFFFFFFFFL, isDarkPanel = false, panelTextArgb = 0xFF1F2329L)
        assertEquals(0, dock34.shadowElevationDp)
        assertEquals(4, dock35.shadowElevationDp)
    }
}
