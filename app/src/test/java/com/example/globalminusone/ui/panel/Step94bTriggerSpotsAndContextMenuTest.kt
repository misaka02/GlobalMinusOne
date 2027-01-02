package com.example.globalminusone.ui.panel

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PanelGeometryOverride
import com.example.globalminusone.data.PendingIndependentPanelAction
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.DEFAULT_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MainTriggerSyncMode
import com.example.globalminusone.data.policy.PRIMARY_BALL_SPOT_ID
import com.example.globalminusone.data.policy.PRIMARY_EDGE_LEFT_SPOT_ID
import com.example.globalminusone.data.policy.PRIMARY_EDGE_RIGHT_SPOT_ID
import com.example.globalminusone.data.policy.PRIMARY_EDGE_SPOT_ID
import com.example.globalminusone.data.policy.SuspensionBallInteractionMode
import com.example.globalminusone.data.policy.TriggerSpotBindingMode
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotOperations
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.data.policy.applyTriggerConfigUpdate
import com.example.globalminusone.data.policy.isPlainPrimaryTriggerSpot
import com.example.globalminusone.data.policy.resolveMainTriggerSyncStatus
import com.example.globalminusone.data.sanitizeTriggerSpotForSave
import com.example.globalminusone.data.state.toWorkspaceGestureSlice
import com.example.globalminusone.service.overlay.TriggerZoneLaunchCoordinator
import com.example.globalminusone.service.overlay.TriggerZoneLaunchOutcome
import com.example.globalminusone.service.overlay.computeBallWindowGeometry
import com.example.globalminusone.ui.panel.cards.ActionSheetPlacementEdge
import com.example.globalminusone.ui.panel.cards.computeActionSheetPlacement
import com.example.globalminusone.ui.panel.cards.translateAnchorToSafeArea
import com.example.globalminusone.ui.panel.editor.CardDragTrashState
import com.example.globalminusone.ui.panel.editor.TriggerDragExclusionBand
import com.example.globalminusone.ui.panel.editor.TriggerEdgeDragLock
import com.example.globalminusone.ui.panel.editor.TriggerExclusionBandApplier
import com.example.globalminusone.ui.panel.editor.TriggerZoneOverlayDraftState
import com.example.globalminusone.ui.panel.editor.computeSuspensionBallBadgeOffset
import com.example.globalminusone.ui.panel.editor.computeSuspensionBallPreviewPlacement
import com.example.globalminusone.ui.panel.editor.quantizeDraggedBallPosition
import com.example.globalminusone.ui.panel.editor.resolveDefaultTriggerHudDockTop
import com.example.globalminusone.ui.panel.editor.resolveInitialSelectedSpotId
import com.example.globalminusone.ui.panel.editor.resolveTriggerHudMaxHeightDp
import com.example.globalminusone.ui.panel.editor.resolveTriggerHudVerticalClearancePx
import com.example.globalminusone.ui.panel.keyboard.KeyboardCandidateOverlayHost
import com.example.globalminusone.ui.panel.layout.PageViewportStore
import com.example.globalminusone.ui.panel.shell.CommandSheetReturnState
import com.example.globalminusone.ui.settings.EditorRealScreenDragOutcome
import com.example.globalminusone.ui.settings.RealScreenTriggerDragBlockReason
import com.example.globalminusone.ui.settings.checkRealScreenTriggerZoneDragBlocked
import com.example.globalminusone.ui.settings.executeEditorRealScreenDragLaunch
import com.example.globalminusone.ui.settings.formatSpotMiniPreviewSummary
import com.example.globalminusone.ui.settings.formatSpotSummarySubtitle
import com.example.globalminusone.ui.settings.resolveGestureScrollIndex
import com.example.globalminusone.ui.shared.shouldUseScrollableWorkspaceDialogChrome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Step94bTriggerSpotsAndContextMenuTest {

    // -------------------------------------------------------------------------
    // Track 1: Pixel-Accurate Anchored Context Menu Positioning (Never Pinned Bottom-Left)
    // -------------------------------------------------------------------------

    @Test
    fun contextMenuPlacement_tracksAllFourCornersAndMidCardsWithoutPinningBottomLeft() {
        val viewport = IntSize(1080, 2280)
        val sheet = IntSize(288, 380)
        val margin = 24
        val gap = 16

        // Top-left card -> opens directly below and near left anchor.
        val topLeft = computeActionSheetPlacement(Rect(32f, 80f, 260f, 240f), sheet, viewport, margin, gap)
        assertEquals(ActionSheetPlacementEdge.BELOW, topLeft.edge)
        assertEquals(256, topLeft.offset.y)
        assertTrue(topLeft.offset.x in margin..200)

        // Top-right card -> opens directly below on the right side (not bottom-left!).
        val topRight = computeActionSheetPlacement(Rect(820f, 90f, 1040f, 250f), sheet, viewport, margin, gap)
        assertEquals(ActionSheetPlacementEdge.BELOW, topRight.edge)
        assertEquals(266, topRight.offset.y)
        assertEquals(viewport.width - sheet.width - margin, topRight.offset.x)

        // Bottom-right card -> opens directly ABOVE on the right side (not bottom-left!).
        val bottomRight = computeActionSheetPlacement(Rect(800f, 2020f, 1040f, 2220f), sheet, viewport, margin, gap)
        assertEquals(ActionSheetPlacementEdge.ABOVE, bottomRight.edge)
        assertEquals(2020 - gap - sheet.height, bottomRight.offset.y)
        assertEquals(viewport.width - sheet.width - margin, bottomRight.offset.x)

        // Bottom-left card -> opens directly ABOVE on the left side.
        val bottomLeft = computeActionSheetPlacement(Rect(40f, 2040f, 240f, 2210f), sheet, viewport, margin, gap)
        assertEquals(ActionSheetPlacementEdge.ABOVE, bottomLeft.edge)
        assertEquals(2040 - gap - sheet.height, bottomLeft.offset.y)
        assertEquals(margin, bottomLeft.offset.x)

        // Mid-screen card (e.g. PhotoCubeCard or container child) -> centers horizontally near anchor.
        val centerCard = computeActionSheetPlacement(Rect(420f, 980f, 660f, 1140f), sheet, viewport, margin, gap)
        assertEquals(ActionSheetPlacementEdge.BELOW, centerCard.edge)
        assertEquals(1140 + gap, centerCard.offset.y)
        assertEquals(540 - sheet.width / 2, centerCard.offset.x)
    }

    @Test
    fun contextMenuPlacement_handlesNarrowPortraitLandscapeAndTallCardSideAvoidance() {
        // Narrow panel (300px wide, 620px tall) clamps cleanly inside margins.
        val narrowViewport = IntSize(300, 620)
        val narrowSheet = IntSize(260, 240)
        val narrowBottom = computeActionSheetPlacement(Rect(180f, 460f, 280f, 560f), narrowSheet, narrowViewport, marginPx = 10, gapPx = 8)
        assertEquals(ActionSheetPlacementEdge.ABOVE, narrowBottom.edge)
        assertTrue(narrowBottom.offset.x in 10..(narrowViewport.width - narrowSheet.width - 10))
        assertTrue(narrowBottom.offset.y in 10..(narrowViewport.height - narrowSheet.height - 10))

        // Landscape tall card (fills most vertical height) -> avoids horizontally to right or left!
        val landscapeViewport = IntSize(2200, 900)
        val landscapeSheet = IntSize(320, 420)
        val tallLeftCard = computeActionSheetPlacement(
            anchorInSafeArea = Rect(120f, 80f, 480f, 820f),
            sheetSize = landscapeSheet,
            viewportSize = landscapeViewport,
            marginPx = 20,
            gapPx = 16
        )
        assertEquals(ActionSheetPlacementEdge.RIGHT_OF, tallLeftCard.edge)
        assertEquals(480 + 16, tallLeftCard.offset.x)

        val tallRightCard = computeActionSheetPlacement(
            anchorInSafeArea = Rect(1700f, 80f, 2060f, 820f),
            sheetSize = landscapeSheet,
            viewportSize = landscapeViewport,
            marginPx = 20,
            gapPx = 16
        )
        assertEquals(ActionSheetPlacementEdge.LEFT_OF, tallRightCard.edge)
        assertEquals(1700 - 16 - landscapeSheet.width, tallRightCard.offset.x)
    }

    @Test
    fun contextMenuPlacement_centersWhenAnchorNullInvalidOrOffscreenAndTranslatesHostOffset() {
        val viewport = IntSize(1080, 2200)
        val sheet = IntSize(280, 360)
        val expectedCenterX = (1080 - 280) / 2
        val expectedCenterY = (2200 - 360) / 2

        listOf(
            null,
            Rect.Zero,
            Rect(Float.NaN, 100f, 200f, 200f),
            Rect(-300f, 100f, -10f, 200f),
            Rect(1200f, 100f, 1400f, 200f)
        ).forEach { invalidAnchor ->
            val p = computeActionSheetPlacement(invalidAnchor, sheet, viewport, marginPx = 20, gapPx = 12)
            assertEquals(ActionSheetPlacementEdge.CENTER_FALLBACK, p.edge)
            assertEquals(expectedCenterX, p.offset.x)
            assertEquals(expectedCenterY, p.offset.y)
            assertEquals(0.5f, p.pivotX, 0.001f)
            assertEquals(0.5f, p.pivotY, 0.001f)
        }

        val host = Rect(left = 0f, top = 96f, right = 1080f, bottom = 2300f)
        val rootAnchor = Rect(left = 800f, top = 296f, right = 1000f, bottom = 396f)
        val safeAnchor = translateAnchorToSafeArea(rootAnchor, host)
        assertNotNull(safeAnchor)
        assertEquals(200f, safeAnchor!!.top, 0.001f)
        assertEquals(300f, safeAnchor.bottom, 0.001f)
        assertNull(translateAnchorToSafeArea(Rect(Float.POSITIVE_INFINITY, 0f, 10f, 10f), host))
    }

    // -------------------------------------------------------------------------
    // Track 2: Bidirectional Primary Sync, Secondary Isolation & Lossless Single-Spot Folding
    // -------------------------------------------------------------------------

    @Test
    fun primarySpotUpdatesInMultiSpotMode_syncBidirectionallyBackToGlobalConfigWithoutTouchingSecondary() {
        val base = GlobalMinusOneState(
            triggerConfig = TriggerConfig(
                triggerWay = TriggerWay.SLIDE,
                triggerPosition = TriggerPosition.LEFT,
                touchWidthPercent = 3,
                touchHeightPercent = 15,
                touchOffsetPercent = 70,
                touchAlpha = 0.45f,
                touchColorHex = 0xFFDFDFDDL,
                landscapeBehavior = LandscapeTriggerBehavior.CUSTOM_PER_SPOT
            ),
            suspensionBallConfig = SuspensionBallConfig(radiusDp = 22, alpha = 0.75f, posXPercent = 0.92f, posYPercent = 0.65f),
            triggerSpots = listOf(
                TriggerSpotConfig(id = PRIMARY_EDGE_SPOT_ID, name = "左侧主入口", edge = TriggerPosition.LEFT, touchOffsetPercent = 70),
                TriggerSpotConfig(id = "extra-right", name = "右侧副入口", edge = TriggerPosition.RIGHT, touchOffsetPercent = 40),
                TriggerSpotConfig(id = PRIMARY_BALL_SPOT_ID, name = "悬浮球主入口", spotType = TriggerSpotType.FLOATING_BALL)
            )
        )

        // Updating primary edge spot in >=2 spot mode syncs geometry, color, and anchor back to triggerConfig,
        // while preserving global CUSTOM_PER_SPOT landscape mode.
        val afterPrimaryEdge = TriggerSpotOperations.updateSpot(base, PRIMARY_EDGE_SPOT_ID) {
            it.copy(
                touchWidthPercent = 8,
                touchHeightPercent = 34,
                touchOffsetPercent = 28,
                touchAlpha = 0.80f,
                touchColorHex = 0xFF6EA3E8L,
                openAnchorMode = ShowSideMode.RIGHT,
                landscapeBehavior = LandscapeTriggerBehavior.ALLOW_DIRECT
            )
        }!!
        assertEquals(8, afterPrimaryEdge.triggerConfig.touchWidthPercent)
        assertEquals(34, afterPrimaryEdge.triggerConfig.touchHeightPercent)
        assertEquals(28, afterPrimaryEdge.triggerConfig.touchOffsetPercent)
        assertEquals(0.80f, afterPrimaryEdge.triggerConfig.touchAlpha, 0.001f)
        assertEquals(0xFF6EA3E8L, afterPrimaryEdge.triggerConfig.touchColorHex)
        assertEquals(ShowSideMode.RIGHT, afterPrimaryEdge.triggerConfig.defaultShowSide)
        assertEquals(LandscapeTriggerBehavior.CUSTOM_PER_SPOT, afterPrimaryEdge.triggerConfig.landscapeBehavior)

        // Updating secondary spot MUST NOT overwrite global triggerConfig.
        val afterSecondary = TriggerSpotOperations.updateSpot(afterPrimaryEdge, "extra-right") {
            it.copy(touchOffsetPercent = 91, touchWidthPercent = 14)
        }!!
        assertEquals(28, afterSecondary.triggerConfig.touchOffsetPercent)
        assertEquals(8, afterSecondary.triggerConfig.touchWidthPercent)
        assertEquals(91, afterSecondary.triggerSpots.first { it.id == "extra-right" }.touchOffsetPercent)

        // Batch update updating primary ball spot syncs position & appearance back to suspensionBallConfig.
        val afterBatch = TriggerSpotOperations.updateSpotsBatch(
            afterSecondary,
            mapOf(
                PRIMARY_BALL_SPOT_ID to { it.copy(ballRadiusDp = 32, ballAlpha = 0.60f, ballPosXPercent = 0.18f, ballPosYPercent = 0.35f) },
                "extra-right" to { it.copy(touchHeightPercent = 42) }
            )
        )!!
        assertEquals(32, afterBatch.suspensionBallConfig.radiusDp)
        assertEquals(0.60f, afterBatch.suspensionBallConfig.alpha, 0.001f)
        assertEquals(0.18f, afterBatch.suspensionBallConfig.posXPercent, 0.001f)
        assertEquals(0.35f, afterBatch.suspensionBallConfig.posYPercent, 0.001f)
        assertEquals(42, afterBatch.triggerSpots.first { it.id == "extra-right" }.touchHeightPercent)
        assertEquals(34, afterBatch.triggerConfig.touchHeightPercent)
    }

    @Test
    fun dualPrimaryBothMode_syncPreservesBothAndSingleSpotCollapseNeverDropsFields() {
        val dualState = GlobalMinusOneState(
            triggerConfig = TriggerConfig(triggerPosition = TriggerPosition.BOTH, touchOffsetPercent = 70),
            triggerSpots = listOf(
                TriggerSpotConfig(id = PRIMARY_EDGE_LEFT_SPOT_ID, edge = TriggerPosition.LEFT, touchOffsetPercent = 70),
                TriggerSpotConfig(id = PRIMARY_EDGE_RIGHT_SPOT_ID, edge = TriggerPosition.RIGHT, touchOffsetPercent = 70)
            )
        )
        val afterLeftEdit = TriggerSpotOperations.updateSpot(dualState, PRIMARY_EDGE_LEFT_SPOT_ID) {
            it.copy(touchOffsetPercent = 32, touchHeightPercent = 24)
        }!!
        assertEquals(TriggerPosition.BOTH, afterLeftEdit.triggerConfig.triggerPosition)
        assertEquals(32, afterLeftEdit.triggerConfig.touchOffsetPercent)
        assertEquals(24, afterLeftEdit.triggerConfig.touchHeightPercent)

        // isPlainPrimaryTriggerSpot strictly requires primary ID, default name, and zero per-spot overrides.
        val plainEdge = TriggerSpotConfig(id = PRIMARY_EDGE_SPOT_ID, name = "左侧主入口", spotType = TriggerSpotType.EDGE_BAR, edge = TriggerPosition.LEFT)
        assertTrue(isPlainPrimaryTriggerSpot(plainEdge))
        assertFalse(isPlainPrimaryTriggerSpot(plainEdge.copy(id = "custom-edge-1")))
        assertFalse(isPlainPrimaryTriggerSpot(plainEdge.copy(name = "自定义名称")))
        assertFalse(isPlainPrimaryTriggerSpot(plainEdge.copy(initialPageId = "page-2")))
        assertFalse(isPlainPrimaryTriggerSpot(plainEdge.copy(boundSubPanelId = "sub-1")))
        assertFalse(isPlainPrimaryTriggerSpot(plainEdge.copy(landscapeGeometryOverride = PanelGeometryOverride(panelWidthPercent = 55))))
        assertFalse(isPlainPrimaryTriggerSpot(plainEdge.copy(vibrate = false)))
        assertFalse(isPlainPrimaryTriggerSpot(plainEdge.copy(useSystemVibrate = true)))
        assertFalse(isPlainPrimaryTriggerSpot(plainEdge.copy(minimumSwipeDistanceDp = 72)))
        assertFalse(isPlainPrimaryTriggerSpot(plainEdge.copy(secondSlideTimeoutMs = 1500)))
        assertFalse(isPlainPrimaryTriggerSpot(plainEdge.copy(ballInteractionMode = SuspensionBallInteractionMode.SIMPLE_TAP)))
        assertFalse(isPlainPrimaryTriggerSpot(plainEdge.copy(ballPositionLocked = true)))

        val plainBall = TriggerSpotConfig(
            id = PRIMARY_BALL_SPOT_ID,
            name = "悬浮球主入口",
            spotType = TriggerSpotType.FLOATING_BALL
        )
        assertTrue(isPlainPrimaryTriggerSpot(plainBall))
        assertFalse(isPlainPrimaryTriggerSpot(plainBall.copy(id = "custom-ball-1")))
        assertFalse(isPlainPrimaryTriggerSpot(plainBall.copy(name = "快捷球")))
        assertFalse(isPlainPrimaryTriggerSpot(plainBall.copy(minimumSwipeDistanceDp = 72)))
        assertFalse(isPlainPrimaryTriggerSpot(plainBall.copy(ballInteractionMode = SuspensionBallInteractionMode.SIMPLE_TAP)))
        assertFalse(isPlainPrimaryTriggerSpot(plainBall.copy(ballPositionLocked = true)))

        // Switching primary triggerWay while primary spot was disabled does not silently force-enable it
        // unless transitioning from TriggerWay.NONE.
        val disabledPrimaryState = GlobalMinusOneState(
            triggerConfig = TriggerConfig(triggerWay = TriggerWay.SLIDE),
            triggerSpots = listOf(
                TriggerSpotConfig(id = PRIMARY_EDGE_SPOT_ID, enabled = false),
                TriggerSpotConfig(id = "extra-1", enabled = true, edge = TriggerPosition.RIGHT)
            )
        )
        val afterWayChange = applyTriggerConfigUpdate(disabledPrimaryState) { it.copy(triggerWay = TriggerWay.SECOND_SLIDE) }
        assertFalse(afterWayChange.triggerSpots.first { it.id == PRIMARY_EDGE_SPOT_ID }.enabled)
    }

    // -------------------------------------------------------------------------
    // Track 3: InitialSelectedSpotId, Dirty Chips, Ball Auto-Dock & Workspace Slice Parity
    // -------------------------------------------------------------------------

    @Test
    fun triggerHudDraft_honorsInitialSelectedSpotIdTracksDirtySpotsAndSessionOpensWithoutTogglingClosed() {
        val spotA = TriggerSpotConfig(id = "spot-a", name = "左入口", edge = TriggerPosition.LEFT, touchOffsetPercent = 50)
        val spotB = TriggerSpotConfig(id = "spot-b", name = "右入口", edge = TriggerPosition.RIGHT, touchOffsetPercent = 60)
        val spotDisabled = TriggerSpotConfig(id = "spot-off", name = "停用", enabled = false)
        val spots = listOf(spotA, spotB, spotDisabled)

        assertEquals("spot-b", resolveInitialSelectedSpotId(listOf(spotA, spotB), "spot-b"))
        assertEquals("spot-a", resolveInitialSelectedSpotId(listOf(spotA, spotB), "spot-off"))
        assertEquals("spot-a", resolveInitialSelectedSpotId(listOf(spotA, spotB), null))

        val draft = TriggerZoneOverlayDraftState(
            initialTrigger = TriggerConfig(),
            initialBall = SuspensionBallConfig(),
            initialTriggerSpots = spots,
            multiSpotWritable = true,
            initialSelectedSpotId = "spot-b"
        )
        assertEquals("spot-b", draft.selectedSpotId)
        assertTrue(draft.dirtySpotIds().isEmpty())

        draft.updateSelectedTrigger { it.withTouchGeometry(offsetPercent = 25) }
        assertEquals(setOf("spot-b"), draft.dirtySpotIds())
        assertTrue(draft.hasChangesForSelected())

        draft.selectSpotIfPresent("spot-a")
        assertEquals("spot-a", draft.selectedSpotId)
        assertFalse(draft.hasChangesForSelected())
        assertTrue(draft.hasAnyChanges())
        assertEquals(setOf("spot-b"), draft.dirtySpotIds())

        draft.updateSelectedTrigger { it.withTouchGeometry(offsetPercent = 80) }
        assertEquals(setOf("spot-a", "spot-b"), draft.dirtySpotIds())

        draft.resetSelected()
        assertEquals(setOf("spot-b"), draft.dirtySpotIds())

        // PanelSessionUiState.openTriggerZoneOverlay must stay open and update target spot instead of toggling off.
        val portal = PanelOverlayPortalState()
        val session = PanelSessionUiState(
            overlayPortal = portal,
            modalHost = PanelModalHostState(),
            keyboardCandidateHost = KeyboardCandidateOverlayHost(),
            folderReturnState = FolderReturnState(),
            commandSheetReturn = CommandSheetReturnState(),
            cardDragTrashState = CardDragTrashState(),
            pageViewports = PageViewportStore()
        )
        assertTrue(session.openTriggerZoneOverlay(targetSpotId = "spot-a"))
        assertTrue(session.triggerZoneExpanded)
        assertEquals("spot-a", session.triggerZoneInitialSpotId)
        assertTrue(session.openTriggerZoneOverlay(targetSpotId = "spot-b"))
        assertTrue(session.triggerZoneExpanded)
        assertEquals("spot-b", session.triggerZoneInitialSpotId)
    }

    @Test
    fun ballAutoDockBadgeClearanceHudMaxHeightAndSubPanelPagesSlice() {
        // Floating ball near bottom auto-docks HUD to top; near top docks HUD to bottom.
        assertTrue(resolveDefaultTriggerHudDockTop(isBallMode = true, effTrigger = TriggerConfig(triggerWay = TriggerWay.SUSPENSION_BALL), ballPosYPercent = 0.80f))
        assertFalse(resolveDefaultTriggerHudDockTop(isBallMode = true, effTrigger = TriggerConfig(triggerWay = TriggerWay.SUSPENSION_BALL), ballPosYPercent = 0.25f))

        // Ball placement reports both X and Y percentages and coordinate badge avoids bottom/top HUD clearance.
        val ball = SuspensionBallConfig(radiusDp = 24, posXPercent = 0.85f, posYPercent = 0.92f)
        val placement = computeSuspensionBallPreviewPlacement(ball, 1080f, 2400f, density = 3f)
        assertEquals(85, placement.safePosXPercent)
        assertEquals(92, placement.safePosYPercent)

        val badgeAtBottomHud = computeSuspensionBallBadgeOffset(
            ballPlacement = placement,
            badgeSizePx = IntSize(320, 84),
            screenWidthPx = 1080f,
            screenHeightPx = 2400f,
            density = 3f,
            topClearancePx = 140f,
            bottomClearancePx = 820f
        )
        assertTrue(
            "Coordinate badge must clear bottom HUD clearance band",
            badgeAtBottomHud.y + 84 <= 2400 - 820 + 2
        )
        assertTrue(badgeAtBottomHud.x >= 0 && badgeAtBottomHud.x + 320 <= 1080)

        // Spacious HUD max height avoids cramping controls on normal phones while clamping short screens safely.
        assertEquals(220f, resolveTriggerHudMaxHeightDp(340f).value, 0.01f)
        assertEquals(448f, resolveTriggerHudMaxHeightDp(800f).value, 0.01f)
        assertEquals(460f, resolveTriggerHudMaxHeightDp(1000f).value, 0.01f)

        // WorkspaceGestureSlice exposes sub-panel pages for initialPageId selection.
        val state = GlobalMinusOneState(
            subPanels = listOf(SubPanelConfig(id = "sp-1", name = "工具副屏")),
            pages = listOf(
                PageConfig(id = "main-1", name = "主页", subPanelId = ""),
                PageConfig(id = "sp-p1", name = "常用", subPanelId = "sp-1"),
                PageConfig(id = "sp-p2", name = "效率", subPanelId = "sp-1")
            )
        )
        val slice = state.toWorkspaceGestureSlice()
        assertEquals(listOf("sp-p1" to "常用", "sp-p2" to "效率"), slice.subPanelPages["sp-1"])
        assertNotEquals(slice, slice.copy(subPanelPages = emptyMap()))
    }

    // -------------------------------------------------------------------------
    // Step 9.4b-fix / 9.4c: P0 Focus Bounce, P1 Launch/Sync/HUD/Dialog/Atomicity & 9.4c Synergy
    // -------------------------------------------------------------------------

    @Test
    fun p0_switchingAndEditingNonInitialSpotNeverBouncesFocusBackToInitialSpot() {
        val spotA = TriggerSpotConfig(id = "spot-a", name = "左入口", edge = TriggerPosition.LEFT, touchOffsetPercent = 50)
        val spotB = TriggerSpotConfig(id = "spot-b", name = "右入口", edge = TriggerPosition.RIGHT, touchOffsetPercent = 60)
        val draft = TriggerZoneOverlayDraftState(
            initialTrigger = TriggerConfig(),
            initialBall = SuspensionBallConfig(),
            initialTriggerSpots = listOf(spotA, spotB),
            multiSpotWritable = true,
            initialSelectedSpotId = "spot-a",
            initialSelectionRequestToken = 1
        )
        assertEquals("spot-a", draft.selectedSpotId)

        // User switches to spot-b and drags/adjusts spot-b (which rebuilds draftSpots).
        draft.selectSpot("spot-b")
        assertEquals("spot-b", draft.selectedSpotId)
        draft.updateSelectedTrigger { it.withTouchGeometry(offsetPercent = 28) }
        draft.updateSelectedTrigger { it.copy(touchVisible = false) }
        // Re-invoking with the same token (recomposition) MUST NOT snap focus back to spot-a.
        draft.applySelectionRequest(1, "spot-a")
        assertEquals("spot-b", draft.selectedSpotId)
        assertEquals(28, draft.draftSpots.first { it.id == "spot-b" }.touchOffsetPercent)
        assertEquals(50, draft.draftSpots.first { it.id == "spot-a" }.touchOffsetPercent)

        // External baseline update while editing spot-b also preserves selection & edits.
        draft.syncExternalBaseline(
            rawTrigger = TriggerConfig(vibrate = false),
            rawBall = SuspensionBallConfig(),
            rawTriggerSpots = listOf(spotA, spotB),
            multiSpotWritable = true
        )
        assertEquals("spot-b", draft.selectedSpotId)
        assertEquals(28, draft.draftSpots.first { it.id == "spot-b" }.touchOffsetPercent)

        // Only a genuinely NEW request token re-targets spot-a once; user can then switch away again.
        draft.applySelectionRequest(2, "spot-a")
        assertEquals("spot-a", draft.selectedSpotId)
        draft.selectSpot("spot-b")
        draft.updateSelectedTrigger { it.withTouchGeometry(heightPercent = 35) }
        assertEquals("spot-b", draft.selectedSpotId)
    }

    @Test
    fun p1_triggerZoneLaunchCoordinator_preventsEditModePollutionAndGhostReplay() {
        var observedPendingToken = 0
        val coordinator = TriggerZoneLaunchCoordinator { req -> observedPendingToken = req?.token ?: 0 }
        var openCalls = 0
        var editModeCalls = 0
        var rollbackEditCalls = 0
        var closeCalls = 0

        // 1. Layout locked -> blocked before opening panel or mutating editMode.
        assertEquals(
            TriggerZoneLaunchOutcome.BLOCKED_LAYOUT_LOCKED,
            coordinator.launch(
                spotId = "spot-b", layoutLocked = true, blacklisted = false,
                wasAlreadyEditing = false, wasPanelAlreadyOpen = false,
                openPanel = { openCalls++; true }, enterEditMode = { editModeCalls++; true },
                rollbackEditMode = { rollbackEditCalls++ }, closePanelIfRejected = { closeCalls++ }
            )
        )
        assertEquals(0, openCalls)
        assertEquals(0, editModeCalls)
        assertNull(coordinator.pendingRequest)

        // 2. Blacklisted foreground app -> blocked before opening panel or mutating editMode.
        assertEquals(
            TriggerZoneLaunchOutcome.BLOCKED_BLACKLISTED,
            coordinator.launch(
                spotId = "spot-b", layoutLocked = false, blacklisted = true,
                wasAlreadyEditing = false, wasPanelAlreadyOpen = false,
                openPanel = { openCalls++; true }, enterEditMode = { editModeCalls++; true },
                rollbackEditMode = { rollbackEditCalls++ }, closePanelIfRejected = { closeCalls++ }
            )
        )
        assertEquals(0, openCalls)
        assertEquals(0, editModeCalls)
        assertNull(coordinator.pendingRequest)

        // 3. Panel open fails -> editMode MUST NOT be mutated and no request published.
        assertEquals(
            TriggerZoneLaunchOutcome.PANEL_OPEN_FAILED,
            coordinator.launch(
                spotId = "spot-b", layoutLocked = false, blacklisted = false,
                wasAlreadyEditing = false, wasPanelAlreadyOpen = false,
                openPanel = { openCalls++; false }, enterEditMode = { editModeCalls++; true },
                rollbackEditMode = { rollbackEditCalls++ }, closePanelIfRejected = { closeCalls++ }
            )
        )
        assertEquals(1, openCalls)
        assertEquals(0, editModeCalls)
        assertNull(coordinator.pendingRequest)

        // 4. Panel opens, editMode rejected -> closes panel and leaves no pending request.
        assertEquals(
            TriggerZoneLaunchOutcome.EDIT_MODE_REJECTED,
            coordinator.launch(
                spotId = "spot-b", layoutLocked = false, blacklisted = false,
                wasAlreadyEditing = false, wasPanelAlreadyOpen = false,
                openPanel = { true }, enterEditMode = { false },
                rollbackEditMode = { rollbackEditCalls++ }, closePanelIfRejected = { closeCalls++ }
            )
        )
        assertEquals(1, closeCalls)
        assertNull(coordinator.pendingRequest)

        // 5. Panel opens & enters editMode, then animation-end rollback fires -> clears pending & rolls back editMode.
        var capturedRollback: (() -> Unit)? = null
        assertEquals(
            TriggerZoneLaunchOutcome.LAUNCHED,
            coordinator.launch(
                spotId = "spot-b", layoutLocked = false, blacklisted = false,
                wasAlreadyEditing = false, wasPanelAlreadyOpen = false,
                openPanel = { onRollback -> capturedRollback = onRollback; true },
                enterEditMode = { editModeCalls++; true },
                rollbackEditMode = { rollbackEditCalls++ },
                closePanelIfRejected = { closeCalls++ }
            )
        )
        assertNotNull(coordinator.pendingRequest)
        capturedRollback!!.invoke()
        assertNull(coordinator.pendingRequest)
        assertEquals(0, observedPendingToken)
        assertEquals(1, rollbackEditCalls)

        // 6. Normal launch + single consumption prevents ghost replay on window recreation / unlock.
        assertEquals(
            TriggerZoneLaunchOutcome.LAUNCHED,
            coordinator.launch(
                spotId = "spot-c", layoutLocked = false, blacklisted = false,
                wasAlreadyEditing = false, wasPanelAlreadyOpen = false,
                openPanel = { true }, enterEditMode = { true },
                rollbackEditMode = { rollbackEditCalls++ }, closePanelIfRejected = { closeCalls++ }
            )
        )
        val token = coordinator.pendingRequest!!.token
        assertEquals("spot-c", coordinator.pendingRequest!!.spotId)
        assertTrue(coordinator.consume(token))
        assertNull(coordinator.pendingRequest)
        assertEquals(0, observedPendingToken)
        assertFalse(coordinator.consume(token))
    }

    @Test
    fun p1_singleSpotCollapseAndCustomPerSpotProtection_neverLoseCustomData() {
        // 1. Renaming primary spot or adding per-spot override prevents collapse when unrelated global field changes.
        val renamedPrimary = GlobalMinusOneState(
            triggerConfig = TriggerConfig(triggerWay = TriggerWay.SLIDE, triggerPosition = TriggerPosition.LEFT),
            triggerSpots = listOf(
                TriggerSpotConfig(
                    id = PRIMARY_EDGE_SPOT_ID,
                    name = "左手快捷",
                    edge = TriggerPosition.LEFT,
                    vibrate = false
                )
            )
        )
        val afterGlobalTouchChange = applyTriggerConfigUpdate(renamedPrimary) { it.copy(touchVisible = false) }
        assertEquals(1, afterGlobalTouchChange.triggerSpots.size)
        assertEquals("左手快捷", afterGlobalTouchChange.triggerSpots.single().name)
        assertEquals(false, afterGlobalTouchChange.triggerSpots.single().vibrate)
        assertFalse(afterGlobalTouchChange.triggerSpots.single().touchVisible)

        // 2. Removing secondary spot under CUSTOM_PER_SPOT keeps CUSTOM_PER_SPOT and per-spot landscapeBehavior intact.
        val customLandscapeState = GlobalMinusOneState(
            triggerConfig = TriggerConfig(
                triggerWay = TriggerWay.SLIDE,
                triggerPosition = TriggerPosition.LEFT,
                landscapeBehavior = LandscapeTriggerBehavior.CUSTOM_PER_SPOT
            ),
            triggerSpots = listOf(
                TriggerSpotConfig(
                    id = PRIMARY_EDGE_SPOT_ID,
                    name = "左侧主入口",
                    edge = TriggerPosition.LEFT,
                    landscapeBehavior = LandscapeTriggerBehavior.ALLOW_DIRECT
                ),
                TriggerSpotConfig(id = "extra-1", name = "右侧入口", edge = TriggerPosition.RIGHT)
            )
        )
        val afterRemoveExtra = TriggerSpotOperations.removeSpot(customLandscapeState, "extra-1")!!
        assertEquals(LandscapeTriggerBehavior.CUSTOM_PER_SPOT, afterRemoveExtra.triggerConfig.landscapeBehavior)
        assertEquals(1, afterRemoveExtra.triggerSpots.size)
        assertEquals(LandscapeTriggerBehavior.ALLOW_DIRECT, afterRemoveExtra.triggerSpots.single().landscapeBehavior)
    }

    @Test
    fun step94c_dualPrimaryBothBidirectionalSyncAndMainCustomSynergy() {
        val dualState = GlobalMinusOneState(
            triggerConfig = TriggerConfig(
                triggerWay = TriggerWay.SLIDE,
                triggerPosition = TriggerPosition.BOTH,
                touchVisible = true,
                touchAlpha = 0.45f,
                touchColorHex = 0xFFDFDFDDL,
                touchOffsetPercent = 70
            ),
            triggerSpots = listOf(
                TriggerSpotConfig(
                    id = PRIMARY_EDGE_LEFT_SPOT_ID,
                    name = "左侧主入口",
                    edge = TriggerPosition.LEFT,
                    touchVisible = true,
                    touchAlpha = 0.45f,
                    touchOffsetPercent = 70,
                    openAnchorMode = ShowSideMode.LEFT
                ),
                TriggerSpotConfig(
                    id = PRIMARY_EDGE_RIGHT_SPOT_ID,
                    name = "右侧主入口",
                    edge = TriggerPosition.RIGHT,
                    touchVisible = true,
                    touchAlpha = 0.45f,
                    touchOffsetPercent = 70,
                    openAnchorMode = ShowSideMode.RIGHT,
                    bindingMode = TriggerSpotBindingMode.MAIN_WITH_OVERRIDE
                )
            )
        )

        // Editing RIGHT primary syncs shared appearance/visibility/offset to BOTH LEFT primary AND triggerConfig,
        // while preserving LEFT's own openAnchorMode and RIGHT's own bindingMode.
        val afterRightEdit = TriggerSpotOperations.updateSpot(dualState, PRIMARY_EDGE_RIGHT_SPOT_ID) {
            it.copy(touchVisible = false, touchAlpha = 0.82f, touchColorHex = 0xFF6EA3E8L, touchOffsetPercent = 36)
        }!!
        assertEquals(TriggerPosition.BOTH, afterRightEdit.triggerConfig.triggerPosition)
        assertFalse(afterRightEdit.triggerConfig.touchVisible)
        assertEquals(0.82f, afterRightEdit.triggerConfig.touchAlpha, 0.001f)
        assertEquals(0xFF6EA3E8L, afterRightEdit.triggerConfig.touchColorHex)
        assertEquals(36, afterRightEdit.triggerConfig.touchOffsetPercent)
        val syncedLeft = afterRightEdit.triggerSpots.first { it.id == PRIMARY_EDGE_LEFT_SPOT_ID }
        val syncedRight = afterRightEdit.triggerSpots.first { it.id == PRIMARY_EDGE_RIGHT_SPOT_ID }
        assertFalse(syncedLeft.touchVisible)
        assertEquals(0.82f, syncedLeft.touchAlpha, 0.001f)
        assertEquals(0xFF6EA3E8L, syncedLeft.touchColorHex)
        assertEquals(36, syncedLeft.touchOffsetPercent)
        assertEquals(ShowSideMode.LEFT, syncedLeft.openAnchorMode)
        assertEquals(TriggerSpotBindingMode.MAIN_WITH_OVERRIDE, syncedRight.bindingMode)

        // Explicit dual-batch divergence on touchOffsetPercent is preserved while single-side visibility change still syncs.
        val afterDivergentBatch = TriggerSpotOperations.updateSpotsBatch(
            afterRightEdit,
            mapOf(
                PRIMARY_EDGE_LEFT_SPOT_ID to { it.copy(touchOffsetPercent = 25, touchVisible = true) },
                PRIMARY_EDGE_RIGHT_SPOT_ID to { it.copy(touchOffsetPercent = 80) }
            )
        )!!
        val batchLeft = afterDivergentBatch.triggerSpots.first { it.id == PRIMARY_EDGE_LEFT_SPOT_ID }
        val batchRight = afterDivergentBatch.triggerSpots.first { it.id == PRIMARY_EDGE_RIGHT_SPOT_ID }
        assertEquals(25, batchLeft.touchOffsetPercent)
        assertEquals(80, batchRight.touchOffsetPercent)
        assertTrue(batchLeft.touchVisible)
        assertTrue(batchRight.touchVisible)
        assertTrue(afterDivergentBatch.triggerConfig.touchVisible)
        assertTrue(
            resolveMainTriggerSyncStatus(
                afterDivergentBatch.triggerConfig,
                afterDivergentBatch.suspensionBallConfig,
                afterDivergentBatch.triggerSpots
            ).dualPrimaryDiverged
        )

        // MainTriggerSyncStatus classifies primary-only, primary+custom, disabled-primary, and custom-only modes.
        val customOnlyState = GlobalMinusOneState(
            triggerConfig = TriggerConfig(triggerWay = TriggerWay.SLIDE),
            triggerSpots = listOf(TriggerSpotConfig(id = "custom-r", name = "右侧自定义", edge = TriggerPosition.RIGHT))
        )
        val customStatus = resolveMainTriggerSyncStatus(
            customOnlyState.triggerConfig,
            customOnlyState.suspensionBallConfig,
            customOnlyState.triggerSpots
        )
        assertEquals(MainTriggerSyncMode.CUSTOM_ONLY_NO_PRIMARY, customStatus.mode)
        assertEquals(4, resolveGestureScrollIndex("多呼出口", TriggerWay.SLIDE, customStatus.mode))

        // Restoring default primary spot restores PRIMARY_AND_CUSTOM cleanly.
        val restored = TriggerSpotOperations.restorePrimarySpots(customOnlyState)!!
        val restoredStatus = resolveMainTriggerSyncStatus(
            restored.triggerConfig,
            restored.suspensionBallConfig,
            restored.triggerSpots
        )
        assertEquals(MainTriggerSyncMode.PRIMARY_AND_CUSTOM, restoredStatus.mode)
        assertEquals(2, restored.triggerSpots.size)

        // Disabling primary while custom stays enabled reports PRIMARY_DISABLED_CUSTOM_ACTIVE, and enablePrimarySpots recovers it.
        val disabledPrimary = TriggerSpotOperations.updateSpot(restored, PRIMARY_EDGE_SPOT_ID) { it.copy(enabled = false) }!!
        assertEquals(
            MainTriggerSyncMode.PRIMARY_DISABLED_CUSTOM_ACTIVE,
            resolveMainTriggerSyncStatus(disabledPrimary.triggerConfig, disabledPrimary.suspensionBallConfig, disabledPrimary.triggerSpots).mode
        )
        val reEnabled = TriggerSpotOperations.enablePrimarySpots(disabledPrimary)!!
        assertTrue(reEnabled.triggerSpots.first { it.id == PRIMARY_EDGE_SPOT_ID }.enabled)
    }

    @Test
    fun p1_hudExclusionIpcDedupDualTouchLockBallThrottleSmallRadiusAndClearance() {
        // 1. Exclusion applier never injects emptyList() between continuous drag updates and skips identical writes.
        val writes = mutableListOf<List<TriggerDragExclusionBand>>()
        val applier = TriggerExclusionBandApplier { writes += it }
        val band1 = listOf(TriggerDragExclusionBand(0, 100, 144, 500))
        val band2 = listOf(TriggerDragExclusionBand(0, 148, 144, 548))
        assertTrue(applier.apply(band1))
        assertFalse(applier.apply(band1)) // deduplicated!
        assertTrue(applier.apply(band2))
        assertEquals(listOf(band1, band2), writes) // ZERO intermediate emptyList() gap!
        applier.clear()
        assertEquals(listOf(band1, band2, emptyList()), writes)

        // 2. BOTH dual-handle drag lock blocks second finger from stealing or prematurely releasing drag state.
        val dragLock = TriggerEdgeDragLock()
        val leftOwner = Any()
        val rightOwner = Any()
        assertTrue(dragLock.tryAcquire(leftOwner))
        assertFalse(dragLock.tryAcquire(rightOwner))
        assertFalse(dragLock.isOwner(rightOwner))
        assertFalse(dragLock.release(rightOwner))
        assertTrue(dragLock.isOwner(leftOwner))
        assertTrue(dragLock.release(leftOwner))
        assertTrue(dragLock.tryAcquire(rightOwner))

        // 3. Ball drag quantization suppresses micro-jitter and snaps accurately to 0.5% grid & edges.
        assertNull(
            quantizeDraggedBallPosition(
                startX = 0.50f, startY = 0.50f, dxPx = 1.2f, dyPx = -0.8f,
                spanX = 1000f, spanY = 2000f, currentX = 0.50f, currentY = 0.50f
            )
        )
        val moved = quantizeDraggedBallPosition(
            startX = 0.50f, startY = 0.50f, dxPx = 100f, dyPx = -200f,
            spanX = 1000f, spanY = 2000f, currentX = 0.50f, currentY = 0.50f
        )
        assertNotNull(moved)
        assertEquals(0.60f, moved!!.first, 0.0001f)
        assertEquals(0.40f, moved.second, 0.0001f)

        // 4. Small radius (< 24dp) visual circle aligns edge-to-edge with runtime SuspensionBallVisuals.
        val smallBall = SuspensionBallConfig(radiusDp = 12, posXPercent = 1.0f, posYPercent = 0.0f)
        val hudPlacement = computeSuspensionBallPreviewPlacement(smallBall, 1080f, 2400f, density = 3f)
        val runtimeGeom = computeBallWindowGeometry(1080, 2400, 12, 3f, 1.0f, 0.0f)
        val hudVisualRightX = hudPlacement.offset.x + (hudPlacement.hitSizePx + hudPlacement.visualDiameterPx) * 0.5f
        val runtimeVisualRightX = (runtimeGeom.windowX + runtimeGeom.padPx + runtimeGeom.visualSizePx).toFloat()
        assertEquals(runtimeVisualRightX, hudVisualRightX, 1.5f)
        assertEquals(1080f, hudVisualRightX, 1.5f)

        // 5. Short-screen HUD maxHeight deducts top multi-spot bar height, and clearance accounts for top bar + HUD.
        assertTrue(resolveTriggerHudMaxHeightDp(340f, topBarHeightDp = 64f).value <= 260f)
        val (topClear, bottomClear) = resolveTriggerHudVerticalClearancePx(
            spotBarHeightPx = 160f,
            hudCardHeightPx = 620f,
            statusBarTopPx = 90f,
            navBarBottomPx = 120f,
            dockTop = true,
            density = 3f
        )
        assertTrue("Top clearance must cover multi-spot bar + top-docked HUD", topClear >= 160f + 620f + 36f)
        assertEquals(120f, bottomClear, 0.1f)
    }

    @Test
    fun p1_dialogScrollDegradationDragPreflightNanSanitizationAndAtomicSequentialFallback() {
        // 1. Pinned-header dialog keeps fixed chrome on tall portrait, degrades to whole-card scroll on short/landscape/IME/2.0x.
        assertFalse(shouldUseScrollableWorkspaceDialogChrome(dialogHeightDp = 672f, fontScale = 1.0f, hasPinnedHeader = true))
        assertTrue(shouldUseScrollableWorkspaceDialogChrome(dialogHeightDp = 310f, fontScale = 1.0f, hasPinnedHeader = true))
        assertTrue(shouldUseScrollableWorkspaceDialogChrome(dialogHeightDp = 360f, fontScale = 1.0f, hasPinnedHeader = true))
        assertTrue(shouldUseScrollableWorkspaceDialogChrome(dialogHeightDp = 540f, fontScale = 2.0f, hasPinnedHeader = true))

        // 2. Real-screen drag preflight rejects missing permission/service/lock BEFORE saving draft or dismissing editor.
        assertEquals(
            RealScreenTriggerDragBlockReason.NO_OVERLAY_PERMISSION,
            checkRealScreenTriggerZoneDragBlocked(canDrawOverlays = false, serviceEnabled = true, layoutLocked = false)
        )
        assertEquals(
            RealScreenTriggerDragBlockReason.SERVICE_DISABLED,
            checkRealScreenTriggerZoneDragBlocked(canDrawOverlays = true, serviceEnabled = false, layoutLocked = false)
        )
        assertEquals(
            RealScreenTriggerDragBlockReason.LAYOUT_LOCKED,
            checkRealScreenTriggerZoneDragBlocked(canDrawOverlays = true, serviceEnabled = true, layoutLocked = true)
        )
        assertNull(checkRealScreenTriggerZoneDragBlocked(canDrawOverlays = true, serviceEnabled = true, layoutLocked = false))

        var saves = 0
        var launches = 0
        var dismissals = 0
        assertEquals(
            EditorRealScreenDragOutcome.BLOCKED_PREFLIGHT,
            executeEditorRealScreenDragLaunch(
                spotEnabled = true,
                hasChanges = true,
                preflightCanLaunch = { false },
                saveDraft = { saves++; true },
                openDrag = { launches++; true },
                onDismiss = { dismissals++ }
            )
        )
        assertEquals(0, saves)
        assertEquals(0, launches)
        assertEquals(0, dismissals)

        assertEquals(
            EditorRealScreenDragOutcome.LAUNCHED,
            executeEditorRealScreenDragLaunch(
                spotEnabled = true,
                hasChanges = true,
                preflightCanLaunch = { true },
                saveDraft = { saves++; true },
                openDrag = { launches++; true },
                onDismiss = { dismissals++ }
            )
        )
        assertEquals(1, saves)
        assertEquals(1, launches)
        assertEquals(1, dismissals)

        // When save succeeds but openDrag fails (LAUNCH_FAILED), draft callback clears pending action so retry won't re-save.
        var pendingCleared = false
        assertEquals(
            EditorRealScreenDragOutcome.LAUNCH_FAILED,
            executeEditorRealScreenDragLaunch(
                spotEnabled = true,
                hasChanges = !pendingCleared,
                preflightCanLaunch = { true },
                saveDraft = { saves++; pendingCleared = true; true },
                openDrag = { launches++; false },
                onDismiss = { dismissals++ }
            )
        )
        assertTrue(pendingCleared)
        assertEquals(2, saves)
        assertEquals(2, launches)
        assertEquals(1, dismissals)
        assertEquals(
            EditorRealScreenDragOutcome.LAUNCHED,
            executeEditorRealScreenDragLaunch(
                spotEnabled = true,
                hasChanges = !pendingCleared,
                preflightCanLaunch = { true },
                saveDraft = { saves++; true },
                openDrag = { launches++; true },
                onDismiss = { dismissals++ }
            )
        )
        assertEquals(2, saves)
        assertEquals(3, launches)
        assertEquals(2, dismissals)

        // 3. NaN touchAlpha never crashes preview/subtitle and sanitizeTriggerSpotForSave clears stale initialPageId.
        val corruptSpot = TriggerSpotConfig(
            id = "s-nan",
            name = "测试入口",
            touchVisible = true,
            touchAlpha = Float.NaN,
            bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL,
            boundSubPanelId = "sp-1",
            initialPageId = "deleted-page"
        )
        val (_, miniSummary) = formatSpotMiniPreviewSummary(corruptSpot)
        assertTrue(miniSummary.contains("${(DEFAULT_TOUCH_ALPHA * 100f).toInt()}%"))
        val rowSubtitle = formatSpotSummarySubtitle(corruptSpot, emptyList())
        assertTrue(rowSubtitle.contains("可见"))
        val sanitized = sanitizeTriggerSpotForSave(
            spot = corruptSpot,
            pages = listOf(PageConfig(id = "valid-p1", name = "有效页", subPanelId = "sp-1")),
            pendingPanelAction = null
        )
        assertEquals(DEFAULT_TOUCH_ALPHA, sanitized.touchAlpha, 0.001f)
        assertEquals("", sanitized.initialPageId)
        val withPendingPanel = sanitizeTriggerSpotForSave(
            spot = corruptSpot.copy(initialPageId = "valid-p1"),
            pages = listOf(PageConfig(id = "valid-p1", name = "有效页", subPanelId = "sp-1")),
            pendingPanelAction = PendingIndependentPanelAction.NEW_BLANK
        )
        assertEquals("", withPendingPanel.initialPageId)

        // 4. Sequential commit fallback rolls back spot-1 atomically when spot-2 fails to persist.
        val spotA = TriggerSpotConfig(id = "a", name = "A", edge = TriggerPosition.LEFT, touchOffsetPercent = 50)
        val spotB = TriggerSpotConfig(id = "b", name = "B", edge = TriggerPosition.RIGHT, touchOffsetPercent = 60)
        val draft = TriggerZoneOverlayDraftState(
            initialTrigger = TriggerConfig(),
            initialBall = SuspensionBallConfig(),
            initialTriggerSpots = listOf(spotA, spotB),
            multiSpotWritable = true
        )
        draft.selectSpot("a")
        draft.updateSelectedTrigger { it.withTouchGeometry(offsetPercent = 20) }
        draft.selectSpot("b")
        draft.updateSelectedTrigger { it.withTouchGeometry(offsetPercent = 80) }

        val persisted = linkedMapOf("a" to spotA, "b" to spotB)
        val ok = draft.commit(
            onUpdateTrigger = { true },
            onUpdateBall = { true },
            onUpdateTriggerSpot = { id, fn ->
                if (id == "b") {
                    false
                } else {
                    persisted[id] = fn(persisted.getValue(id))
                    true
                }
            },
            onUpdateTriggerSpotsBatch = null
        )
        assertFalse(ok)
        assertEquals(50, persisted.getValue("a").touchOffsetPercent)
        assertEquals(60, persisted.getValue("b").touchOffsetPercent)
        assertEquals(setOf("a", "b"), draft.dirtySpotIds())

        // 5. Context menu first-frame fallbackTopInsetPx matches measured hostBounds top inset.
        val rootAnchor = Rect(800f, 296f, 1000f, 396f)
        val firstFrameSafe = translateAnchorToSafeArea(rootAnchor, Rect.Zero, fallbackTopInsetPx = 96f)
        val measuredSafe = translateAnchorToSafeArea(rootAnchor, Rect(0f, 96f, 1080f, 2300f), fallbackTopInsetPx = 96f)
        assertEquals(measuredSafe, firstFrameSafe)
    }
}
