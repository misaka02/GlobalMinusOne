package com.example.globalminusone.regression.v261

import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.operations.RepositoryStateOperations
import com.example.globalminusone.data.policy.AppKeyboardLauncherSpec
import com.example.globalminusone.data.policy.AppQuickSearchMatcher
import com.example.globalminusone.data.policy.FloatingPodStyleSpec
import com.example.globalminusone.data.policy.KeyboardCardLayout
import com.example.globalminusone.data.policy.LauncherCardPresentationMode
import com.example.globalminusone.data.policy.PinyinIndexProvider
import com.example.globalminusone.data.policy.buildCandidateItemKey
import com.example.globalminusone.data.policy.parseFloatingPodStyle
import com.example.globalminusone.data.policy.resolveDockVisualStyle
import com.example.globalminusone.data.policy.resolvePreviewPanelOnRight
import com.example.globalminusone.data.policy.withFloatingPodStyle
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V261DeepUiAndBugsPolicyTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun keyboardLayoutTogglePersistsAcrossTopLevelAndNestedFolderEvenWhenLocked() {
        val baseCard = withFloatingPodStyle(
            ComponentItem(
                id = "kbd_1",
                type = ComponentType.APP_KEYBOARD_LAUNCHER,
                intentUri = AppKeyboardLauncherSpec(
                    layout = KeyboardCardLayout.QWERTY,
                    presentationMode = LauncherCardPresentationMode.POPUP_ICON
                ).encodeToIntentUri()
            ),
            FloatingPodStyleSpec(widthDp = 280, heightDp = 340, bgColorHex = 0x1E222BL, bgAlphaPercent = 88, cornerRadiusDp = 18)
        )
        val nestedKbd = baseCard.copy(id = "kbd_nested")
        val folder = ComponentItem(
            id = "folder_1",
            type = ComponentType.FOLDER,
            containerComponents = listOf(nestedKbd)
        )
        val state = GlobalMinusOneState(
            advancedConfig = AdvancedConfig(layoutLocked = true),
            pages = listOf(PageConfig(id = "p0", name = "首页", components = listOf(baseCard, folder)))
        )

        val afterTop = RepositoryStateOperations.updateKeyboardLauncherLayoutState(state, "kbd_1", KeyboardCardLayout.T9)
        assertNotNull(afterTop)
        val topUpdated = afterTop!!.pages[0].components.first { it.id == "kbd_1" }
        val topSpec = AppKeyboardLauncherSpec.fromComponent(topUpdated)
        assertEquals(KeyboardCardLayout.T9, topSpec.layout)
        assertEquals(LauncherCardPresentationMode.POPUP_ICON, topSpec.presentationMode)
        val preservedStyle = parseFloatingPodStyle(topUpdated.intentUri)
        assertEquals(280, preservedStyle.widthDp)
        assertEquals(88, preservedStyle.bgAlphaPercent)
        assertEquals(18, preservedStyle.cornerRadiusDp)

        val afterNested = RepositoryStateOperations.updateKeyboardLauncherLayoutState(afterTop, "kbd_nested", KeyboardCardLayout.T9)
        assertNotNull(afterNested)
        val nestedUpdated = afterNested!!.pages[0].components[1].containerComponents.first { it.id == "kbd_nested" }
        assertEquals(KeyboardCardLayout.T9, AppKeyboardLauncherSpec.fromComponent(nestedUpdated).layout)

        assertNull(RepositoryStateOperations.updateKeyboardLauncherLayoutState(afterNested, "kbd_1", KeyboardCardLayout.T9))
        assertNull(RepositoryStateOperations.updateKeyboardLauncherLayoutState(afterNested, "folder_1", KeyboardCardLayout.T9))
    }

    @Test
    fun legacyThemeJsonDecodesDockDefaultsAndRoundTripsCustomDock() {
        val legacy = json.decodeFromString<ThemeConfig>("{}")
        assertNull(legacy.dockBgColorHex)
        assertEquals(94, legacy.dockBgAlphaPercent)
        assertEquals(18, legacy.dockCornerRadiusDp)

        val custom = legacy.copy(dockBgColorHex = 0xFF181E27L, dockBgAlphaPercent = 65, dockCornerRadiusDp = 12)
        val decoded = json.decodeFromString<ThemeConfig>(json.encodeToString(ThemeConfig.serializer(), custom))
        assertEquals(0xFF181E27L, decoded.dockBgColorHex)
        assertEquals(65, decoded.dockBgAlphaPercent)
        assertEquals(12, decoded.dockCornerRadiusDp)
    }

    @Test
    fun dockVisualStyleResolvesTransparentLightAndDarkModesWithLegibleForegrounds() {
        val transparentOnDarkText = resolveDockVisualStyle(
            theme = ThemeConfig(dockBgAlphaPercent = 0, dockCornerRadiusDp = 24),
            fallbackSurfaceArgb = 0xFFF6F7F5L,
            isDarkPanel = false,
            panelTextArgb = 0xFF1F2329L
        )
        assertFalse(transparentOnDarkText.showBorder)
        assertEquals(0, transparentOnDarkText.shadowElevationDp)
        assertFalse(transparentOnDarkText.isDarkDock)
        assertEquals(0xFF1F2329L, transparentOnDarkText.textPrimaryArgb)
        assertEquals(24, transparentOnDarkText.cornerRadiusDp)

        val darkDockOnLightPanel = resolveDockVisualStyle(
            theme = ThemeConfig(dockBgColorHex = 0xFF181E27L, dockBgAlphaPercent = 90, dockCornerRadiusDp = 40),
            fallbackSurfaceArgb = 0xFFF6F7F5L,
            isDarkPanel = false,
            panelTextArgb = 0xFF1F2329L
        )
        assertTrue(darkDockOnLightPanel.showBorder)
        assertEquals(4, darkDockOnLightPanel.shadowElevationDp)
        assertTrue(darkDockOnLightPanel.isDarkDock)
        assertEquals(0xFFF2F4F7L, darkDockOnLightPanel.textPrimaryArgb)
        assertEquals(28, darkDockOnLightPanel.cornerRadiusDp)

        val lightDockOnDarkPanel = resolveDockVisualStyle(
            theme = ThemeConfig(dockBgColorHex = 0xFFFFFFFFL, dockBgAlphaPercent = 90),
            fallbackSurfaceArgb = 0xFF181E27L,
            isDarkPanel = true,
            panelTextArgb = 0xFFF5F7FAL
        )
        assertFalse(lightDockOnDarkPanel.isDarkDock)
        assertEquals(0xFF141619L, lightDockOnDarkPanel.textPrimaryArgb)
    }

    @Test
    fun previewPanelOnRightAndPresetDockAlphaFollowRules() {
        assertFalse(resolvePreviewPanelOnRight(TriggerPosition.LEFT, ShowSideMode.FOLLOW_TRIGGER))
        assertTrue(resolvePreviewPanelOnRight(TriggerPosition.RIGHT, ShowSideMode.FOLLOW_TRIGGER))
        assertTrue(resolvePreviewPanelOnRight(TriggerPosition.LEFT, ShowSideMode.RIGHT))
        assertFalse(resolvePreviewPanelOnRight(TriggerPosition.RIGHT, ShowSideMode.LEFT))

        val floating = RepositoryStateOperations.lightDarkPresetTheme(ThemeConfig(), darkMode = true, cardAlpha = 0, panelAlpha = 0)
        assertEquals(0, floating.dockBgAlphaPercent)
        val restored = RepositoryStateOperations.lightDarkPresetTheme(floating, darkMode = false, cardAlpha = 100, panelAlpha = 0)
        assertEquals(94, restored.dockBgAlphaPercent)
    }

    @Test
    fun keyboardCandidateKeyResetsViewportAndFiltersGenericPackageNoise() {
        val baseKey = buildCandidateItemKey("c", KeyboardCardLayout.QWERTY, false, "com.android.chrome")
        assertFalse(baseKey == buildCandidateItemKey("ch", KeyboardCardLayout.QWERTY, false, "com.android.chrome"))
        assertFalse(baseKey == buildCandidateItemKey("c", KeyboardCardLayout.T9, false, "com.android.chrome"))
        assertFalse(baseKey == buildCandidateItemKey("c", KeyboardCardLayout.QWERTY, true, "com.android.chrome"))

        data class AppSample(val pkg: String, val name: String)
        val apps = listOf(
            AppSample("com.tencent.mm", "微信"),
            AppSample("com.eg.android.AlipayGphone", "支付宝"),
            AppSample("com.android.chrome", "Chrome"),
            AppSample("com.autonavi.minimap", "高德地图"),
            AppSample("com.cainiao.wireless", "菜鸟")
        )
        val indexed = AppQuickSearchMatcher.indexApps(
            apps = apps,
            label = { it.name },
            packageName = { it.pkg },
            provider = PinyinIndexProvider()
        )

        val oneCharC = AppQuickSearchMatcher.matchApps(indexed, "c")
        assertFalse(oneCharC.any { it.pkg == "com.tencent.mm" })
        assertFalse(oneCharC.any { it.pkg == "com.eg.android.AlipayGphone" })
        assertEquals("com.android.chrome", oneCharC.first().pkg)

        val pkgSegmentMatch = AppQuickSearchMatcher.matchApps(indexed, "tencent")
        assertEquals(listOf("com.tencent.mm"), pkgSegmentMatch.map { it.pkg })

        val pkgCompactMatch = AppQuickSearchMatcher.matchApps(indexed, "minimap")
        assertEquals(listOf("com.autonavi.minimap"), pkgCompactMatch.map { it.pkg })
    }
}
