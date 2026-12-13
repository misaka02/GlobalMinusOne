package com.example.globalminusone

import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.PanelGeometryOverride
import com.example.globalminusone.data.QuickActionItem
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.backup.BackupCrossFormFactorMode
import com.example.globalminusone.data.backup.BackupExportMode
import com.example.globalminusone.data.backup.BackupPreference
import com.example.globalminusone.data.backup.BackupSourceSummary
import com.example.globalminusone.data.backup.CompanionBackupRegistry
import com.example.globalminusone.data.backup.CrossFormFactorBackupAdapter
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.buildBackupSourceSummary
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.BOTTOM_LARGE_SCREEN_MAX_WIDTH_DP
import com.example.globalminusone.data.policy.PanelGeometryInput
import com.example.globalminusone.data.policy.ScreenFormFactor
import com.example.globalminusone.data.policy.ScreenFormFactorPolicy
import com.example.globalminusone.data.policy.TriggerSpotBindingMode
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.data.policy.resolvePanelAnchorBounds
import com.example.globalminusone.system.agent.applyThemePatch
import com.example.globalminusone.ui.panel.editor.PanelGeometryGesture
import com.example.globalminusone.ui.panel.editor.PanelGeometryHandle
import com.example.globalminusone.ui.settings.SettingsSearchIndex
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V2370Wave4CrossFormFactorBackupTest {

    private val phoneProfile = ScreenFormFactorPolicy.resolveFromDp(412f, 915f, 412f)
    private val tabletLandscape = ScreenFormFactorPolicy.resolveFromDp(1138f, 712f, 712f)
    private val tabletPortrait = ScreenFormFactorPolicy.resolveFromDp(760f, 1024f, 760f)

    @Test
    fun `backupSourceSummary keeps legacy json compatibility and roundtrips host metrics`() {
        val legacyJson = """{"panelWidthPercent":80,"panelHeightPercent":95,"gridColumns":32,"exportMode":"FULL"}"""
        val decoded = NativeBackupCodec.json.decodeFromString<BackupSourceSummary>(legacyJson)
        assertEquals(80, decoded.panelWidthPercent)
        assertEquals(0, decoded.sourceWidthDp)
        assertEquals("", decoded.sourceFormFactor)

        val built = buildBackupSourceSummary(
            state = GlobalMinusOneState(themeConfig = ThemeConfig(panelWidthPercent = 80)),
            mode = BackupExportMode.FULL,
            hostProfile = phoneProfile,
            hostDensity = 2.625f
        )
        assertEquals(412, built.sourceWidthDp)
        assertEquals(915, built.sourceHeightDp)
        assertEquals(ScreenFormFactor.PHONE.name, built.sourceFormFactor)
        assertEquals("PORTRAIT", built.sourceOrientation)
        val encoded = Json.encodeToString(built)
        assertEquals(built, NativeBackupCodec.json.decodeFromString<BackupSourceSummary>(encoded))
    }

    @Test
    fun `panelGeometryPolicy caps large screen width for any percent unless unlocked by toggle or drag`() {
        val bottomCapped = resolvePanelAnchorBounds(
            PanelGeometryInput(
                screenWidth = 2276f,
                screenHeight = 1424f,
                theme = ThemeConfig(panelWidthPercent = 96),
                anchor = PanelAnchor.BOTTOM,
                density = 2f,
                smallestWidthDp = 712f,
                isLandscape = true,
                isLargeScreen = true
            )
        )
        assertEquals(BOTTOM_LARGE_SCREEN_MAX_WIDTH_DP * 2f, bottomCapped.width, 0.5f)

        val bottomUnlocked = resolvePanelAnchorBounds(
            PanelGeometryInput(
                screenWidth = 2276f,
                screenHeight = 1424f,
                theme = ThemeConfig(panelWidthPercent = 96, ignoreLargeScreenWidthCap = true),
                anchor = PanelAnchor.BOTTOM,
                density = 2f,
                smallestWidthDp = 712f,
                isLandscape = true,
                isLargeScreen = true
            )
        )
        assertEquals(2276f * 0.96f, bottomUnlocked.width, 0.5f)

        // Dragging right edge beyond tablet default cap unlocks ignoreLargeScreenWidthCap automatically
        val gesture = PanelGeometryGesture(
            start = ThemeConfig(panelWidthPercent = 70),
            screenWidth = 2276f,
            screenHeight = 1424f,
            right = false,
            handle = PanelGeometryHandle.TOP_RIGHT,
            density = 2f,
            smallestWidthDp = 712f,
            anchor = PanelAnchor.LEFT,
            isLandscape = true,
            isLargeScreen = true
        )
        val updated = gesture.update(dx = 400f, dy = 0f)!!
        assertTrue(updated.ignoreLargeScreenWidthCap)
    }

    @Test
    fun `smartAdapt maps phone backup onto tablet landscape and portrait with spot and subPanel adaptation`() {
        val subPanelId = "sub-1"
        val incoming = GlobalMinusOneState(
            themeConfig = ThemeConfig(
                panelWidthPercent = 80,
                panelHeightPercent = 100,
                panelHorizontalOffsetPercent = 8,
                landscapeGeometryOverride = PanelGeometryOverride(50, 95, 0, 50, 2)
            ),
            advancedConfig = AdvancedConfig(autoCloseInLandscape = true, gridColumns = 32),
            triggerConfig = TriggerConfig(
                touchWidthPercent = 5,
                hideInLandscape = true,
                landscapeBehavior = LandscapeTriggerBehavior.HIDE
            ),
            subPanels = listOf(
                SubPanelConfig(
                    id = subPanelId,
                    name = "独立副屏",
                    inheritGeometry = false,
                    panelWidthPercent = 82,
                    panelHeightPercent = 90,
                    landscapeGeometryOverride = PanelGeometryOverride(60, 80),
                    themeOverride = ThemeConfig(panelWidthPercent = 85, panelHeightPercent = 95)
                )
            ),
            triggerSpots = listOf(
                TriggerSpotConfig(
                    id = "spot-indep",
                    name = "独立入口",
                    spotType = TriggerSpotType.EDGE_BAR,
                    edge = TriggerPosition.LEFT,
                    touchWidthPercent = 5,
                    landscapeBehavior = LandscapeTriggerBehavior.HIDE,
                    bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL,
                    boundSubPanelId = subPanelId,
                    geometryOverride = PanelGeometryOverride(80, 100),
                    landscapeGeometryOverride = PanelGeometryOverride(55, 92)
                )
            ),
            pages = listOf(
                PageConfig(
                    id = "p-grid",
                    name = "应用网格",
                    layoutType = PageLayoutType.GRID,
                    gridColumnCount = 4,
                    components = listOf(
                        ComponentItem(id = "wide", type = ComponentType.HITOKOTO_CARD, gridSpanX = 99),
                        ComponentItem(id = "c2", type = ComponentType.APP_ICON, packageName = "com.keep", gridCol = 3, gridSpanX = 4)
                    )
                ),
                PageConfig(id = "p-sub", name = "副页", subPanelId = subPanelId, layoutType = PageLayoutType.LINEAR)
            )
        )
        val sourceSummary = buildBackupSourceSummary(incoming, BackupExportMode.FULL, phoneProfile, 2.625f)
        val hostCurrent = GlobalMinusOneState(
            themeConfig = ThemeConfig(panelWidthPercent = 36),
            triggerConfig = TriggerConfig(touchWidthPercent = 2, landscapeBehavior = LandscapeTriggerBehavior.ALLOW_DIRECT),
            triggerSpots = listOf(TriggerSpotConfig(id = "host-spot", name = "平板入口"))
        )

        val landscapeResult = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
            incoming = incoming,
            current = hostCurrent,
            sourceSummary = sourceSummary,
            hostProfile = tabletLandscape,
            mode = BackupCrossFormFactorMode.SMART_ADAPT
        )
        assertTrue(landscapeResult.assessment.isCrossFormFactor)
        assertFalse(landscapeResult.assessment.detectedByHeuristic)
        assertEquals(180.coerceAtLeast(330), landscapeResult.assessment.sourcePanelWidthDp)
        val out = landscapeResult.state
        // Comfortable 360..480dp on 1138dp screen -> 32%..42%
        assertTrue(out.themeConfig.panelWidthPercent in 32..44)
        assertTrue(out.themeConfig.panelHeightPercent in 70..96)
        assertFalse(out.themeConfig.ignoreLargeScreenWidthCap)
        assertEquals(null, out.themeConfig.landscapeGeometryOverride)
        assertFalse(out.advancedConfig.autoCloseInLandscape)
        assertFalse(out.triggerConfig.hideInLandscape)
        assertEquals(LandscapeTriggerBehavior.ALLOW_DIRECT, out.triggerConfig.landscapeBehavior)

        // SubPanel and INDEPENDENT_PANEL TriggerSpot both adapted cleanly
        val adaptedSub = out.subPanels.single()
        assertTrue(adaptedSub.panelWidthPercent in 32..44)
        assertEquals(null, adaptedSub.landscapeGeometryOverride)
        assertTrue(adaptedSub.themeOverride!!.panelWidthPercent in 32..46)
        val adaptedSpot = out.triggerSpots.single()
        assertEquals("spot-indep", adaptedSpot.id)
        assertEquals(LandscapeTriggerBehavior.ALLOW_DIRECT, adaptedSpot.landscapeBehavior)
        assertEquals(3, adaptedSpot.touchWidthPercent)
        assertEquals(null, adaptedSpot.landscapeGeometryOverride)
        assertTrue(adaptedSpot.geometryOverride!!.panelWidthPercent in 32..44)

        // GRID full-row span 99 preserved and col clamped within recomputed gridColumnCount
        val gridPage = out.pages.first()
        assertTrue(gridPage.gridColumnCount in 4..6)
        assertEquals(99, gridPage.components[0].gridSpanX)
        assertTrue(gridPage.components[1].gridCol in 0 until gridPage.gridColumnCount)
        NativeBackupCodec.validateState(out)

        // Tablet Portrait (760x1024dp) maps 396dp target into ~52%
        val portraitResult = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
            incoming = incoming,
            current = hostCurrent,
            sourceSummary = sourceSummary,
            hostProfile = tabletPortrait,
            mode = BackupCrossFormFactorMode.SMART_ADAPT
        )
        assertTrue(portraitResult.state.themeConfig.panelWidthPercent in 46..55)
        NativeBackupCodec.validateState(portraitResult.state)
    }

    @Test
    fun `smartAdapt maps narrow tablet backup to phone and handles heuristic contentOnly and exactClone`() {
        val tabletState = GlobalMinusOneState(
            themeConfig = ThemeConfig(panelWidthPercent = 34, accentColorHex = 0xFFAA1122),
            pages = listOf(PageConfig(id = "tab-p", name = "平板页"))
        )
        val tabletSummary = buildBackupSourceSummary(tabletState, BackupExportMode.FULL, tabletLandscape, 2f)
        val phoneHost = GlobalMinusOneState(
            themeConfig = ThemeConfig(panelWidthPercent = 78, panelHeightPercent = 96),
            triggerConfig = TriggerConfig(touchWidthPercent = 4),
            pages = listOf(PageConfig(id = "ph-p", name = "手机页"))
        )

        // Tablet -> Phone expands narrow 34% into phone-friendly 68..88%
        val phoneAdapted = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
            incoming = tabletState,
            current = phoneHost,
            sourceSummary = tabletSummary,
            hostProfile = phoneProfile,
            mode = BackupCrossFormFactorMode.SMART_ADAPT
        )
        assertTrue(phoneAdapted.assessment.isCrossFormFactor)
        assertTrue(phoneAdapted.state.themeConfig.panelWidthPercent in 68..88)

        // Legacy backup without exportSummary uses heuristic on tablet
        val legacyPhoneIncoming = GlobalMinusOneState(
            themeConfig = ThemeConfig(panelWidthPercent = 82, accentColorHex = 0xFF334455),
            advancedConfig = AdvancedConfig(autoCloseInLandscape = true),
            pages = listOf(PageConfig(id = "leg", name = "旧备份页"))
        )
        val heuristicResult = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
            incoming = legacyPhoneIncoming,
            current = GlobalMinusOneState(themeConfig = ThemeConfig(panelWidthPercent = 38)),
            sourceSummary = null,
            hostProfile = tabletLandscape,
            mode = BackupCrossFormFactorMode.SMART_ADAPT
        )
        assertTrue(heuristicResult.assessment.isCrossFormFactor)
        assertTrue(heuristicResult.assessment.detectedByHeuristic)
        assertTrue(heuristicResult.state.themeConfig.panelWidthPercent in 32..46)

        // CONTENT_ONLY_KEEP_HOST_LAYOUT preserves host geometry & triggers while migrating pages & colors
        val contentOnly = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
            incoming = legacyPhoneIncoming,
            current = GlobalMinusOneState(
                themeConfig = ThemeConfig(panelWidthPercent = 35, panelHeightPercent = 90),
                triggerConfig = TriggerConfig(touchWidthPercent = 2),
                triggerSpots = listOf(TriggerSpotConfig(id = "host-kept")),
                advancedConfig = AdvancedConfig(autoCloseInLandscape = false)
            ),
            sourceSummary = null,
            hostProfile = tabletLandscape,
            mode = BackupCrossFormFactorMode.CONTENT_ONLY_KEEP_HOST_LAYOUT
        ).state
        assertEquals(35, contentOnly.themeConfig.panelWidthPercent)
        assertEquals(90, contentOnly.themeConfig.panelHeightPercent)
        assertEquals(0xFF334455, contentOnly.themeConfig.accentColorHex)
        assertEquals(listOf("旧备份页"), contentOnly.pages.map { it.name })
        assertEquals("host-kept", contentOnly.triggerSpots.single().id)
        assertFalse(contentOnly.advancedConfig.autoCloseInLandscape)

        // EXACT_CLONE preserves exact incoming values
        val exact = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
            incoming = legacyPhoneIncoming,
            current = GlobalMinusOneState(themeConfig = ThemeConfig(panelWidthPercent = 35)),
            sourceSummary = null,
            hostProfile = tabletLandscape,
            mode = BackupCrossFormFactorMode.EXACT_CLONE
        ).state
        assertEquals(82, exact.themeConfig.panelWidthPercent)
        assertTrue(exact.advancedConfig.autoCloseInLandscape)
    }

    @Test
    fun `missing app inspection and recursive pruning removes uninstalled apps while keeping non-app and widgets`() {
        val state = GlobalMinusOneState(
            pages = listOf(
                PageConfig(
                    id = "main",
                    name = "主页",
                    layoutType = PageLayoutType.FREE,
                    components = listOf(
                        ComponentItem(id = "keep-app", type = ComponentType.APP_ICON, packageName = "com.installed.app", x = 0, y = 0, w = 8, h = 4),
                        ComponentItem(id = "drop-app", type = ComponentType.APP_ICON, packageName = "com.missing.one", x = 30, y = 0, w = 6, h = 4),
                        ComponentItem(id = "keep-note", type = ComponentType.NOTE_CARD, x = 0, y = 4, w = 16, h = 8),
                        ComponentItem(
                            id = "app-only-folder",
                            type = ComponentType.FOLDER,
                            containerComponents = listOf(
                                ComponentItem(id = "nested-miss", type = ComponentType.CUSTOM_SHORTCUT, packageName = "com.missing.two")
                            )
                        ),
                        ComponentItem(
                            id = "mixed-folder",
                            type = ComponentType.FOLDER,
                            containerActions = listOf(
                                QuickActionItem(title = "Dead", intentUri = "", packageName = "com.missing.three"),
                                QuickActionItem(title = "Alive", intentUri = "", packageName = "com.installed.app")
                            ),
                            containerComponents = listOf(
                                ComponentItem(id = "nested-miss2", type = ComponentType.STATIC_SHORTCUT, packageName = "com.missing.one"),
                                ComponentItem(id = "nested-todo", type = ComponentType.COUNTDOWN_CARD)
                            )
                        )
                    )
                )
            )
        )
        val installed = setOf("com.installed.app")
        val report = CrossFormFactorBackupAdapter.inspectMissingApps(state, installed)
        assertEquals(setOf("com.missing.one", "com.missing.two", "com.missing.three"), report.missingPackages)
        assertEquals(4, report.missingComponentCount)

        val pruned = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
            incoming = state,
            current = state,
            sourceSummary = null,
            hostProfile = tabletLandscape,
            installedPackages = installed,
            mode = BackupCrossFormFactorMode.EXACT_CLONE,
            skipMissingApps = true
        ).state
        val keptIds = pruned.pages.single().components.map { it.id }
        assertEquals(listOf("keep-app", "keep-note", "mixed-folder"), keptIds)
        val mixed = pruned.pages.single().components.last()
        assertEquals(listOf("Alive"), mixed.containerActions.map { it.title })
        assertEquals(listOf("nested-todo"), mixed.containerComponents.map { it.id })
    }

    @Test
    fun `companion floating window prefs are scaled for tablet and remain valid`() {
        val phonePrefs = mapOf(
            "gmo_ai_window_prefs" to mapOf(
                "wFrac" to BackupPreference("float", "0.92"),
                "hFrac" to BackupPreference("float", "0.90"),
                "xFrac" to BackupPreference("float", "0.04"),
                "yFrac" to BackupPreference("float", "0.05")
            ),
            "embedded_app_window_prefs" to mapOf(
                "pkg_com.demo" to BackupPreference("string", "0.05,0.10,0.92,0.90,0")
            )
        )
        val adapted = CrossFormFactorBackupAdapter.adaptCompanionPreferences(
            prefs = phonePrefs,
            hostProfile = tabletLandscape,
            sourceSummary = BackupSourceSummary(sourceWidthDp = 412, sourceHeightDp = 915, sourceSmallestWidthDp = 412, sourceFormFactor = ScreenFormFactor.PHONE.name),
            mode = BackupCrossFormFactorMode.SMART_ADAPT
        )
        CompanionBackupRegistry.validateCompanionPrefs(adapted)
        val aiW = adapted.getValue("gmo_ai_window_prefs").getValue("wFrac").value.toFloat()
        val embW = adapted.getValue("embedded_app_window_prefs").getValue("pkg_com.demo").value.split(',')[2].toFloat()
        assertTrue("AI floating window should scale below 0.6 on expanded tablet, got $aiW", aiW <= 0.57f)
        assertTrue("Embedded app floating window should scale below 0.6 on expanded tablet, got $embW", embW <= 0.57f)
    }

    @Test
    fun `ignoreLargeScreenWidthCap setting is synchronized across theme patch and search index`() {
        val patched = applyThemePatch(ThemeConfig(), buildJsonObject { put("ignoreLargeScreenWidthCap", true) })
        assertTrue(patched.ignoreLargeScreenWidthCap)
        assertTrue(SettingsSearchIndex.entries.any { it.id == "theme_ignore_large_screen_width_cap" })
    }
}
