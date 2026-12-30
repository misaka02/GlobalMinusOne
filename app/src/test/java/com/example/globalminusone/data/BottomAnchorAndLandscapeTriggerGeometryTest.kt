package com.example.globalminusone.data

import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LandscapeTriggerBehavior
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.PanelGeometryOverride
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.agent.AppSettingsDictionary
import com.example.globalminusone.data.policy.BOTTOM_DEFAULT_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.BOTTOM_DEFAULT_WIDTH_PERCENT
import com.example.globalminusone.data.policy.BOTTOM_LARGE_SCREEN_MAX_WIDTH_DP
import com.example.globalminusone.data.policy.PanelBounds
import com.example.globalminusone.data.policy.PanelGeometryInput
import com.example.globalminusone.data.policy.TriggerModeProfilePolicy
import com.example.globalminusone.data.policy.panelBounds
import com.example.globalminusone.data.policy.resolvePanelAnchorBounds
import com.example.globalminusone.service.overlay.OverlayVisibilityPolicy
import com.example.globalminusone.service.overlay.TriggerGesturePolicy
import com.example.globalminusone.service.overlay.TriggerSafeAreaInsets
import com.example.globalminusone.service.overlay.TriggerSwipeDirection
import com.example.globalminusone.service.overlay.calculateEdgeTriggerWindowLayout
import com.example.globalminusone.system.agent.applyThemePatch
import com.example.globalminusone.system.agent.applyTriggerPatch
import com.example.globalminusone.ui.panel.shell.resolvePanelCornerShape
import com.example.globalminusone.ui.panel.shell.resolvePanelSlideTranslation
import com.example.globalminusone.ui.panel.shell.shouldCommitBottomDismiss
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BottomAnchorAndLandscapeTriggerGeometryTest {

    @Test
    fun `panel anchor and bottom trigger defaults work cleanly`() {
        assertEquals(PanelAnchor.LEFT, PanelAnchor.fromTriggerSide(TriggerSide.LEFT))
        assertEquals(PanelAnchor.RIGHT, PanelAnchor.fromTriggerSide(TriggerSide.RIGHT))
        assertEquals(TriggerSide.LEFT, PanelAnchor.BOTTOM.toLegacyTriggerSide(TriggerSide.LEFT))

        val bottomTrigger = TriggerConfig().withPosition(TriggerPosition.BOTTOM)
        assertEquals(TriggerPosition.BOTTOM, bottomTrigger.triggerPosition)
        assertEquals(GestureAction.BOTTOM_OPEN_NOS, bottomTrigger.swipeUpAction)
        assertTrue("Default bottom offset avoids center Home pill", bottomTrigger.touchOffsetPercent >= 80)

        assertEquals(
            PanelAnchor.BOTTOM,
            OverlayVisibilityPolicy.resolveTriggerOpenAnchor(
                ShowSideMode.FOLLOW_TRIGGER, TriggerPosition.BOTTOM
            )
        )
        assertEquals(
            PanelAnchor.BOTTOM,
            OverlayVisibilityPolicy.resolveTriggerOpenAnchor(
                ShowSideMode.BOTTOM, TriggerPosition.LEFT
            )
        )
        assertEquals(
            PanelAnchor.BOTTOM,
            TriggerModeProfilePolicy.resolveBallOpenAnchor(
                SuspensionBallConfig(defaultShowSide = ShowSideMode.BOTTOM)
            )
        )
    }

    @Test
    fun `bottom drawer and landscape geometry preserve portrait bounds and legacy panelBounds`() {
        val theme = ThemeConfig()
        val legacy = panelBounds(1080f, 2400f, theme, right = true, density = 3f, smallestWidthDp = 360f)
        assertEquals(756f, legacy.width, 0.5f)
        assertEquals(324f, legacy.x, 0.5f)

        val bottomPhone = resolvePanelAnchorBounds(
            PanelGeometryInput(1080f, 2400f, theme, PanelAnchor.BOTTOM, density = 3f, smallestWidthDp = 360f, isLandscape = false, isLargeScreen = false)
        )
        assertEquals(1080f * BOTTOM_DEFAULT_WIDTH_PERCENT / 100f, bottomPhone.width, 1f)
        assertEquals(2400f * BOTTOM_DEFAULT_HEIGHT_PERCENT / 100f, bottomPhone.height, 1f)
        assertEquals((1080f - bottomPhone.width) / 2f, bottomPhone.x, 1f)
        assertEquals(2400f - bottomPhone.height, bottomPhone.y, 1f)

        val bottomTablet = resolvePanelAnchorBounds(
            PanelGeometryInput(2560f, 1600f, theme, PanelAnchor.BOTTOM, density = 2f, smallestWidthDp = 800f, isLandscape = true, isLargeScreen = true)
        )
        assertTrue(bottomTablet.width <= BOTTOM_LARGE_SCREEN_MAX_WIDTH_DP * 2f + 0.5f)

        val phoneLandscapeSide = resolvePanelAnchorBounds(
            PanelGeometryInput(2400f, 1080f, theme, PanelAnchor.LEFT, density = 3f, smallestWidthDp = 360f, isLandscape = true, isLargeScreen = false)
        )
        assertTrue(phoneLandscapeSide.width in (340f * 3f - 1f)..(440f * 3f + 1f))
        assertTrue(phoneLandscapeSide.height >= 1080f * 0.92f - 1f)

        val phoneLandscapeBottom = resolvePanelAnchorBounds(
            PanelGeometryInput(2400f, 1080f, theme, PanelAnchor.BOTTOM, density = 3f, smallestWidthDp = 360f, isLandscape = true, isLargeScreen = false)
        )
        assertTrue(phoneLandscapeBottom.width <= 560f * 3f + 1f)
        assertTrue(phoneLandscapeBottom.height in (1080f * 0.72f - 1f)..(1080f * 0.85f + 1f))

        val overrideTheme = theme.copy(
            landscapeGeometryOverride = PanelGeometryOverride(panelWidthPercent = 45, panelHeightPercent = 80)
        )
        val portraitWithOverride = resolvePanelAnchorBounds(
            PanelGeometryInput(1080f, 2400f, overrideTheme, PanelAnchor.LEFT, density = 3f, smallestWidthDp = 360f, isLandscape = false, isLargeScreen = false)
        )
        val landscapeWithOverride = resolvePanelAnchorBounds(
            PanelGeometryInput(2400f, 1080f, overrideTheme, PanelAnchor.LEFT, density = 3f, smallestWidthDp = 360f, isLandscape = true, isLargeScreen = false)
        )
        assertEquals(1080f * 0.70f, portraitWithOverride.width, 1f)
        assertEquals(2400f * 0.45f, landscapeWithOverride.width, 1f)
        assertEquals(1080f * 0.80f, landscapeWithOverride.height, 1f)
    }

    @Test
    fun `bottom drawer presentation and 1to1 vertical follow use real panelHeight`() {
        val bounds = PanelBounds(x = 20f, y = 1100f, width = 1040f, height = 1300f)
        val shape = resolvePanelCornerShape(PanelAnchor.BOTTOM, 16.dp)
        assertTrue(shape.topStart == shape.topEnd && shape.bottomStart != shape.topStart)

        val (txOpen, tyOpen) = resolvePanelSlideTranslation(PanelAnchor.BOTTOM, 1f, bounds, 1080f, 2400f)
        assertEquals(0f, txOpen, 0.01f)
        assertEquals(0f, tyOpen, 0.01f)

        val (txClosed, tyClosed) = resolvePanelSlideTranslation(PanelAnchor.BOTTOM, 0f, bounds, 1080f, 2400f)
        assertEquals(0f, txClosed, 0.01f)
        assertEquals(1300f, tyClosed, 0.5f)

        assertTrue(shouldCommitBottomDismiss(dragDownPx = 400f, velocityDownPxPerSec = 0f, panelHeightPx = 1300f, density = 3f))
        assertTrue(shouldCommitBottomDismiss(dragDownPx = 40f, velocityDownPxPerSec = 2100f, panelHeightPx = 1300f, density = 3f))
        assertFalse(shouldCommitBottomDismiss(dragDownPx = 60f, velocityDownPxPerSec = 100f, panelHeightPx = 1300f, density = 3f))

        assertEquals(
            1300f,
            TriggerGesturePolicy.followExtent(TriggerSwipeDirection.UP, panelWidth = 756f, screenHeight = 2400f, panelHeight = 1300f),
            0.01f
        )
        assertEquals(
            0.5f,
            TriggerGesturePolicy.followProgressFromOffset(
                TriggerSwipeDirection.UP, dx = 0f, dy = -650f, startProjectedPx = 0f,
                panelWidth = 756f, screenHeight = 2400f, panelHeight = 1300f
            ),
            0.01f
        )
    }

    @Test
    fun `edge trigger layout shifts for landscape cutouts, centered home pill, and ime`() {
        val leftCutout = calculateEdgeTriggerWindowLayout(
            position = TriggerPosition.LEFT,
            screenWidth = 2400,
            screenHeight = 1080,
            density = 3f,
            config = TriggerConfig(),
            systemGestureInsets = 0 to 0,
            imeBottomPx = 0,
            safeAreaInsets = TriggerSafeAreaInsets(cutoutLeftPx = 88, isLandscape = true)
        )
        assertTrue("Left landscape bar avoids camera cutout", leftCutout.x >= 88)

        val rightCutout = calculateEdgeTriggerWindowLayout(
            position = TriggerPosition.RIGHT,
            screenWidth = 2400,
            screenHeight = 1080,
            density = 3f,
            config = TriggerConfig(triggerPosition = TriggerPosition.RIGHT),
            systemGestureInsets = 0 to 0,
            imeBottomPx = 0,
            safeAreaInsets = TriggerSafeAreaInsets(cutoutRightPx = 96, isLandscape = true)
        )
        assertTrue("Right landscape bar avoids right cutout", rightCutout.x + rightCutout.width <= 2400 - 96)

        val bottomCorner = calculateEdgeTriggerWindowLayout(
            position = TriggerPosition.BOTTOM,
            screenWidth = 1080,
            screenHeight = 2400,
            density = 3f,
            config = TriggerConfig().withPosition(TriggerPosition.BOTTOM),
            systemGestureInsets = 0 to 0,
            imeBottomPx = 0,
            safeAreaInsets = TriggerSafeAreaInsets(mandatoryBottomGesturePx = 72)
        )
        assertEquals("Bottom corner bar stays flush at y=0", 0, bottomCorner.y)

        val bottomCentered = calculateEdgeTriggerWindowLayout(
            position = TriggerPosition.BOTTOM,
            screenWidth = 1080,
            screenHeight = 2400,
            density = 3f,
            config = TriggerConfig(triggerPosition = TriggerPosition.BOTTOM, touchOffsetPercent = 50),
            systemGestureInsets = 0 to 0,
            imeBottomPx = 0,
            safeAreaInsets = TriggerSafeAreaInsets(mandatoryBottomGesturePx = 60)
        )
        assertTrue("Centered bottom bar elevates above mandatory home gesture area", bottomCentered.y > 0)

        val bottomIme = calculateEdgeTriggerWindowLayout(
            position = TriggerPosition.BOTTOM,
            screenWidth = 1080,
            screenHeight = 2400,
            density = 3f,
            config = TriggerConfig().withPosition(TriggerPosition.BOTTOM),
            systemGestureInsets = 0 to 0,
            imeBottomPx = 840,
            safeAreaInsets = TriggerSafeAreaInsets(mandatoryBottomGesturePx = 60)
        )
        assertEquals(840, bottomIme.y)
    }

    @Test
    fun `landscape four-state trigger behavior and AI settings patchers sync cleanly`() {
        val legacyHidden = GlobalMinusOneState(
            triggerConfig = TriggerConfig(serviceEnabled = true, hideInLandscape = true, landscapeBehavior = null)
        )
        assertFalse(OverlayVisibilityPolicy.shouldShowTrigger(legacyHidden, "com.test", isLandscape = true, panelVisible = false, isLargeScreen = false))
        assertTrue(OverlayVisibilityPolicy.shouldShowTrigger(legacyHidden, "com.test", isLandscape = true, panelVisible = false, isLargeScreen = true))

        val secondSlide = GlobalMinusOneState(
            triggerConfig = TriggerConfig(serviceEnabled = true, landscapeBehavior = LandscapeTriggerBehavior.SECOND_SLIDE)
        )
        assertTrue(OverlayVisibilityPolicy.shouldShowTrigger(secondSlide, "com.test", isLandscape = true, panelVisible = false, isLargeScreen = false))
        assertTrue(OverlayVisibilityPolicy.shouldForceSecondSlideInLandscape(secondSlide, isLandscape = true, isLargeScreen = false))
        assertFalse(OverlayVisibilityPolicy.shouldForceSecondSlideInLandscape(secondSlide, isLandscape = true, isLargeScreen = true))

        val ltbEntry = AppSettingsDictionary.entriesForSection("trigger").firstOrNull { it.key == "landscapeBehavior" }
        assertEquals(LandscapeTriggerBehavior.entries.toList(), ltbEntry?.enums)

        val patchedTrigger = applyTriggerPatch(
            TriggerConfig(),
            buildJsonObject {
                put("landscapeBehavior", "SECOND_SLIDE")
                put("defaultShowSide", "BOTTOM")
            }
        )
        assertEquals(LandscapeTriggerBehavior.SECOND_SLIDE, patchedTrigger.landscapeBehavior)
        assertFalse(patchedTrigger.hideInLandscape)
        assertEquals(ShowSideMode.BOTTOM, patchedTrigger.defaultShowSide)

        val legacyPatched = applyTriggerPatch(
            patchedTrigger,
            buildJsonObject { put("hideInLandscape", true) }
        )
        assertEquals(LandscapeTriggerBehavior.HIDE, legacyPatched.landscapeBehavior)

        val patchedTheme = applyThemePatch(ThemeConfig(), buildJsonObject { put("adaptLandscapeGeometry", false) })
        assertFalse(patchedTheme.adaptLandscapeGeometry)
    }
}
