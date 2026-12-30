package com.example.globalminusone.data

import com.example.globalminusone.data.backup.CrossFormFactorPageScaler
import com.example.globalminusone.data.operations.SubPanelTemplate
import com.example.globalminusone.data.policy.FloatingPodStyleSpec
import com.example.globalminusone.data.policy.KeyboardCardLayout
import com.example.globalminusone.data.policy.PRIMARY_BALL_SPOT_ID
import com.example.globalminusone.data.policy.PanelBounds
import com.example.globalminusone.data.policy.TriggerModeProfilePolicy
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.data.policy.applySuspensionBallConfigUpdate
import com.example.globalminusone.data.policy.arrangeContainerChildren
import com.example.globalminusone.data.policy.arrangePageGridComponents
import com.example.globalminusone.data.policy.componentDisplayHeightDp
import com.example.globalminusone.data.policy.computeGridRowBands
import com.example.globalminusone.data.policy.containerActionGeometry
import com.example.globalminusone.data.policy.containerGridChildBounds
import com.example.globalminusone.data.policy.containerGridContentWidthDp
import com.example.globalminusone.data.policy.containerPopupHeightDp
import com.example.globalminusone.data.policy.containerPopupWidthDp
import com.example.globalminusone.data.policy.normalizedPanelGeometry
import com.example.globalminusone.data.policy.resizedPageGridSpan
import com.example.globalminusone.data.policy.resolveCardTextHex
import com.example.globalminusone.data.policy.resolveComponentVertical
import com.example.globalminusone.data.policy.resolveDetachedCandidateWidthDp
import com.example.globalminusone.data.policy.resolveEffectivePodSizeDp
import com.example.globalminusone.data.policy.resolveGridDropCellWithHysteresis
import com.example.globalminusone.data.policy.resolveKeyboardPodDimensions
import com.example.globalminusone.data.policy.resolveLinearDragOrder
import com.example.globalminusone.data.policy.resolveSpotOpenAnchor
import com.example.globalminusone.data.policy.spotToSuspensionBallConfig
import com.example.globalminusone.data.policy.spotToTriggerConfig
import com.example.globalminusone.data.policy.syncTriggerSpotsFromSuspensionBallConfig
import com.example.globalminusone.data.policy.themeForPanelAnchorBounds
import com.example.globalminusone.data.storage.ConfigurationStateValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyBoundsAndValidationHardeningTest {

    private fun baseValidState(templates: List<SubPanelTemplate>): GlobalMinusOneState =
        GlobalMinusOneState(
            pages = listOf(PageConfig(id = "main-1", name = "Main")),
            subPanelLibrary = templates
        )

    @Test
    fun validatorRejectsOutOfBoundsSubPanelLibraryPagesAndComponents() {
        // Valid template with valid page + empty-pages template are both accepted.
        val valid = baseValidState(
            listOf(
                SubPanelTemplate(
                    id = "tpl-ok",
                    name = "Valid",
                    pages = listOf(
                        PageConfig(
                            id = "tpl-p1",
                            name = "P1",
                            gridColumnCount = 4,
                            gridRowCount = 6,
                            gridIconSizeDp = 48,
                            gridItemGapDp = 8,
                            gridRowGapDp = ROW_GAP_INHERIT,
                            components = listOf(ComponentItem(id = "c1", type = ComponentType.APP_ICON, x = 0, y = 0, w = 8, h = 8))
                        )
                    )
                ),
                SubPanelTemplate(id = "tpl-empty", name = "Empty", pages = emptyList())
            )
        )
        ConfigurationStateValidator.validateFullState(valid)

        val badTemplates = listOf(
            SubPanelTemplate(id = "bad-cols", name = "BadCols", pages = listOf(PageConfig(id = "p1", name = "P1", gridColumnCount = 13))),
            SubPanelTemplate(id = "bad-rows", name = "BadRows", pages = listOf(PageConfig(id = "p1", name = "P1", gridRowCount = 25))),
            SubPanelTemplate(id = "bad-icon", name = "BadIcon", pages = listOf(PageConfig(id = "p1", name = "P1", gridIconSizeDp = 250))),
            SubPanelTemplate(id = "bad-gap", name = "BadGap", pages = listOf(PageConfig(id = "p1", name = "P1", gridItemGapDp = 99))),
            SubPanelTemplate(id = "bad-rgap", name = "BadRGap", pages = listOf(PageConfig(id = "p1", name = "P1", gridRowGapDp = -99))),
            SubPanelTemplate(id = "bad-pid", name = "BlankPid", pages = listOf(PageConfig(id = "  ", name = "P1"))),
            SubPanelTemplate(id = "dup-pid", name = "DupPid", pages = listOf(PageConfig(id = "same", name = "P1"), PageConfig(id = "same", name = "P2"))),
            SubPanelTemplate(
                id = "bad-comp-w",
                name = "BadW",
                pages = listOf(PageConfig(id = "p1", name = "P1", components = listOf(ComponentItem(id = "c1", type = ComponentType.APP_ICON, w = 0, h = 8))))
            ),
            SubPanelTemplate(
                id = "bad-comp-x",
                name = "BadX",
                pages = listOf(PageConfig(id = "p1", name = "P1", components = listOf(ComponentItem(id = "c1", type = ComponentType.APP_ICON, x = -1, w = 8, h = 8))))
            ),
            SubPanelTemplate(
                id = "bad-cont-icon",
                name = "BadContIcon",
                pages = listOf(PageConfig(id = "p1", name = "P1", components = listOf(ComponentItem(id = "c1", type = ComponentType.CONTAINER_BOX, containerIconSizeDp = 300))))
            ),
            SubPanelTemplate(
                id = "bad-cont-pad",
                name = "BadContPad",
                pages = listOf(PageConfig(id = "p1", name = "P1", components = listOf(ComponentItem(id = "c1", type = ComponentType.CONTAINER_BOX, containerItemPaddingVerticalDp = 64))))
            ),
            SubPanelTemplate(
                id = "bad-cont-lgap",
                name = "BadContLGap",
                pages = listOf(PageConfig(id = "p1", name = "P1", components = listOf(ComponentItem(id = "c1", type = ComponentType.CONTAINER_BOX, containerIconLabelGapDp = 99))))
            )
        )
        badTemplates.forEach { bad ->
            val res = runCatching { ConfigurationStateValidator.validateFullState(baseValidState(listOf(bad))) }
            assertTrue("Expected template ${bad.id} to be rejected", res.isFailure)
        }
    }

    @Test
    fun triggerSpotSyncPreservesPosXWhenDisablingSnapAndHandlesNaNAndInfinity() {
        val initialBall = SuspensionBallConfig(snapToEdge = true, posXPercent = 0.98f, posYPercent = 0.50f)
        val primarySpot = TriggerSpotConfig(
            id = PRIMARY_BALL_SPOT_ID,
            spotType = TriggerSpotType.FLOATING_BALL,
            ballAutoSnap = true,
            ballPosXPercent = 0.98f,
            ballPosYPercent = 0.50f
        )
        val state = GlobalMinusOneState(
            suspensionBallConfig = initialBall,
            triggerSpots = listOf(primarySpot)
        )

        // Turning snap OFF while moving both X and Y must NOT drop posXPercent.
        val unsnappedSpots = syncTriggerSpotsFromSuspensionBallConfig(
            state,
            initialBall.copy(snapToEdge = false, posXPercent = 0.35f, posYPercent = 0.25f)
        )
        assertEquals(0.35f, unsnappedSpots.single().ballPosXPercent, 1e-4f)
        assertEquals(0.25f, unsnappedSpots.single().ballPosYPercent, 1e-4f)
        assertFalse(unsnappedSpots.single().ballAutoSnap)

        // Turning snap ON while moving posX to left half must snap to 0.02f instead of stale 0.98f.
        val unsnappedState = state.copy(
            suspensionBallConfig = initialBall.copy(snapToEdge = false, posXPercent = 0.80f),
            triggerSpots = listOf(primarySpot.copy(ballAutoSnap = false, ballPosXPercent = 0.80f))
        )
        val snappedLeftSpots = syncTriggerSpotsFromSuspensionBallConfig(
            unsnappedState,
            unsnappedState.suspensionBallConfig.copy(snapToEdge = true, posXPercent = 0.20f)
        )
        assertEquals(0.02f, snappedLeftSpots.single().ballPosXPercent, 1e-4f)

        // NaN, Infinity, and out-of-range values must never leak through.
        val dirtyState = applySuspensionBallConfigUpdate(unsnappedState) {
            it.copy(
                radiusDp = 999,
                alpha = Float.NaN,
                posXPercent = Float.NaN,
                posYPercent = Float.POSITIVE_INFINITY
            )
        }
        assertTrue(dirtyState.suspensionBallConfig.alpha.isFinite())
        assertTrue(dirtyState.suspensionBallConfig.alpha in 0.15f..1f)
        assertTrue(dirtyState.suspensionBallConfig.posXPercent in 0.02f..0.98f)
        assertTrue(dirtyState.suspensionBallConfig.posYPercent in 0.02f..0.98f)
        assertEquals(44, dirtyState.suspensionBallConfig.radiusDp)
        val syncedSpot = dirtyState.triggerSpots.single()
        assertTrue(syncedSpot.ballAlpha.isFinite() && syncedSpot.ballAlpha in 0.15f..1f)
        assertTrue(syncedSpot.ballPosXPercent.isFinite() && syncedSpot.ballPosXPercent in 0.02f..0.98f)
        assertTrue(syncedSpot.ballPosYPercent.isFinite() && syncedSpot.ballPosYPercent in 0.02f..0.98f)

        // TriggerSpotPolicy + TriggerModeProfilePolicy conversions also sanitize NaN/Infinity.
        val nanSpot = primarySpot.copy(
            touchAlpha = Float.NaN,
            ballAlpha = Float.NEGATIVE_INFINITY,
            ballPosXPercent = Float.NaN,
            ballPosYPercent = Float.POSITIVE_INFINITY
        )
        val convertedTrigger = spotToTriggerConfig(nanSpot, TriggerConfig())
        assertTrue(convertedTrigger.touchAlpha.isFinite() && convertedTrigger.touchAlpha in 0.05f..1f)
        val convertedBall = spotToSuspensionBallConfig(nanSpot, SuspensionBallConfig())
        assertTrue(convertedBall.alpha.isFinite() && convertedBall.alpha in 0.15f..1f)
        assertTrue(convertedBall.posXPercent.isFinite() && convertedBall.posXPercent in 0.02f..0.98f)
        assertTrue(convertedBall.posYPercent.isFinite() && convertedBall.posYPercent in 0.02f..0.98f)
        assertEquals(PanelAnchor.RIGHT, resolveSpotOpenAnchor(nanSpot))
        assertEquals(PanelAnchor.RIGHT, TriggerModeProfilePolicy.resolveBallOpenAnchor(SuspensionBallConfig(posXPercent = Float.NaN)))
        val normalizedTrigger = TriggerModeProfilePolicy.normalizeTriggerConfig(TriggerConfig(touchAlpha = Float.NaN))
        assertTrue(normalizedTrigger.touchAlpha.isFinite() && normalizedTrigger.touchAlpha in 0.05f..1f)
    }

    @Test
    fun panelGeometryOverrideAndThemeConfigBoundsAreConsistentlyAligned() {
        val rawOverride = PanelGeometryOverride(
            panelWidthPercent = 5,
            panelHeightPercent = 200,
            panelHorizontalOffsetPercent = 180,
            panelVerticalPositionPercent = -10,
            edgeMarginPercent = 20
        )
        val normOverride = rawOverride.normalized()
        assertEquals(PANEL_WIDTH_PERCENT_MIN, normOverride.panelWidthPercent)
        assertEquals(PANEL_HEIGHT_PERCENT_MAX, normOverride.panelHeightPercent)
        assertEquals(PANEL_HORIZONTAL_OFFSET_PERCENT_MAX, normOverride.panelHorizontalOffsetPercent)
        assertEquals(PANEL_VERTICAL_POSITION_PERCENT_MIN, normOverride.panelVerticalPositionPercent)
        assertEquals(PANEL_EDGE_MARGIN_PERCENT_MAX, normOverride.edgeMarginPercent)

        val normTheme = ThemeConfig(
            panelWidthPercent = 120,
            panelHeightPercent = 10,
            panelHorizontalOffsetPercent = 99,
            panelVerticalPositionPercent = 150,
            edgeMarginPercent = 20,
            landscapeGeometryOverride = rawOverride
        ).normalizedPanelGeometry()
        assertEquals(100, normTheme.panelWidthPercent)
        assertEquals(30, normTheme.panelHeightPercent)
        assertEquals(99, normTheme.panelHorizontalOffsetPercent)
        assertEquals(100, normTheme.panelVerticalPositionPercent)
        assertEquals(15, normTheme.edgeMarginPercent)
        assertEquals(15, normTheme.landscapeGeometryOverride!!.edgeMarginPercent)

        assertEquals(15, CrossFormFactorPageScaler.adaptEdgeMarginPercent(20, 412f, 412f))
    }

    @Test
    fun pureLayoutAndColorPoliciesSurviveNaNAndInfinityInputs() {
        val kbd = resolveKeyboardPodDimensions(
            layout = KeyboardCardLayout.QWERTY,
            hostWidthDp = Float.NaN,
            cardWidthDp = Float.POSITIVE_INFINITY,
            cardHeightDp = Float.NaN,
            insideContainer = false
        )
        assertTrue(kbd.podWidthDp.isFinite() && kbd.podHeightDp.isFinite() && kbd.keypadHeightDp.isFinite())
        assertTrue(resolveDetachedCandidateWidthDp(Float.NaN).isFinite())
        assertTrue(resolveDetachedCandidateWidthDp(Float.POSITIVE_INFINITY).isFinite())

        val (podW, podH) = resolveEffectivePodSizeDp(
            type = ComponentType.NOTE_CARD,
            style = FloatingPodStyleSpec(),
            defaultWidthDp = Float.NaN,
            defaultHeightDp = Float.POSITIVE_INFINITY,
            hostWidthDp = Float.NaN,
            hostHeightDp = Float.NEGATIVE_INFINITY
        )
        assertTrue(podW.isFinite() && podH.isFinite())

        val baseTheme = ThemeConfig()
        val fromNanBounds = themeForPanelAnchorBounds(
            base = baseTheme,
            bounds = PanelBounds(Float.NaN, Float.POSITIVE_INFINITY, Float.NaN, Float.NEGATIVE_INFINITY),
            width = 1080f,
            height = 2400f,
            anchor = PanelAnchor.LEFT
        )
        assertTrue(fromNanBounds.panelWidthPercent in 30..100)
        assertTrue(fromNanBounds.panelHeightPercent in 30..100)

        val (sx, sy) = resizedPageGridSpan(2, 2, 100f, 100f, Float.NaN, Float.POSITIVE_INFINITY, 4, 6)
        assertTrue(sx in 1..4 && sy in 1..6)

        val gridLayout = arrangePageGridComponents(
            components = listOf(ComponentItem(id = "a", type = ComponentType.APP_ICON)),
            availableWidthDp = Float.NaN,
            fontScale = Float.NaN
        )
        val bands = computeGridRowBands(gridLayout, 3)
        val (dropC, dropR) = resolveGridDropCellWithHysteresis(
            xDp = Float.NaN,
            yDp = Float.POSITIVE_INFINITY,
            spanX = 1,
            metrics = gridLayout.metrics,
            rowBands = bands,
            previousCell = 0 to 0,
            deadbandFraction = Float.NaN
        )
        assertTrue(dropC >= 0 && dropR >= 0)

        val order = listOf("a", "b", "c")
        assertEquals(
            order,
            resolveLinearDragOrder(
                order = order,
                movingId = "b",
                draggedCenterY = Float.NaN,
                starts = mapOf("a" to 0f, "b" to 100f, "c" to 200f),
                heights = mapOf("a" to Float.NaN, "b" to 80f, "c" to Float.POSITIVE_INFINITY),
                hysteresisFraction = Float.NaN
            )
        )

        val container = ComponentItem(
            id = "folder-1",
            type = ComponentType.FOLDER,
            containerComponents = listOf(ComponentItem(id = "child-1", type = ComponentType.APP_ICON))
        )
        assertTrue(containerPopupWidthDp(container, Float.NaN).isFinite())
        assertTrue(containerPopupHeightDp(container, Float.POSITIVE_INFINITY).isFinite())
        assertTrue(containerGridContentWidthDp(container, Float.NaN).isFinite())
        val childBounds = containerGridChildBounds(container.containerComponents, 32, Float.NaN, Float.NaN, fontScale = Float.NaN)
        assertTrue(childBounds.all { it.x.isFinite() && it.y.isFinite() && it.width.isFinite() && it.height.isFinite() })
        assertTrue(componentDisplayHeightDp(container, Float.NaN, 32, fontScale = Float.NaN).isFinite())
        assertTrue(arrangeContainerChildren(container.containerComponents, 32, Float.NaN, Float.NaN, fontScale = Float.NaN).isNotEmpty())
        val actGeo = containerActionGeometry(QuickActionItem(id = "q1", title = "Q", intentUri = "", packageName = "pkg"), 0, 4, Float.NaN)
        assertTrue(actGeo.x.isFinite() && actGeo.width.isFinite())

        val cardWithBg = ComponentItem(id = "c-bg", type = ComponentType.NOTE_CARD, bgColorHex = 0xFF000000L)
        assertEquals(baseTheme.defaultTextColorHex, resolveCardTextHex(cardWithBg, baseTheme, isDarkSurface = true, bgAlpha = Float.NaN))
        val slider = ComponentItem(id = "s1", type = ComponentType.BRIGHTNESS_BAR, orientation = ComponentOrientation.AUTO, w = 16, h = 4)
        assertFalse(resolveComponentVertical(slider, widthDp = Float.POSITIVE_INFINITY, heightDp = Float.POSITIVE_INFINITY))
    }
}
