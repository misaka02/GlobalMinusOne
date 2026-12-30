package com.example.globalminusone.backup

import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.PanelGeometryOverride
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.backup.BackupCrossFormFactorMode
import com.example.globalminusone.data.backup.BackupExportMode
import com.example.globalminusone.data.backup.BackupSourceSummary
import com.example.globalminusone.data.backup.CrossFormFactorBackupAdapter
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.buildBackupSourceSummary
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.ScreenFormFactorPolicy
import com.example.globalminusone.data.policy.TriggerSpotBindingMode
import com.example.globalminusone.data.policy.TriggerSpotConfig
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RelativeGeometryBackupAdapterTest {

    private val phoneProfile = ScreenFormFactorPolicy.resolveFromDp(412f, 915f, 412f)
    private val tabletLandscape = ScreenFormFactorPolicy.resolveFromDp(1138f, 712f, 712f)
    private val tabletPortrait = ScreenFormFactorPolicy.resolveFromDp(712f, 1138f, 712f)

    @Test
    fun backupSourceSummary_exportsRelativePositionAndPhysicalPanelDp_andDecodesLegacy() {
        val state = GlobalMinusOneState(
            themeConfig = ThemeConfig(
                panelWidthPercent = 75,
                panelHeightPercent = 48,
                panelHorizontalOffsetPercent = 50,
                panelVerticalPositionPercent = 100,
                edgeMarginPercent = 5
            ),
            triggerConfig = TriggerConfig(defaultShowSide = ShowSideMode.RIGHT)
        )
        val summary = buildBackupSourceSummary(state, BackupExportMode.FULL, phoneProfile, 2.625f)
        assertEquals(50, summary.panelHorizontalOffsetPercent)
        assertEquals(100, summary.panelVerticalPositionPercent)
        assertEquals(5, summary.edgeMarginPercent)
        assertEquals(ShowSideMode.RIGHT.name, summary.defaultShowSide)
        assertEquals(309, summary.sourcePanelWidthDp)
        assertEquals(439, summary.sourcePanelHeightDp)

        val roundTrip = NativeBackupCodec.json.decodeFromString<BackupSourceSummary>(
            NativeBackupCodec.json.encodeToString(summary)
        )
        assertEquals(summary, roundTrip)

        val legacy = NativeBackupCodec.json.decodeFromString<BackupSourceSummary>(
            """{"panelWidthPercent":75,"panelHeightPercent":48,"exportMode":"FULL"}"""
        )
        assertEquals(0, legacy.panelHorizontalOffsetPercent)
        assertEquals(50, legacy.panelVerticalPositionPercent)
        assertEquals(0, legacy.edgeMarginPercent)
        assertEquals(0, legacy.sourcePanelWidthDp)
    }

    @Test
    fun smartAdapt_preservesCenteredAndFloatingHorizontalOffsets_insteadOfZeroing() {
        val centeredIncoming = GlobalMinusOneState(
            themeConfig = ThemeConfig(
                panelWidthPercent = 70,
                panelHeightPercent = 96,
                panelHorizontalOffsetPercent = 50,
                panelVerticalPositionPercent = 50,
                edgeMarginPercent = 0
            )
        )
        val summary = buildBackupSourceSummary(centeredIncoming, BackupExportMode.FULL, phoneProfile, 2.625f)
        val centeredOut = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
            incoming = centeredIncoming,
            current = GlobalMinusOneState(),
            sourceSummary = summary,
            hostProfile = tabletLandscape,
            mode = BackupCrossFormFactorMode.SMART_ADAPT
        ).state
        assertEquals(50, centeredOut.themeConfig.panelHorizontalOffsetPercent)
        assertEquals(50, centeredOut.themeConfig.landscapeGeometryOverride!!.panelHorizontalOffsetPercent)
        assertEquals(0, centeredOut.themeConfig.edgeMarginPercent)
        assertEquals(0, centeredOut.themeConfig.landscapeGeometryOverride!!.edgeMarginPercent)

        val floatingIncoming = centeredIncoming.copy(
            themeConfig = centeredIncoming.themeConfig.copy(panelHorizontalOffsetPercent = 20, edgeMarginPercent = 5)
        )
        val floatingSummary = buildBackupSourceSummary(floatingIncoming, BackupExportMode.FULL, phoneProfile, 2.625f)
        val floatingOut = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
            incoming = floatingIncoming,
            current = GlobalMinusOneState(),
            sourceSummary = floatingSummary,
            hostProfile = tabletLandscape,
            mode = BackupCrossFormFactorMode.SMART_ADAPT
        ).state
        assertTrue(
            "Portrait offset should stay floating (~8..15%), got ${floatingOut.themeConfig.panelHorizontalOffsetPercent}",
            floatingOut.themeConfig.panelHorizontalOffsetPercent in 5..18
        )
        assertTrue(
            "Landscape offset should stay floating (~2..8%), got ${floatingOut.themeConfig.landscapeGeometryOverride!!.panelHorizontalOffsetPercent}",
            floatingOut.themeConfig.landscapeGeometryOverride!!.panelHorizontalOffsetPercent in 2..10
        )
        // Edge margin 5% on 412dp (~20.6dp) -> portrait 712dp (~3%), landscape 1138dp (~2%)
        assertEquals(3, floatingOut.themeConfig.edgeMarginPercent)
        assertEquals(2, floatingOut.themeConfig.landscapeGeometryOverride!!.edgeMarginPercent)
    }

    @Test
    fun smartAdapt_preservesCompactPanelHeightAspectRatioAndVerticalAnchor() {
        val compactIncoming = GlobalMinusOneState(
            themeConfig = ThemeConfig(
                panelWidthPercent = 75,
                panelHeightPercent = 48,
                panelHorizontalOffsetPercent = 0,
                panelVerticalPositionPercent = 100,
                edgeMarginPercent = 2
            ),
            subPanels = listOf(
                SubPanelConfig(
                    id = "sp-compact",
                    name = "紧凑浮窗",
                    inheritGeometry = false,
                    panelWidthPercent = 72,
                    panelHeightPercent = 45,
                    panelHorizontalOffsetPercent = 50,
                    panelVerticalPositionPercent = 85,
                    edgeMarginPercent = 5
                )
            ),
            triggerSpots = listOf(
                TriggerSpotConfig(
                    id = "spot-compact",
                    name = "独立紧凑面板",
                    edge = TriggerPosition.RIGHT,
                    bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL,
                    geometryOverride = PanelGeometryOverride(
                        panelWidthPercent = 74,
                        panelHeightPercent = 46,
                        panelHorizontalOffsetPercent = 50,
                        panelVerticalPositionPercent = 100,
                        edgeMarginPercent = 5
                    )
                )
            )
        )
        val summary = buildBackupSourceSummary(compactIncoming, BackupExportMode.FULL, phoneProfile, 2.625f)
        val result = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
            incoming = compactIncoming,
            current = GlobalMinusOneState(),
            sourceSummary = summary,
            hostProfile = tabletLandscape,
            mode = BackupCrossFormFactorMode.SMART_ADAPT
        ).state

        // Main panel: 48% compact height on phone should NOT be stretched to 68%+ on tablet portrait
        assertTrue(
            "Compact portrait height should stay ~44..56%, got ${result.themeConfig.panelHeightPercent}",
            result.themeConfig.panelHeightPercent in 42..58
        )
        val landOvr = result.themeConfig.landscapeGeometryOverride!!
        assertTrue(
            "Compact landscape height should preserve aspect (~70..84%), got ${landOvr.panelHeightPercent}",
            landOvr.panelHeightPercent in 66..84
        )
        assertEquals(100, result.themeConfig.panelVerticalPositionPercent)
        assertEquals(100, landOvr.panelVerticalPositionPercent)
        assertEquals(0, result.themeConfig.panelHorizontalOffsetPercent)
        assertEquals(0, landOvr.panelHorizontalOffsetPercent)

        // SubPanel & Independent TriggerSpot preserve centered offset, vertical anchor, compact height & margin
        val sp = result.subPanels.single()
        assertEquals(50, sp.panelHorizontalOffsetPercent)
        assertEquals(50, sp.landscapeGeometryOverride!!.panelHorizontalOffsetPercent)
        assertEquals(85, sp.panelVerticalPositionPercent)
        assertTrue("SubPanel compact portrait height got ${sp.panelHeightPercent}", sp.panelHeightPercent in 40..56)
        assertEquals(3, sp.edgeMarginPercent)
        assertEquals(2, sp.landscapeGeometryOverride!!.edgeMarginPercent)

        val spot = result.triggerSpots.single()
        val spotGeo = spot.geometryOverride!!
        val spotLand = spot.landscapeGeometryOverride!!
        assertEquals(50, spotGeo.panelHorizontalOffsetPercent)
        assertEquals(50, spotLand.panelHorizontalOffsetPercent)
        assertEquals(100, spotGeo.panelVerticalPositionPercent)
        assertTrue("Spot compact portrait height got ${spotGeo.panelHeightPercent}", spotGeo.panelHeightPercent in 40..56)
        assertEquals(3, spotGeo.edgeMarginPercent)
        assertEquals(2, spotLand.edgeMarginPercent)
        NativeBackupCodec.validateState(result)
    }

    @Test
    fun smartAdapt_tabletWithLandscapeOverrideToPhone_usesConsistentPortraitRefWidth() {
        val tabletState = GlobalMinusOneState(
            themeConfig = ThemeConfig(
                panelWidthPercent = 56,
                panelHeightPercent = 90,
                landscapeGeometryOverride = PanelGeometryOverride(
                    panelWidthPercent = 35,
                    panelHeightPercent = 94
                )
            ),
            pages = listOf(
                PageConfig(
                    id = "p-tablet",
                    name = "平板页",
                    layoutType = PageLayoutType.GRID,
                    gridColumnCount = 4,
                    gridItemSizeDp = 72,
                    gridIconSizeDp = 44
                )
            )
        )
        val summary = buildBackupSourceSummary(tabletState, BackupExportMode.FULL, tabletLandscape, 2f)
        val assessment = CrossFormFactorBackupAdapter.assess(tabletState, summary, phoneProfile)
        // Base portrait theme 56% of 712dp = ~399dp (not 56% of 1138dp = 637dp!)
        assertEquals(399, assessment.sourcePanelWidthDp)
        val adapted = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
            incoming = tabletState,
            current = GlobalMinusOneState(),
            sourceSummary = summary,
            hostProfile = phoneProfile,
            mode = BackupCrossFormFactorMode.SMART_ADAPT
        )
        assertNotNull(adapted.state.pages.single())
        assertEquals(4, adapted.state.pages.single().gridColumnCount)
        assertTrue(adapted.state.themeConfig.panelWidthPercent in 70..88)
        assertTrue(
            "Icon size should scale proportionally (~34..42dp), got ${adapted.state.pages.single().gridIconSizeDp}",
            adapted.state.pages.single().gridIconSizeDp in 32..44
        )
    }

    @Test
    fun smartAdapt_useCurrentHostPanelWidth_coversInheritedGeometrySubPanelPages() {
        val incoming = GlobalMinusOneState(
            themeConfig = ThemeConfig(panelWidthPercent = 80),
            subPanels = listOf(
                SubPanelConfig(id = "sp-inherit", name = "继承主面板", inheritGeometry = true)
            ),
            pages = listOf(
                PageConfig(
                    id = "p-sub",
                    name = "子面板页",
                    subPanelId = "sp-inherit",
                    layoutType = PageLayoutType.GRID,
                    gridColumnCount = 4,
                    gridItemSizeDp = 58,
                    gridIconSizeDp = 36,
                    components = listOf(ComponentItem(type = ComponentType.APP_ICON, title = "A", packageName = "a.b"))
                )
            ),
            advancedConfig = AdvancedConfig(gridColumns = 32)
        )
        val narrowCurrent = GlobalMinusOneState(themeConfig = ThemeConfig(panelWidthPercent = 30))
        val wideCurrent = GlobalMinusOneState(themeConfig = ThemeConfig(panelWidthPercent = 66))
        val summary = buildBackupSourceSummary(incoming, BackupExportMode.SELECTED_PAGES, phoneProfile, 2.625f)

        val narrowOut = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
            incoming = incoming, current = narrowCurrent, sourceSummary = summary,
            hostProfile = tabletPortrait, mode = BackupCrossFormFactorMode.SMART_ADAPT,
            useCurrentHostPanelWidth = true
        ).state
        val wideOut = CrossFormFactorBackupAdapter.adaptBackupForHostDevice(
            incoming = incoming, current = wideCurrent, sourceSummary = summary,
            hostProfile = tabletPortrait, mode = BackupCrossFormFactorMode.SMART_ADAPT,
            useCurrentHostPanelWidth = true
        ).state
        assertTrue(
            "Inherited subPanel page should scale differently for narrow (${narrowOut.pages.single().gridItemSizeDp}) vs wide (${wideOut.pages.single().gridItemSizeDp}) host",
            wideOut.pages.single().gridItemSizeDp > narrowOut.pages.single().gridItemSizeDp
        )
    }
}
