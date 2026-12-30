package com.example.globalminusone.ui.panel

import android.content.SharedPreferences
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.ai.AiModelPoolConfig
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.storage.AppPrefs
import com.example.globalminusone.data.storage.UiAppearanceStore
import com.example.globalminusone.data.style.DarkOverlayChromeTokens
import com.example.globalminusone.data.style.GmoAccentPreset
import com.example.globalminusone.data.style.LightOverlayChromeTokens
import com.example.globalminusone.data.style.resolveOverlayChromeTokens
import com.example.globalminusone.runStartupTaskSafely
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.testsupport.FakeTestContext
import com.example.globalminusone.theme.resolveColorSchemeCacheKey
import com.example.globalminusone.theme.resolveGmoColors
import com.example.globalminusone.theme.wcagContrastRatio
import com.example.globalminusone.ui.panel.cards.BrightnessCommitSyncController
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import com.example.globalminusone.ui.panel.cards.SLIM_SYSTEM_SLIDER_THUMB_SIZE_DP
import com.example.globalminusone.ui.panel.cards.SLIM_SYSTEM_SLIDER_TRACK_HEIGHT_DP
import com.example.globalminusone.ui.panel.cards.resolveBrightnessPostCommitValues
import com.example.globalminusone.ui.panel.cards.resolveCardShellRimSpec
import com.example.globalminusone.ui.panel.cards.resolveHorizontalSliderPercent
import com.example.globalminusone.ui.panel.cards.resolveVerticalSliderOverlayForeground
import com.example.globalminusone.ui.panel.cards.resolveVerticalSliderPercent
import com.example.globalminusone.ui.panel.cards.resolveVerticalSliderPercentWithInset
import com.example.globalminusone.ui.panel.cards.resolveVerticalSliderUseSplitLayout
import com.example.globalminusone.ui.panel.container.FOLDER_HEADER_MIN_TITLE_WIDTH_DP
import com.example.globalminusone.ui.panel.container.FolderToolbarSecondaryMode
import com.example.globalminusone.ui.panel.container.resolveFolderHeaderLayoutSpec
import com.example.globalminusone.ui.panel.container.resolveFolderToolbarSecondaryMode
import com.example.globalminusone.ui.panel.container.resolveFolderToolbarVisibleLayerCount
import com.example.globalminusone.ui.panel.editor.SubPanelLibraryBackAction
import com.example.globalminusone.ui.panel.editor.SubPanelTemplateSelectionGate
import com.example.globalminusone.ui.panel.editor.resolveSubPanelLibraryBackAction
import com.example.globalminusone.ui.panel.shell.resolveBrowserWindowPalette
import com.example.globalminusone.ui.panel.shell.resolveEditStudioVisibleBarCount
import com.example.globalminusone.ui.panel.shell.resolveInspectorRowPeekChromeMetrics
import com.example.globalminusone.ui.settings.shouldShowBottomBarSearchButton
import com.example.globalminusone.ui.shared.AiProfileDraft
import com.example.globalminusone.ui.shared.GMO_DRAG_PEEK_DIM_ALPHA
import com.example.globalminusone.ui.shared.GMO_SLIDER_MIN_TOUCH_TARGET_DP
import com.example.globalminusone.ui.shared.GmoDragPeekState
import com.example.globalminusone.ui.shared.GmoSliderGestureDecision
import com.example.globalminusone.ui.shared.enablePoolProfileAction
import com.example.globalminusone.ui.shared.evaluateSliderDragDecision
import com.example.globalminusone.ui.shared.fractionForSliderValue
import com.example.globalminusone.ui.shared.nudgeSliderValue
import com.example.globalminusone.ui.shared.resolveSliderDragFraction
import com.example.globalminusone.ui.shared.resolveSliderNudgeAccessibility
import com.example.globalminusone.ui.shared.saveDraftProfileAction
import com.example.globalminusone.ui.shared.shouldCommitSliderTap
import com.example.globalminusone.ui.shared.shouldInvokeSliderFinished
import com.example.globalminusone.ui.shared.stepSliderValue
import com.example.globalminusone.ui.shared.valueForSliderFraction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class StepUi6c1VisualAndInteractionOverhaulTest {

    @After
    fun tearDown() {
        UiAppearanceStore.resetForTest(GmoAccentPreset.DEFAULT)
        AiModelPoolStore.resetForTest()
    }

    @Test
    fun designTokens_singleSourceDarkAndLightMatchSpecAndPassContrast() {
        // Warm matte dark & soft fog light surface steps (zero pure #000000 or cold #0E1015)
        assertEquals(0xFF18181BL, DarkOverlayChromeTokens.sheetBgArgb)
        assertEquals(0xFF26262AL, DarkOverlayChromeTokens.surfaceCardArgb)
        assertEquals(0xFF1D1D20L, DarkOverlayChromeTokens.surfaceWellArgb)
        assertEquals(0xFFEAEAEFL, DarkOverlayChromeTokens.textPrimaryArgb)
        assertEquals(0x00000000L, DarkOverlayChromeTokens.cardBorderArgb)

        assertEquals(0xFFF2F3F6L, LightOverlayChromeTokens.sheetBgArgb)
        assertEquals(0xFFFFFFFFL, LightOverlayChromeTokens.surfaceCardArgb)
        assertEquals(0xFFECEEF2L, LightOverlayChromeTokens.surfaceWellArgb)
        assertEquals(0xFF1D2026L, LightOverlayChromeTokens.textPrimaryArgb)
        assertEquals(0x0A0F172AL, LightOverlayChromeTokens.cardBorderArgb)

        for (isDark in listOf(true, false)) {
            for (preset in GmoAccentPreset.entries) {
                val raw = resolveOverlayChromeTokens(isDark = isDark, accentPreset = preset)
                val gmo = resolveGmoColors(isDark = isDark, accentPreset = preset)
                val overlay = gmo.toPanelOverlayTokens()

                assertEquals(Color(raw.sheetBgArgb), gmo.sheetBg)
                assertEquals(Color(raw.surfaceCardArgb), gmo.surfaceCard)
                assertEquals(Color(raw.accent.accentArgb), gmo.accent)
                assertEquals(gmo.accent, overlay.accent)
                assertEquals(gmo.sheetBg, overlay.sheetBg)
                assertEquals(gmo.surfaceCard, overlay.surfaceCard)

                assertTrue(
                    "Primary text must pass WCAG AA on sheetBg (dark=$isDark, preset=$preset)",
                    wcagContrastRatio(gmo.textPrimary, gmo.sheetBg) >= 4.5f
                )
                assertTrue(
                    "Primary text must pass WCAG AA on surfaceCard (dark=$isDark, preset=$preset)",
                    wcagContrastRatio(gmo.textPrimary, gmo.surfaceCard) >= 4.5f
                )
                assertTrue(
                    "Secondary text must pass WCAG AA on surfaceCard (dark=$isDark, preset=$preset)",
                    wcagContrastRatio(gmo.textSecondary, gmo.surfaceCard) >= 4.5f
                )
            }
        }

        // CardColorPalette defaults follow canonical soft-light + Mist Blue (no legacy #2196F3).
        val defaultCardPalette = CardColorPalette()
        assertEquals(Color(0xFF1D2026), defaultCardPalette.textPrimary)
        assertEquals(Color(0xFF4E82D6), defaultCardPalette.accent)
        assertEquals(Color(0xFFECEEF2), defaultCardPalette.iconBackground)
        assertEquals(Color(0xFFD5DAE3), defaultCardPalette.trackColor)
    }

    @Test
    fun reactiveAccentPreset_updatesStoreFlowOverlayTokensAndBrowserPalette() {
        val dir = Files.createTempDirectory("gmo-ui6c1-accent-").toFile()
        try {
            val basePalette = calculatePanelPalette(ThemeConfig(isDarkMode = true))
            val prefs = ControllableSharedPreferences(
                initial = mapOf(UiAppearanceStore.KEY_ACCENT_PRESET to GmoAccentPreset.SAGE.storageKey)
            )
            val ctx = FakeTestContext(dir, prefsFactory = { prefs })

            // 1. Real ensureLoaded reads persisted SharedPreferences & registers listener.
            assertFalse(UiAppearanceStore.loaded.value)
            assertEquals(GmoAccentPreset.SAGE, UiAppearanceStore.ensureLoaded(ctx))
            assertTrue(UiAppearanceStore.loaded.value)
            assertEquals(GmoAccentPreset.SAGE, UiAppearanceStore.accentPreset.value)
            assertEquals(
                Color(0xFF5EAFA0),
                resolveGmoColors(isDark = true, accentPreset = UiAppearanceStore.accentPreset.value).toPanelOverlayTokens().accent
            )
            assertEquals(
                Color(0xFF3F9687),
                resolveGmoColors(isDark = false, accentPreset = UiAppearanceStore.accentPreset.value).toPanelOverlayTokens().accent
            )
            assertEquals(
                Color(0xFF5EAFA0),
                resolveBrowserWindowPalette(basePalette, darkBrowser = true, accentPreset = UiAppearanceStore.accentPreset.value).accent
            )

            // 2. Real setAccentPreset commits to SharedPreferences and updates StateFlow.
            assertTrue(UiAppearanceStore.setAccentPreset(ctx, GmoAccentPreset.AMBER))
            assertEquals(GmoAccentPreset.AMBER.storageKey, prefs.getString(UiAppearanceStore.KEY_ACCENT_PRESET, null))
            assertEquals(GmoAccentPreset.AMBER, UiAppearanceStore.accentPreset.value)
            assertEquals(
                Color(0xFFD9A05B),
                resolveGmoColors(isDark = true, accentPreset = UiAppearanceStore.accentPreset.value).toPanelOverlayTokens().accent
            )
            assertEquals(
                Color(0xFFC7893D),
                resolveGmoColors(isDark = false, accentPreset = UiAppearanceStore.accentPreset.value).toPanelOverlayTokens().accent
            )

            // 3. External SharedPreferences write (e.g. companion backup restore) notifies listener & updates Flow.
            assertTrue(prefs.edit().putString(UiAppearanceStore.KEY_ACCENT_PRESET, GmoAccentPreset.MIST_BLUE.storageKey).commit())
            assertEquals(GmoAccentPreset.MIST_BLUE, UiAppearanceStore.accentPreset.value)
            assertEquals(
                Color(0xFF6E9BE0),
                resolveGmoColors(isDark = true, accentPreset = UiAppearanceStore.accentPreset.value).toPanelOverlayTokens().accent
            )

            // 4. Failed disk commit must return false and keep previous accent preset untouched.
            prefs.failNextCommits = 1
            assertFalse(UiAppearanceStore.setAccentPreset(ctx, GmoAccentPreset.AMBER))
            assertEquals(GmoAccentPreset.MIST_BLUE, UiAppearanceStore.accentPreset.value)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun uiAppearanceStore_preloadAsyncCoalescesConcurrentAwaitersAndSignalsLoaded() = runBlocking {
        val dir = Files.createTempDirectory("gmo-ui6c1-preload-").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val openCount = AtomicInteger(0)
            val enteredGetString = CountDownLatch(1)
            val releaseGetString = CountDownLatch(1)
            val prefs = ControllableSharedPreferences(
                initial = mapOf(UiAppearanceStore.KEY_ACCENT_PRESET to GmoAccentPreset.AMBER.storageKey),
                onReadString = { key ->
                    if (key == UiAppearanceStore.KEY_ACCENT_PRESET) {
                        enteredGetString.countDown()
                        releaseGetString.await(2, TimeUnit.SECONDS)
                    }
                }
            )
            val ctx = FakeTestContext(dir, prefsFactory = { name ->
                if (name == AppPrefs.UI_APPEARANCE.name) openCount.incrementAndGet()
                prefs
            })

            val d1 = UiAppearanceStore.preloadAsync(ctx, scope)
            assertTrue("preloadAsync must start reading on IO", enteredGetString.await(2, TimeUnit.SECONDS))
            val d2 = UiAppearanceStore.preloadAsync(ctx, scope)
            assertSame("Repeated preloadAsync must coalesce onto active Deferred", d1, d2)

            val themeAwaiter = async(Dispatchers.Default) { UiAppearanceStore.awaitLoaded(ctx) }
            releaseGetString.countDown()

            assertEquals(GmoAccentPreset.AMBER, d1.await())
            assertEquals(GmoAccentPreset.AMBER, themeAwaiter.await())
            assertTrue(UiAppearanceStore.loaded.value)
            assertEquals(GmoAccentPreset.AMBER, UiAppearanceStore.accentPreset.value)
            assertEquals("Concurrent preload/await must open SharedPreferences only once", 1, openCount.get())
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test
    fun cardShellRimSpec_eliminatesDarkHardBordersAndKeepsSubtleLightRim() {
        val darkOpaque = resolveCardShellRimSpec(contentDrawsSurface = false, bgAlpha = 1f, isDarkSurface = true)
        assertFalse(darkOpaque.showBorder)
        assertEquals(0f, darkOpaque.borderWidthDp, 0.0001f)
        assertEquals(0f, darkOpaque.shadowElevationDp, 0.0001f)

        val lightOpaque = resolveCardShellRimSpec(contentDrawsSurface = false, bgAlpha = 1f, isDarkSurface = false)
        assertTrue(lightOpaque.showBorder)
        assertEquals(0.5f, lightOpaque.borderWidthDp, 0.0001f)
        assertEquals(LightOverlayChromeTokens.cardBorderArgb, lightOpaque.borderColorArgb)
        assertEquals(1f, lightOpaque.shadowElevationDp, 0.0001f)

        val transparentLight = resolveCardShellRimSpec(contentDrawsSurface = false, bgAlpha = 0.04f, isDarkSurface = false)
        assertFalse(transparentLight.showBorder)
        assertEquals(0f, transparentLight.shadowElevationDp, 0.0001f)

        val contentDraws = resolveCardShellRimSpec(contentDrawsSurface = true, bgAlpha = 1f, isDarkSurface = false)
        assertFalse(contentDraws.showBorder)

        val nanAlpha = resolveCardShellRimSpec(contentDrawsSurface = false, bgAlpha = Float.NaN, isDarkSurface = false)
        assertFalse(nanAlpha.showBorder)
    }

    @Test
    fun systemSliderDesign_usesSlimTrackSplitLayoutAndContrastSafeForeground() {
        assertEquals(4, SLIM_SYSTEM_SLIDER_TRACK_HEIGHT_DP)
        assertEquals(16, SLIM_SYSTEM_SLIDER_THUMB_SIZE_DP)

        assertTrue(resolveVerticalSliderUseSplitLayout(120f))
        assertTrue(resolveVerticalSliderUseSplitLayout(96f))
        assertFalse(resolveVerticalSliderUseSplitLayout(80f))
        assertFalse(resolveVerticalSliderUseSplitLayout(Float.NaN))

        // On bright accents (Amber / yellow), overlay ink must never fall back to unreadable white.
        val brightAmber = Color(0xFFD9A05B)
        val idleText = Color(0xFFEAEAEF)
        val coveredFg = resolveVerticalSliderOverlayForeground(
            fraction = 0.92f,
            threshold = 0.86f,
            accentColor = brightAmber,
            idleColor = idleText
        )
        assertTrue(
            "Foreground over bright amber accent must maintain WCAG AA contrast",
            wcagContrastRatio(coveredFg, brightAmber) >= 4.5f
        )
        assertEquals(
            idleText,
            resolveVerticalSliderOverlayForeground(0.40f, 0.86f, brightAmber, idleText)
        )

        // Vertical inset percentage maps cleanly at top/mid/bottom and handles NaN safely.
        assertEquals(100f, resolveVerticalSliderPercentWithInset(16f, trackHeightPx = 232, thumbRadiusPx = 16f), 0.01f)
        assertEquals(50f, resolveVerticalSliderPercentWithInset(116f, trackHeightPx = 232, thumbRadiusPx = 16f), 0.01f)
        assertEquals(0f, resolveVerticalSliderPercentWithInset(216f, trackHeightPx = 232, thumbRadiusPx = 16f), 0.01f)
        assertEquals(33f, resolveVerticalSliderPercentWithInset(Float.NaN, trackHeightPx = 232, thumbRadiusPx = 16f, fallback = 33f), 0.01f)
    }

    @Test
    fun dragPeekStateMachine_handlesBeginSwitchCancelAndAnimatedDimProvider() {
        val state = GmoDragPeekState()
        var animatedDim = 1f
        state.bindAnimatedDimAlpha { animatedDim }

        assertFalse(state.isPeeking)
        assertEquals(1f, state.currentAlphaFor("alpha"), 0.0001f)
        assertEquals(1f, state.currentAlphaFor(null), 0.0001f)

        state.beginDrag("  ")
        assertFalse(state.isPeeking)

        state.beginDrag("alpha")
        animatedDim = GMO_DRAG_PEEK_DIM_ALPHA
        assertTrue(state.isPeeking)
        assertEquals(1f, state.currentAlphaFor("alpha"), 0.0001f)
        assertEquals(GMO_DRAG_PEEK_DIM_ALPHA, state.currentAlphaFor("blur"), 0.0001f)
        assertEquals(GMO_DRAG_PEEK_DIM_ALPHA, state.currentAlphaFor(null), 0.0001f)

        val rowPeekChrome = resolveInspectorRowPeekChromeMetrics(
            manualPeek = false,
            legacyAutoPeeking = false,
            rowDragPeeking = state.isPeeking
        )
        assertEquals(0f, rowPeekChrome.scrimAlpha, 0.0001f)
        assertEquals(1f, rowPeekChrome.sheetContainerAlpha, 0.0001f)
        assertEquals(GMO_DRAG_PEEK_DIM_ALPHA, rowPeekChrome.sheetBackgroundAlpha, 0.0001f)
        assertEquals(GMO_DRAG_PEEK_DIM_ALPHA, rowPeekChrome.chromeAlpha, 0.0001f)

        // Switching sliders keeps only the new slider opaque.
        state.beginDrag("blur")
        assertEquals("blur", state.activeSliderId)
        assertEquals(GMO_DRAG_PEEK_DIM_ALPHA, state.currentAlphaFor("alpha"), 0.0001f)
        assertEquals(1f, state.currentAlphaFor("blur"), 0.0001f)

        // Ending stale slider does not cancel current drag; clear() restores cleanly.
        state.endDrag("alpha")
        assertTrue(state.isPeeking)
        state.clear()
        animatedDim = 1f
        assertFalse(state.isPeeking)
        assertNull(state.activeSliderId)
        assertEquals(1f, state.currentAlphaFor("blur"), 0.0001f)
    }

    @Test
    fun sliderAccessibilityTouchTargetNudgeAndGestureBounds() {
        assertTrue("Slider touch target must be >= 36dp", GMO_SLIDER_MIN_TOUCH_TARGET_DP >= 36)

        val dec = resolveSliderNudgeAccessibility("遮罩不透明度", isIncrement = false, enabled = true)
        val inc = resolveSliderNudgeAccessibility("遮罩不透明度", isIncrement = true, enabled = false)
        val blank = resolveSliderNudgeAccessibility("   ", isIncrement = true, enabled = true)
        assertEquals("减小遮罩不透明度", dec.contentDescription)
        assertEquals(Role.Button, dec.role)
        assertTrue(dec.enabled)
        assertEquals("增大遮罩不透明度", inc.contentDescription)
        assertFalse(inc.enabled)
        assertEquals("增大数值", blank.contentDescription)

        // Nudge boundaries & NaN guards.
        assertEquals(0f, nudgeSliderValue(0f, -1f, 0f..100f, step = 1f), 0.0001f)
        assertEquals(100f, nudgeSliderValue(100f, 1f, 0f..100f, step = 1f), 0.0001f)
        assertEquals(55f, nudgeSliderValue(50f, 5f, 0f..100f, step = 5f), 0.0001f)
        assertEquals(30f, nudgeSliderValue(Float.NaN, 0f, 30f..100f, step = 1f), 0.0001f)
        assertEquals(0f, fractionForSliderValue(Float.NaN, 0f..100f), 0.0001f)
        assertEquals(50f, valueForSliderFraction(0.5f, 0f..100f, step = 1f), 0.0001f)
        assertEquals(10f, stepSliderValue(10f, 10f..10f, step = 1f), 0.0001f)

        // Gesture arbitration: vertical yields, horizontal drags, cancelled tap never commits.
        assertEquals(GmoSliderGestureDecision.YIELD_TO_VERTICAL_SCROLL, evaluateSliderDragDecision(6f, 24f, 12f))
        assertEquals(GmoSliderGestureDecision.START_HORIZONTAL_DRAG, evaluateSliderDragDecision(24f, 4f, 12f))
        assertEquals(GmoSliderGestureDecision.UNDECIDED, evaluateSliderDragDecision(4f, 4f, 12f))
        assertTrue(shouldCommitSliderTap(startedDrag = false, yieldedToScroll = false, pointerCancelled = false, maxTravelPx = 4f, touchSlop = 12f))
        assertFalse(shouldCommitSliderTap(startedDrag = false, yieldedToScroll = false, pointerCancelled = true, maxTravelPx = 2f, touchSlop = 12f))
        assertFalse(shouldInvokeSliderFinished(dispatchedValue = true, pointerCancelled = true))
        assertTrue(shouldInvokeSliderFinished(dispatchedValue = true, pointerCancelled = false))
    }

    @Test
    fun toolbarConsolidationDuplicateSearchAndFolderEditSetterIdentity() {
        // Edit studio never exceeds 2 bars.
        assertEquals(1, resolveEditStudioVisibleBarCount(collapsed = false, spatialMode = true, hasSelectedCard = true, hasGridBar = true))
        assertEquals(1, resolveEditStudioVisibleBarCount(collapsed = true, spatialMode = false, hasSelectedCard = true, hasGridBar = true))
        assertEquals(2, resolveEditStudioVisibleBarCount(collapsed = false, spatialMode = false, hasSelectedCard = true, hasGridBar = true))
        assertEquals(2, resolveEditStudioVisibleBarCount(collapsed = false, spatialMode = false, hasSelectedCard = false, hasGridBar = true))
        assertEquals(1, resolveEditStudioVisibleBarCount(collapsed = false, spatialMode = false, hasSelectedCard = false, hasGridBar = false))

        // Folder toolbar: 1 layer in browse/locked, strictly 2 layers max in edit mode (mutually exclusive).
        assertEquals(FolderToolbarSecondaryMode.NONE, resolveFolderToolbarSecondaryMode(editing = false, locked = false, hasSelectedChild = true))
        assertEquals(1, resolveFolderToolbarVisibleLayerCount(editing = false, locked = false, hasSelectedChild = true))
        assertEquals(FolderToolbarSecondaryMode.NONE, resolveFolderToolbarSecondaryMode(editing = true, locked = true, hasSelectedChild = true))
        assertEquals(1, resolveFolderToolbarVisibleLayerCount(editing = true, locked = true, hasSelectedChild = false))
        assertEquals(FolderToolbarSecondaryMode.EDIT_QUICK, resolveFolderToolbarSecondaryMode(editing = true, locked = false, hasSelectedChild = false))
        assertEquals(2, resolveFolderToolbarVisibleLayerCount(editing = true, locked = false, hasSelectedChild = false))
        assertEquals(FolderToolbarSecondaryMode.SELECTED_CHILD, resolveFolderToolbarSecondaryMode(editing = true, locked = false, hasSelectedChild = true))
        assertEquals(2, resolveFolderToolbarVisibleLayerCount(editing = true, locked = false, hasSelectedChild = true))

        // Single search entry: bottom bar hides search button when top header already owns search.
        assertFalse(shouldShowBottomBarSearchButton(topHeaderHasSearch = true))
        assertTrue(shouldShowBottomBarSearchButton(topHeaderHasSearch = false))

        // FolderReturnState unregisterFolderEditSetter checks setter instance identity (Step UI-6b-2-fix2 P2-A).
        val returnState = FolderReturnState()
        val oldEvents = mutableListOf<Boolean>()
        val newEvents = mutableListOf<Boolean>()
        val oldSetter: (Boolean) -> Unit = { oldEvents += it }
        val newSetter: (Boolean) -> Unit = { newEvents += it }

        returnState.registerFolderEditSetter("folder-a", oldSetter)
        returnState.registerFolderEditSetter("folder-a", newSetter)
        // Stale dispose must not clobber the newly registered setter.
        returnState.unregisterFolderEditSetter("folder-a", oldSetter)
        assertTrue(returnState.setFolderEditing("folder-a", false))
        assertTrue(oldEvents.isEmpty())
        assertEquals(listOf(false), newEvents)

        // Matching instance unregisters cleanly.
        returnState.unregisterFolderEditSetter("folder-a", newSetter)
        assertFalse(returnState.setFolderEditing("folder-a", true))

        // clear() must also wipe all registered folderEditSetters.
        returnState.registerFolderEditSetter("folder-b", oldSetter)
        returnState.markPending("folder-b", restoreEditing = true)
        returnState.clear()
        assertFalse(returnState.setFolderEditing("folder-b", true))
        assertNull(returnState.pendingFolderId)
        assertTrue(oldEvents.isEmpty())
    }

    @Test
    fun sliderDragFraction_preservesLastValidFractionOnNanOrNonFiniteFrame() {
        val mid = resolveSliderDragFraction(xPx = 116f, widthPx = 232f, thumbRadiusPx = 16f, fallbackFraction = null)
        assertNotNull(mid)
        assertEquals(0.5f, mid!!, 0.001f)

        // Single-frame Float.NaN / Infinity must preserve previous valid fraction instead of jumping to 0.
        assertEquals(0.5f, resolveSliderDragFraction(Float.NaN, 232f, 16f, fallbackFraction = mid)!!, 0.001f)
        assertEquals(0.5f, resolveSliderDragFraction(Float.POSITIVE_INFINITY, 232f, 16f, fallbackFraction = mid)!!, 0.001f)
        assertEquals(0.5f, resolveSliderDragFraction(116f, Float.NaN, 16f, fallbackFraction = mid)!!, 0.001f)
        assertEquals(0.5f, resolveSliderDragFraction(116f, 0f, 16f, fallbackFraction = mid)!!, 0.001f)

        // Without any prior valid fraction, corrupt frames return null instead of jumping to valueRange.start.
        assertNull(resolveSliderDragFraction(Float.NaN, 232f, 16f, fallbackFraction = null))
        assertEquals(50f, valueForSliderFraction(Float.NaN, 0f..100f, step = 1f, fallbackFraction = 0.5f), 0.001f)
    }

    @Test
    fun brightnessCommitSyncController_blocksStaleBounceDuringInFlightCommit() {
        val sync = BrightnessCommitSyncController()
        assertTrue(sync.shouldSyncExternal)

        // During drag, external updates are suppressed.
        sync.beginDrag()
        assertTrue(sync.adjusting)
        assertFalse(sync.committing)
        assertFalse(sync.shouldSyncExternal)

        // Finishing drag enters committing state so stale actual.percent cannot bounce the thumb back.
        val gen1 = sync.finishDrag()
        assertNotNull(gen1)
        assertFalse(sync.adjusting)
        assertTrue(sync.committing)
        assertFalse(sync.shouldSyncExternal)

        // A new drag supersedes gen1; gen1 completion must be ignored.
        sync.beginDrag()
        val gen2 = sync.finishDrag()
        assertNotNull(gen2)
        assertNotEquals(gen1, gen2)
        assertFalse(sync.completeCommit(gen1!!))
        assertTrue(sync.committing)
        assertFalse(sync.shouldSyncExternal)

        // Completing the current generation unlocks external sync cleanly.
        assertTrue(sync.completeCommit(gen2!!))
        assertFalse(sync.committing)
        assertTrue(sync.shouldSyncExternal)

        // External reset clears both adjusting and committing and invalidates in-flight commits.
        sync.beginDrag()
        val gen3 = sync.finishDrag()!!
        assertEquals(gen3, sync.activeCommitGeneration)
        sync.resetExternal()
        assertFalse(sync.adjusting)
        assertFalse(sync.committing)
        assertNull(sync.activeCommitGeneration)
        assertTrue(sync.shouldSyncExternal)
        assertFalse(sync.completeCommit(gen3))

        // Dropped commit callback self-heals on timeout and rejects stale late callbacks.
        sync.beginDrag()
        val gen4 = sync.finishDrag()!!
        assertEquals(gen4, sync.activeCommitGeneration)
        assertFalse("Stale generation timeout must not unlock active commit", sync.timeoutCommit(gen4 - 1))
        assertTrue(sync.committing)
        assertTrue(sync.timeoutCommit(gen4))
        assertFalse(sync.committing)
        assertNull(sync.activeCommitGeneration)
        assertTrue(sync.shouldSyncExternal)
        assertFalse("Late callback after timeout must be rejected", sync.completeCommit(gen4))

        // Post-commit write-back preserves confirmed brightness on ok == true even if external Flow is stale.
        val confirmed = resolveBrightnessPostCommitValues(committedPercent = 82, succeeded = true, externalPercent = 30)
        assertEquals(82f, confirmed.sliderValue, 0.001f)
        assertEquals(82, confirmed.lastAppliedPercent)

        val failedRestore = resolveBrightnessPostCommitValues(committedPercent = 82, succeeded = false, externalPercent = 30)
        assertEquals(30f, failedRestore.sliderValue, 0.001f)
        assertEquals(30, failedRestore.lastAppliedPercent)

        val failedNullExternal = resolveBrightnessPostCommitValues(committedPercent = 82, succeeded = false, externalPercent = null)
        assertEquals(0f, failedNullExternal.sliderValue, 0.001f)
        assertEquals(-1, failedNullExternal.lastAppliedPercent)
    }

    @Test
    fun systemSliderPercentResolvers_preserveFallbackWhenTrackSizeNotYetLaidOut() {
        assertEquals(63f, resolveHorizontalSliderPercent(x = 50f, trackWidthPx = 0, thumbRadiusPx = 16f, fallback = 63f), 0.001f)
        assertEquals(63f, resolveHorizontalSliderPercent(x = 0f, trackWidthPx = -10, thumbRadiusPx = 16f, fallback = 63f), 0.001f)
        assertEquals(47f, resolveVerticalSliderPercent(y = 10f, trackHeightPx = 0, fallback = 47f), 0.001f)
        assertEquals(47f, resolveVerticalSliderPercent(y = 10f, trackHeightPx = -8, fallback = 47f), 0.001f)
        assertEquals(58f, resolveVerticalSliderPercentWithInset(y = 10f, trackHeightPx = 0, thumbRadiusPx = 16f, fallback = 58f), 0.001f)
        assertEquals(58f, resolveVerticalSliderPercentWithInset(y = 10f, trackHeightPx = -1, thumbRadiusPx = 16f, fallback = 58f), 0.001f)
    }

    @Test
    fun aiModelPoolActions_propagateSelectActiveModelCommitFailureWithoutFalseSuccess() = runBlocking {
        val dir = Files.createTempDirectory("gmo-ui6c1-pool-fail-").toFile()
        try {
            val prefs = ControllableSharedPreferences()
            val ctx = FakeTestContext(dir, prefsFactory = { prefs })
            val p1 = AiProviderProfile("p-1", "Alpha", "http://127.0.0.1:11434/v1", listOf("m-1"), "m-1")
            val p2 = AiProviderProfile("p-2", "Beta", "http://127.0.0.1:11434/v1", listOf("m-2"), "m-2")
            assertTrue(
                AiModelPoolStore.saveConfig(
                    ctx,
                    AiModelPoolConfig(
                        profiles = listOf(p1, p2),
                        activeAgentProfileId = "p-1",
                        activeAgentModel = "m-1"
                    )
                )
            )

            // 1. enablePoolProfileAction reports failure when selectActiveModel commit fails.
            prefs.failNextCommits = 1
            val failEnableMsg = enablePoolProfileAction(ctx, p2, AiUsageSlot.AGENT)
            assertTrue("Expected failure message, got: $failEnableMsg", failEnableMsg.contains("失败"))
            assertFalse(failEnableMsg.contains("已切换"))
            assertEquals("p-1", AiModelPoolStore.config.value.activeAgentProfileId)

            val okEnableMsg = enablePoolProfileAction(ctx, p2, AiUsageSlot.AGENT)
            assertTrue(okEnableMsg.contains("已切换当前"))
            assertEquals("p-2", AiModelPoolStore.config.value.activeAgentProfileId)

            // 2. saveDraftProfileAction reports partial failure if upsertProfile succeeds (1st commit)
            //    but selectActiveModel fails (2nd commit).
            prefs.succeedBeforeFail = 1
            prefs.failNextCommits = 1
            val notified = mutableListOf<String>()
            val (savedDraft, saveMsg) = saveDraftProfileAction(
                context = ctx,
                draft = AiProfileDraft(
                    editingId = "p-1",
                    name = "Alpha Updated",
                    baseUrl = "http://127.0.0.1:11434/v1",
                    modelsText = "m-1, m-1b",
                    selectedModel = "m-1b",
                    supportsVision = false
                ),
                targetSlot = AiUsageSlot.AGENT,
                onNotify = { notified += it }
            )
            assertNotNull("Profile itself was persisted so savedDraft must be returned", savedDraft)
            assertTrue("Must surface selectActiveModel failure, got: $saveMsg", saveMsg.contains("失败"))
            assertFalse("Must not falsely claim active switch succeeded: $saveMsg", saveMsg.contains("已保存并设为当前"))
            assertEquals(listOf(saveMsg), notified)
            assertEquals("p-2", AiModelPoolStore.config.value.activeAgentProfileId)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun folderHeaderLayoutSpec_preservesTitleSpaceAndTouchTargetsAtUltraCompactWidths() {
        val widths = listOf(84f, 92f, 110f, 123f, 124f, 156f, 176f, 216f, 300f)
        for (w in widths) {
            for (editing in listOf(false, true)) {
                for (locked in listOf(false, true)) {
                    val spec = resolveFolderHeaderLayoutSpec(contentWidthDp = w, editing = editing, locked = locked)
                    val remainingTitle = w - spec.estimatedTrailingWidthDp
                    assertTrue(
                        "Title slot squeezed below ${FOLDER_HEADER_MIN_TITLE_WIDTH_DP}dp at width=$w editing=$editing locked=$locked (remaining=$remainingTitle)",
                        remainingTitle >= FOLDER_HEADER_MIN_TITLE_WIDTH_DP
                    )
                }
            }
        }

        // Ultra-compact edit mode (<124dp) folds Done & Close so title keeps readable width while ⋮ menu stays accessible.
        val ultraEdit = resolveFolderHeaderLayoutSpec(contentWidthDp = 110f, editing = true, locked = false)
        assertFalse(ultraEdit.showDoneChip)
        assertTrue(ultraEdit.showMenuButton)
        assertFalse(ultraEdit.showCloseButton)
        assertEquals(40f, ultraEdit.estimatedTrailingWidthDp, 0.01f)

        // Wide edit mode keeps Done (with label) + Menu + Close.
        val wideEdit = resolveFolderHeaderLayoutSpec(contentWidthDp = 240f, editing = true, locked = false)
        assertTrue(wideEdit.showDoneChip)
        assertTrue(wideEdit.showDoneLabel)
        assertTrue(wideEdit.showMenuButton)
        assertTrue(wideEdit.showCloseButton)
    }

    @Test
    fun themeCacheKey_tracksDynamicColorVersionAndIgnoresRedundantPresetWhenDynamic() {
        val dynamicBase = resolveColorSchemeCacheKey(
            darkTheme = true,
            useDynamicNow = true,
            effectiveAccent = GmoAccentPreset.MIST_BLUE,
            dynamicColorVersion = 1,
            dynamicSeedSignature = 0x11223344L
        )
        // Dynamic mode: changing ONLY effectiveAccent keeps identical cache key with null preset.
        val dynamicOtherPreset = resolveColorSchemeCacheKey(
            darkTheme = true,
            useDynamicNow = true,
            effectiveAccent = GmoAccentPreset.AMBER,
            dynamicColorVersion = 1,
            dynamicSeedSignature = 0x11223344L
        )
        assertEquals(dynamicBase, dynamicOtherPreset)
        assertNull(dynamicBase.accentPreset)

        // Dynamic mode: changing ONLY dynamicColorVersion busts cache.
        val dynamicAfterWallpaperVersion = resolveColorSchemeCacheKey(
            darkTheme = true,
            useDynamicNow = true,
            effectiveAccent = GmoAccentPreset.MIST_BLUE,
            dynamicColorVersion = 2,
            dynamicSeedSignature = 0x11223344L
        )
        assertNotEquals(dynamicBase, dynamicAfterWallpaperVersion)

        // Dynamic mode: changing ONLY dynamicSeedSignature busts cache.
        val dynamicAfterSeedChange = resolveColorSchemeCacheKey(
            darkTheme = true,
            useDynamicNow = true,
            effectiveAccent = GmoAccentPreset.MIST_BLUE,
            dynamicColorVersion = 1,
            dynamicSeedSignature = 0x55667788L
        )
        assertNotEquals(dynamicBase, dynamicAfterSeedChange)

        // Static mode: changing ONLY effectiveAccent (identical darkTheme/version/seed) MUST bust cache.
        val staticBlue = resolveColorSchemeCacheKey(
            darkTheme = true,
            useDynamicNow = false,
            effectiveAccent = GmoAccentPreset.MIST_BLUE,
            dynamicColorVersion = 1,
            dynamicSeedSignature = 0x11223344L
        )
        val staticAmberSameEnv = resolveColorSchemeCacheKey(
            darkTheme = true,
            useDynamicNow = false,
            effectiveAccent = GmoAccentPreset.AMBER,
            dynamicColorVersion = 1,
            dynamicSeedSignature = 0x11223344L
        )
        assertNotEquals(staticBlue, staticAmberSameEnv)
        assertEquals(GmoAccentPreset.MIST_BLUE, staticBlue.accentPreset)
        assertEquals(GmoAccentPreset.AMBER, staticAmberSameEnv.accentPreset)

        // Static mode: changing ONLY dynamic version/seed MUST NOT bust cache.
        val staticBlueDifferentDynamicEnv = resolveColorSchemeCacheKey(
            darkTheme = true,
            useDynamicNow = false,
            effectiveAccent = GmoAccentPreset.MIST_BLUE,
            dynamicColorVersion = 9,
            dynamicSeedSignature = 0x99887766L
        )
        assertEquals(staticBlue, staticBlueDifferentDynamicEnv)
        assertEquals(0, staticBlue.dynamicColorVersion)
        assertEquals(0L, staticBlue.dynamicSeedSignature)

        // Dark polarity toggle: changing ONLY darkTheme MUST bust cache in both modes.
        val staticLight = resolveColorSchemeCacheKey(
            darkTheme = false,
            useDynamicNow = false,
            effectiveAccent = GmoAccentPreset.MIST_BLUE,
            dynamicColorVersion = 1,
            dynamicSeedSignature = 0x11223344L
        )
        assertNotEquals(staticBlue, staticLight)
    }

    @Test
    fun floatingWindowCollapseTracker_peekDoesNotMutateAcrossAbandonedCompositions() {
        val tracker = FloatingWindowCollapseGenerationTracker(initialVisible = false, initialOpenGeneration = 1)
        // Simulate 3 abandoned/cancelled compositions seeing visible = true before commit.
        assertEquals(1, tracker.peekResetEpoch(visible = true, openGeneration = 1))
        assertEquals(1, tracker.peekResetEpoch(visible = true, openGeneration = 1))
        assertEquals(1, tracker.peekResetEpoch(visible = true, openGeneration = 1))
        assertFalse(tracker.lastVisible)
        assertEquals(0, tracker.effectiveResetEpoch)

        // Once SideEffect commits advance(), epoch locks to 1 and subsequent peeks stay 1.
        assertEquals(1, tracker.advance(visible = true, openGeneration = 1))
        assertTrue(tracker.lastVisible)
        assertEquals(1, tracker.effectiveResetEpoch)
        assertEquals(1, tracker.peekResetEpoch(visible = true, openGeneration = 1))
    }

    @Test
    fun subPanelLibraryModal_layeredBackAndDoubleTapSelectionGate() {
        // Layered back closes inner rename/delete dialogs before dismissing the modal.
        assertEquals(
            SubPanelLibraryBackAction.DISMISS_RENAME_DIALOG,
            resolveSubPanelLibraryBackAction(hasRenameDialog = true, hasDeleteDialog = false)
        )
        assertEquals(
            SubPanelLibraryBackAction.DISMISS_DELETE_DIALOG,
            resolveSubPanelLibraryBackAction(hasRenameDialog = false, hasDeleteDialog = true)
        )
        assertEquals(
            SubPanelLibraryBackAction.DISMISS_MODAL,
            resolveSubPanelLibraryBackAction(hasRenameDialog = false, hasDeleteDialog = false)
        )

        // Selection gate blocks nested/double taps, unlocks on failure for retry, and stays locked after success.
        val gate = SubPanelTemplateSelectionGate()
        assertFalse(gate.isLocked)
        assertTrue(gate.tryAcquire())
        assertTrue(gate.isLocked)
        assertFalse(gate.tryAcquire())

        gate.complete(succeeded = false)
        assertFalse(gate.isLocked)

        assertTrue(gate.tryAcquire())
        gate.complete(succeeded = true)
        assertTrue(gate.isLocked)
        assertFalse(gate.tryAcquire())

        // Exception thrown inside runGuarded must unlock the gate for retry instead of wedging permanently.
        val exceptionGate = SubPanelTemplateSelectionGate()
        try {
            exceptionGate.runGuarded { throw IllegalStateException("template insert failed") }
            fail("Expected IllegalStateException to propagate")
        } catch (expected: IllegalStateException) {
            assertEquals("template insert failed", expected.message)
        }
        assertFalse(exceptionGate.isLocked)
        assertTrue(exceptionGate.runGuarded { true })
        assertTrue(exceptionGate.isLocked)
    }

    @Test
    fun startupTaskGuard_logsExceptionsAndNeverSwallowsJvmErrors() {
        val logged = mutableListOf<String>()

        // 1. Success path executes block, returns true, and emits zero logs.
        var executed = false
        val succeeded = runStartupTaskSafely("ok_task", logFailure = { name, ex -> logged += "$name:${ex.message}" }) {
            executed = true
        }
        assertTrue(succeeded)
        assertTrue(executed)
        assertTrue(logged.isEmpty())

        // 2. Recoverable Exception is caught, logged, and returns false.
        val ok = runStartupTaskSafely("failing_io", logFailure = { name, ex -> logged += "$name:${ex.message}" }) {
            throw IllegalStateException("disk busy")
        }
        assertFalse(ok)
        assertEquals(listOf("failing_io:disk busy"), logged)

        // 3. CancellationException must propagate without being logged or swallowed.
        try {
            runStartupTaskSafely("cancelled_task", logFailure = { _, _ -> logged += "should_not_log_cancel" }) {
                throw CancellationException("startup scope cancelled")
            }
            fail("CancellationException must propagate instead of being swallowed")
        } catch (expected: CancellationException) {
            assertEquals("startup scope cancelled", expected.message)
        }
        assertEquals(listOf("failing_io:disk busy"), logged)

        // 4. JVM Error must propagate without being logged or swallowed.
        try {
            runStartupTaskSafely("fatal_error", logFailure = { _, _ -> logged += "should_not_log" }) {
                throw AssertionError("fatal jvm error")
            }
            fail("JVM Error must propagate instead of being swallowed")
        } catch (expected: AssertionError) {
            assertEquals("fatal jvm error", expected.message)
        }
        assertEquals(listOf("failing_io:disk busy"), logged)
    }
}

private class ControllableSharedPreferences(
    initial: Map<String, Any?> = emptyMap(),
    private val onReadString: ((String?) -> Unit)? = null
) : SharedPreferences {
    private val lock = Any()
    private val values = initial.toMutableMap()
    private val listeners = CopyOnWriteArraySet<SharedPreferences.OnSharedPreferenceChangeListener>()

    @Volatile
    var succeedBeforeFail: Int = 0

    @Volatile
    var failNextCommits: Int = 0

    override fun getAll(): MutableMap<String, *> = synchronized(lock) { values.toMutableMap() }

    override fun getString(key: String?, defValue: String?): String? {
        onReadString?.invoke(key)
        return synchronized(lock) { if (key == null) defValue else values[key] as? String ?: defValue }
    }

    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = synchronized(lock) {
        if (key == null) return defValues
        @Suppress("UNCHECKED_CAST")
        (values[key] as? Set<String>)?.toMutableSet() ?: defValues
    }

    override fun getInt(key: String?, defValue: Int): Int = synchronized(lock) {
        if (key == null) defValue else values[key] as? Int ?: defValue
    }

    override fun getLong(key: String?, defValue: Long): Long = synchronized(lock) {
        if (key == null) defValue else values[key] as? Long ?: defValue
    }

    override fun getFloat(key: String?, defValue: Float): Float = synchronized(lock) {
        if (key == null) defValue else values[key] as? Float ?: defValue
    }

    override fun getBoolean(key: String?, defValue: Boolean): Boolean = synchronized(lock) {
        if (key == null) defValue else values[key] as? Boolean ?: defValue
    }

    override fun contains(key: String?): Boolean = synchronized(lock) {
        key != null && values.containsKey(key)
    }

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
        if (listener != null) listeners.add(listener)
    }

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
        if (listener != null) listeners.remove(listener)
    }

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val changes = LinkedHashMap<String, Any?>()
        private var clearRequested = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor = put(key, value)
        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor =
            put(key, values?.toSet())
        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = put(key, value)
        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = put(key, value)
        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = put(key, value)
        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = put(key, value)
        override fun remove(key: String?): SharedPreferences.Editor = put(key, null)
        override fun clear(): SharedPreferences.Editor = apply {
            clearRequested = true
            changes.clear()
        }

        override fun commit(): Boolean {
            val changedKeys = synchronized(lock) {
                if (succeedBeforeFail > 0) {
                    succeedBeforeFail--
                } else if (failNextCommits > 0) {
                    failNextCommits--
                    return false
                }
                if (clearRequested) values.clear()
                val keys = mutableListOf<String>()
                changes.forEach { (k, v) ->
                    if (v == null) values.remove(k) else values[k] = v
                    keys += k
                }
                keys
            }
            changedKeys.forEach { key ->
                listeners.forEach { it.onSharedPreferenceChanged(this@ControllableSharedPreferences, key) }
            }
            return true
        }

        override fun apply() {
            commit()
        }

        private fun put(key: String?, value: Any?): SharedPreferences.Editor = apply {
            changes[requireNotNull(key)] = value
        }
    }
}
