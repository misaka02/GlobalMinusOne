package com.example.globalminusone.data

import com.example.globalminusone.data.policy.ANDROID_KEYCODE_BACK
import com.example.globalminusone.data.policy.ANDROID_KEYCODE_ESCAPE
import com.example.globalminusone.data.policy.COMPACT_INSPECTOR_MAX_WIDTH_DP
import com.example.globalminusone.data.policy.FLOATING_WINDOW_COMPACT_MIN_WIDTH_DP
import com.example.globalminusone.data.policy.FLOATING_WINDOW_LARGE_MIN_WIDTH_DP
import com.example.globalminusone.data.policy.LARGE_SCREEN_MODAL_MAX_WIDTH_DP
import com.example.globalminusone.data.policy.TabletAdaptiveUiPolicy
import com.example.globalminusone.data.policy.WORKSPACE_EXPANDED_CONTENT_MAX_WIDTH_DP
import com.example.globalminusone.data.policy.WORKSPACE_MEDIUM_CONTENT_MAX_WIDTH_DP
import com.example.globalminusone.data.policy.WorkspaceNavChromeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabletAdaptiveLayoutAndInputPolicyTest {

    @Test
    fun workspaceAdaptiveLayoutSelectsBottomBarOnCompactAndRailOnLargeScreens() {
        val phone390 = TabletAdaptiveUiPolicy.resolveWorkspaceAdaptiveLayout(390f)
        assertEquals(WorkspaceNavChromeMode.BOTTOM_BAR, phone390.navMode)
        assertNull(phone390.contentMaxWidthDp)

        val phone599 = TabletAdaptiveUiPolicy.resolveWorkspaceAdaptiveLayout(599f)
        assertEquals(WorkspaceNavChromeMode.BOTTOM_BAR, phone599.navMode)

        val medium600 = TabletAdaptiveUiPolicy.resolveWorkspaceAdaptiveLayout(600f)
        assertEquals(WorkspaceNavChromeMode.NAVIGATION_RAIL, medium600.navMode)
        assertEquals(WORKSPACE_MEDIUM_CONTENT_MAX_WIDTH_DP, medium600.contentMaxWidthDp)
        assertTrue(medium600.railWidthDp > 0)

        val medium839 = TabletAdaptiveUiPolicy.resolveWorkspaceAdaptiveLayout(839f)
        assertEquals(WorkspaceNavChromeMode.NAVIGATION_RAIL, medium839.navMode)
        assertEquals(WORKSPACE_MEDIUM_CONTENT_MAX_WIDTH_DP, medium839.contentMaxWidthDp)

        val expanded840 = TabletAdaptiveUiPolicy.resolveWorkspaceAdaptiveLayout(840f)
        assertEquals(WorkspaceNavChromeMode.NAVIGATION_RAIL, expanded840.navMode)
        assertEquals(WORKSPACE_EXPANDED_CONTENT_MAX_WIDTH_DP, expanded840.contentMaxWidthDp)

        val expanded1280 = TabletAdaptiveUiPolicy.resolveWorkspaceAdaptiveLayout(1280f)
        assertEquals(WorkspaceNavChromeMode.NAVIGATION_RAIL, expanded1280.navMode)
        assertEquals(WORKSPACE_EXPANDED_CONTENT_MAX_WIDTH_DP, expanded1280.contentMaxWidthDp)

        assertEquals(WorkspaceNavChromeMode.BOTTOM_BAR, TabletAdaptiveUiPolicy.resolveWorkspaceAdaptiveLayout(Float.NaN).navMode)
        assertEquals(WorkspaceNavChromeMode.BOTTOM_BAR, TabletAdaptiveUiPolicy.resolveWorkspaceAdaptiveLayout(0f).navMode)
    }

    @Test
    fun modalAndSelectionColumnPoliciesPreserveCompactAndExpandOnTablet() {
        assertEquals(COMPACT_INSPECTOR_MAX_WIDTH_DP, TabletAdaptiveUiPolicy.resolveInspectorSheetMaxWidthDp(412f))
        assertEquals(LARGE_SCREEN_MODAL_MAX_WIDTH_DP, TabletAdaptiveUiPolicy.resolveInspectorSheetMaxWidthDp(720f))
        assertEquals(LARGE_SCREEN_MODAL_MAX_WIDTH_DP, TabletAdaptiveUiPolicy.resolveInspectorSheetMaxWidthDp(1100f))

        assertNull(TabletAdaptiveUiPolicy.resolveModalSheetMaxWidthDp(412f))
        assertEquals(LARGE_SCREEN_MODAL_MAX_WIDTH_DP, TabletAdaptiveUiPolicy.resolveModalSheetMaxWidthDp(680f))
        assertEquals(LARGE_SCREEN_MODAL_MAX_WIDTH_DP, TabletAdaptiveUiPolicy.resolveModalSheetMaxWidthDp(1024f))

        assertEquals(1, TabletAdaptiveUiPolicy.resolveSelectionGridColumns(412f))
        assertEquals(2, TabletAdaptiveUiPolicy.resolveSelectionGridColumns(700f))
        assertEquals(3, TabletAdaptiveUiPolicy.resolveSelectionGridColumns(1000f))
        assertEquals(1, TabletAdaptiveUiPolicy.resolveSelectionGridColumns(Float.NaN))

        assertEquals(48, TabletAdaptiveUiPolicy.resolveAppDrawerMinCellWidthDp(400f))
        assertEquals(64, TabletAdaptiveUiPolicy.resolveAppDrawerMinCellWidthDp(700f))
        assertEquals(72, TabletAdaptiveUiPolicy.resolveAppDrawerMinCellWidthDp(1000f))
    }

    @Test
    fun floatingWindowPolicyAdaptsPhoneDefaultsOnTabletWithoutAlteringCompactOrCustomWidth() {
        assertEquals(FLOATING_WINDOW_COMPACT_MIN_WIDTH_DP, TabletAdaptiveUiPolicy.resolveFloatingWindowMinWidthDp(412f))
        assertEquals(FLOATING_WINDOW_LARGE_MIN_WIDTH_DP, TabletAdaptiveUiPolicy.resolveFloatingWindowMinWidthDp(720f))
        assertEquals(FLOATING_WINDOW_LARGE_MIN_WIDTH_DP, TabletAdaptiveUiPolicy.resolveFloatingWindowMinWidthDp(1280f))

        val compact = TabletAdaptiveUiPolicy.resolveFloatingWindowInitialGeometry(
            availableWidthDp = 412f,
            availableHeightDp = 915f,
            rawWidthFraction = 0.9f,
            rawHeightFraction = 0.68f,
            rawXFraction = 0.05f,
            rawYFraction = 0.14f
        )
        assertEquals(0.9f, compact.widthFraction, 0.001f)
        assertEquals(0.68f, compact.heightFraction, 0.001f)
        assertEquals(0.05f, compact.xFraction, 0.001f)
        assertEquals(0.14f, compact.yFraction, 0.001f)

        val medium = TabletAdaptiveUiPolicy.resolveFloatingWindowInitialGeometry(
            availableWidthDp = 768f,
            availableHeightDp = 1024f,
            rawWidthFraction = 0.9f,
            rawHeightFraction = 0.9f,
            rawXFraction = 0.05f,
            rawYFraction = 0.10f
        )
        assertEquals(0.68f, medium.widthFraction, 0.001f)
        assertEquals(0.72f, medium.heightFraction, 0.001f)
        assertEquals(0.16f, medium.xFraction, 0.001f)

        val expanded = TabletAdaptiveUiPolicy.resolveFloatingWindowInitialGeometry(
            availableWidthDp = 1280f,
            availableHeightDp = 800f,
            rawWidthFraction = 0.9f,
            rawHeightFraction = 0.68f,
            rawXFraction = 0.05f,
            rawYFraction = 0.14f
        )
        assertEquals(0.56f, expanded.widthFraction, 0.001f)
        assertEquals(0.68f, expanded.heightFraction, 0.001f)
        assertEquals(0.22f, expanded.xFraction, 0.001f)

        val customNarrow = TabletAdaptiveUiPolicy.resolveFloatingWindowInitialGeometry(
            availableWidthDp = 1280f,
            availableHeightDp = 800f,
            rawWidthFraction = 0.45f,
            rawHeightFraction = 0.50f,
            rawXFraction = 0.50f,
            rawYFraction = 0.20f
        )
        assertEquals(0.45f, customNarrow.widthFraction, 0.001f)
        assertEquals(0.50f, customNarrow.heightFraction, 0.001f)
        assertEquals(0.50f, customNarrow.xFraction, 0.001f)

        val sanitized = TabletAdaptiveUiPolicy.resolveFloatingWindowInitialGeometry(
            availableWidthDp = 1280f,
            availableHeightDp = 800f,
            rawWidthFraction = Float.NaN,
            rawHeightFraction = Float.POSITIVE_INFINITY,
            rawXFraction = Float.NaN,
            rawYFraction = Float.NEGATIVE_INFINITY
        )
        assertTrue(sanitized.widthFraction.isFinite() && sanitized.heightFraction.isFinite())
        assertTrue(sanitized.xFraction >= 0f && sanitized.xFraction + sanitized.widthFraction <= 1.0001f)
        assertTrue(sanitized.yFraction >= 0f && sanitized.yFraction + sanitized.heightFraction <= 1.0001f)
    }

    @Test
    fun escapeKeyAndMouseWheelPoliciesHandleDismissAndUnconsumedScrolling() {
        assertTrue(TabletAdaptiveUiPolicy.isDismissKeyCode(ANDROID_KEYCODE_BACK))
        assertTrue(TabletAdaptiveUiPolicy.isDismissKeyCode(ANDROID_KEYCODE_ESCAPE))
        assertFalse(TabletAdaptiveUiPolicy.isDismissKeyCode(66))

        assertTrue(TabletAdaptiveUiPolicy.shouldDismissOnEscapeKeyUp(ANDROID_KEYCODE_ESCAPE, isKeyUp = true, isCanceled = false))
        assertFalse(TabletAdaptiveUiPolicy.shouldDismissOnEscapeKeyUp(ANDROID_KEYCODE_ESCAPE, isKeyUp = false, isCanceled = false))
        assertFalse(TabletAdaptiveUiPolicy.shouldDismissOnEscapeKeyUp(ANDROID_KEYCODE_ESCAPE, isKeyUp = true, isCanceled = true))
        assertFalse(TabletAdaptiveUiPolicy.shouldDismissOnEscapeKeyUp(ANDROID_KEYCODE_BACK, isKeyUp = true, isCanceled = false))

        assertEquals(1, TabletAdaptiveUiPolicy.resolveWheelPageStep(scrollDeltaX = 1.0f, scrollDeltaY = 0f, consumed = false))
        assertEquals(-1, TabletAdaptiveUiPolicy.resolveWheelPageStep(scrollDeltaX = -1.0f, scrollDeltaY = 0f, consumed = false))
        assertEquals(1, TabletAdaptiveUiPolicy.resolveWheelPageStep(scrollDeltaX = 0f, scrollDeltaY = 1.0f, consumed = false))
        assertEquals(-1, TabletAdaptiveUiPolicy.resolveWheelPageStep(scrollDeltaX = 0f, scrollDeltaY = -0.8f, consumed = false))
        assertEquals(0, TabletAdaptiveUiPolicy.resolveWheelPageStep(scrollDeltaX = 1.0f, scrollDeltaY = 0f, consumed = true))
        assertEquals(0, TabletAdaptiveUiPolicy.resolveWheelPageStep(scrollDeltaX = 0.1f, scrollDeltaY = -0.1f, consumed = false))
        assertEquals(0, TabletAdaptiveUiPolicy.resolveWheelPageStep(scrollDeltaX = Float.NaN, scrollDeltaY = 1f, consumed = false))

        assertTrue(TabletAdaptiveUiPolicy.shouldConsumeEscapeKeyDown(ANDROID_KEYCODE_ESCAPE, isKeyDown = true, blocked = false))
        assertFalse(TabletAdaptiveUiPolicy.shouldConsumeEscapeKeyDown(ANDROID_KEYCODE_ESCAPE, isKeyDown = true, blocked = true))
        assertFalse(TabletAdaptiveUiPolicy.shouldConsumeEscapeKeyDown(ANDROID_KEYCODE_BACK, isKeyDown = true, blocked = false))

        assertEquals(1, TabletAdaptiveUiPolicy.resolvePagerPointerStep(isScroll = false, isPress = true, isTertiaryPressed = true, allConsumed = false, scrollDeltaX = 0f, scrollDeltaY = 0f))
        assertEquals(0, TabletAdaptiveUiPolicy.resolvePagerPointerStep(isScroll = false, isPress = true, isTertiaryPressed = true, allConsumed = true, scrollDeltaX = 0f, scrollDeltaY = 0f))
        assertEquals(-1, TabletAdaptiveUiPolicy.resolvePagerPointerStep(isScroll = true, isPress = false, isTertiaryPressed = false, allConsumed = false, scrollDeltaX = 0f, scrollDeltaY = -1f))
    }
}
