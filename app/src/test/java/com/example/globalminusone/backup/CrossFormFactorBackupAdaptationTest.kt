package com.example.globalminusone.backup

import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ConfigProfile
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.PanelGeometryOverride
import com.example.globalminusone.data.QuickActionItem
import com.example.globalminusone.data.ShowSideMode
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

class CrossFormFactorBackupAdaptationTest {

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
        val profileSnapState = GlobalMinusOneState(
            themeConfig = ThemeConfig(panelWidthPercent = 82, panelHeightPercent = 100),
            advancedConfig = AdvancedConfig(autoCloseInLandscape = true),
            pages = listOf(
                PageConfig(id = "prof-grid", name = "方案网格", layoutType = PageLayoutType.GRID, gridColumnCount = 4, gridItemSizeDp = 58, gridIconSizeDp = 36)
            )
        )
        val incoming = GlobalMinusOneState(
            themeConfig = ThemeConfig(
                panelWidthPercent = 80,
                panelHeightPercent = 100,
                panelHorizontalOffsetPercent = 8,
                cardSpacingDp = 10,
                landscapeGeometryOverride = PanelGeometryOverride(50, 95, 0, 50, 2)
            ),
            advancedConfig = AdvancedConfig(autoCloseInLandscape = true, gridColumns = 32, heightUnitDp = 12),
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
                    gridItemSizeDp = 58,
                    gridIconSizeDp = 36,
                    gridItemGapDp = 8,
                    gridRowGapDp = 10,
                    components = listOf(
                        ComponentItem(id = "wide", type = ComponentType.HITOKOTO_CARD, gridSpanX = 99),
                        ComponentItem(id = "c2", type = ComponentType.APP_ICON, packageName = "com.keep", gridCol = 3, gridRow = 1, gridSpanX = 2),
                        ComponentItem(
                            id = "box",
                            type = ComponentType.CONTAINER_BOX,
                            containerColumns = 4,
                            containerItemSizeDp = 64,
                            containerIconSizeDp = 36,
                            containerItemGapDp = 8
                        )
                    )
                ),
                PageConfig(
                    id = "p-auto-grid",
                    name = "旧自动列网格",
                    layoutType = PageLayoutType.GRID,
                    gridColumnCount = 0,
                    gridItemSizeDp = 58,
                    gridItemGapDp = 8
                ),
                PageConfig(id = "p-sub", name = "副页", subPanelId = subPanelId, layoutType = PageLayoutType.LINEAR)
            ),
            profiles = listOf(
                ConfigProfile(
                    id = "prof-1",
                    name = "手机工作方案",
                    stateJson = NativeBackupCodec.json.encodeToString(profileSnapState)
                )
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
        assertEquals(330, landscapeResult.assessment.sourcePanelWidthDp)
        val out = landscapeResult.state
        // Dual-orientation widths: portrait against 712dp (~54..62%), landscape override against 1138dp (~34..40%)
        assertTrue("portrait pct=${out.themeConfig.panelWidthPercent}", out.themeConfig.panelWidthPercent in 52..64)
        assertTrue(out.themeConfig.panelHeightPercent in 68..92)
        val landOvr = out.themeConfig.landscapeGeometryOverride!!
        assertTrue("landscape pct=${landOvr.panelWidthPercent}", landOvr.panelWidthPercent in 32..42)
        assertTrue(landOvr.panelHeightPercent in 82..98)
        assertFalse(out.themeConfig.ignoreLargeScreenWidthCap)
        assertFalse(out.advancedConfig.autoCloseInLandscape)
        assertFalse(out.triggerConfig.hideInLandscape)
        assertEquals(LandscapeTriggerBehavior.ALLOW_DIRECT, out.triggerConfig.landscapeBehavior)
        // Rotating tablet between portrait (712x1138) and landscape (1138x712) keeps near-identical physical width!
        val renderedPortrait = resolvePanelAnchorBounds(
            PanelGeometryInput(1424f, 2276f, out.themeConfig, PanelAnchor.LEFT, density = 2f, smallestWidthDp = 712f, isLandscape = false, isLargeScreen = true)
        )
        val renderedLandscape = resolvePanelAnchorBounds(
            PanelGeometryInput(2276f, 1424f, out.themeConfig, PanelAnchor.LEFT, density = 2f, smallestWidthDp = 712f, isLandscape = true, isLargeScreen = true)
        )
        assertTrue(
            "Tablet portrait (${renderedPortrait.width / 2f}dp) & landscape (${renderedLandscape.width / 2f}dp) widths should stay close",
            kotlin.math.abs(renderedPortrait.width - renderedLandscape.width) <= 32f
        )

        // SubPanel and INDEPENDENT_PANEL TriggerSpot both carry dual-orientation portrait + landscape overrides
        val adaptedSub = out.subPanels.single()
        assertTrue(adaptedSub.panelWidthPercent in 52..64)
        assertTrue(adaptedSub.landscapeGeometryOverride!!.panelWidthPercent in 32..42)
        assertTrue(adaptedSub.themeOverride!!.panelWidthPercent in 52..66)
        assertTrue(adaptedSub.themeOverride!!.landscapeGeometryOverride!!.panelWidthPercent in 32..44)
        val adaptedSpot = out.triggerSpots.single()
        assertEquals("spot-indep", adaptedSpot.id)
        assertEquals(LandscapeTriggerBehavior.ALLOW_DIRECT, adaptedSpot.landscapeBehavior)
        assertEquals(3, adaptedSpot.touchWidthPercent)
        assertTrue(adaptedSpot.geometryOverride!!.panelWidthPercent in 52..64)
        assertTrue(adaptedSpot.landscapeGeometryOverride!!.panelWidthPercent in 32..42)

        // GRID page strictly preserves original 4 columns, component topology, and scales cell/icon/gap/container proportionally
        val gridPage = out.pages.first { it.id == "p-grid" }
        assertEquals(4, gridPage.gridColumnCount)
        assertTrue("gridItemSizeDp should scale up from 58, got ${gridPage.gridItemSizeDp}", gridPage.gridItemSizeDp > 58)
        assertTrue("gridIconSizeDp should scale up from 36, got ${gridPage.gridIconSizeDp}", gridPage.gridIconSizeDp > 36)
        assertTrue("gridItemGapDp should scale up from 8, got ${gridPage.gridItemGapDp}", gridPage.gridItemGapDp >= 9)
        assertEquals(99, gridPage.components[0].gridSpanX)
        assertEquals(3, gridPage.components[1].gridCol)
        assertEquals(1, gridPage.components[1].gridRow)
        assertEquals(2, gridPage.components[1].gridSpanX)
        val adaptedBox = gridPage.components[2]
        assertEquals(4, adaptedBox.containerColumns)
        assertTrue(adaptedBox.containerItemSizeDp > 64)
        assertTrue(adaptedBox.containerIconSizeDp > 36)

        // Legacy auto-column GRID page (gridColumnCount == 0) locks its phone column count (4) so rows stay intact
        val autoGridPage = out.pages.first { it.id == "p-auto-grid" }
        assertEquals(4, autoGridPage.gridColumnCount)
        assertTrue(autoGridPage.gridItemSizeDp > 58)

        // FREE heightUnitDp and LINEAR cardSpacingDp scale proportionally
        assertTrue("heightUnitDp should scale up from 12, got ${out.advancedConfig.heightUnitDp}", out.advancedConfig.heightUnitDp > 12)
        assertTrue("cardSpacingDp should scale up from 10, got ${out.themeConfig.cardSpacingDp}", out.themeConfig.cardSpacingDp > 10)

        // Profiles snapshot inside backup is also adapted so switching profile won't revert to phone width
        val adaptedProfile = NativeBackupCodec.json.decodeFromString<GlobalMinusOneState>(out.profiles.single().stateJson)
        assertTrue(adaptedProfile.themeConfig.panelWidthPercent in 52..66)
        assertTrue(adaptedProfile.themeConfig.landscapeGeometryOverride!!.panelWidthPercent in 32..44)
        assertEquals(4, adaptedProfile.pages.single().gridColumnCount)
        assertFalse(adaptedProfile.advancedConfig.autoCloseInLandscape)
        NativeBackupCodec.validateState(out)

        // Tablet Portrait (760x1024dp) maps 412dp target into ~54% portrait and ~40% landscape
        val portraitResult = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
            incoming = incoming,
            current = hostCurrent,
            sourceSummary = sourceSummary,
            hostProfile = tabletPortrait,
            mode = BackupCrossFormFactorMode.SMART_ADAPT
        )
        assertTrue(portraitResult.state.themeConfig.panelWidthPercent in 50..60)
        assertTrue(portraitResult.state.themeConfig.landscapeGeometryOverride!!.panelWidthPercent in 36..44)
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

        // Legacy backup without exportSummary uses heuristic on tablet (even with width < 65% and no hide flags)
        val legacyPhoneIncoming = GlobalMinusOneState(
            themeConfig = ThemeConfig(panelWidthPercent = 58, accentColorHex = 0xFF334455),
            advancedConfig = AdvancedConfig(autoCloseInLandscape = false),
            pages = listOf(PageConfig(id = "leg", name = "旧备份页", layoutType = PageLayoutType.GRID, gridColumnCount = 4))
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
        assertTrue(heuristicResult.state.themeConfig.panelWidthPercent in 48..62)
        assertTrue(heuristicResult.state.themeConfig.landscapeGeometryOverride!!.panelWidthPercent in 30..40)
        assertEquals(4, heuristicResult.state.pages.single().gridColumnCount)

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
        assertEquals(58, exact.themeConfig.panelWidthPercent)
        assertFalse(exact.advancedConfig.autoCloseInLandscape)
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

        // GRID page compaction clears stale pinned gridCol/gridRow after pruning, and counts/prunes APP_WIDGET optionally
        val gridWithWidget = GlobalMinusOneState(
            pages = listOf(
                PageConfig(
                    id = "g-prune",
                    name = "网格页",
                    layoutType = PageLayoutType.GRID,
                    gridColumnCount = 4,
                    components = listOf(
                        ComponentItem(id = "miss-a", type = ComponentType.APP_ICON, packageName = "com.missing.one", gridCol = 0, gridRow = 0),
                        ComponentItem(id = "keep-b", type = ComponentType.APP_ICON, packageName = "com.installed.app", gridCol = 1, gridRow = 0),
                        ComponentItem(id = "w1", type = ComponentType.APP_WIDGET, gridCol = 2, gridRow = 0)
                    )
                )
            )
        )
        val widgetReport = CrossFormFactorBackupAdapter.inspectMissingApps(gridWithWidget, installed, crossDevice = true)
        assertEquals(1, widgetReport.missingComponentCount)
        assertEquals(1, widgetReport.invalidWidgetCount)

        val prunedKeepWidget = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
            incoming = gridWithWidget,
            current = gridWithWidget,
            sourceSummary = null,
            hostProfile = tabletLandscape,
            installedPackages = installed,
            mode = BackupCrossFormFactorMode.EXACT_CLONE,
            skipMissingApps = true,
            skipInvalidWidgets = false
        ).state
        assertEquals(listOf("keep-b", "w1"), prunedKeepWidget.pages.single().components.map { it.id })
        assertEquals(-1, prunedKeepWidget.pages.single().components.first().gridCol)

        val prunedDropWidget = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
            incoming = gridWithWidget,
            current = gridWithWidget,
            sourceSummary = null,
            hostProfile = tabletLandscape,
            installedPackages = installed,
            mode = BackupCrossFormFactorMode.EXACT_CLONE,
            skipMissingApps = true,
            skipInvalidWidgets = true
        ).state
        assertEquals(listOf("keep-b"), prunedDropWidget.pages.single().components.map { it.id })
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

    @Test
    fun `bottom docked backup assessment matches smartAdapt portrait and landscape widths across form factors`() {
        val phoneBottom = GlobalMinusOneState(
            themeConfig = ThemeConfig(panelWidthPercent = 94, panelHeightPercent = 62),
            triggerConfig = TriggerConfig(
                triggerPosition = TriggerPosition.BOTTOM,
                defaultShowSide = ShowSideMode.BOTTOM
            ),
            pages = listOf(PageConfig(id = "bottom-p", name = "底部页"))
        )
        val phoneSummary = buildBackupSourceSummary(phoneBottom, BackupExportMode.FULL, phoneProfile, 2.625f)
        val hostTablet = GlobalMinusOneState(themeConfig = ThemeConfig(panelWidthPercent = 36))

        // Phone bottom drawer -> Tablet landscape
        val assessLand = CrossFormFactorBackupAdapter.assess(phoneBottom, phoneSummary, tabletLandscape)
        val adaptLand = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
            incoming = phoneBottom,
            current = hostTablet,
            sourceSummary = phoneSummary,
            hostProfile = tabletLandscape,
            mode = BackupCrossFormFactorMode.SMART_ADAPT
        )
        assertEquals(
            "Assessment portrait % must match SMART_ADAPT persisted portrait %",
            adaptLand.state.themeConfig.panelWidthPercent,
            assessLand.adaptedPortraitWidthPercent
        )
        assertEquals(
            "Assessment landscape % must match SMART_ADAPT persisted landscape %",
            adaptLand.state.themeConfig.landscapeGeometryOverride!!.panelWidthPercent,
            assessLand.adaptedLandscapeWidthPercent
        )
        assertEquals(
            "Active assessment % on landscape tablet must match landscape override %",
            adaptLand.state.themeConfig.landscapeGeometryOverride!!.panelWidthPercent,
            assessLand.adaptedPanelWidthPercent
        )
        assertTrue("Bottom panel portrait % should use bottom branch (65..92), got ${assessLand.adaptedPortraitWidthPercent}", assessLand.adaptedPortraitWidthPercent in 65..92)
        assertTrue("Bottom panel landscape % should use bottom branch (48..72), got ${assessLand.adaptedLandscapeWidthPercent}", assessLand.adaptedLandscapeWidthPercent in 48..72)

        // FOLLOW_TRIGGER on TriggerPosition.BOTTOM also uses bottom branch consistently
        val followBottom = phoneBottom.copy(
            triggerConfig = TriggerConfig(
                triggerPosition = TriggerPosition.BOTTOM,
                defaultShowSide = ShowSideMode.FOLLOW_TRIGGER
            )
        )
        val assessFollow = CrossFormFactorBackupAdapter.assess(followBottom, phoneSummary, tabletPortrait)
        val adaptFollow = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
            incoming = followBottom,
            current = hostTablet,
            sourceSummary = phoneSummary,
            hostProfile = tabletPortrait,
            mode = BackupCrossFormFactorMode.SMART_ADAPT
        )
        assertEquals(adaptFollow.state.themeConfig.panelWidthPercent, assessFollow.adaptedPortraitWidthPercent)
        assertEquals(adaptFollow.state.themeConfig.landscapeGeometryOverride!!.panelWidthPercent, assessFollow.adaptedLandscapeWidthPercent)
        assertEquals(adaptFollow.state.themeConfig.panelWidthPercent, assessFollow.adaptedPanelWidthPercent)

        // Tablet bottom drawer -> Phone
        val tabletBottom = GlobalMinusOneState(
            themeConfig = ThemeConfig(panelWidthPercent = 56, panelHeightPercent = 60),
            triggerConfig = TriggerConfig(defaultShowSide = ShowSideMode.BOTTOM),
            pages = listOf(PageConfig(id = "tab-bottom", name = "平板底部页"))
        )
        val tabletSummary = buildBackupSourceSummary(tabletBottom, BackupExportMode.FULL, tabletLandscape, 2f)
        val assessPhone = CrossFormFactorBackupAdapter.assess(tabletBottom, tabletSummary, phoneProfile)
        val adaptPhone = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
            incoming = tabletBottom,
            current = GlobalMinusOneState(themeConfig = ThemeConfig(panelWidthPercent = 80)),
            sourceSummary = tabletSummary,
            hostProfile = phoneProfile,
            mode = BackupCrossFormFactorMode.SMART_ADAPT
        )
        assertEquals(adaptPhone.state.themeConfig.panelWidthPercent, assessPhone.adaptedPortraitWidthPercent)
        assertEquals(adaptPhone.state.themeConfig.panelWidthPercent, assessPhone.adaptedPanelWidthPercent)
        assertTrue("Bottom panel on phone should stay in 86..98%, got ${assessPhone.adaptedPortraitWidthPercent}", assessPhone.adaptedPortraitWidthPercent in 86..98)
    }
}
