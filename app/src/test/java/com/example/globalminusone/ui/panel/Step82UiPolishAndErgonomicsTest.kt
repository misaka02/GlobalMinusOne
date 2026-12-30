package com.example.globalminusone.ui.panel

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.TweenSpec
import com.example.globalminusone.core.color.contrastForegroundArgb
import com.example.globalminusone.core.color.isDarkSurfaceRgb
import com.example.globalminusone.core.color.wcagContrastRatio
import com.example.globalminusone.data.DOCK_CORNER_RADIUS_DP_MAX
import com.example.globalminusone.data.ModuleAnimationConfig
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.policy.resolveDockVisualStyle
import com.example.globalminusone.data.resolvedModalMenuMs
import com.example.globalminusone.data.style.ThemeStyleResolver
import com.example.globalminusone.ui.motion.MotionTokens
import com.example.globalminusone.ui.motion.isSettingsTransitionForward
import com.example.globalminusone.ui.shared.LongPressHintController
import com.example.globalminusone.ui.shared.MAX_HINT_DURATION_MS
import com.example.globalminusone.ui.shared.MIN_HINT_DURATION_MS
import com.example.globalminusone.ui.shared.canBindLongPressHint
import com.example.globalminusone.ui.shared.normalizeHintText
import com.example.globalminusone.ui.shared.resolveClickableHintBehavior
import com.example.globalminusone.ui.shared.resolveCompactRowMinHeightDp
import com.example.globalminusone.ui.shared.resolveHintDisplayDurationMs
import com.example.globalminusone.ui.shared.resolvePanelDialogMaxHeightDp
import com.example.globalminusone.ui.shared.resolveSettingsRowMinHeightDp
import com.example.globalminusone.ui.shared.shouldBottomAlignDialog
import com.example.globalminusone.ui.shared.shouldUseScrollableDialogChrome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Step82UiPolishAndErgonomicsTest {

    @Test
    fun contrastForegroundArgb_picksHighContrastOnBothDarkAndBrightAccents() {
        val darkAccents = listOf(0xFF0A5E75L, 0xFF1D4ED8L, 0xFF000000L, 0xFFDC2626L)
        darkAccents.forEach { bg ->
            val fg = contrastForegroundArgb(bg)
            assertEquals("Dark accent should use white text", 0xFFFFFFFFL, fg)
            assertTrue("WCAG ratio on dark accent should be >= 4.5", wcagContrastRatio(fg, bg) >= 4.5f)
        }

        val brightAccents = listOf(0xFF38BDF8L, 0xFFFACC15L, 0xFF4ADE80L, 0xFFFFFFFFL)
        brightAccents.forEach { bg ->
            val fg = contrastForegroundArgb(bg)
            assertEquals("Bright accent should use dark charcoal text", 0xFF141619L, fg)
            assertTrue("WCAG ratio on bright accent should be >= 4.5", wcagContrastRatio(fg, bg) >= 4.5f)
        }

        // Dirty alpha bits must not corrupt luminance computation.
        assertEquals(0xFF141619L, contrastForegroundArgb(0x00FACC15L))
        assertEquals(0xFFFFFFFFL, contrastForegroundArgb(0x000A5E75L))

        val resolvedBright = ThemeStyleResolver.resolvePanelStyle(ThemeConfig(isDarkMode = true, accentColorHex = 0xFF38BDF8L))
        assertEquals(0xFF141619L, resolvedBright.onAccentArgb)
        val resolvedDark = ThemeStyleResolver.resolvePanelStyle(ThemeConfig(isDarkMode = false, accentColorHex = 0xFF0A5E75L))
        assertEquals(0xFFFFFFFFL, resolvedDark.onAccentArgb)
    }

    @Test
    fun dockVisualStyle_preventsTransparentPopupPolarityClashAndEnforcesExactThresholds() {
        // Dark panel with transparent dock + hidden white custom dock color must NOT produce white-on-white popup.
        val darkPanelTransDock = resolveDockVisualStyle(
            theme = ThemeConfig(isDarkMode = true, dockBgColorHex = 0xFFFFFFFFL, dockBgAlphaPercent = 0),
            fallbackSurfaceArgb = 0xFF181E27L,
            isDarkPanel = true,
            panelTextArgb = 0xFFFFFFFFL
        )
        assertTrue(darkPanelTransDock.isDarkDock)
        assertTrue(isDarkSurfaceRgb(darkPanelTransDock.popupSurfaceArgb))
        assertTrue(wcagContrastRatio(darkPanelTransDock.textPrimaryArgb, darkPanelTransDock.popupSurfaceArgb) >= 4.5f)
        assertTrue("Pill border stays visible at 0% dock alpha", (darkPanelTransDock.pillBorderArgb ushr 24) > 0L)

        // Light panel with transparent dock + hidden dark custom dock color must NOT produce dark-on-dark popup.
        val lightPanelTransDock = resolveDockVisualStyle(
            theme = ThemeConfig(isDarkMode = false, dockBgColorHex = 0xFF181E27L, dockBgAlphaPercent = 0),
            fallbackSurfaceArgb = 0xFFF6F7F5L,
            isDarkPanel = false,
            panelTextArgb = 0xFF141619L
        )
        assertFalse(lightPanelTransDock.isDarkDock)
        assertFalse(isDarkSurfaceRgb(lightPanelTransDock.popupSurfaceArgb))
        assertTrue(wcagContrastRatio(lightPanelTransDock.textPrimaryArgb, lightPanelTransDock.popupSurfaceArgb) >= 4.5f)
        assertTrue("Pill border stays visible at 0% dock alpha", (lightPanelTransDock.pillBorderArgb ushr 24) > 0L)

        // Exact T-1 / T boundary pairs: 11/12 (showBorder), 24/25 (polarity), 34/35 (shadowElevationDp).
        val a11 = resolveDockVisualStyle(ThemeConfig(dockBgAlphaPercent = 11), 0xFFF6F7F5L, false, 0xFF141619L)
        val a12 = resolveDockVisualStyle(ThemeConfig(dockBgAlphaPercent = 12), 0xFFF6F7F5L, false, 0xFF141619L)
        assertFalse(a11.showBorder)
        assertTrue(a12.showBorder)

        val a24 = resolveDockVisualStyle(ThemeConfig(dockBgColorHex = 0xFFFFFFFFL, dockBgAlphaPercent = 24), 0xFF181E27L, true, 0xFFFFFFFFL)
        val a25 = resolveDockVisualStyle(ThemeConfig(dockBgColorHex = 0xFFFFFFFFL, dockBgAlphaPercent = 25), 0xFF181E27L, true, 0xFFFFFFFFL)
        assertTrue(a24.isDarkDock)
        assertFalse(a25.isDarkDock)

        val a34 = resolveDockVisualStyle(ThemeConfig(dockBgAlphaPercent = 34), 0xFFF6F7F5L, false, 0xFF141619L)
        val a35 = resolveDockVisualStyle(ThemeConfig(dockBgAlphaPercent = 35), 0xFFF6F7F5L, false, 0xFF141619L)
        assertEquals(0, a34.shadowElevationDp)
        assertEquals(4, a35.shadowElevationDp)

        // Out-of-range upper and negative lower dirty values clamp safely.
        val clampedHigh = resolveDockVisualStyle(
            theme = ThemeConfig(dockBgAlphaPercent = 999, dockCornerRadiusDp = 999),
            fallbackSurfaceArgb = 0xFF181E27L,
            isDarkPanel = true,
            panelTextArgb = 0xFFFFFFFFL
        )
        assertEquals(DOCK_CORNER_RADIUS_DP_MAX, clampedHigh.cornerRadiusDp)
        assertEquals(0xFFL, clampedHigh.surfaceArgb ushr 24)

        val clampedLow = resolveDockVisualStyle(
            theme = ThemeConfig(dockBgAlphaPercent = -50, dockCornerRadiusDp = -12),
            fallbackSurfaceArgb = 0xFF181E27L,
            isDarkPanel = true,
            panelTextArgb = 0xFFFFFFFFL
        )
        assertEquals(0, clampedLow.cornerRadiusDp)
        assertEquals(0L, clampedLow.surfaceArgb ushr 24)
        assertFalse(clampedLow.showBorder)
        assertEquals(0, clampedLow.shadowElevationDp)
    }

    @Test
    fun motionTokensAndTabTransitions_respectZeroDurationAndDirectionalOrder() {
        // Workspace 4-tab directional order.
        assertTrue(isSettingsTransitionForward("OVERVIEW", "TRIGGER"))
        assertTrue(isSettingsTransitionForward("TRIGGER", "APPEARANCE"))
        assertTrue(isSettingsTransitionForward("APPEARANCE", "TOOLS"))
        assertTrue(isSettingsTransitionForward("OVERVIEW", "OVERVIEW"))
        assertFalse(isSettingsTransitionForward("TOOLS", "OVERVIEW"))
        assertFalse(isSettingsTransitionForward("APPEARANCE", "TRIGGER"))
        assertFalse(isSettingsTransitionForward("TRIGGER", "OVERVIEW"))

        // Legacy hierarchy compatibility.
        assertTrue(isSettingsTransitionForward("MAIN", "OPERATION"))
        assertTrue(isSettingsTransitionForward("OPERATION", "SB_SETTINGS"))
        assertFalse(isSettingsTransitionForward("SB_SETTINGS", "OPERATION"))
        assertFalse(isSettingsTransitionForward("OPERATION", "MAIN"))
        assertTrue(isSettingsTransitionForward("", ""))

        // Zero / negative animMs strictly snaps with zero transition.
        listOf(0, -1, Int.MIN_VALUE).forEach { zeroMs ->
            assertTrue(MotionTokens.quickFadeSpec(zeroMs) is SnapSpec<*>)
            assertEquals(EnterTransition.None, MotionTokens.expandFadeEnter(zeroMs))
            assertEquals(ExitTransition.None, MotionTokens.shrinkFadeExit(zeroMs))
        }

        // Positive animMs produces bounded TweenSpec and non-None transitions.
        val fast = MotionTokens.quickFadeSpec(60)
        assertTrue(fast is TweenSpec<*>)
        assertEquals(60, (fast as TweenSpec<*>).durationMillis)

        val capped = MotionTokens.quickFadeSpec(900)
        assertTrue(capped is TweenSpec<*>)
        assertEquals(140, (capped as TweenSpec<*>).durationMillis)

        assertNotEquals(EnterTransition.None, MotionTokens.expandFadeEnter(220))
        assertNotEquals(ExitTransition.None, MotionTokens.shrinkFadeExit(220))

        // Settings global 0ms & modal-menu 0ms overrides propagate end-to-end into zero transitions.
        val globalZeroMs = ThemeConfig(animationDurationMs = 0).resolvedModalMenuMs()
        assertEquals(0, globalZeroMs)
        assertEquals(EnterTransition.None, MotionTokens.expandFadeEnter(globalZeroMs))
        assertEquals(ExitTransition.None, MotionTokens.shrinkFadeExit(globalZeroMs))

        val modalOverrideZeroMs = ThemeConfig(
            animationDurationMs = 240,
            moduleAnimations = ModuleAnimationConfig(modalMenuDurationMs = 0)
        ).resolvedModalMenuMs()
        assertEquals(0, modalOverrideZeroMs)
        assertEquals(EnterTransition.None, MotionTokens.expandFadeEnter(modalOverrideZeroMs))
        assertEquals(ExitTransition.None, MotionTokens.shrinkFadeExit(modalOverrideZeroMs))

        val globalPositiveMs = ThemeConfig(animationDurationMs = 260).resolvedModalMenuMs()
        assertEquals(260, globalPositiveMs)
        assertNotEquals(EnterTransition.None, MotionTokens.expandFadeEnter(globalPositiveMs))
        assertNotEquals(ExitTransition.None, MotionTokens.shrinkFadeExit(globalPositiveMs))
    }

    @Test
    fun longPressHintPolicyAndController_handleDirtyInputsConflictsAndRapidSwitches() {
        assertNull(normalizeHintText(null))
        assertNull(normalizeHintText(""))
        assertNull(normalizeHintText("   \n\t\r  "))
        assertNull(normalizeHintText("有效说明", maxChars = 0))
        assertNull(normalizeHintText("有效说明", maxChars = -5))
        assertEquals("…", normalizeHintText("有效说明", maxChars = 1))
        assertEquals("短说明 换行", normalizeHintText("  短说明\n\t  换行  "))

        assertEquals("12345…", normalizeHintText("1234567890", maxChars = 6))
        assertEquals("12345…", normalizeHintText("12345 67890", maxChars = 7))

        assertEquals(0L, resolveHintDisplayDurationMs("   "))
        val shortDur = resolveHintDisplayDurationMs("短")
        val mediumDur = resolveHintDisplayDurationMs("这是一段中等长度的功能解释说明文案")
        val longDur = resolveHintDisplayDurationMs("这是一段非常非常长的功能解释说明文案用于测试最大显示时长钳制边界条件不会超过上限且确实触发上限钳制")
        assertEquals(MIN_HINT_DURATION_MS, shortDur)
        assertTrue("Medium hint should scale strictly between min and max", mediumDur > shortDur && mediumDur < MAX_HINT_DURATION_MS)
        assertEquals(MAX_HINT_DURATION_MS, longDur)
        assertTrue("Long hints must stay visible longer than short hints", longDur > shortDur)

        // Conflict guard must forbid binding hints over existing edit/drag/select long-press.
        assertFalse(canBindLongPressHint(hasExistingLongPress = true, hintText = "不会冲突"))
        assertFalse(canBindLongPressHint(hasExistingLongPress = false, hintText = "   "))
        assertFalse(canBindLongPressHint(hasExistingLongPress = false, hintText = null))
        assertTrue(canBindLongPressHint(hasExistingLongPress = false, hintText = "透视画布"))

        // Disabled/locked controls with explanatory hints stay silent & ripple-free on tap,
        // expose disabled accessibility semantics, and keep long-press explanations active.
        val lockedWithHint = resolveClickableHintBehavior(
            enabled = false,
            hasExistingLongPress = false,
            rawHint = "布局已锁定，请先在控制中心解锁"
        )
        assertTrue(lockedWithHint.bindLongPressHint)
        assertFalse(lockedWithHint.invokeClickOnTap)
        assertFalse(lockedWithHint.showTapIndication)
        assertTrue(lockedWithHint.markSemanticsDisabled)

        val enabledWithHint = resolveClickableHintBehavior(
            enabled = true,
            hasExistingLongPress = false,
            rawHint = "添加组件"
        )
        assertTrue(enabledWithHint.bindLongPressHint)
        assertTrue(enabledWithHint.invokeClickOnTap)
        assertTrue(enabledWithHint.showTapIndication)
        assertFalse(enabledWithHint.markSemanticsDisabled)

        val disabledBlankHint = resolveClickableHintBehavior(
            enabled = false,
            hasExistingLongPress = false,
            rawHint = "   "
        )
        assertFalse(disabledBlankHint.bindLongPressHint)
        assertFalse(disabledBlankHint.invokeClickOnTap)
        assertFalse(disabledBlankHint.showTapIndication)
        assertTrue(disabledBlankHint.markSemanticsDisabled)

        val conflictLongPress = resolveClickableHintBehavior(
            enabled = true,
            hasExistingLongPress = true,
            rawHint = "不应覆盖已有长按"
        )
        assertFalse(conflictLongPress.bindLongPressHint)
        assertTrue(conflictLongPress.invokeClickOnTap)
        assertTrue(conflictLongPress.showTapIndication)
        assertFalse(conflictLongPress.markSemanticsDisabled)

        // Rapid consecutive long-presses must not be clobbered by stale timer dismissal.
        val controller = LongPressHintController()
        val first = controller.show("第一条说明")
        assertNotNull(first)
        val second = controller.show("第二条说明")
        assertNotNull(second)
        assertTrue(second!!.nonce > first!!.nonce)
        assertEquals("第二条说明", controller.current?.text)

        assertFalse("Stale timer must not clear newer hint", controller.dismissIfCurrent(first.nonce))
        assertEquals("第二条说明", controller.current?.text)

        // Blank input while active must not flash/clear existing valid hint.
        assertNull(controller.show("   "))
        assertEquals("第二条说明", controller.current?.text)

        assertTrue(controller.dismissIfCurrent(second.nonce))
        assertNull(controller.current)
    }

    @Test
    fun oneHandedDialogAndCompactRowPolicies_handlePortraitTabletLandscapeAndDirtyMetrics() {
        // Compact portrait phones align bottom for thumb reach (exact 520f height boundary inclusive).
        assertTrue(shouldBottomAlignDialog(screenWidthDp = 390f, screenHeightDp = 844f))
        assertTrue(shouldBottomAlignDialog(screenWidthDp = 360f, screenHeightDp = 780f))
        assertTrue(shouldBottomAlignDialog(screenWidthDp = 390f, screenHeightDp = 520f))
        assertTrue(shouldBottomAlignDialog(screenWidthDp = 599f, screenHeightDp = 600f))

        // Tablets, landscape, short split-screen, and dirty values stay centered.
        assertFalse(shouldBottomAlignDialog(screenWidthDp = 600f, screenHeightDp = 960f))
        assertFalse(shouldBottomAlignDialog(screenWidthDp = 840f, screenHeightDp = 1200f))
        assertFalse(shouldBottomAlignDialog(screenWidthDp = 844f, screenHeightDp = 390f))
        assertFalse(shouldBottomAlignDialog(screenWidthDp = 390f, screenHeightDp = 519f))
        assertFalse(shouldBottomAlignDialog(screenWidthDp = 550f, screenHeightDp = 550f))
        assertFalse(shouldBottomAlignDialog(screenWidthDp = Float.NaN, screenHeightDp = 800f))
        assertFalse(shouldBottomAlignDialog(screenWidthDp = 390f, screenHeightDp = Float.POSITIVE_INFINITY))
        assertFalse(shouldBottomAlignDialog(screenWidthDp = 0f, screenHeightDp = 800f))
        assertFalse(shouldBottomAlignDialog(screenWidthDp = -390f, screenHeightDp = 800f))

        // Overlay dialog max height adapts to remaining viewport when IME opens and never collapses to 0dp.
        assertEquals(725.84f, resolvePanelDialogMaxHeightDp(availableHeightDp = 760f, screenHeightDp = 844f), 0.05f)
        assertEquals(320f, resolvePanelDialogMaxHeightDp(availableHeightDp = 320f, screenHeightDp = 844f), 0.01f)
        assertEquals(150f, resolvePanelDialogMaxHeightDp(availableHeightDp = 150f, screenHeightDp = 390f), 0.01f)
        assertEquals(120f, resolvePanelDialogMaxHeightDp(availableHeightDp = 0f, screenHeightDp = 844f), 0.01f)
        assertEquals(120f, resolvePanelDialogMaxHeightDp(availableHeightDp = -40f, screenHeightDp = 844f), 0.01f)
        assertEquals(120f, resolvePanelDialogMaxHeightDp(availableHeightDp = Float.NaN, screenHeightDp = 844f), 0.01f)
        assertEquals(86f, resolvePanelDialogMaxHeightDp(availableHeightDp = 0f, screenHeightDp = 100f), 0.01f)
        assertEquals(300f, resolvePanelDialogMaxHeightDp(availableHeightDp = 300f, screenHeightDp = Float.NaN), 0.01f)
        assertTrue(shouldUseScrollableDialogChrome(110f))
        assertTrue(shouldUseScrollableDialogChrome(179f))
        assertFalse(shouldUseScrollableDialogChrome(180f))
        assertFalse(shouldUseScrollableDialogChrome(320f))

        // Compact row heights scale safely with fontScale (including negative/sub-1f lower bounds) and stay bounded.
        val compactNormal = resolveCompactRowMinHeightDp(compact = true, fontScale = 1f)
        val regularNormal = resolveCompactRowMinHeightDp(compact = false, fontScale = 1f)
        assertEquals(40f, compactNormal, 0.01f)
        assertEquals(44f, regularNormal, 0.01f)
        assertEquals(40f, resolveCompactRowMinHeightDp(compact = true, fontScale = -1f), 0.01f)
        assertEquals(44f, resolveCompactRowMinHeightDp(compact = false, fontScale = 0.5f), 0.01f)
        assertTrue(resolveCompactRowMinHeightDp(compact = true, fontScale = 1.4f) > compactNormal)
        assertTrue(resolveCompactRowMinHeightDp(compact = false, fontScale = 5.0f) <= 68f)
        assertEquals(40f, resolveCompactRowMinHeightDp(compact = true, fontScale = Float.NaN), 0.01f)

        val prefNormal = resolveSettingsRowMinHeightDp(hasSwitch = false, fontScale = 1f)
        val switchNormal = resolveSettingsRowMinHeightDp(hasSwitch = true, fontScale = 1f)
        assertEquals(46f, prefNormal, 0.01f)
        assertEquals(48f, switchNormal, 0.01f)
        assertEquals(46f, resolveSettingsRowMinHeightDp(hasSwitch = false, fontScale = -2f), 0.01f)
        assertTrue(resolveSettingsRowMinHeightDp(hasSwitch = true, fontScale = 1.4f) > switchNormal)
        assertEquals(48f, resolveSettingsRowMinHeightDp(hasSwitch = true, fontScale = Float.POSITIVE_INFINITY), 0.01f)
    }
}
