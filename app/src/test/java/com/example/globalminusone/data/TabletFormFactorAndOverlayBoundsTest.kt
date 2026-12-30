package com.example.globalminusone.data

import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.policy.EXPANDED_DEFAULT_MAX_PANEL_WIDTH_DP
import com.example.globalminusone.data.policy.PanelBounds
import com.example.globalminusone.data.policy.ScenarioSystemCondition
import com.example.globalminusone.data.policy.ScenarioTriggerProtection
import com.example.globalminusone.data.policy.ScreenFormFactor
import com.example.globalminusone.data.policy.ScreenFormFactorPolicy
import com.example.globalminusone.data.policy.TABLET_DEFAULT_MAX_PANEL_WIDTH_DP
import com.example.globalminusone.data.policy.WindowHeightSizeClass
import com.example.globalminusone.data.policy.WindowWidthSizeClass
import com.example.globalminusone.data.policy.clampPanelBoundsToViewport
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.policy.movedPanelThemeForAnchor
import com.example.globalminusone.data.policy.panelBounds
import com.example.globalminusone.data.policy.resolveDefaultLargeScreenPanelWidthCapDp
import com.example.globalminusone.service.overlay.OverlayVisibilityPolicy
import com.example.globalminusone.service.overlay.calculateEdgeTriggerWindowLayout
import com.example.globalminusone.service.overlay.computeBallWindowGeometry
import com.example.globalminusone.ui.panel.editor.PanelGeometryGesture
import com.example.globalminusone.ui.panel.editor.PanelGeometryHandle
import com.example.globalminusone.ui.panel.editor.computeTriggerZonePreviewGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabletFormFactorAndOverlayBoundsTest {

    @Test
    fun `tab01 form factor and size class breakpoints classify phone foldable and tablet accurately`() {
        assertEquals(WindowWidthSizeClass.COMPACT, ScreenFormFactorPolicy.resolveWidthSizeClass(599.9f))
        assertEquals(WindowWidthSizeClass.MEDIUM, ScreenFormFactorPolicy.resolveWidthSizeClass(600f))
        assertEquals(WindowWidthSizeClass.MEDIUM, ScreenFormFactorPolicy.resolveWidthSizeClass(839.9f))
        assertEquals(WindowWidthSizeClass.EXPANDED, ScreenFormFactorPolicy.resolveWidthSizeClass(840f))

        assertEquals(WindowHeightSizeClass.COMPACT, ScreenFormFactorPolicy.resolveHeightSizeClass(479f))
        assertEquals(WindowHeightSizeClass.MEDIUM, ScreenFormFactorPolicy.resolveHeightSizeClass(480f))
        assertEquals(WindowHeightSizeClass.EXPANDED, ScreenFormFactorPolicy.resolveHeightSizeClass(900f))

        val phoneLandscape = ScreenFormFactorPolicy.resolveFromDp(widthDp = 850f, heightDp = 390f, smallestWidthDp = 390f)
        assertEquals(ScreenFormFactor.PHONE, phoneLandscape.formFactor)
        assertFalse(phoneLandscape.isLargeScreen)
        assertFalse(phoneLandscape.isTabletLandscape)
        assertTrue(ScreenFormFactorPolicy.isPhoneLandscape(isLandscape = true, smallestWidthDp = 390f))

        val tabletLandscape = ScreenFormFactorPolicy.resolveFromPixels(widthPx = 2560, heightPx = 1600, density = 2f)
        assertEquals(ScreenFormFactor.TABLET_OR_UNFOLDED, tabletLandscape.formFactor)
        assertEquals(WindowWidthSizeClass.EXPANDED, tabletLandscape.widthSizeClass)
        assertTrue(tabletLandscape.isLargeScreen)
        assertTrue(tabletLandscape.isTabletLandscape)
        assertFalse(ScreenFormFactorPolicy.isPhoneLandscape(isLandscape = true, smallestWidthDp = 800f))

        val invalid = ScreenFormFactorPolicy.resolveFromDp(Float.NaN, -120f, Float.POSITIVE_INFINITY)
        assertEquals(0f, invalid.widthDp, 0f)
        assertEquals(WindowWidthSizeClass.COMPACT, invalid.widthSizeClass)
        assertEquals(ScreenFormFactor.PHONE, invalid.formFactor)
    }

    @Test
    fun `tab02 panelBounds caps default large screen width while honoring explicit percents and clamping viewport`() {
        val compactBounds = panelBounds(
            screenWidth = 1080f, screenHeight = 2400f, theme = ThemeConfig(), right = false, density = 3f, smallestWidthDp = 360f
        )
        assertEquals(756f, compactBounds.width, 0.1f)
        assertNull(resolveDefaultLargeScreenPanelWidthCapDp(360f, 800f, 360f, 70))

        // Tablet medium (width=760dp -> raw 70% = 532dp > 520dp cap)
        val mediumCap = resolveDefaultLargeScreenPanelWidthCapDp(760f, 1024f, 760f, 70)
        assertEquals(TABLET_DEFAULT_MAX_PANEL_WIDTH_DP, mediumCap)
        val mediumBounds = panelBounds(
            screenWidth = 1520f, screenHeight = 2048f, theme = ThemeConfig(), right = true, density = 2f, smallestWidthDp = 760f
        )
        assertEquals(1040f, mediumBounds.width, 0.1f)
        assertEquals(480f, mediumBounds.x, 0.1f)

        // Expanded tablet landscape (width=1280dp -> raw 70% = 896dp > 560dp cap)
        val expandedCap = resolveDefaultLargeScreenPanelWidthCapDp(1280f, 800f, 800f, 70)
        assertEquals(EXPANDED_DEFAULT_MAX_PANEL_WIDTH_DP, expandedCap)
        val expandedBounds = panelBounds(
            screenWidth = 2560f, screenHeight = 1600f, theme = ThemeConfig(), right = false, density = 2f, smallestWidthDp = 800f
        )
        assertEquals(1120f, expandedBounds.width, 0.1f)

        // Large-screen physical width cap protects any percentage (e.g. 85%) unless ignoreLargeScreenWidthCap=true
        assertEquals(EXPANDED_DEFAULT_MAX_PANEL_WIDTH_DP, resolveDefaultLargeScreenPanelWidthCapDp(1280f, 800f, 800f, 85))
        val protected85 = panelBounds(
            screenWidth = 2560f,
            screenHeight = 1600f,
            theme = ThemeConfig(panelWidthPercent = 85),
            right = false,
            density = 2f,
            smallestWidthDp = 800f
        )
        assertEquals(1120f, protected85.width, 0.1f)
        assertNull(resolveDefaultLargeScreenPanelWidthCapDp(1280f, 800f, 800f, 85, ignoreLargeScreenWidthCap = true))
        val explicit85 = panelBounds(
            screenWidth = 2560f,
            screenHeight = 1600f,
            theme = ThemeConfig(panelWidthPercent = 85, ignoreLargeScreenWidthCap = true),
            right = false,
            density = 2f,
            smallestWidthDp = 800f
        )
        assertEquals(2176f, explicit85.width, 0.1f)

        val clamped = clampPanelBoundsToViewport(PanelBounds(x = 2400f, y = 1400f, width = 900f, height = 800f), 1200f, 900f)
        assertEquals(PanelBounds(300f, 100f, 900f, 800f), clamped)
    }

    @Test
    fun `tab02 moving panel on tablet keeps default 70 percent cap and ball coordinates clamp on fold shrink`() {
        val gesture = PanelGeometryGesture(
            start = ThemeConfig(),
            screenWidth = 2560f,
            screenHeight = 1600f,
            right = true,
            handle = PanelGeometryHandle.MOVE,
            density = 2f,
            smallestWidthDp = 800f
        )
        val moved = requireNotNull(gesture.update(dx = -9000f, dy = 0f))
        assertEquals(70, moved.panelWidthPercent)
        assertEquals(100, moved.panelHorizontalOffsetPercent)
        val movedDirect = movedPanelThemeForAnchor(ThemeConfig(), 2560f, 1600f, anchor = PanelAnchor.RIGHT, dx = -9000f, dy = 0f, density = 2f, smallestWidthDp = 800f, isLandscape = false, isLargeScreen = false)
        assertEquals(100, movedDirect.panelHorizontalOffsetPercent)

        // Unfolded -> folded narrower screen or corrupted float values never escape visible bounds
        val ball = computeBallWindowGeometry(
            screenWidth = 720, screenHeight = 1400, radiusDp = 24, density = 2f, posXPercent = 5f, posYPercent = -3f
        )
        assertTrue(ball.windowX + ball.padPx in 0..(720 - ball.visualSizePx))
        assertTrue(ball.windowY + ball.padPx in 0..(1400 - ball.visualSizePx))
        val nanBall = computeBallWindowGeometry(720, 1400, 24, Float.NaN, Float.NaN, Float.POSITIVE_INFINITY)
        assertTrue(nanBall.windowSizePx > 0)
    }

    @Test
    fun `tab03 landscape hide and autoClose only apply on phone landscape not large screen tablet landscape`() {
        val state = GlobalMinusOneState(
            triggerConfig = GlobalMinusOneState().triggerConfig.copy(serviceEnabled = true, hideInLandscape = true),
            advancedConfig = GlobalMinusOneState().advancedConfig.copy(autoCloseInLandscape = true)
        )
        // Phone landscape hides trigger & auto-closes panel
        assertFalse(OverlayVisibilityPolicy.shouldShowTrigger(state, "com.app", isLandscape = true, panelVisible = false, isLargeScreen = false))
        assertTrue(OverlayVisibilityPolicy.shouldAutoClosePanelInLandscape(state, isLandscape = true, panelOpenOrOpening = true, isLargeScreen = false))

        // Tablet (sw >= 600dp) landscape stays visible & open
        assertTrue(OverlayVisibilityPolicy.shouldShowTrigger(state, "com.app", isLandscape = true, panelVisible = false, isLargeScreen = true))
        assertFalse(OverlayVisibilityPolicy.shouldAutoClosePanelInLandscape(state, isLandscape = true, panelOpenOrOpening = true, isLargeScreen = true))

        // Explicit scenario disable rule still hides on tablet landscape
        val scenarioHidden = state.copy(
            advancedConfig = state.advancedConfig.copy(
                scenarioModes = listOf(
                    ScenarioModeItem(
                        packageName = "com.video",
                        appLabel = "Video",
                        enabled = true,
                        systemCondition = ScenarioSystemCondition.ANY,
                        triggerProtection = ScenarioTriggerProtection.DISABLE_TRIGGER
                    )
                )
            )
        )
        assertFalse(
            OverlayVisibilityPolicy.shouldShowTrigger(scenarioHidden, "com.video", isLandscape = true, panelVisible = false, isLargeScreen = true)
        )
    }

    @Test
    fun `tab04 large screen edge trigger caps physical dp thickness while preserving phone layout and manual offsets`() {
        // Phone compact (500dp width): 20% = 200px remains uncapped
        val phoneConfig = TriggerConfig(touchWidthPercent = 20)
        val phoneLayout = calculateEdgeTriggerWindowLayout(
            position = TriggerPosition.LEFT,
            screenWidth = 1000,
            screenHeight = 2000,
            density = 2f,
            config = phoneConfig,
            systemGestureInsets = 0 to 0,
            imeBottomPx = 0
        )
        assertEquals(200, phoneLayout.width)

        // Tablet (2560x1600 @ 2x -> 1280dp wide): 20% = 512px capped to 36dp = 72px (narrow -> 18dp = 36px)
        val tabletLayout = calculateEdgeTriggerWindowLayout(
            position = TriggerPosition.LEFT,
            screenWidth = 2560,
            screenHeight = 1600,
            density = 2f,
            config = phoneConfig,
            systemGestureInsets = 0 to 0,
            imeBottomPx = 0,
            narrowEdgeWidth = false
        )
        assertEquals(72, tabletLayout.width)

        val tabletNarrow = calculateEdgeTriggerWindowLayout(
            position = TriggerPosition.RIGHT,
            screenWidth = 2560,
            screenHeight = 1600,
            density = 2f,
            config = phoneConfig,
            systemGestureInsets = 0 to 0,
            imeBottomPx = 0,
            narrowEdgeWidth = true
        )
        assertEquals(36, tabletNarrow.width)

        // Smaller explicit percent (2% of 2560 = 51px < 72px) and manual sidePullHorizontalOffsetDp remain intact
        val manualTablet = calculateEdgeTriggerWindowLayout(
            position = TriggerPosition.LEFT,
            screenWidth = 2560,
            screenHeight = 1600,
            density = 2f,
            config = TriggerConfig(triggerWay = TriggerWay.SIDE_PULLDOWN, touchWidthPercent = 2, sidePullHorizontalOffsetDp = 40),
            systemGestureInsets = 100 to 100,
            imeBottomPx = 0
        )
        assertEquals(51, manualTablet.width)
        assertEquals(80, manualTablet.x)

        val preview = computeTriggerZonePreviewGeometry(TriggerPosition.LEFT, 2560f, 1600f, 2f, phoneConfig)
        assertEquals(72f, preview.widthPx, 0.1f)
    }
}
