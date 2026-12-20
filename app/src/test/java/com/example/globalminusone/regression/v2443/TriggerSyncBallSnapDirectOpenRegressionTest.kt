package com.example.globalminusone.regression.v2443

import com.example.globalminusone.MemoryPreferences
import com.example.globalminusone.data.IconClickBehavior
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PanelGeometryOverride
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.addTriggerSpot
import com.example.globalminusone.data.policy.Android17CompatPolicy
import com.example.globalminusone.data.policy.PRIMARY_BALL_SPOT_ID
import com.example.globalminusone.data.policy.PRIMARY_EDGE_LEFT_SPOT_ID
import com.example.globalminusone.data.policy.PRIMARY_EDGE_RIGHT_SPOT_ID
import com.example.globalminusone.data.policy.PRIMARY_EDGE_SPOT_ID
import com.example.globalminusone.data.policy.TriggerModeProfilePolicy
import com.example.globalminusone.data.policy.TriggerSpotBindingMode
import com.example.globalminusone.data.policy.TriggerSpotPreset
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.data.policy.createPresetTriggerSpot
import com.example.globalminusone.data.policy.resolveEffectiveTriggerSpots
import com.example.globalminusone.data.policy.spotToSuspensionBallConfig
import com.example.globalminusone.data.policy.spotToTriggerConfig
import com.example.globalminusone.data.updateTriggerSpot
import com.example.globalminusone.service.overlay.BallSnapSaveCoordinator
import com.example.globalminusone.service.overlay.OverlayVisibilityPolicy
import com.example.globalminusone.service.overlay.calculateEdgeTriggerWindowLayout
import com.example.globalminusone.service.overlay.shouldApplyEdgeGestureExclusion
import com.example.globalminusone.service.overlay.triggerEdgeExclusions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TriggerSyncBallSnapDirectOpenRegressionTest {

    @Test
    fun `updateTriggerConfig syncs primary triggerSpots without deleting extra user spots`() {
        val repo = MinusOneRepository(MemoryPreferences())
        val extraOverride = PanelGeometryOverride(panelWidthPercent = 76, panelHeightPercent = 64)
        val extraBottom = createPresetTriggerSpot(TriggerSpotPreset.BOTTOM_DRAWER, 1) { "extra_bottom" }.copy(
            bindingMode = TriggerSpotBindingMode.MAIN_WITH_OVERRIDE,
            geometryOverride = extraOverride
        )
        assertTrue(repo.addTriggerSpot(extraBottom))
        assertEquals(2, repo.state.value.triggerSpots.size)

        // Switch primary trigger way: SLIDE -> SIDE_PULLDOWN -> SECOND_SLIDE -> SUSPENSION_BALL -> BOTH -> NONE -> SLIDE
        assertTrue(repo.updateTriggerConfig { TriggerModeProfilePolicy.switchTriggerWay(it, TriggerWay.SIDE_PULLDOWN) })
        var spots = resolveEffectiveTriggerSpots(repo.state.value)
        assertEquals(2, spots.size)
        assertEquals(TriggerWay.SIDE_PULLDOWN, spots.first { it.id == PRIMARY_EDGE_SPOT_ID }.triggerWay)
        assertEquals(extraBottom, spots.first { it.id == "extra_bottom" })

        assertTrue(repo.updateTriggerConfig { TriggerModeProfilePolicy.switchTriggerWay(it, TriggerWay.SECOND_SLIDE) })
        spots = resolveEffectiveTriggerSpots(repo.state.value)
        assertEquals(TriggerWay.SECOND_SLIDE, spots.first { it.id == PRIMARY_EDGE_SPOT_ID }.triggerWay)
        assertEquals(extraBottom, spots.first { it.id == "extra_bottom" })

        assertTrue(repo.updateTriggerConfig { TriggerModeProfilePolicy.switchTriggerWay(it, TriggerWay.SUSPENSION_BALL) })
        spots = resolveEffectiveTriggerSpots(repo.state.value)
        assertEquals(2, spots.size)
        assertEquals(TriggerSpotType.FLOATING_BALL, spots.first { it.id == PRIMARY_BALL_SPOT_ID }.spotType)
        assertEquals(extraBottom, spots.first { it.id == "extra_bottom" })

        assertTrue(repo.updateTriggerConfig {
            TriggerModeProfilePolicy.syncActiveProfile(
                TriggerModeProfilePolicy.switchTriggerWay(it, TriggerWay.SLIDE).withPosition(TriggerPosition.BOTH)
            )
        })
        spots = resolveEffectiveTriggerSpots(repo.state.value)
        assertEquals(3, spots.size)
        assertNotNull(spots.firstOrNull { it.id == PRIMARY_EDGE_LEFT_SPOT_ID })
        assertNotNull(spots.firstOrNull { it.id == PRIMARY_EDGE_RIGHT_SPOT_ID })
        assertEquals(extraBottom, spots.first { it.id == "extra_bottom" })

        assertTrue(repo.updateTriggerConfig { TriggerModeProfilePolicy.switchTriggerWay(it, TriggerWay.NONE) })
        spots = resolveEffectiveTriggerSpots(repo.state.value)
        assertEquals(1, spots.size)
        assertEquals(extraBottom, spots.single())

        // Re-enabling SLIDE from NONE restores its saved BOTH profile spots while preserving extra spots
        assertTrue(repo.updateTriggerConfig { TriggerModeProfilePolicy.switchTriggerWay(it, TriggerWay.SLIDE) })
        spots = resolveEffectiveTriggerSpots(repo.state.value)
        assertEquals(3, spots.size)
        assertNotNull(spots.firstOrNull { it.id == PRIMARY_EDGE_LEFT_SPOT_ID })
        assertNotNull(spots.firstOrNull { it.id == PRIMARY_EDGE_RIGHT_SPOT_ID })
        assertEquals(extraBottom, spots.first { it.id == "extra_bottom" })
    }

    @Test
    fun `non-spot trigger config changes and zero-migration mode stay untouched`() {
        val singleRepo = MinusOneRepository(MemoryPreferences())
        assertTrue(singleRepo.state.value.triggerSpots.isEmpty())
        assertTrue(singleRepo.updateTriggerConfig { TriggerModeProfilePolicy.switchTriggerWay(it, TriggerWay.SUSPENSION_BALL) })
        assertTrue(singleRepo.state.value.triggerSpots.isEmpty())
        assertEquals(PRIMARY_BALL_SPOT_ID, resolveEffectiveTriggerSpots(singleRepo.state.value).single().id)

        val multiRepo = MinusOneRepository(MemoryPreferences())
        assertTrue(multiRepo.updateTriggerSpot(PRIMARY_EDGE_SPOT_ID) { it.copy(enabled = false) })
        val beforeSpots = multiRepo.state.value.triggerSpots
        assertFalse(beforeSpots.single().enabled)

        // Updating tempDisabledUntilMs or serviceEnabled must not re-enable disabled primary spots
        assertTrue(multiRepo.updateTriggerConfig { it.copy(tempDisabledUntilMs = 123456L) })
        assertEquals(beforeSpots, multiRepo.state.value.triggerSpots)
    }

    @Test
    fun `updateSuspensionBallConfig syncs snapToEdge to primary and extra ball spots without clobbering extra coordinates`() {
        val repo = MinusOneRepository(MemoryPreferences())
        assertTrue(repo.updateTriggerConfig { TriggerModeProfilePolicy.switchTriggerWay(it, TriggerWay.SUSPENSION_BALL) })
        val extraBall = createPresetTriggerSpot(TriggerSpotPreset.FLOATING_BALL, 1) { "extra_ball" }.copy(
            ballPosXPercent = 0.25f,
            ballPosYPercent = 0.40f,
            ballAutoSnap = false
        )
        assertTrue(repo.addTriggerSpot(extraBall))
        assertTrue(repo.updateTriggerSpot(PRIMARY_BALL_SPOT_ID, ignoreLock = true) {
            it.copy(ballPosXPercent = 0.80f, ballPosYPercent = 0.70f)
        })

        // Toggle snapToEdge ON from WorkspaceBallSection
        assertTrue(repo.updateSuspensionBallConfig {
            it.copy(
                snapToEdge = true,
                posXPercent = OverlayVisibilityPolicy.snapSuspensionBallXPercent(it.posXPercent, true)
            )
        })

        val spots = resolveEffectiveTriggerSpots(repo.state.value)
        val primaryBall = spots.first { it.id == PRIMARY_BALL_SPOT_ID }
        val secondaryBall = spots.first { it.id == "extra_ball" }
        assertTrue(primaryBall.ballAutoSnap)
        assertTrue(secondaryBall.ballAutoSnap)
        // Primary ball snaps to right (0.98), extra ball snaps to its own nearest edge (left 0.02) and keeps its Y
        assertEquals(0.98f, primaryBall.ballPosXPercent, 0.001f)
        assertEquals(0.02f, secondaryBall.ballPosXPercent, 0.001f)
        assertEquals(0.40f, secondaryBall.ballPosYPercent, 0.001f)

        val projectedPrimary = spotToSuspensionBallConfig(primaryBall, repo.state.value.suspensionBallConfig)
        val projectedSecondary = spotToSuspensionBallConfig(secondaryBall, repo.state.value.suspensionBallConfig)
        assertTrue(projectedPrimary.snapToEdge)
        assertTrue(projectedSecondary.snapToEdge)
    }

    @Test
    fun `ball snap save coordinator defers persistence until settle or interruption and runs at most once`() {
        val coordinator = BallSnapSaveCoordinator()
        var saveCalls = 0
        var lastSaved: Pair<Float, Float>? = null

        coordinator.schedule {
            saveCalls++
            lastSaved = 0.02f to 0.65f
        }
        assertTrue(coordinator.hasPendingSave)
        assertEquals(0, saveCalls)

        // Normal settle or cleanup interruption flushes once
        coordinator.flush()
        assertFalse(coordinator.hasPendingSave)
        assertEquals(1, saveCalls)
        assertEquals(0.02f to 0.65f, lastSaved)

        // Repeated flush is a no-op
        coordinator.flush()
        assertEquals(1, saveCalls)

        // Cancel drops stale deferred save when a new drag takes over
        coordinator.schedule { saveCalls++ }
        coordinator.cancel()
        assertFalse(coordinator.hasPendingSave)
        coordinator.flush()
        assertEquals(1, saveCalls)
    }

    @Test
    fun `edge gesture exclusion activates for non-side-pulldown vertical edges and respects size floors`() {
        // Switching from SIDE_PULLDOWN -> SLIDE in multi-spot state propagates triggerWay & enables exclusion
        val repo = MinusOneRepository(MemoryPreferences())
        assertTrue(repo.addTriggerSpot(createPresetTriggerSpot(TriggerSpotPreset.FLOATING_BALL, 1) { "aux_ball" }))
        assertTrue(repo.updateTriggerConfig { TriggerModeProfilePolicy.switchTriggerWay(it, TriggerWay.SIDE_PULLDOWN) })
        val sidePullSpot = resolveEffectiveTriggerSpots(repo.state.value).first { it.id == PRIMARY_EDGE_SPOT_ID }
        val sidePullProjected = spotToTriggerConfig(sidePullSpot, repo.state.value.triggerConfig)
        assertFalse(shouldApplyEdgeGestureExclusion(true, true, sidePullProjected.triggerWay, sidePullProjected.triggerPosition))

        assertTrue(repo.updateTriggerConfig { TriggerModeProfilePolicy.switchTriggerWay(it, TriggerWay.SLIDE) })
        val slideSpot = resolveEffectiveTriggerSpots(repo.state.value).first { it.id == PRIMARY_EDGE_SPOT_ID }
        val slideProjected = spotToTriggerConfig(slideSpot, repo.state.value.triggerConfig)
        assertEquals(TriggerWay.SLIDE, slideProjected.triggerWay)
        assertTrue(shouldApplyEdgeGestureExclusion(true, true, slideProjected.triggerWay, TriggerPosition.LEFT))
        assertTrue(shouldApplyEdgeGestureExclusion(true, true, TriggerWay.SECOND_SLIDE, TriggerPosition.RIGHT))
        assertFalse(shouldApplyEdgeGestureExclusion(true, false, TriggerWay.SLIDE, TriggerPosition.LEFT))
        assertFalse(shouldApplyEdgeGestureExclusion(false, true, TriggerWay.SLIDE, TriggerPosition.LEFT))
        assertFalse(shouldApplyEdgeGestureExclusion(true, true, TriggerWay.SLIDE, TriggerPosition.BOTTOM))

        // Minimum window geometry (10dp thickness, 36dp height) & <=200dp exclusion rect remain valid
        val narrowLayout = calculateEdgeTriggerWindowLayout(
            position = TriggerPosition.LEFT,
            screenWidth = 1080,
            screenHeight = 2400,
            density = 3f,
            config = slideProjected.copy(touchWidthPercent = 1, touchHeightPercent = 5),
            systemGestureInsets = 0 to 0,
            imeBottomPx = 0
        )
        assertEquals(30, narrowLayout.width) // 10dp * 3
        assertTrue(narrowLayout.height >= 108) // >= 36dp * 3
        val exclusion = triggerEdgeExclusions(narrowLayout.width, narrowLayout.height, 3f, true, true)
        assertEquals(1, exclusion.size)
        assertEquals(0, exclusion.single().left)
        assertEquals(narrowLayout.width, exclusion.single().right)
        assertTrue((exclusion.single().bottom - exclusion.single().top) / 3f <= 200f)
    }

    @Test
    fun `direct overlay open suppresses settings rendering until fallback and handles onNewIntent`() {
        assertFalse(Android17CompatPolicy.shouldRenderMainSettingsContent(awaitingDirectOpen = true))
        assertTrue(Android17CompatPolicy.shouldRenderMainSettingsContent(awaitingDirectOpen = false))

        assertTrue(
            Android17CompatPolicy.shouldTriggerDirectOverlayOpenOnNewIntent(
                isPermissionRequest = false,
                forceSettings = false,
                iconClickBehavior = IconClickBehavior.OPEN_NOS
            )
        )
        assertFalse(
            Android17CompatPolicy.shouldTriggerDirectOverlayOpenOnNewIntent(
                isPermissionRequest = false,
                forceSettings = true,
                iconClickBehavior = IconClickBehavior.OPEN_NOS
            )
        )
        assertFalse(
            Android17CompatPolicy.shouldTriggerDirectOverlayOpenOnNewIntent(
                isPermissionRequest = true,
                forceSettings = false,
                iconClickBehavior = IconClickBehavior.OPEN_NOS
            )
        )
        assertFalse(
            Android17CompatPolicy.shouldTriggerDirectOverlayOpenOnNewIntent(
                isPermissionRequest = false,
                forceSettings = false,
                iconClickBehavior = IconClickBehavior.OPEN_SETTINGS
            )
        )

        val mainActivityFile = listOf(
            File("app/src/main/java/com/example/globalminusone/MainActivity.kt"),
            File("../app/src/main/java/com/example/globalminusone/MainActivity.kt")
        ).first { it.exists() }.readText()
        assertTrue(mainActivityFile.contains("shouldRenderMainSettingsContent(awaitingDirectOpenState.value)"))
        assertTrue(mainActivityFile.contains("tryDispatchDirectOverlayOpen(intent, isFreshCreate = true, fromNewIntent = true)"))
        assertTrue(mainActivityFile.contains("awaitingDirectOpenState.value = false"))
    }
}
