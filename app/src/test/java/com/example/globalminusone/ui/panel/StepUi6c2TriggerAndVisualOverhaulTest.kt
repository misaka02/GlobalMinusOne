package com.example.globalminusone.ui.panel

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntSize
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.policy.BALL_POS_MIN_PERCENT
import com.example.globalminusone.data.policy.DEFAULT_BALL_ALPHA
import com.example.globalminusone.data.policy.DEFAULT_BALL_POS_X_PERCENT
import com.example.globalminusone.data.policy.DEFAULT_BALL_POS_Y_PERCENT
import com.example.globalminusone.data.policy.DEFAULT_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MAX_BALL_ALPHA
import com.example.globalminusone.data.policy.MAX_BALL_RADIUS_DP
import com.example.globalminusone.data.policy.MAX_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MAX_TOUCH_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.MAX_TOUCH_WIDTH_PERCENT
import com.example.globalminusone.data.policy.MIN_BALL_ALPHA
import com.example.globalminusone.data.policy.MIN_BALL_RADIUS_DP
import com.example.globalminusone.data.policy.MIN_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MIN_TOUCH_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.MIN_TOUCH_WIDTH_PERCENT
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.service.overlay.TriggerSafeAreaInsets
import com.example.globalminusone.service.overlay.resolveEdgeTriggerAlpha
import com.example.globalminusone.service.overlay.resolveEdgeTriggerColorInt
import com.example.globalminusone.data.policy.ShellExecutionMode
import com.example.globalminusone.system.privilege.AppShellResult
import com.example.globalminusone.system.privilege.ShellExecutionStatus
import com.example.globalminusone.ui.panel.cards.SLIDER_COMMIT_TIMEOUT_MS
import com.example.globalminusone.ui.panel.cards.SliderCommitSyncController
import com.example.globalminusone.ui.panel.cards.VOLUME_COMMIT_TIMEOUT_MS
import com.example.globalminusone.ui.panel.cards.isShellExecutionSuccess
import com.example.globalminusone.ui.panel.container.FOLDER_HEADER_MIN_TITLE_WIDTH_DP
import com.example.globalminusone.ui.panel.container.resolveFolderHeaderLayoutSpec
import com.example.globalminusone.ui.panel.editor.DEFAULT_BALL_RADIUS_DP
import com.example.globalminusone.ui.panel.editor.DEFAULT_TRIGGER_HEIGHT_PERCENT
import com.example.globalminusone.ui.panel.editor.DEFAULT_TRIGGER_OFFSET_PERCENT
import com.example.globalminusone.ui.panel.editor.DEFAULT_TRIGGER_WIDTH_PERCENT
import com.example.globalminusone.ui.panel.editor.TriggerHudCancelOutcome
import com.example.globalminusone.ui.panel.editor.TriggerZoneOverlayDraftState
import com.example.globalminusone.ui.panel.editor.computeTriggerHandlePillOffset
import com.example.globalminusone.ui.panel.editor.computeTriggerStripPlacement
import com.example.globalminusone.ui.panel.editor.computeTriggerZonePreviewGeometry
import com.example.globalminusone.ui.panel.editor.floatsDiffer
import com.example.globalminusone.ui.panel.editor.quantizeExclusionAnchorY
import com.example.globalminusone.ui.panel.editor.resolveTriggerDragEdgeChoices
import com.example.globalminusone.ui.panel.editor.resolveTriggerHudCancelOutcome
import com.example.globalminusone.ui.panel.editor.resolveTriggerHudOverlayFillAlpha
import com.example.globalminusone.ui.panel.editor.resolveTriggerOverlayBarColor
import com.example.globalminusone.ui.settings.computePreviewBallGeometry
import com.example.globalminusone.ui.settings.computePreviewEdgeBarRect
import com.example.globalminusone.ui.settings.resolvePreviewPhoneFrameDp
import com.example.globalminusone.ui.shared.ConfirmActionSingleFireGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StepUi6c2TriggerAndVisualOverhaulTest {

    @Test
    fun volumeSliderCommitSync_timeoutSelfHealsAndDiscardsStaleLateCallback() {
        assertEquals(SLIDER_COMMIT_TIMEOUT_MS, VOLUME_COMMIT_TIMEOUT_MS)
        assertEquals(2_500L, VOLUME_COMMIT_TIMEOUT_MS)

        val sync = SliderCommitSyncController()
        assertTrue(sync.shouldSyncExternal)

        // Start drag and finish -> enters committing lock with active generation.
        sync.beginDrag()
        assertFalse(sync.shouldSyncExternal)
        val gen1 = sync.finishDrag()
        assertNotNull(gen1)
        assertTrue(sync.committing)
        assertEquals(gen1, sync.activeCommitGeneration)
        assertFalse("Broadcast / readCurrentVolume must stay locked while commit is in flight", sync.shouldSyncExternal)

        // Mismatched generation timeout must NOT release the lock.
        assertFalse(sync.timeoutCommit(gen1!! - 1))
        assertTrue(sync.committing)
        assertFalse(sync.shouldSyncExternal)

        // Matching generation timeout self-heals lock & invalidates generation.
        assertTrue(sync.timeoutCommit(gen1))
        assertFalse(sync.committing)
        assertNull(sync.activeCommitGeneration)
        assertTrue("External volume broadcast and readCurrentVolume must resume after timeout", sync.shouldSyncExternal)

        // Late callback from timed-out gen1 must be rejected cleanly.
        assertFalse(sync.completeCommit(gen1))

        // Superseding drag invalidates prior commit generation.
        sync.beginDrag()
        val gen2 = sync.finishDrag()!!
        sync.beginDrag()
        val gen3 = sync.finishDrag()!!
        assertNotEquals(gen2, gen3)
        assertFalse(sync.completeCommit(gen2))
        assertTrue(sync.committing)
        assertTrue(sync.completeCommit(gen3))
        assertFalse(sync.committing)
        assertTrue(sync.shouldSyncExternal)
    }

    @Test
    fun brightnessPostCommitSettlementGuard_blocksSingleStaleEchoButAcceptsRealExternalChange() {
        val sync = SliderCommitSyncController()
        sync.beginDrag()
        val gen = sync.finishDrag()!!

        // Commit succeeded at 82% while external Flow still reports stale 30%.
        assertTrue(sync.completeCommit(expectedGeneration = gen, confirmedPercent = 82, staleExternalPercent = 30))
        assertEquals(gen, sync.settleGuardGeneration)
        assertTrue(sync.shouldSyncExternal)

        // Stale 30% echo arriving 1 frame after unlock is suppressed.
        assertFalse(sync.shouldAcceptExternalUpdate(30))

        // Genuine new external change (e.g., system shade dragged to 64%) is immediately accepted and clears guard.
        assertTrue(sync.shouldAcceptExternalUpdate(64))
        assertNull(sync.settleGuardGeneration)

        // Subsequent external update back to 30% is now accepted normally.
        assertTrue(sync.shouldAcceptExternalUpdate(30))

        // Explicit settle timeout also clears guard when Flow never echoes a new value.
        sync.beginDrag()
        val gen2 = sync.finishDrag()!!
        assertTrue(sync.completeCommit(expectedGeneration = gen2, confirmedPercent = 90, staleExternalPercent = 30))
        assertFalse(sync.shouldAcceptExternalUpdate(30))
        sync.clearSettlementGuard(gen2 - 1) // wrong gen ignored
        assertFalse(sync.shouldAcceptExternalUpdate(30))
        sync.clearSettlementGuard(gen2)
        assertTrue(sync.shouldAcceptExternalUpdate(30))
    }

    @Test
    fun triggerHudDraftState_singleSpotTracksThicknessOpacityDefaultsAndCancelSafety() {
        val initialTrigger = TriggerConfig(
            triggerWay = TriggerWay.SLIDE,
            triggerPosition = TriggerPosition.LEFT,
            touchWidthPercent = 4,
            touchHeightPercent = 25,
            touchOffsetPercent = 60,
            touchVisible = true,
            touchAlpha = 0.50f
        )
        val initialBall = SuspensionBallConfig(radiusDp = 24, alpha = 0.80f, posXPercent = 0.2f, posYPercent = 0.4f)
        val draft = TriggerZoneOverlayDraftState(
            initialTrigger = initialTrigger,
            initialBall = initialBall,
            initialTriggerSpots = emptyList(),
            multiSpotWritable = false
        )

        assertFalse(draft.hasChangesForSelected())

        // Adjust edge to TOP, thickness, length, opacity (including NaN & out-of-range defenses).
        draft.updateSelectedTrigger {
            it.withPosition(TriggerPosition.TOP)
                .withTouchGeometry(widthPercent = 99, heightPercent = 1, offsetPercent = 150)
                .copy(touchAlpha = Float.NaN, touchVisible = false)
        }
        assertTrue(draft.hasChangesForSelected())
        assertEquals(TriggerPosition.TOP, draft.effectiveTrigger.triggerPosition)
        assertEquals(MAX_TOUCH_WIDTH_PERCENT, draft.effectiveTrigger.touchWidthPercent)
        assertEquals(MIN_TOUCH_HEIGHT_PERCENT, draft.effectiveTrigger.touchHeightPercent)
        assertEquals(100, draft.effectiveTrigger.touchOffsetPercent)
        assertEquals(DEFAULT_TOUCH_ALPHA, draft.effectiveTrigger.touchAlpha, 0.001f)
        assertFalse(draft.effectiveTrigger.touchVisible)

        // Reset to factory defaults updates geometry & opacity cleanly.
        draft.resetSelectedToDefaults()
        assertEquals(DEFAULT_TRIGGER_WIDTH_PERCENT, draft.effectiveTrigger.touchWidthPercent)
        assertEquals(DEFAULT_TRIGGER_HEIGHT_PERCENT, draft.effectiveTrigger.touchHeightPercent)
        assertEquals(DEFAULT_TRIGGER_OFFSET_PERCENT, draft.effectiveTrigger.touchOffsetPercent)
        assertEquals(DEFAULT_TOUCH_ALPHA, draft.effectiveTrigger.touchAlpha, 0.001f)
        assertTrue(draft.effectiveTrigger.touchVisible)

        // Session revert restores original baseline.
        draft.resetSelected()
        assertFalse(draft.hasChangesForSelected())
        assertEquals(TriggerPosition.LEFT, draft.effectiveTrigger.triggerPosition)
        assertEquals(0.50f, draft.effectiveTrigger.touchAlpha, 0.001f)

        // Update opacity + thickness and commit -> persists all fields including touchAlpha & touchVisible.
        draft.updateSelectedTrigger {
            it.withPosition(TriggerPosition.BOTTOM)
                .withTouchGeometry(widthPercent = 8, heightPercent = 40, offsetPercent = 50)
                .copy(touchAlpha = 0.85f, touchVisible = true)
        }
        var committedTrigger: TriggerConfig? = null
        assertTrue(
            draft.commit(
                onUpdateTrigger = { fn -> committedTrigger = fn(initialTrigger); true },
                onUpdateBall = { error("Should not mutate ball in edge mode") },
                onUpdateTriggerSpot = null
            )
        )
        assertNotNull(committedTrigger)
        assertEquals(TriggerPosition.BOTTOM, committedTrigger!!.triggerPosition)
        assertEquals(8, committedTrigger!!.touchWidthPercent)
        assertEquals(40, committedTrigger!!.touchHeightPercent)
        assertEquals(50, committedTrigger!!.touchOffsetPercent)
        assertEquals(0.85f, committedTrigger!!.touchAlpha, 0.001f)
        assertEquals(0.85f, committedTrigger!!.indicatorAlpha, 0.001f)
    }

    @Test
    fun triggerHudDraftState_ballModeAndMultiSpotCommitRadiusAlphaAndDefaults() {
        val edgeSpot = TriggerSpotConfig(
            id = "spot-edge",
            name = "底部热区",
            enabled = true,
            spotType = TriggerSpotType.EDGE_BAR,
            edge = TriggerPosition.BOTTOM,
            touchWidthPercent = 5,
            touchHeightPercent = 30,
            touchOffsetPercent = 50,
            touchAlpha = 0.40f
        )
        val ballSpot = TriggerSpotConfig(
            id = "spot-ball",
            name = "悬浮球",
            enabled = true,
            spotType = TriggerSpotType.FLOATING_BALL,
            ballRadiusDp = 28,
            ballAlpha = 0.60f,
            ballPosXPercent = 0.10f,
            ballPosYPercent = 0.30f
        )
        val draft = TriggerZoneOverlayDraftState(
            initialTrigger = TriggerConfig(),
            initialBall = SuspensionBallConfig(),
            initialTriggerSpots = listOf(edgeSpot, ballSpot),
            multiSpotWritable = true
        )

        draft.selectSpot("spot-ball")
        draft.updateSelectedBall {
            it.copy(radiusDp = 999, alpha = Float.POSITIVE_INFINITY, posXPercent = Float.NaN, posYPercent = -2f)
        }
        assertEquals(MAX_BALL_RADIUS_DP, draft.effectiveBall.radiusDp)
        assertEquals(DEFAULT_BALL_ALPHA, draft.effectiveBall.alpha, 0.001f)
        assertEquals(DEFAULT_BALL_POS_X_PERCENT, draft.effectiveBall.posXPercent, 0.001f)
        assertEquals(BALL_POS_MIN_PERCENT, draft.effectiveBall.posYPercent, 0.001f)

        draft.resetSelectedToDefaults()
        assertEquals(DEFAULT_BALL_RADIUS_DP, draft.effectiveBall.radiusDp)
        assertEquals(DEFAULT_BALL_ALPHA, draft.effectiveBall.alpha, 0.001f)
        assertEquals(DEFAULT_BALL_POS_X_PERCENT, draft.effectiveBall.posXPercent, 0.001f)
        assertEquals(DEFAULT_BALL_POS_Y_PERCENT, draft.effectiveBall.posYPercent, 0.001f)

        val updates = mutableMapOf<String, TriggerSpotConfig>()
        assertTrue(
            draft.commit(
                onUpdateTrigger = { error("Multi-spot commit should route through onUpdateTriggerSpot") },
                onUpdateBall = { error("Multi-spot commit should route through onUpdateTriggerSpot") },
                onUpdateTriggerSpot = { id, fn ->
                    val base = if (id == "spot-ball") ballSpot else edgeSpot
                    updates[id] = fn(base)
                    true
                }
            )
        )
        assertEquals(setOf("spot-ball"), updates.keys)
        assertEquals(DEFAULT_BALL_RADIUS_DP, updates["spot-ball"]!!.ballRadiusDp)
        assertEquals(DEFAULT_BALL_ALPHA, updates["spot-ball"]!!.ballAlpha, 0.001f)
    }

    @Test
    fun triggerHudGeometry_handlesTopBottomSafeInsetsQuantizationAndFillAlpha() {
        // Edge choices expose TOP and BOTTOM for SLIDE, but restrict SIDE_PULLDOWN to LEFT/RIGHT/BOTH.
        val slideEdges = resolveTriggerDragEdgeChoices(TriggerWay.SLIDE).map { it.first }
        assertTrue(TriggerPosition.TOP in slideEdges)
        assertTrue(TriggerPosition.BOTTOM in slideEdges)
        val sidePullEdges = resolveTriggerDragEdgeChoices(TriggerWay.SIDE_PULLDOWN).map { it.first }
        assertFalse(TriggerPosition.TOP in sidePullEdges)
        assertFalse(TriggerPosition.BOTTOM in sidePullEdges)

        val safeInsets = TriggerSafeAreaInsets(cutoutTopPx = 110, cutoutBottomPx = 90)
        val topCfg = TriggerConfig(
            triggerWay = TriggerWay.SLIDE,
            triggerPosition = TriggerPosition.TOP,
            touchWidthPercent = 4,
            touchHeightPercent = 30,
            touchOffsetPercent = 50
        )
        val topGeom = computeTriggerZonePreviewGeometry(
            position = TriggerPosition.TOP,
            screenWidthPx = 1080f,
            screenHeightPx = 2400f,
            density = 3f,
            config = topCfg,
            safeAreaInsets = safeInsets
        )
        assertTrue(topGeom.isHorizontalEdge)
        val topPill = computeTriggerHandlePillOffset(topGeom, IntSize(360, 120), 1080f, 2400f, 3f)
        assertTrue(
            "TOP handle pill must clear the top bar including gY safe inset (pillY=${topPill.y}, barBottom=${topGeom.yPx + topGeom.heightPx})",
            topPill.y >= (topGeom.yPx + topGeom.heightPx).toInt()
        )
        val topStrip = computeTriggerStripPlacement(topGeom, 1080f, 2400f, 3f)
        assertEquals(topGeom.yPx.toInt(), topStrip.offset.y)

        val bottomCfg = topCfg.copy(triggerPosition = TriggerPosition.BOTTOM)
        val bottomGeom = computeTriggerZonePreviewGeometry(
            position = TriggerPosition.BOTTOM,
            screenWidthPx = 1080f,
            screenHeightPx = 2400f,
            density = 3f,
            config = bottomCfg,
            safeAreaInsets = safeInsets
        )
        assertTrue(bottomGeom.isHorizontalEdge)
        val bottomPill = computeTriggerHandlePillOffset(bottomGeom, IntSize(360, 120), 1080f, 2400f, 3f)
        assertTrue(
            "BOTTOM handle pill must sit above the bottom bar (pillBottom=${bottomPill.y + 120}, barTop=${bottomGeom.yPx})",
            bottomPill.y + 120 <= bottomGeom.yPx.toInt()
        )

        // Quantization collapses micro pointer jitter into 16dp bands and rejects NaN.
        assertNull(quantizeExclusionAnchorY(null, 3f))
        assertNull(quantizeExclusionAnchorY(Float.NaN, 3f))
        assertEquals(quantizeExclusionAnchorY(100f, 3f), quantizeExclusionAnchorY(104f, 3f))

        // Overlay fill alpha bounds & invisible floor.
        assertEquals(0.16f, resolveTriggerHudOverlayFillAlpha(touchVisible = false, touchAlpha = 0.9f), 0.001f)
        assertEquals(0.18f, resolveTriggerHudOverlayFillAlpha(touchVisible = true, touchAlpha = MIN_TOUCH_ALPHA), 0.001f)
        assertEquals(0.92f, resolveTriggerHudOverlayFillAlpha(touchVisible = true, touchAlpha = MAX_TOUCH_ALPHA), 0.001f)
        assertEquals(DEFAULT_TOUCH_ALPHA, resolveTriggerHudOverlayFillAlpha(touchVisible = true, touchAlpha = Float.NaN), 0.001f)
        assertEquals(Color.Cyan, resolveTriggerOverlayBarColor(0L, Color.Cyan))
    }

    @Test
    fun triggerPreview_realProportionFrameAndBoundsGuardZeroAndNan() {
        // 20:9 portrait phone produces taller frame than 16:9 and narrower than landscape.
        val tallPortrait = resolvePreviewPhoneFrameDp(screenWidthDp = 412f, screenHeightDp = 915f)
        val landscape = resolvePreviewPhoneFrameDp(screenWidthDp = 915f, screenHeightDp = 412f)
        assertTrue(tallPortrait.heightDp > tallPortrait.widthDp)
        assertTrue(landscape.widthDp > landscape.heightDp)
        assertEquals(412f, tallPortrait.refScreenWidthDp, 0.01f)

        // Zero / negative / NaN screen sizes fall back safely without throwing or returning NaN.
        val corrupt = resolvePreviewPhoneFrameDp(screenWidthDp = Float.NaN, screenHeightDp = 0f)
        assertTrue(corrupt.widthDp.isFinite() && corrupt.widthDp >= 56f)
        assertTrue(corrupt.heightDp.isFinite() && corrupt.heightDp >= 64f)

        // Edge bar preview renders TOP & BOTTOM horizontally and rejects zero/NaN canvas.
        val cfg = TriggerConfig(
            triggerWay = TriggerWay.SLIDE,
            triggerPosition = TriggerPosition.BOTTOM,
            touchWidthPercent = 5,
            touchHeightPercent = 40,
            touchOffsetPercent = 50
        )
        assertNull(computePreviewEdgeBarRect(TriggerPosition.BOTTOM, cfg, 0f, 150f))
        assertNull(computePreviewEdgeBarRect(TriggerPosition.BOTTOM, cfg, Float.NaN, 150f))
        val bottomRect = computePreviewEdgeBarRect(TriggerPosition.BOTTOM, cfg, 80f, 160f, refScreenWidthDp = 412f)
        assertNotNull(bottomRect)
        assertTrue("Bottom bar should be wider than tall", bottomRect!!.width > bottomRect.height)
        assertEquals(160f, bottomRect.top + bottomRect.height, 0.01f)

        // Ball preview clamps NaN position/alpha and scales proportionally to real screen width.
        val ball = SuspensionBallConfig(radiusDp = MIN_BALL_RADIUS_DP, alpha = Float.NaN, posXPercent = Float.NaN, posYPercent = Float.NEGATIVE_INFINITY)
        val geom = computePreviewBallGeometry(ball, canvasWidth = 80f, canvasHeight = 160f, minRadiusPx = 4f, refScreenWidthDp = 412f)
        assertNotNull(geom)
        assertTrue(geom!!.centerX.isFinite() && geom.centerY.isFinite())
        assertEquals(DEFAULT_BALL_ALPHA, geom.alpha, 0.001f)
        assertNull(computePreviewBallGeometry(ball, canvasWidth = 0f, canvasHeight = 160f, minRadiusPx = 4f))
    }

    @Test
    fun folderToolbarLargeFontScaleAndShellSuccessStatusGuard() {
        // Under 1.6x system font scale at 200dp width, labeled "完成" collapses to icon so title stays readable.
        val largeFontSpec = resolveFolderHeaderLayoutSpec(
            contentWidthDp = 200f,
            editing = true,
            locked = false,
            fontScale = 1.6f
        )
        assertTrue(largeFontSpec.showDoneChip)
        assertFalse(largeFontSpec.showDoneLabel)
        assertTrue(200f - largeFontSpec.estimatedTrailingWidthDp >= FOLDER_HEADER_MIN_TITLE_WIDTH_DP)

        // Shell command status color requires explicit COMPLETED status (not merely exitCode == 0).
        val ok = AppShellResult(exitCode = 0, output = "ok", timedOut = false, modeUsed = ShellExecutionMode.NORMAL, status = ShellExecutionStatus.COMPLETED)
        val outputExceeded = ok.copy(status = ShellExecutionStatus.OUTPUT_LIMIT_EXCEEDED)
        val cancelled = ok.copy(status = ShellExecutionStatus.CANCELLED)
        assertTrue(isShellExecutionSuccess(ok))
        assertFalse(isShellExecutionSuccess(outputExceeded))
        assertFalse(isShellExecutionSuccess(cancelled))
        assertFalse(isShellExecutionSuccess(null))
    }

    @Test
    fun triggerHudHandlePill_avoidsTopMultiSpotBarAndBottomHudCardOnAllEdges() {
        val safeInsets = TriggerSafeAreaInsets(cutoutTopPx = 90, cutoutBottomPx = 72)
        val pillSize = IntSize(360, 120)
        val screenW = 1080f
        val screenH = 2400f
        val density = 3f
        val topBarClearance = 340f
        val bottomCardClearance = 960f

        // TOP mode must clear both the top trigger bar AND the multi-spot bar.
        val topCfg = TriggerConfig(
            triggerWay = TriggerWay.SLIDE,
            triggerPosition = TriggerPosition.TOP,
            touchWidthPercent = 4,
            touchHeightPercent = 30,
            touchOffsetPercent = 50
        )
        val topGeom = computeTriggerZonePreviewGeometry(
            TriggerPosition.TOP, screenW, screenH, density, topCfg, safeAreaInsets = safeInsets
        )
        val topGeomCopy = computeTriggerZonePreviewGeometry(
            TriggerPosition.TOP, screenW, screenH, density, topCfg, safeAreaInsets = safeInsets
        )
        assertEquals("TriggerZonePreviewGeometry must have value equality for effect stability", topGeom, topGeomCopy)

        val topPill = computeTriggerHandlePillOffset(
            geometry = topGeom,
            pillSizePx = pillSize,
            screenWidthPx = screenW,
            screenHeightPx = screenH,
            density = density,
            topClearancePx = topBarClearance,
            bottomClearancePx = bottomCardClearance
        )
        assertTrue("TOP pill must sit below top multi-spot bar (y=${topPill.y})", topPill.y >= topBarClearance.toInt())
        assertTrue(
            "TOP pill must stay above bottom HUD card (bottom=${topPill.y + pillSize.height})",
            topPill.y + pillSize.height <= (screenH - bottomCardClearance).toInt()
        )

        // BOTTOM mode must lift the pill cleanly above the bottom HUD card (both with measured and default clearances).
        val bottomCfg = topCfg.copy(triggerPosition = TriggerPosition.BOTTOM)
        val bottomGeom = computeTriggerZonePreviewGeometry(
            TriggerPosition.BOTTOM, screenW, screenH, density, bottomCfg, safeAreaInsets = safeInsets
        )
        val bottomPillDefault = computeTriggerHandlePillOffset(bottomGeom, pillSize, screenW, screenH, density)
        assertTrue(
            "BOTTOM pill must respect 220dp default bottom HUD floor (bottom=${bottomPillDefault.y + pillSize.height})",
            bottomPillDefault.y + pillSize.height <= (screenH - 220f * density).toInt()
        )
        val bottomPillMeasured = computeTriggerHandlePillOffset(
            geometry = bottomGeom,
            pillSizePx = pillSize,
            screenWidthPx = screenW,
            screenHeightPx = screenH,
            density = density,
            topClearancePx = topBarClearance,
            bottomClearancePx = bottomCardClearance
        )
        assertTrue(
            "BOTTOM pill must clear measured bottom HUD card (bottom=${bottomPillMeasured.y + pillSize.height})",
            bottomPillMeasured.y + pillSize.height <= (screenH - bottomCardClearance).toInt()
        )
        assertTrue("BOTTOM pill must stay below top multi-spot bar (y=${bottomPillMeasured.y})", bottomPillMeasured.y >= topBarClearance.toInt())

        // LEFT/RIGHT modes also respect measured top/bottom clearances when bar is pushed to screen extremes.
        val leftBottomCfg = topCfg.copy(triggerPosition = TriggerPosition.LEFT, touchOffsetPercent = 100)
        val leftGeom = computeTriggerZonePreviewGeometry(
            TriggerPosition.LEFT, screenW, screenH, density, leftBottomCfg, safeAreaInsets = safeInsets
        )
        val leftPill = computeTriggerHandlePillOffset(
            leftGeom, pillSize, screenW, screenH, density, topBarClearance, bottomCardClearance
        )
        assertTrue(leftPill.y + pillSize.height <= (screenH - bottomCardClearance).toInt())
        assertTrue(leftPill.y >= topBarClearance.toInt())
    }

    @Test
    fun triggerHudDraft_dirtyCancelGuardsNonSelectedSpotAndCommitFailurePreservesDraftForRetry() {
        val spotA = TriggerSpotConfig(id = "spot-a", name = "左热区", edge = TriggerPosition.LEFT, touchOffsetPercent = 30)
        val spotB = TriggerSpotConfig(id = "spot-b", name = "右热区", edge = TriggerPosition.RIGHT, touchOffsetPercent = 70)
        val draft = TriggerZoneOverlayDraftState(
            initialTrigger = TriggerConfig(),
            initialBall = SuspensionBallConfig(),
            initialTriggerSpots = listOf(spotA, spotB),
            multiSpotWritable = true
        )

        // Clean state closes immediately on cancel/back.
        assertEquals(TriggerHudCancelOutcome.CLOSE_IMMEDIATELY, resolveTriggerHudCancelOutcome(draft.hasAnyChanges()))

        // Edit spot A, then switch to clean spot B: cancel/back MUST still prompt discard!
        draft.updateSelectedTrigger { it.withTouchGeometry(offsetPercent = 82) }
        draft.selectSpot(spotB.id)
        assertFalse(draft.hasChangesForSelected())
        assertTrue(draft.hasAnyChanges())
        assertEquals(TriggerHudCancelOutcome.PROMPT_DISCARD, resolveTriggerHudCancelOutcome(draft.hasAnyChanges()))

        // Edit spot B as well; simulate partial commit failure (spot A writes, spot B fails -> spot A rolls back atomically).
        draft.updateSelectedTrigger { it.withTouchGeometry(offsetPercent = 18) }
        val attempt1Ids = mutableListOf<String>()
        val persisted = linkedMapOf(spotA.id to spotA, spotB.id to spotB)
        val firstCommit = draft.commit(
            onUpdateTrigger = { error("multi-spot expected") },
            onUpdateBall = { error("multi-spot expected") },
            onUpdateTriggerSpot = { id, fn ->
                attempt1Ids += id
                if (id == spotB.id) {
                    false
                } else {
                    persisted[id] = fn(persisted.getValue(id))
                    true
                }
            }
        )
        assertFalse("Commit must return false when any spot write fails", firstCommit)
        assertEquals(listOf(spotA.id, spotB.id, spotA.id), attempt1Ids)
        assertEquals("Spot A must roll back to baseline on mid-commit failure", 30, persisted.getValue(spotA.id).touchOffsetPercent)
        assertTrue("All rolled-back spots must remain dirty for retry", draft.hasAnyChanges())
        assertEquals(18, draft.effectiveTrigger.touchOffsetPercent)

        // Retry writes both dirty spots atomically and then succeeds cleanly.
        val attempt2Ids = mutableListOf<String>()
        val retryCommit = draft.commit(
            onUpdateTrigger = { error("multi-spot expected") },
            onUpdateBall = { error("multi-spot expected") },
            onUpdateTriggerSpot = { id, fn ->
                attempt2Ids += id
                persisted[id] = fn(persisted.getValue(id))
                true
            }
        )
        assertTrue(retryCommit)
        assertEquals(listOf(spotA.id, spotB.id), attempt2Ids)
        assertEquals(82, persisted.getValue(spotA.id).touchOffsetPercent)
        assertEquals(18, persisted.getValue(spotB.id).touchOffsetPercent)
        assertFalse(draft.hasAnyChanges())

        // Single-spot commit failure preserves draft & sidePullHorizontalOffsetDp.
        val singleInitial = TriggerConfig(
            triggerWay = TriggerWay.SIDE_PULLDOWN,
            triggerPosition = TriggerPosition.LEFT,
            sidePullHorizontalOffsetDp = 12
        )
        val singleDraft = TriggerZoneOverlayDraftState(singleInitial, SuspensionBallConfig(), emptyList(), multiSpotWritable = false)
        singleDraft.updateSelectedTrigger { it.copy(sidePullHorizontalOffsetDp = 44) }
        assertTrue(singleDraft.hasAnyChanges())
        assertFalse(singleDraft.commit({ false }, { true }, null))
        assertTrue("Rejected single-spot commit must preserve dirty state", singleDraft.hasAnyChanges())

        var persistedSingle: TriggerConfig? = null
        assertTrue(singleDraft.commit({ fn -> persistedSingle = fn(singleInitial); true }, { true }, null))
        assertEquals(44, persistedSingle!!.sidePullHorizontalOffsetDp)
        assertFalse(singleDraft.hasAnyChanges())
    }

    @Test
    fun triggerHudDraft_nanDirtyDetectionAndExternalBaselineSync() {
        // Direct NaN/Infinity float diff invariants.
        assertTrue(floatsDiffer(Float.NaN, DEFAULT_TOUCH_ALPHA))
        assertTrue(floatsDiffer(DEFAULT_TOUCH_ALPHA, Float.NaN))
        assertTrue(floatsDiffer(Float.POSITIVE_INFINITY, DEFAULT_TOUCH_ALPHA))
        assertFalse(floatsDiffer(Float.NaN, Float.NaN))

        // Corrupt NaN touchAlpha in single-spot baseline: repairing via default reset MUST mark dirty and write back.
        val corruptTrigger = TriggerConfig(touchAlpha = Float.NaN)
        val singleDraft = TriggerZoneOverlayDraftState(corruptTrigger, SuspensionBallConfig(), emptyList(), multiSpotWritable = false)
        assertFalse(singleDraft.hasChangesForSelected())
        singleDraft.resetSelectedToDefaults()
        assertTrue("Repairing NaN touchAlpha must be detected as dirty", singleDraft.hasChangesForSelected())
        assertTrue(singleDraft.hasAnyChanges())
        var repairedTrigger: TriggerConfig? = null
        assertTrue(singleDraft.commit({ fn -> repairedTrigger = fn(corruptTrigger); true }, { true }, null))
        assertNotNull(repairedTrigger)
        assertTrue(repairedTrigger!!.touchAlpha.isFinite())
        assertEquals(DEFAULT_TOUCH_ALPHA, repairedTrigger!!.touchAlpha, 0.001f)

        // Corrupt NaN ball coordinates in multi-spot baseline: repairing MUST mark dirty and commit.
        val corruptBallSpot = TriggerSpotConfig(
            id = "ball-corrupt",
            name = "球",
            enabled = true,
            spotType = TriggerSpotType.FLOATING_BALL,
            ballPosXPercent = Float.NaN,
            ballAlpha = Float.NaN
        )
        val spotA = TriggerSpotConfig(id = "spot-a", name = "左热区", enabled = true, edge = TriggerPosition.LEFT, touchOffsetPercent = 30)
        val spotB = TriggerSpotConfig(id = "spot-b", name = "右热区", enabled = true, edge = TriggerPosition.RIGHT, touchOffsetPercent = 70)
        val multiDraft = TriggerZoneOverlayDraftState(
            TriggerConfig(), SuspensionBallConfig(), listOf(spotA, spotB, corruptBallSpot), multiSpotWritable = true
        )
        multiDraft.selectSpot(corruptBallSpot.id)
        multiDraft.resetSelectedToDefaults()
        assertTrue(multiDraft.hasChangesForSelected())
        var repairedBallSpot: TriggerSpotConfig? = null
        assertTrue(multiDraft.commit({ true }, { true }, { id, fn ->
            if (id == corruptBallSpot.id) repairedBallSpot = fn(corruptBallSpot)
            true
        }))
        assertNotNull(repairedBallSpot)
        assertTrue(repairedBallSpot!!.ballPosXPercent.isFinite())
        assertTrue(repairedBallSpot!!.ballAlpha.isFinite())

        // External baseline sync: clean spot B adopts external update, dirty spot A keeps local edit,
        // removed selected spot falls back to remaining spot.
        multiDraft.selectSpot(spotA.id)
        multiDraft.updateSelectedTrigger { it.withTouchGeometry(offsetPercent = 85) }
        multiDraft.selectSpot(corruptBallSpot.id) // will be disabled externally

        val externalSpotB = spotB.copy(touchOffsetPercent = 42)
        val externalSpotC = TriggerSpotConfig(id = "spot-c", name = "顶热区", enabled = true, edge = TriggerPosition.TOP, touchOffsetPercent = 50)
        multiDraft.syncExternalBaseline(
            rawTrigger = TriggerConfig(touchOffsetPercent = 25),
            rawBall = SuspensionBallConfig(radiusDp = 30),
            rawTriggerSpots = listOf(spotA.copy(name = "左热区·新"), externalSpotB, corruptBallSpot.copy(enabled = false), externalSpotC),
            multiSpotWritable = true
        )
        assertEquals(listOf("spot-a", "spot-b", "spot-c"), multiDraft.draftSpots.map { it.id })
        assertEquals("Disabled selected spot must fall back to first enabled spot", "spot-a", multiDraft.selectedSpotId)
        assertEquals("Local dirty edit on spot A must survive external sync", 85, multiDraft.effectiveTrigger.touchOffsetPercent)
        assertEquals("External metadata update on spot A must apply", "左热区·新", multiDraft.selectedSpot!!.name)
        assertTrue(multiDraft.hasChangesForSelected())

        multiDraft.selectSpot("spot-b")
        assertEquals("Clean spot B must adopt external baseline immediately", 42, multiDraft.effectiveTrigger.touchOffsetPercent)
        assertFalse(multiDraft.hasChangesForSelected())
    }

    @Test
    fun confirmActionSingleFireGuard_executesDestructiveCallbackStrictlyOnceAndRespectsBusy() {
        val guard = ConfirmActionSingleFireGuard()
        var dismissCount = 0
        var confirmCount = 0

        // Busy state blocks firing without latching the guard.
        assertFalse(guard.tryFire(busy = true, onDismiss = { dismissCount++ }, onConfirm = { confirmCount++ }))
        assertFalse(guard.hasFired)
        assertEquals(0, dismissCount)
        assertEquals(0, confirmCount)

        // First non-busy click fires once and latches.
        assertTrue(guard.tryFire(busy = false, onDismiss = { dismissCount++ }, onConfirm = { confirmCount++ }))
        assertTrue(guard.hasFired)
        assertEquals(1, dismissCount)
        assertEquals(1, confirmCount)

        // Rapid double/triple clicks during close animation are ignored.
        assertFalse(guard.tryFire(busy = false, onDismiss = { dismissCount++ }, onConfirm = { confirmCount++ }))
        assertFalse(guard.tryFire(busy = false, onDismiss = { dismissCount++ }, onConfirm = { confirmCount++ }))
        assertEquals(1, dismissCount)
        assertEquals(1, confirmCount)
    }

    @Test
    fun edgeTriggerViewColorAndAlpha_alignWithSanitizedFallbacks() {
        assertEquals(0xFFDFDFDD.toInt(), resolveEdgeTriggerColorInt(0L))
        assertEquals(0xFF6EA3E8.toInt(), resolveEdgeTriggerColorInt(0x006EA3E8L))
        assertEquals(DEFAULT_TOUCH_ALPHA, resolveEdgeTriggerAlpha(true, Float.NaN, isTouched = false, isSecondSlideHighlighted = false), 0.001f)
        assertEquals(MIN_TOUCH_ALPHA, resolveEdgeTriggerAlpha(true, 0f, isTouched = false, isSecondSlideHighlighted = false), 0.001f)
        assertEquals(0f, resolveEdgeTriggerAlpha(false, 0.8f, isTouched = true, isSecondSlideHighlighted = false), 0.001f)
        assertEquals(0.85f, resolveEdgeTriggerAlpha(false, 0.8f, isTouched = false, isSecondSlideHighlighted = true), 0.001f)
    }
}
