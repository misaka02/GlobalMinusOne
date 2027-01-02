package com.example.globalminusone.ui.panel

import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.CompactGridResult
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.PanelGeometryOverride
import com.example.globalminusone.data.PendingIndependentPanelAction
import com.example.globalminusone.data.QuickActionItem
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.addTriggerSpot
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.ActivePanelSession
import com.example.globalminusone.data.policy.BALL_POS_MAX_PERCENT
import com.example.globalminusone.data.policy.BALL_POS_MIN_PERCENT
import com.example.globalminusone.data.policy.MAX_SECOND_SLIDE_TIMEOUT_MS
import com.example.globalminusone.data.policy.MAX_TRIGGER_SPOTS
import com.example.globalminusone.data.policy.MIN_SECOND_SLIDE_TIMEOUT_MS
import com.example.globalminusone.data.policy.PRIMARY_BALL_SPOT_ID
import com.example.globalminusone.data.policy.PRIMARY_EDGE_LEFT_SPOT_ID
import com.example.globalminusone.data.policy.PRIMARY_EDGE_RIGHT_SPOT_ID
import com.example.globalminusone.data.policy.PRIMARY_EDGE_SPOT_ID
import com.example.globalminusone.data.policy.SuspensionBallInteractionMode
import com.example.globalminusone.data.policy.TriggerSpotBindingMode
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotOperations
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.data.policy.applySuspensionBallConfigUpdate
import com.example.globalminusone.data.policy.applyTriggerConfigUpdate
import com.example.globalminusone.data.policy.expandEdgeSpotPositions
import com.example.globalminusone.data.policy.spotToSuspensionBallConfig
import com.example.globalminusone.data.policy.spotToTriggerConfig
import com.example.globalminusone.data.updateTriggerSpotsBatch
import com.example.globalminusone.service.overlay.DEFAULT_EDGE_TRIGGER_COLOR_HEX
import com.example.globalminusone.service.overlay.OverlayVisibilityPolicy
import com.example.globalminusone.service.overlay.computeBallPercentFromWindowOrigin
import com.example.globalminusone.service.overlay.computeBallWindowGeometry
import com.example.globalminusone.service.overlay.resolveEdgeTriggerAlpha
import com.example.globalminusone.testsupport.MemoryPreferences
import com.example.globalminusone.ui.panel.cards.ActionSheetClickGuard
import com.example.globalminusone.ui.panel.cards.ActionSheetPlacementEdge
import com.example.globalminusone.ui.panel.cards.CardLayoutActions
import com.example.globalminusone.ui.panel.cards.CardLayoutSnapshot
import com.example.globalminusone.ui.panel.cards.buildCardOptionsSheetModel
import com.example.globalminusone.ui.panel.cards.cardLayoutSnapshot
import com.example.globalminusone.ui.panel.cards.computeActionSheetPlacement
import com.example.globalminusone.ui.panel.cards.resolveActionSheetMaxHeightDp
import com.example.globalminusone.ui.panel.cards.translateAnchorToSafeArea
import com.example.globalminusone.ui.panel.container.resolveFallbackPortalOrigin
import com.example.globalminusone.ui.panel.container.resolveInitialPortalOriginReady
import com.example.globalminusone.ui.panel.editor.AnimationDurationDraftController
import com.example.globalminusone.ui.panel.editor.CardDragTrashState
import com.example.globalminusone.ui.panel.editor.ComponentEditDraft
import com.example.globalminusone.ui.panel.editor.SessionUndoStack
import com.example.globalminusone.ui.panel.editor.SubPanelDismissOutcome
import com.example.globalminusone.ui.panel.editor.TriggerZoneOverlayDraftState
import com.example.globalminusone.ui.panel.editor.TriggerZonePreviewGeometry
import com.example.globalminusone.ui.panel.editor.captureSubPanelGlobalAnimation
import com.example.globalminusone.ui.panel.editor.commitComponentLayoutEdit
import com.example.globalminusone.ui.panel.editor.computeTriggerHandlePillOffset
import com.example.globalminusone.ui.panel.editor.resolveDefaultTriggerHudDockTop
import com.example.globalminusone.ui.panel.editor.resolveEffectiveTriggerHudDockTop
import com.example.globalminusone.ui.panel.editor.resolveSubPanelDismissOutcome
import com.example.globalminusone.ui.panel.editor.resolveTriggerHudMaxHeightDp
import com.example.globalminusone.ui.panel.editor.revertSubPanelEditorState
import com.example.globalminusone.ui.panel.editor.shouldExpandThemeGeometryInitially
import com.example.globalminusone.ui.panel.keyboard.KeyboardCandidateOverlayHost
import com.example.globalminusone.ui.panel.layout.PageViewportStore
import com.example.globalminusone.ui.panel.shell.CommandSheetReturnState
import com.example.globalminusone.ui.panel.shell.commitPanelGeometryUpdate
import com.example.globalminusone.ui.panel.shell.resolveInspectorMaxHeightDp
import com.example.globalminusone.ui.settings.SpotEdgeSwitchMemory
import com.example.globalminusone.ui.settings.applySpotWaySelection
import com.example.globalminusone.ui.settings.computePreviewEdgeBarRect
import com.example.globalminusone.ui.settings.validateTriggerSpotDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Step93aTriggerOcclusionFakeEditTest {

    // -------------------------------------------------------------------------
    // Track 1: Occlusion, Portal Z-order, Anchors & HUD Dock Geometry
    // -------------------------------------------------------------------------

    @Test
    fun portalUpsert_reusedKeyMovesToFrontAndTiersStayIsolated() {
        val portal = PanelOverlayPortalState()
        portal.upsert("folder-1", animated = false, tier = PortalLayerTier.CONTAINER_POPUP) {}
        portal.upsert("folder-2", animated = false, tier = PortalLayerTier.CONTAINER_POPUP) {}
        portal.upsert("menu-1", animated = true, tier = PortalLayerTier.FLOATING_OVERLAY) {}

        assertEquals(listOf("folder-1", "folder-2", "menu-1"), portal.entries.map { it.key })
        assertTrue(portal.hasEntriesForTier(PortalLayerTier.CONTAINER_POPUP))
        assertTrue(portal.hasEntriesForTier(PortalLayerTier.FLOATING_OVERLAY))

        // Normal in-place recomposition preserves stack order so background folders do not steal z-order.
        portal.upsert("folder-1", animated = false, tier = PortalLayerTier.CONTAINER_POPUP) {}
        assertEquals(listOf("folder-1", "folder-2", "menu-1"), portal.entries.map { it.key })

        // Explicit bringToFront or reopening a dismissed animated layer promotes it to the top.
        portal.upsert("folder-1", animated = false, tier = PortalLayerTier.CONTAINER_POPUP, bringToFront = true) {}
        assertEquals("folder-1", portal.entries.last().key)

        portal.upsert("sheet-a", animated = true, tier = PortalLayerTier.FLOATING_OVERLAY) {}
        portal.upsert("sheet-b", animated = true, tier = PortalLayerTier.FLOATING_OVERLAY) {}
        portal.dismiss("sheet-a")
        portal.upsert("sheet-a", animated = true, tier = PortalLayerTier.FLOATING_OVERLAY) {}
        assertEquals("sheet-a", portal.entries.last().key)

        portal.remove("menu-1")
        portal.remove("sheet-a")
        portal.remove("sheet-b")
        assertFalse(portal.hasEntriesForTier(PortalLayerTier.FLOATING_OVERLAY))
        assertTrue(portal.hasEntriesForTier(PortalLayerTier.CONTAINER_POPUP))
    }

    @Test
    fun actionSheetPlacement_anchorsNearCardAndTranslatesSafeAreaCoordinates() {
        val viewport = IntSize(1080, 2200)
        val sheet = IntSize(280, 340)
        val leftTop = computeActionSheetPlacement(
            anchorInSafeArea = Rect(40f, 120f, 220f, 240f),
            sheetSize = sheet,
            viewportSize = viewport,
            marginPx = 24,
            gapPx = 16
        )
        assertEquals(ActionSheetPlacementEdge.BELOW, leftTop.edge)
        assertEquals(256, leftTop.offset.y)

        val rightBottom = computeActionSheetPlacement(
            anchorInSafeArea = Rect(840f, 1940f, 1020f, 2100f),
            sheetSize = sheet,
            viewportSize = viewport,
            marginPx = 24,
            gapPx = 16
        )
        assertEquals(ActionSheetPlacementEdge.ABOVE, rightBottom.edge)
        assertTrue(rightBottom.offset.x > 700)
        assertEquals(1940 - 16 - 340, rightBottom.offset.y)

        val host = Rect(left = 100f, top = 50f, right = 500f, bottom = 950f)
        val anchor = Rect(left = 140f, top = 100f, right = 220f, bottom = 180f)
        val translated = translateAnchorToSafeArea(anchor, host)!!
        assertEquals(40f, translated.left, 0.001f)
        assertEquals(50f, translated.top, 0.001f)
        assertNull(translateAnchorToSafeArea(Rect.Zero, host))
    }

    @Test
    fun triggerHudDockAndClearance_keepsBottomBarAccessibleAndRespectsLandscapeHeight() {
        assertTrue(resolveDefaultTriggerHudDockTop(false, TriggerConfig(triggerPosition = TriggerPosition.BOTTOM)))
        assertTrue(resolveDefaultTriggerHudDockTop(false, TriggerConfig(triggerPosition = TriggerPosition.LEFT, touchOffsetPercent = 75)))
        assertFalse(resolveDefaultTriggerHudDockTop(false, TriggerConfig(triggerPosition = TriggerPosition.TOP)))
        assertFalse(resolveDefaultTriggerHudDockTop(false, TriggerConfig(triggerPosition = TriggerPosition.LEFT, touchOffsetPercent = 30)))
        assertFalse(resolveDefaultTriggerHudDockTop(true, TriggerConfig(triggerWay = TriggerWay.SUSPENSION_BALL)))

        val bottomGeom = TriggerZonePreviewGeometry(
            position = TriggerPosition.BOTTOM,
            xPx = 300f,
            yPx = 2340f,
            widthPx = 360f,
            heightPx = 60f,
            movableSpanPx = 720f,
            isHorizontalEdge = true
        )
        val dockedBottomPill = computeTriggerHandlePillOffset(
            geometry = bottomGeom,
            pillSizePx = IntSize(300, 120),
            screenWidthPx = 1080f,
            screenHeightPx = 2400f,
            density = 3f,
            hudDockedAtTop = false
        )
        val dockedTopPill = computeTriggerHandlePillOffset(
            geometry = bottomGeom,
            pillSizePx = IntSize(300, 120),
            screenWidthPx = 1080f,
            screenHeightPx = 2400f,
            density = 3f,
            topClearancePx = 560f,
            bottomClearancePx = 0f,
            hudDockedAtTop = true
        )
        assertTrue(
            "When HUD docks at top, bottom trigger handle must stay much closer to the bottom bar",
            dockedTopPill.y > dockedBottomPill.y + 400
        )

        assertEquals(220f, resolveTriggerHudMaxHeightDp(340f).value, 0.01f)
        assertEquals(460f, resolveTriggerHudMaxHeightDp(900f).value, 0.01f)
        assertTrue(resolveTriggerHudMaxHeightDp(Float.NaN).value in 220f..460f)

        // Short landscape / IME screens must not squash compactFit inspector sheets to 62%.
        assertEquals(320f, resolveInspectorMaxHeightDp(screenHeightDp = 340f, compactFit = true, fallbackMaxDp = 280f).value, 0.01f)
        assertEquals(496f, resolveInspectorMaxHeightDp(screenHeightDp = 800f, compactFit = true, fallbackMaxDp = 656f).value, 0.01f)
    }

    // -------------------------------------------------------------------------
    // Track 2: Trigger Zones, Multi-Spot Sync, Ball Mode/Lock & Preview Alignment
    // -------------------------------------------------------------------------

    @Test
    fun validateTriggerSpotDraft_blocksUnboundIndependentPanelAndAllowsValidModes() {
        val existingPanel = SubPanelConfig(id = "sub-1", name = "工具面板")
        val unbound = TriggerSpotConfig(
            id = "s1",
            name = "右侧独立",
            bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL,
            boundSubPanelId = ""
        )
        assertNotNull(validateTriggerSpotDraft("右侧独立", unbound, listOf(existingPanel), pendingPanelAction = null))
        assertNotNull(
            validateTriggerSpotDraft("右侧独立", unbound.copy(boundSubPanelId = "missing"), listOf(existingPanel), pendingPanelAction = null)
        )
        assertNull(validateTriggerSpotDraft("右侧独立", unbound, listOf(existingPanel), pendingPanelAction = PendingIndependentPanelAction.NEW_BLANK))
        assertNull(validateTriggerSpotDraft("右侧独立", unbound.copy(boundSubPanelId = "sub-1"), listOf(existingPanel), pendingPanelAction = null))
        assertNotNull(validateTriggerSpotDraft("   ", unbound.copy(boundSubPanelId = "sub-1"), listOf(existingPanel), pendingPanelAction = null))

        val overrideSpot = TriggerSpotConfig(
            id = "s2",
            name = "独立尺寸",
            bindingMode = TriggerSpotBindingMode.MAIN_WITH_OVERRIDE,
            geometryOverride = PanelGeometryOverride(panelWidthPercent = 82, panelHeightPercent = 76)
        )
        assertNull(validateTriggerSpotDraft("独立尺寸", overrideSpot, emptyList(), pendingPanelAction = null))
    }

    @Test
    fun spotEdgeSwitchMemory_togglingToBottomAndBackRestoresPriorSwipeUpAndOffset() {
        val memory = SpotEdgeSwitchMemory()
        val initial = TriggerSpotConfig(
            id = "e1",
            edge = TriggerPosition.LEFT,
            swipeUpAction = GestureAction.NONE,
            touchOffsetPercent = 60
        )
        val onBottom = memory.applyEdgeSelection(initial, TriggerPosition.BOTTOM)
        assertEquals(TriggerPosition.BOTTOM, onBottom.edge)
        assertEquals(GestureAction.BOTTOM_OPEN_NOS, onBottom.swipeUpAction)
        assertEquals(85, onBottom.touchOffsetPercent)

        val backToLeft = memory.applyEdgeSelection(onBottom, TriggerPosition.LEFT)
        assertEquals(TriggerPosition.LEFT, backToLeft.edge)
        assertEquals(GestureAction.NONE, backToLeft.swipeUpAction)
        assertEquals(60, backToLeft.touchOffsetPercent)

        // Custom non-NONE swipeUpAction must never be clobbered when switching to BOTTOM.
        val customInitial = initial.copy(swipeUpAction = GestureAction.HOME, touchOffsetPercent = 20)
        val customBottom = memory.applyEdgeSelection(customInitial, TriggerPosition.BOTTOM)
        assertEquals(GestureAction.HOME, customBottom.swipeUpAction)
        assertEquals(20, customBottom.touchOffsetPercent)
    }

    @Test
    fun spotProjectionAndSync_preservesPrimaryAndSecondaryOverridesWithoutCrossOverwrite() {
        val ballSpot = TriggerSpotConfig(
            id = "ball-custom",
            spotType = TriggerSpotType.FLOATING_BALL,
            ballRadiusDp = 34,
            ballAlpha = 0.55f,
            ballInteractionMode = SuspensionBallInteractionMode.CUSTOM_GESTURES,
            ballPositionLocked = true,
            singleTapAction = GestureAction.BACK,
            swipeUpAction = GestureAction.HOME
        )
        val projectedBall = spotToSuspensionBallConfig(
            ballSpot,
            SuspensionBallConfig(
                interactionMode = SuspensionBallInteractionMode.SIMPLE_TAP,
                positionLocked = false
            )
        )
        assertEquals(SuspensionBallInteractionMode.CUSTOM_GESTURES, projectedBall.interactionMode)
        assertTrue(projectedBall.positionLocked)

        val edgeSpot = TriggerSpotConfig(
            id = "edge-second",
            triggerWay = TriggerWay.SECOND_SLIDE,
            secondSlideTimeoutMs = 3600
        )
        val projectedEdge = spotToTriggerConfig(edgeSpot, TriggerConfig(secondSlideTimeoutMs = 1200))
        assertEquals(3600, projectedEdge.secondSlideTimeoutMs)
        assertEquals(
            MIN_SECOND_SLIDE_TIMEOUT_MS,
            spotToTriggerConfig(edgeSpot.copy(secondSlideTimeoutMs = 10), TriggerConfig()).secondSlideTimeoutMs
        )
        assertEquals(
            MAX_SECOND_SLIDE_TIMEOUT_MS,
            spotToTriggerConfig(edgeSpot.copy(secondSlideTimeoutMs = 9999), TriggerConfig()).secondSlideTimeoutMs
        )

        // Primary edge spot keeps explicit vibrate/minSwipe/timeout when an unrelated global trigger field changes.
        val stateWithPrimaryEdge = GlobalMinusOneState(
            triggerConfig = TriggerConfig(touchHeightPercent = 20, vibrate = true, minimumSwipeDistanceDp = 48),
            triggerSpots = listOf(
                TriggerSpotConfig(
                    id = PRIMARY_EDGE_SPOT_ID,
                    vibrate = false,
                    useSystemVibrate = true,
                    minimumSwipeDistanceDp = 72,
                    secondSlideTimeoutMs = 2400
                ),
                TriggerSpotConfig(id = "extra-1", edge = TriggerPosition.RIGHT)
            )
        )
        val afterHeightEdit = applyTriggerConfigUpdate(stateWithPrimaryEdge) { it.copy(touchHeightPercent = 35) }
        val primaryAfter = afterHeightEdit.triggerSpots.first { it.id == PRIMARY_EDGE_SPOT_ID }
        assertEquals(false, primaryAfter.vibrate)
        assertEquals(true, primaryAfter.useSystemVibrate)
        assertEquals(72, primaryAfter.minimumSwipeDistanceDp)
        assertEquals(2400, primaryAfter.secondSlideTimeoutMs)

        // Secondary ball keeps its independently customized radius/alpha/gestures when global ball changes.
        val stateWithBalls = GlobalMinusOneState(
            suspensionBallConfig = SuspensionBallConfig(
                radiusDp = 22,
                alpha = 0.75f,
                singleTapAction = GestureAction.LEFT_OPEN_NOS,
                swipeUpAction = GestureAction.NONE
            ),
            triggerSpots = listOf(
                TriggerSpotConfig(id = PRIMARY_BALL_SPOT_ID, spotType = TriggerSpotType.FLOATING_BALL),
                ballSpot
            )
        )
        val afterGlobalBallEdit = applySuspensionBallConfigUpdate(stateWithBalls) {
            it.copy(radiusDp = 30, alpha = 0.90f, singleTapAction = GestureAction.RIGHT_OPEN_NOS, swipeUpAction = GestureAction.LOCK)
        }
        val customAfter = afterGlobalBallEdit.triggerSpots.first { it.id == "ball-custom" }
        assertEquals(34, customAfter.ballRadiusDp)
        assertEquals(0.55f, customAfter.ballAlpha, 0.001f)
        assertEquals(GestureAction.BACK, customAfter.singleTapAction)
        assertEquals(GestureAction.HOME, customAfter.swipeUpAction)
        assertEquals(SuspensionBallInteractionMode.CUSTOM_GESTURES, customAfter.ballInteractionMode)
        assertEquals(true, customAfter.ballPositionLocked)
    }

    @Test
    fun invisibleSecondSlideAlpha_customPerSpotLandscape_andAtomicMultiSpotCommit() {
        // Invisible hot-zone MUST show armed flash for SECOND_SLIDE while staying 0f on plain touch.
        assertEquals(0f, resolveEdgeTriggerAlpha(touchVisible = false, touchAlpha = 0.5f, isTouched = true, isSecondSlideHighlighted = false), 0.001f)
        assertTrue(resolveEdgeTriggerAlpha(touchVisible = false, touchAlpha = 0.5f, isTouched = false, isSecondSlideHighlighted = true) >= 0.8f)

        // CUSTOM_PER_SPOT with null spot override defaults safely to HIDE rather than allowing direct swipe.
        val perSpotState = GlobalMinusOneState(
            triggerConfig = TriggerConfig(landscapeBehavior = LandscapeTriggerBehavior.CUSTOM_PER_SPOT)
        )
        assertEquals(
            LandscapeTriggerBehavior.HIDE,
            OverlayVisibilityPolicy.resolveEffectiveLandscapeBehavior(perSpotState, spotOverride = null)
        )
        assertEquals(
            LandscapeTriggerBehavior.ALLOW_DIRECT,
            OverlayVisibilityPolicy.resolveEffectiveLandscapeBehavior(perSpotState, spotOverride = LandscapeTriggerBehavior.ALLOW_DIRECT)
        )
        assertFalse(
            OverlayVisibilityPolicy.shouldShowTrigger(
                state = perSpotState,
                foregroundPackage = "com.game.app",
                isLandscape = true,
                panelVisible = false,
                spotLandscapeBehavior = null
            )
        )

        // Bottom preview lifts when overlapping center Home gesture band.
        val bottomCfg = TriggerConfig(triggerPosition = TriggerPosition.BOTTOM, touchHeightPercent = 40, touchOffsetPercent = 50)
        val flushRect = computePreviewEdgeBarRect(TriggerPosition.BOTTOM, bottomCfg, 100f, 200f, mandatoryBottomGestureFraction = 0f)!!
        val liftedRect = computePreviewEdgeBarRect(TriggerPosition.BOTTOM, bottomCfg, 100f, 200f, mandatoryBottomGestureFraction = 0.04f)!!
        assertTrue(liftedRect.top < flushRect.top)

        // Atomic repository batch commit rejects all updates when any target spotId is missing.
        val repo = MinusOneRepository(MemoryPreferences())
        assertTrue(repo.addTriggerSpot(TriggerSpotConfig(id = "spot-b", name = "右侧", edge = TriggerPosition.RIGHT, touchOffsetPercent = 40)))
        val spotAId = repo.state.value.triggerSpots.first().id
        assertFalse(
            repo.updateTriggerSpotsBatch(
                mapOf(
                    spotAId to { it.copy(touchOffsetPercent = 12) },
                    "missing-spot" to { it.copy(touchOffsetPercent = 88) }
                )
            )
        )
        assertNotEquals(12, repo.state.value.triggerSpots.first { it.id == spotAId }.touchOffsetPercent)
        assertTrue(
            repo.updateTriggerSpotsBatch(
                mapOf(
                    spotAId to { it.copy(touchOffsetPercent = 12) },
                    "spot-b" to { it.copy(touchOffsetPercent = 88) }
                )
            )
        )
        assertEquals(12, repo.state.value.triggerSpots.first { it.id == spotAId }.touchOffsetPercent)
        assertEquals(88, repo.state.value.triggerSpots.first { it.id == "spot-b" }.touchOffsetPercent)

        // Draft state deduplicates duplicate spotIds, resets sidePull offset + color, and rolls back on partial failure.
        val dupSpot = TriggerSpotConfig(id = "dup", name = "A", sidePullHorizontalOffsetDp = 44, touchColorHex = 0xFF6EA3E8L)
        val secondSpot = TriggerSpotConfig(id = "s2", name = "B", touchOffsetPercent = 50)
        val draft = TriggerZoneOverlayDraftState(
            initialTrigger = TriggerConfig(),
            initialBall = SuspensionBallConfig(),
            initialTriggerSpots = listOf(dupSpot, dupSpot.copy(name = "A-dup"), secondSpot),
            multiSpotWritable = true
        )
        assertEquals(2, draft.draftSpots.size)
        draft.resetSelectedToDefaults()
        assertEquals(-1, draft.effectiveTrigger.sidePullHorizontalOffsetDp)
        assertEquals(DEFAULT_EDGE_TRIGGER_COLOR_HEX, draft.effectiveTrigger.touchColorHex)

        draft.selectSpot("s2")
        draft.updateSelectedTrigger { it.withTouchGeometry(offsetPercent = 77) }
        var batchCalls = 0
        var lastBatchKeys: Set<String> = emptySet()
        val failedBatch = draft.commit(
            onUpdateTrigger = { error("multi-spot batch expected") },
            onUpdateBall = { error("multi-spot batch expected") },
            onUpdateTriggerSpot = { _, _ -> error("atomic batch writer should take precedence") },
            onUpdateTriggerSpotsBatch = { transforms ->
                batchCalls++
                lastBatchKeys = transforms.keys
                false
            }
        )
        assertFalse(failedBatch)
        assertEquals(1, batchCalls)
        assertEquals(setOf("dup", "s2"), lastBatchKeys)
        assertTrue("Both dirty spots must remain dirty when atomic batch write fails", draft.hasAnyChanges())

        val succeededBatch = draft.commit(
            onUpdateTrigger = { error("multi-spot batch expected") },
            onUpdateBall = { error("multi-spot batch expected") },
            onUpdateTriggerSpot = { _, _ -> error("atomic batch writer should take precedence") },
            onUpdateTriggerSpotsBatch = { transforms ->
                batchCalls++
                lastBatchKeys = transforms.keys
                true
            }
        )
        assertTrue(succeededBatch)
        assertEquals(2, batchCalls)
        assertEquals(setOf("dup", "s2"), lastBatchKeys)
        assertFalse(draft.hasAnyChanges())
    }

    // -------------------------------------------------------------------------
    // Track 3: Panel Session Guards, Context Sheet Failures, Undo & Revert Loops
    // -------------------------------------------------------------------------

    @Test
    fun panelSessionState_routesBackAndDoneThroughGuardedHandlersAndCommitsGeometryPreview() {
        val repo = MinusOneRepository(MemoryPreferences())
        val portal = PanelOverlayPortalState()
        val subPanelNav = SubPanelNavigationController(repo, portal)
        val session = PanelSessionUiState(
            overlayPortal = portal,
            modalHost = PanelModalHostState(),
            keyboardCandidateHost = KeyboardCandidateOverlayHost(),
            folderReturnState = FolderReturnState(),
            commandSheetReturn = CommandSheetReturnState(),
            cardDragTrashState = CardDragTrashState(),
            pageViewports = PageViewportStore()
        )

        var componentGuardCalls = 0
        session.editingComponent = ComponentItem(id = "c1", type = ComponentType.NOTE_CARD)
        session.activeComponentEditorDismissHandler = { componentGuardCalls++ }
        assertTrue(session.handleEditorBack(repo, subPanelNav, ""))
        assertEquals(1, componentGuardCalls)
        assertNotNull("Guarded handler owns dismissal rather than silent clear", session.editingComponent)
        session.dismissComponentEditor()
        session.activeComponentEditorDismissHandler = null

        var triggerGuardCalls = 0
        session.triggerZoneExpanded = true
        session.activeTriggerZoneCancelHandler = { triggerGuardCalls++ }
        session.handleEditStudioDone(repo)
        session.toggleTriggerZoneOverlay()
        assertEquals(2, triggerGuardCalls)
        assertTrue(session.triggerZoneExpanded)
        session.activeTriggerZoneCancelHandler = null
        session.triggerZoneExpanded = false

        val previewTheme = ThemeConfig(panelWidthPercent = 88)
        session.panelGeometryExpanded = true
        session.previewPanelTheme = previewTheme
        var committedPreview: ThemeConfig? = null
        assertTrue(session.handleEditorBack(repo, subPanelNav, "", onCommitPreview = { committedPreview = it; true }))
        assertEquals(previewTheme, committedPreview)
        assertFalse(session.panelGeometryExpanded)
        assertNull(session.previewPanelTheme)
    }

    @Test
    fun cardContextSheet_doesNotDismissAndReportsFailureWhenWriteFails() {
        val repo = MinusOneRepository(MemoryPreferences())
        val container = ComponentItem(
            id = "box-1",
            type = ComponentType.CONTAINER_BOX,
            containerLayout = ContainerLayoutType.GRID,
            containerColumns = 3,
            containerCompact = false
        )
        val failingActions = object : CardLayoutActions {
            override val current: CardLayoutSnapshot get() = repo.state.value.cardLayoutSnapshot()
            override val imageAccessRevisions: Map<String, Long> = emptyMap()
            @androidx.compose.runtime.Composable override fun observe(): CardLayoutSnapshot = current
            override fun setEditMode(enabled: Boolean): Boolean = false
            override fun selectComponent(componentId: String?) = Unit
            override fun updateComponent(pageIndex: Int, componentId: String, transform: (ComponentItem) -> ComponentItem): Boolean = false
            override fun removeComponent(pageIndex: Int, componentId: String): Boolean = false
            override fun clearContainerActions(pageIndex: Int, containerId: String): Boolean = false
            override fun transferComponent(sourcePageId: String, componentId: String, targetPageId: String, targetContainerId: String?, copy: Boolean): Boolean = false
            override fun placeChildInContainerGrid(pageIndex: Int, containerId: String, movedId: String, targetCol: Int, targetRow: Int, widthDp: Float, stepYDp: Float, iconColumns: Int, fontScale: Float): Boolean = false
            override fun placeActionInContainerGrid(pageIndex: Int, containerId: String, movedId: String, targetCol: Int, targetRow: Int, iconColumns: Int): Boolean = false
            override fun compactContainerGridPlacements(pageIndex: Int, containerId: String, widthDp: Float, stepYDp: Float, iconColumns: Int): Boolean = false
        }

        var dismissCount = 0
        var failCount = 0
        val model = buildCardOptionsSheetModel(
            item = container,
            pageIndex = 0,
            pageLayoutType = PageLayoutType.GRID,
            inFolderEdit = false,
            layoutLocked = false,
            layoutActions = failingActions,
            canAddChild = true,
            canAddAbove = false,
            onDismiss = { dismissCount++ },
            onAddChild = {},
            onAddAbove = {},
            onOpenProperties = {},
            onRequestDestructive = {},
            onMutationFailed = { failCount++ }
        )

        // Trigger column change, compact toggle, and layout mode toggle.
        model.segmentedGroups.single().options.first { it.label == "4列" }.onClick()
        model.secondaryActions.first { it.label.contains("紧凑气泡") }.onClick()
        model.secondaryActions.first { it.label.contains("自由布局") }.onClick()

        assertEquals(0, dismissCount)
        assertEquals(3, failCount)
    }

    @Test
    fun subPanelRevert_atomicallyRestoresAddedAndDeletedPagesAndRejectsWhenLocked() {
        val repo = MinusOneRepository(MemoryPreferences())
        val mainPageCountBefore = repo.state.value.pages.count { it.subPanelId.isEmpty() }
        val sub = repo.createSubPanel("工具子面板", inheritGeometry = true, defaultLayout = PageLayoutType.GRID)!!
        val initialSub = repo.state.value.subPanels.first { it.id == sub.id }
        val initialOwnedPages = repo.state.value.pages.filter { it.subPanelId == sub.id }
        val initialAnim = captureSubPanelGlobalAnimation(repo.state.value.themeConfig)

        // Mutate name, add a new page, delete the original page, and tweak global sub-panel animation.
        assertTrue(repo.updateSubPanel(sub.id) { it.copy(name = "已改名") })
        val addedIdx = repo.addPage(PageLayoutType.FREE, "临时新增页", sub.id)
        assertTrue(addedIdx >= 0)
        assertTrue(repo.deletePageById(initialOwnedPages.single().id, expectedSubPanelId = sub.id))
        assertTrue(repo.updateThemeConfig { it.copy(moduleAnimations = it.moduleAnimations.copy(subPanelDurationMs = 420)) })

        // Locked layout must refuse revert without mutating state.
        assertTrue(repo.setLayoutLocked(true))
        assertFalse(revertSubPanelEditorState(repo, sub.id, initialSub, initialAnim, initialOwnedPages))
        assertEquals("已改名", repo.state.value.subPanels.first { it.id == sub.id }.name)

        // Unlocking and reverting restores config, original owned pages, and global animation while preserving main pages.
        assertTrue(repo.setLayoutLocked(false))
        assertTrue(revertSubPanelEditorState(repo, sub.id, initialSub, initialAnim, initialOwnedPages))
        assertEquals("工具子面板", repo.state.value.subPanels.first { it.id == sub.id }.name)
        assertEquals(initialOwnedPages.map { it.id }, repo.state.value.pages.filter { it.subPanelId == sub.id }.map { it.id })
        assertEquals(initialAnim, captureSubPanelGlobalAnimation(repo.state.value.themeConfig))
        assertEquals(mainPageCountBefore, repo.state.value.pages.count { it.subPanelId.isEmpty() })
    }

    @Test
    fun componentDraftCompactRevert_undoStackFailureGuard_animationDragGuard_andGeometryReturn() {
        // 1. Compact-align marks ComponentEditDraft dirty and revertOn restores original children & actions.
        val childA = ComponentItem(id = "ch-1", type = ComponentType.APP_ICON, x = 4, y = 8)
        val actA = QuickActionItem(id = "qa-1", title = "A", intentUri = "app://a")
        val baseline = ComponentItem(
            id = "folder-1",
            type = ComponentType.FOLDER,
            containerComponents = listOf(childA),
            containerActions = listOf(actA)
        )
        val draft = ComponentEditDraft(baseline)
        assertFalse(draft.hasAnyChangesComparedToBaseline())
        draft.childrenLayoutMutated = true
        assertTrue(draft.hasAnyChangesComparedToBaseline())
        val compactedLive = baseline.copy(containerComponents = listOf(childA.copy(x = 0, y = 0)), containerActions = emptyList())
        val reverted = draft.revertOn(compactedLive)
        assertEquals(baseline.containerComponents, reverted.containerComponents)
        assertEquals(baseline.containerActions, reverted.containerActions)

        // 2. SessionUndoStack preserves stacks when write fails.
        val stack = SessionUndoStack<Int>()
        stack.push(10)
        assertFalse(stack.undoIfApplied(20) { false })
        assertEquals(1, stack.size)
        assertEquals(0, stack.redoSize)
        assertTrue(stack.undoIfApplied(20) { true })
        assertEquals(0, stack.size)
        assertEquals(1, stack.redoSize)
        assertFalse(stack.redoIfApplied(10) { false })
        assertEquals(1, stack.redoSize)
        assertTrue(stack.redoIfApplied(10) { true })
        assertEquals(1, stack.size)
        assertEquals(0, stack.redoSize)

        // 3. AnimationDurationDraftController protects in-flight drag draft from external syncPersisted.
        var committedMs = -1
        val animCtrl = AnimationDurationDraftController(initialPersistedMs = 260, initialCommit = { committedMs = it })
        animCtrl.setDragging(true)
        animCtrl.updateDraft(410)
        animCtrl.syncPersisted(300, { committedMs = it })
        assertEquals(410, animCtrl.draftMs)
        assertTrue(animCtrl.commitDraft())
        assertEquals(410, committedMs)

        // 4. Theme geometry initial expansion check.
        assertTrue(shouldExpandThemeGeometryInitially("面板尺寸与布局"))
        assertFalse(shouldExpandThemeGeometryInitially(""))

        // 5. commitPanelGeometryUpdate returns false when not in editMode or locked, true when editable.
        val repo = MinusOneRepository(MemoryPreferences())
        assertFalse(commitPanelGeometryUpdate(repo, null, ThemeConfig(panelWidthPercent = 84), isPhoneLandscape = false, ActivePanelSession()))
        assertTrue(repo.setEditMode(true))
        assertTrue(commitPanelGeometryUpdate(repo, null, ThemeConfig(panelWidthPercent = 84), isPhoneLandscape = false, ActivePanelSession()))
        assertEquals(84, repo.state.value.themeConfig.panelWidthPercent)
        assertTrue(repo.finishPanelEdit(save = true))
        assertTrue(repo.setLayoutLocked(true))
        assertFalse(commitPanelGeometryUpdate(repo, null, ThemeConfig(panelWidthPercent = 60), isPhoneLandscape = false, ActivePanelSession()))
        assertEquals(84, repo.state.value.themeConfig.panelWidthPercent)
    }

    // -------------------------------------------------------------------------
    // Step 9.3a-fix Regression Tests (6 P0 + 15 P1 End-to-End Coverage)
    // -------------------------------------------------------------------------

    @Test
    fun triggerSync_singleFieldGlobalHapticsSwipeTimeout_andPrimaryCustomIsolation_andBothQuota() {
        val primaryCustomized = TriggerSpotConfig(
            id = PRIMARY_EDGE_SPOT_ID,
            edge = TriggerPosition.LEFT,
            touchAlpha = 0.82f,
            touchColorHex = 0xFF64B5A0L,
            openAnchorMode = ShowSideMode.RIGHT,
            vibrate = false,
            useSystemVibrate = true,
            minimumSwipeDistanceDp = 72,
            secondSlideTimeoutMs = 2500,
            swipeUpAction = GestureAction.HOME
        )
        val extra = TriggerSpotConfig(id = "extra-right", edge = TriggerPosition.RIGHT)
        val baseState = GlobalMinusOneState(
            triggerConfig = TriggerConfig(
                vibrate = true,
                useSystemVibrate = false,
                minimumSwipeDistanceDp = 48,
                secondSlideTimeoutMs = 1500
            ),
            triggerSpots = listOf(primaryCustomized, extra)
        )

        // P0-1: Changing each of the 4 global trigger fields individually triggers sync and resets ONLY that field.
        val afterVibrate = applyTriggerConfigUpdate(baseState) { it.copy(vibrate = false) }
            .triggerSpots.first { it.id == PRIMARY_EDGE_SPOT_ID }
        assertNull(afterVibrate.vibrate)
        assertEquals(true, afterVibrate.useSystemVibrate)
        assertEquals(72, afterVibrate.minimumSwipeDistanceDp)
        assertEquals(2500, afterVibrate.secondSlideTimeoutMs)
        // P1-7: Unrelated customized appearance/anchor/gestures on primary spot must stay untouched.
        assertEquals(0.82f, afterVibrate.touchAlpha, 0.001f)
        assertEquals(0xFF64B5A0L, afterVibrate.touchColorHex)
        assertEquals(ShowSideMode.RIGHT, afterVibrate.openAnchorMode)
        assertEquals(GestureAction.HOME, afterVibrate.swipeUpAction)

        val afterSysVib = applyTriggerConfigUpdate(baseState) { it.copy(useSystemVibrate = true) }
            .triggerSpots.first { it.id == PRIMARY_EDGE_SPOT_ID }
        assertNull(afterSysVib.useSystemVibrate)
        assertEquals(false, afterSysVib.vibrate)

        val afterMinSwipe = applyTriggerConfigUpdate(baseState) { it.copy(minimumSwipeDistanceDp = 64) }
            .triggerSpots.first { it.id == PRIMARY_EDGE_SPOT_ID }
        assertNull(afterMinSwipe.minimumSwipeDistanceDp)
        assertEquals(2500, afterMinSwipe.secondSlideTimeoutMs)

        val afterTimeout = applyTriggerConfigUpdate(baseState) { it.copy(secondSlideTimeoutMs = 2200) }
            .triggerSpots.first { it.id == PRIMARY_EDGE_SPOT_ID }
        assertNull(afterTimeout.secondSlideTimeoutMs)
        assertEquals(72, afterTimeout.minimumSwipeDistanceDp)

        // P1-7: BOTH -> single preserves binding & geometryOverride metadata instead of dropping when 2 primaries exist.
        val bothState = GlobalMinusOneState(
            triggerConfig = TriggerConfig(triggerPosition = TriggerPosition.BOTH),
            triggerSpots = listOf(
                TriggerSpotConfig(
                    id = PRIMARY_EDGE_LEFT_SPOT_ID,
                    edge = TriggerPosition.LEFT,
                    bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL,
                    boundSubPanelId = "sub-left"
                ),
                TriggerSpotConfig(
                    id = PRIMARY_EDGE_RIGHT_SPOT_ID,
                    edge = TriggerPosition.RIGHT,
                    bindingMode = TriggerSpotBindingMode.MAIN_WITH_OVERRIDE,
                    geometryOverride = PanelGeometryOverride(panelWidthPercent = 77)
                ),
                extra
            )
        )
        val afterBothToRight = applyTriggerConfigUpdate(bothState) { it.copy(triggerPosition = TriggerPosition.RIGHT) }
        val survivingPrimary = afterBothToRight.triggerSpots.first { it.id == PRIMARY_EDGE_SPOT_ID }
        assertEquals(TriggerSpotBindingMode.MAIN_WITH_OVERRIDE, survivingPrimary.bindingMode)
        assertEquals(77, survivingPrimary.geometryOverride?.panelWidthPercent)

        // P1-7: 7 extra spots + 1 primary switching to BOTH collapses into single BOTH primary without dropping RIGHT.
        val sevenExtras = (1..7).map { TriggerSpotConfig(id = "extra-$it", edge = TriggerPosition.LEFT) }
        val fullState = GlobalMinusOneState(
            triggerConfig = TriggerConfig(triggerPosition = TriggerPosition.LEFT),
            triggerSpots = listOf(TriggerSpotConfig(id = PRIMARY_EDGE_SPOT_ID, edge = TriggerPosition.LEFT)) + sevenExtras
        )
        val switchedToBoth = applyTriggerConfigUpdate(fullState) { it.copy(triggerPosition = TriggerPosition.BOTH) }
        assertEquals(MAX_TRIGGER_SPOTS, switchedToBoth.triggerSpots.size)
        val collapsedPrimary = switchedToBoth.triggerSpots.first { it.id == PRIMARY_EDGE_SPOT_ID }
        assertEquals(TriggerPosition.BOTH, collapsedPrimary.edge)
        assertEquals(listOf(TriggerPosition.LEFT, TriggerPosition.RIGHT), expandEdgeSpotPositions(collapsedPrimary))

        // P1-7: Primary ball keeps dynamic null inheritance for haptics and preserves unrelated custom ball fields.
        val ballState = GlobalMinusOneState(
            suspensionBallConfig = SuspensionBallConfig(radiusDp = 22, alpha = 0.75f, vibrate = true, useSystemVibrate = false),
            triggerSpots = listOf(
                TriggerSpotConfig(
                    id = PRIMARY_BALL_SPOT_ID,
                    spotType = TriggerSpotType.FLOATING_BALL,
                    ballRadiusDp = 30,
                    ballAlpha = 0.50f,
                    vibrate = false,
                    useSystemVibrate = true,
                    singleTapAction = GestureAction.BACK
                )
            )
        )
        val afterBallVibrate = applySuspensionBallConfigUpdate(ballState) { it.copy(vibrate = false) }
            .triggerSpots.first { it.id == PRIMARY_BALL_SPOT_ID }
        assertNull("Primary ball must reset vibrate to null for dynamic inheritance", afterBallVibrate.vibrate)
        assertEquals(true, afterBallVibrate.useSystemVibrate)
        assertEquals(30, afterBallVibrate.ballRadiusDp)
        assertEquals(0.50f, afterBallVibrate.ballAlpha, 0.001f)
        assertEquals(GestureAction.BACK, afterBallVibrate.singleTapAction)
    }

    @Test
    fun spotWaySwitch_shortLandscapeHud_dragDockLock_andFlushBallBounds() {
        // P1-8: LEFT -> BOTTOM -> SIDE_PULLDOWN restores remembered swipeUpAction & offset via edgeSwitchMemory.
        val memory = SpotEdgeSwitchMemory()
        val leftSpot = TriggerSpotConfig(id = "e1", edge = TriggerPosition.LEFT, swipeUpAction = GestureAction.NONE, touchOffsetPercent = 55)
        val bottomSpot = memory.applyEdgeSelection(leftSpot, TriggerPosition.BOTTOM)
        assertEquals(GestureAction.BOTTOM_OPEN_NOS, bottomSpot.swipeUpAction)
        assertEquals(85, bottomSpot.touchOffsetPercent)
        val sidePullSpot = applySpotWaySelection(bottomSpot, TriggerWay.SIDE_PULLDOWN, memory)
        assertEquals(TriggerPosition.LEFT, sidePullSpot.edge)
        assertEquals(TriggerWay.SIDE_PULLDOWN, sidePullSpot.triggerWay)
        assertEquals(GestureAction.NONE, sidePullSpot.swipeUpAction)
        assertEquals(55, sidePullSpot.touchOffsetPercent)

        // P1-1: Short landscape 360dp (1080px @ 3x) with hudCollapsed=true must NOT clamp maxY == minY.
        val topLeftBar = TriggerZonePreviewGeometry(
            position = TriggerPosition.LEFT, xPx = 0f, yPx = 120f, widthPx = 40f, heightPx = 180f,
            movableSpanPx = 900f, isHorizontalEdge = false
        )
        val bottomLeftBar = topLeftBar.copy(yPx = 760f)
        val pillTop = computeTriggerHandlePillOffset(
            geometry = topLeftBar, pillSizePx = IntSize(300, 144),
            screenWidthPx = 2400f, screenHeightPx = 1080f, density = 3f,
            topClearancePx = 168f, bottomClearancePx = 216f, hudDockedAtTop = false, hudCollapsed = true
        )
        val pillBottom = computeTriggerHandlePillOffset(
            geometry = bottomLeftBar, pillSizePx = IntSize(300, 144),
            screenWidthPx = 2400f, screenHeightPx = 1080f, density = 3f,
            topClearancePx = 168f, bottomClearancePx = 216f, hudDockedAtTop = false, hudCollapsed = true
        )
        assertTrue("Short landscape collapsed HUD must leave ample vertical pill travel", pillBottom.y - pillTop.y >= 300)

        // P1-2: Auto-dock locks while dragging across 68% and updates only once drag finishes.
        val draggedPast68 = TriggerConfig(triggerPosition = TriggerPosition.LEFT, touchOffsetPercent = 75)
        assertFalse(resolveEffectiveTriggerHudDockTop(null, isDragging = true, committedAutoDockTop = false, isBallMode = false, effTrigger = draggedPast68))
        assertTrue(resolveEffectiveTriggerHudDockTop(null, isDragging = false, committedAutoDockTop = false, isBallMode = false, effTrigger = draggedPast68))

        // P1-9: Suspension ball flush edges (0% and 100%) round-trip without snapping back to 2%/98%.
        val leftGeom = computeBallWindowGeometry(1080, 2400, 24, 3f, BALL_POS_MIN_PERCENT, 0.5f)
        val (leftPctX, _) = computeBallPercentFromWindowOrigin(leftGeom.windowX, leftGeom.windowY, 1080, 2400, 24, 3f)
        assertEquals(0.0f, leftPctX, 0.001f)
        assertEquals(0.0f, OverlayVisibilityPolicy.snapSuspensionBallXPercentWithVelocity(leftPctX, 0f, snapToEdge = false), 0.001f)
        val rightGeom = computeBallWindowGeometry(1080, 2400, 24, 3f, BALL_POS_MAX_PERCENT, 1.0f)
        val (rightPctX, rightPctY) = computeBallPercentFromWindowOrigin(rightGeom.windowX, rightGeom.windowY, 1080, 2400, 24, 3f)
        assertEquals(1.0f, rightPctX, 0.001f)
        assertEquals(1.0f, rightPctY, 0.001f)
        assertEquals(1.0f, OverlayVisibilityPolicy.snapSuspensionBallXPercentWithVelocity(rightPctX, 0f, snapToEdge = true), 0.001f)
    }

    @Test
    fun popupPortalOrigin_floatingBodyHeight_actionSheetBoundsGuard_andLinearMoveFailure() {
        // P1-3: Portal window always starts unready (alpha=0f) until onGloballyPositioned fires.
        assertFalse(resolveInitialPortalOriginReady(usePortalWindow = true))
        assertTrue(resolveInitialPortalOriginReady(usePortalWindow = false))
        assertEquals(IntOffset(12, 34), resolveFallbackPortalOrigin(isAttached = true, viewOrigin = IntOffset(12, 34), fallbackOrigin = IntOffset(99, 99)))
        assertEquals(IntOffset(99, 99), resolveFallbackPortalOrigin(isAttached = false, viewOrigin = IntOffset.Zero, fallbackOrigin = IntOffset(99, 99)))

        // P1-4: Floating window body uses actual constraint height when visible and remembers last expanded height on collapse.
        assertEquals(512, resolveFloatingWindowBodyHeightPx(contentVisible = true, constraintMaxHeightPx = 512, lastExpandedHeightPx = 400, fallbackExpandedHeightPx = 480))
        assertEquals(512, resolveFloatingWindowBodyHeightPx(contentVisible = false, constraintMaxHeightPx = 0, lastExpandedHeightPx = 512, fallbackExpandedHeightPx = 480))

        // P1-5: Landscape + IME < 220dp never overflows maxHeight; 120Hz click guard blocks rapid double-tap.
        assertTrue(resolveActionSheetMaxHeightDp(180.dp) <= 180.dp)
        assertEquals(764f, resolveActionSheetMaxHeightDp(800.dp).value, 0.01f)
        var clock = 1000L
        val guard = ActionSheetClickGuard(minIntervalMs = 240L, clockMs = { clock })
        assertTrue(guard.tryAcquire())
        clock += 16L
        assertFalse("120Hz second tap within debounce must be rejected", guard.tryAcquire())
        clock += 240L
        assertTrue(guard.tryAcquire())

        // P0-4: Linear page move up/down returns Boolean and keeps action sheet open on failure.
        val repo = MinusOneRepository(MemoryPreferences())
        val linearIdx = repo.addPage(PageLayoutType.LINEAR, "线性页")
        assertTrue(linearIdx >= 0)
        val c1 = ComponentItem(id = "lin-1", type = ComponentType.NOTE_CARD, title = "一")
        val c2 = ComponentItem(id = "lin-2", type = ComponentType.NOTE_CARD, title = "二")
        assertTrue(repo.updatePageConfig(linearIdx) { it.copy(components = listOf(c1, c2)) })
        assertFalse("Top item cannot move up", repo.moveComponentOrderInLinearPage(linearIdx, c1.id, moveUp = true))
        assertTrue(repo.setLayoutLocked(true))
        assertFalse("Locked layout must reject linear reorder", repo.moveComponentOrderInLinearPage(linearIdx, c2.id, moveUp = true))
        assertTrue(repo.setLayoutLocked(false))

        var dismissCount = 0
        var failCount = 0
        val linearModel = buildCardOptionsSheetModel(
            item = c2, pageIndex = linearIdx, pageLayoutType = PageLayoutType.LINEAR,
            inFolderEdit = false, layoutLocked = false, layoutActions = null,
            canAddChild = false, canAddAbove = false,
            onDismiss = { dismissCount++ }, onAddChild = {}, onAddAbove = {},
            onOpenProperties = {}, onRequestDestructive = {},
            onMoveLinearOrder = { false },
            onMutationFailed = { failCount++ }
        )
        linearModel.secondaryActions.first { it.label == "上移" }.onClick()
        assertEquals(0, dismissCount)
        assertEquals(1, failCount)

        assertTrue(repo.moveComponentOrderInLinearPage(linearIdx, c2.id, moveUp = true))
        assertEquals(listOf(c2.id, c1.id), repo.state.value.pages[linearIdx].components.map { it.id })
    }

    @Test
    fun sessionGeometryCommitFailure_cancelExitPreservesSubHandlers_andSubPanelZeroPageRevertCleanup() {
        val repo = MinusOneRepository(MemoryPreferences())
        val portal = PanelOverlayPortalState()
        val nav = SubPanelNavigationController(repo, portal)
        val session = PanelSessionUiState(
            overlayPortal = portal,
            modalHost = PanelModalHostState(),
            keyboardCandidateHost = KeyboardCandidateOverlayHost(),
            folderReturnState = FolderReturnState(),
            commandSheetReturn = CommandSheetReturnState(),
            cardDragTrashState = CardDragTrashState(),
            pageViewports = PageViewportStore()
        )

        // P0-3 & P1-6: Failed geometry commit or locked allowLayoutEdit preserves preview & keeps geometry open.
        val draftTheme = ThemeConfig(panelWidthPercent = 86)
        session.panelGeometryExpanded = true
        session.previewPanelTheme = draftTheme
        assertFalse(session.togglePanelGeometryOverlayWithCommit(allowLayoutEdit = { false }, onCommitPreview = { true }))
        assertTrue(session.panelGeometryExpanded)
        assertEquals(draftTheme, session.previewPanelTheme)

        assertTrue(session.handleEditorBack(repo, nav, "", allowLayoutEdit = { true }, onCommitPreview = { false }))
        assertTrue("Back consumed, overlay stays open when write fails", session.panelGeometryExpanded)
        assertEquals(draftTheme, session.previewPanelTheme)

        // P1-10: Switching to triggerZone while geometry commit fails aborts switch and keeps geometry preview.
        assertFalse(session.toggleTriggerZoneOverlayWithCommit(allowLayoutEdit = { true }, onCommitPreview = { false }))
        assertFalse(session.triggerZoneExpanded)
        assertEquals(draftTheme, session.previewPanelTheme)

        // P1-10: cancelEditExitConfirmation must keep mounted component & sub-panel dismiss handlers registered.
        var compHandlerCalls = 0
        var subHandlerCalls = 0
        session.activeComponentEditorDismissHandler = { compHandlerCalls++ }
        session.activeSubPanelEditorDismissHandler = { subHandlerCalls++ }
        session.showEditExitConfirmation = true
        session.cancelEditExitConfirmation()
        assertNotNull(session.activeComponentEditorDismissHandler)
        assertNotNull(session.activeSubPanelEditorDismissHandler)
        session.editingComponent = ComponentItem(id = "c1", type = ComponentType.NOTE_CARD)
        assertTrue(session.handleEditorBack(repo, nav, ""))
        assertEquals(1, compHandlerCalls)

        // P0-6: SubPanelEditor dismiss requires confirmation whenever hasChanges == true.
        assertEquals(SubPanelDismissOutcome.PROMPT_UNSAVED, resolveSubPanelDismissOutcome(hasChanges = true))
        assertEquals(SubPanelDismissOutcome.CLOSE_IMMEDIATELY, resolveSubPanelDismissOutcome(hasChanges = false))

        // P0-5 & P1-12: 0-page sub-panel adding a page then reverting removes added page AND prunes cross-scope refs atomically.
        val subA = repo.createSubPanel("空子面板")!!
        val subB = repo.createSubPanel("相邻子面板")!!
        // Construct initial 0-page snapshot for subA while main pages stay intact.
        val initialSubA = repo.state.value.subPanels.first { it.id == subA.id }
        val initialAnim = captureSubPanelGlobalAnimation(repo.state.value.themeConfig)
        val addedPageIdx = repo.addPage(PageLayoutType.GRID, "新增临时页", subA.id)
        val addedPageId = repo.state.value.pages[addedPageIdx].id
        assertTrue(repo.updateAdvancedConfig { it.copy(lockedOpenPageId = addedPageId) })
        assertTrue(repo.updateSubPanel(subB.id) { it.copy(lockedOpenPageId = addedPageId, lastPageId = addedPageId) })
        assertTrue(repo.addTriggerSpot(TriggerSpotConfig(id = "spot-ref", edge = TriggerPosition.RIGHT, initialPageId = addedPageId)))
        assertTrue(repo.updateThemeConfig { it.copy(moduleAnimations = it.moduleAnimations.copy(subPanelDurationMs = 460)) })

        assertTrue(
            revertSubPanelEditorState(
                repository = repo,
                subPanelId = subA.id,
                initialSubPanelSnapshot = initialSubA,
                initialAnimSnapshot = initialAnim,
                initialOwnedPages = emptyList()
            )
        )
        assertTrue("All pages of 0-page snapshot must be removed", repo.state.value.pages.none { it.subPanelId == subA.id })
        assertEquals("", repo.state.value.advancedConfig.lockedOpenPageId)
        assertEquals("", repo.state.value.subPanels.first { it.id == subB.id }.lockedOpenPageId)
        assertEquals("", repo.state.value.subPanels.first { it.id == subB.id }.lastPageId)
        assertEquals("", repo.state.value.triggerSpots.first { it.id == "spot-ref" }.initialPageId)
        assertEquals(initialAnim, captureSubPanelGlobalAnimation(repo.state.value.themeConfig))
    }

    @Test
    fun repositoryAtomicity_strictReturnContracts_andComponentDraftRollback() {
        val repo = MinusOneRepository(MemoryPreferences())

        // P1-11: Atomic theme + page restore rejects whole transaction if page snapshot is invalid/mismatched.
        val beforeTheme = repo.state.value.themeConfig
        val badPageSnap = PageConfig(id = "missing-page", name = "幽灵页")
        assertFalse(repo.restoreThemeAndPageSnapshot(null, beforeTheme.copy(panelWidthPercent = 91), badPageSnap))
        assertEquals(beforeTheme.panelWidthPercent, repo.state.value.themeConfig.panelWidthPercent)

        // P1-13: commitComponentLayoutEdit rolls back draft (including childrenLayoutMutated) when syncLive fails.
        val comp = ComponentItem(id = "comp-1", type = ComponentType.CONTAINER_BOX, showTitle = true, containerColumns = 3)
        val draft = ComponentEditDraft(comp)
        assertFalse(
            commitComponentLayoutEdit(draft, syncLive = { false }) {
                showTitle = false
                containerColumns = 5
                childrenLayoutMutated = true
            }
        )
        assertTrue(draft.showTitle)
        assertEquals(3, draft.containerColumns)
        assertFalse(draft.childrenLayoutMutated)

        // P1-13 & P1-14: Container compact distinguishes APPLIED / NO_CHANGE / REJECTED; non-GRID ops return false.
        val gridPageIdx = repo.addPage(PageLayoutType.GRID, "网格页")
        val freePageIdx = repo.addPage(PageLayoutType.FREE, "自由页")
        val box = ComponentItem(
            id = "box-1",
            type = ComponentType.CONTAINER_BOX,
            containerLayout = ContainerLayoutType.GRID,
            containerColumns = 2,
            containerComponents = listOf(
                ComponentItem(id = "ch-1", type = ComponentType.APP_ICON, gridCol = 1, gridRow = 4, gridSpanX = 1, gridSpanY = 1)
            ),
            containerActions = listOf(QuickActionItem(id = "qa-1", title = "旧操作", intentUri = "app://x"))
        )
        repo.addComponentToPage(gridPageIdx, box)
        assertEquals(CompactGridResult.APPLIED, repo.tryCompactContainerGridPlacements(gridPageIdx, box.id, 300f, 60f, 2))
        assertEquals(CompactGridResult.NO_CHANGE, repo.tryCompactContainerGridPlacements(gridPageIdx, box.id, 300f, 60f, 2))
        assertTrue(repo.setLayoutLocked(true))
        assertEquals(CompactGridResult.REJECTED, repo.tryCompactContainerGridPlacements(gridPageIdx, box.id, 300f, 60f, 2))
        assertTrue(repo.setLayoutLocked(false))

        // Non-GRID page grid operations return false instead of no-op true.
        assertFalse(repo.placeComponentInPageGrid(freePageIdx, "missing", 0, 0))
        assertFalse(repo.nudgeComponentInPageGrid(freePageIdx, "missing", 1, 0))
        assertFalse(repo.compactPageGridPlacements(freePageIdx))

        // P1-14: tryClearContainerActions preserves containerComponents; tryClearContainerChildren clears both.
        assertTrue(repo.tryClearContainerActions(gridPageIdx, box.id))
        val afterClearActions = repo.state.value.pages[gridPageIdx].components.first { it.id == box.id }
        assertTrue(afterClearActions.containerActions.isEmpty())
        assertEquals(1, afterClearActions.containerComponents.size)
        assertTrue(repo.tryClearContainerChildren(gridPageIdx, box.id))
        val afterClearChildren = repo.state.value.pages[gridPageIdx].components.first { it.id == box.id }
        assertTrue(afterClearChildren.containerComponents.isEmpty())

        // P1-14: updateComponentText / toggleTodo / deleteTodo reject missing targets instead of returning true.
        assertFalse(repo.updateComponentText(99, "missing", "x"))
        assertFalse(repo.updateComponentText(gridPageIdx, "missing", "x"))
        assertFalse(repo.toggleTodo("missing-todo"))
        assertFalse(repo.deleteTodo("missing-todo"))
    }
}
