package com.example.globalminusone.ui

import androidx.compose.ui.graphics.Color
import com.example.globalminusone.core.color.wcagContrastRatio
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.storage.AppPrefs
import com.example.globalminusone.data.storage.AppPrefsPolicy
import com.example.globalminusone.data.style.DarkOverlayChromeTokens
import com.example.globalminusone.data.style.GmoAccentPreset
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.data.style.LightOverlayChromeTokens
import com.example.globalminusone.data.style.OverlayChromeRadiiDp
import com.example.globalminusone.data.style.resolveGmoAccentTokens
import com.example.globalminusone.data.style.resolveOverlayChromeTokens
import com.example.globalminusone.system.agent.RuntimeHealthSnapshot
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.DuplicateFileGroup
import com.example.globalminusone.system.file.FileSearchResult
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.theme.gmoColorScheme
import com.example.globalminusone.theme.resolveGmoColors
import com.example.globalminusone.ui.panel.PanelOverlayRadii
import com.example.globalminusone.ui.panel.calculatePanelPalette
import com.example.globalminusone.ui.panel.agent.collectDiagnosticsSnapshot
import com.example.globalminusone.ui.panel.agent.formatDiagnosticsCompactSummary
import com.example.globalminusone.ui.panel.agent.formatDiagnosticsHealthDetailText
import com.example.globalminusone.ui.panel.customcard.previewCardColors
import com.example.globalminusone.ui.panel.customcard.previewWebTokens
import com.example.globalminusone.ui.panel.file.DUPLICATE_GROUP_EXPAND_STEP
import com.example.globalminusone.ui.panel.file.FileManagementAnalyzerState
import com.example.globalminusone.ui.panel.file.MAX_INITIAL_DUPLICATE_GROUP_ITEMS
import com.example.globalminusone.ui.panel.file.deduplicateAnalyzerEntries
import com.example.globalminusone.ui.panel.file.deduplicateAnalyzerLocations
import com.example.globalminusone.ui.panel.file.deduplicateDuplicateGroups
import com.example.globalminusone.ui.panel.file.sliceDuplicateGroupEntries
import com.example.globalminusone.ui.panel.toPanelOverlayTokens
import com.example.globalminusone.ui.panel.shell.resolveBrowserWindowPalette
import com.example.globalminusone.ui.shared.GMO_DRAG_PEEK_DIM_ALPHA
import com.example.globalminusone.ui.shared.GmoDragPeekState
import com.example.globalminusone.ui.shared.GmoSliderGestureDecision
import com.example.globalminusone.ui.shared.evaluateSliderDragDecision
import com.example.globalminusone.ui.shared.fractionForSliderValue
import com.example.globalminusone.ui.shared.nudgeSliderValue
import com.example.globalminusone.ui.shared.shouldCommitSliderTap
import com.example.globalminusone.ui.shared.shouldInvokeSliderFinished
import com.example.globalminusone.ui.shared.sliderReleaseTravelPx
import com.example.globalminusone.ui.shared.stepSliderValue
import com.example.globalminusone.ui.shared.valueForSliderFraction
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GmoDesignTokensContractTest {

    @Test
    fun darkAndLightSurfaceTokens_matchCanonicalDesignTokensJson() {
        val dark = DarkOverlayChromeTokens
        assertTrue(dark.isDark)
        assertEquals(GmoAccentPreset.MIST_BLUE, dark.accentPreset)
        assertEquals(0xFF18181BL, dark.sheetBgArgb)
        assertEquals(0xFF26262AL, dark.surfaceCardArgb)
        assertEquals(0xFF1D1D20L, dark.surfaceWellArgb)
        assertEquals(0xFF313136L, dark.surfaceControlArgb)
        assertEquals(0xFF3E3E44L, dark.surfaceTrackArgb)
        assertEquals(0xFF42424AL, dark.segActiveArgb)
        assertEquals(0xFF313136L, dark.ctaPrimaryBgArgb)
        assertEquals(0xFFF2F2F5L, dark.ctaPrimaryFgArgb)
        assertEquals(0xFFEAEAEFL, dark.textPrimaryArgb)
        assertEquals(0xFFA2A2ABL, dark.textSecondaryArgb)
        assertEquals(0xFF76767FL, dark.textMutedArgb)
        assertEquals(0x0FFFFFFFL, dark.hairlineArgb)
        assertEquals(0x00000000L, dark.cardBorderArgb)
        assertEquals(0xFFE06C65L, dark.destructiveArgb)
        assertEquals(0x24E06C65L, dark.destructiveSoftArgb)

        // Legacy compatibility aliases remain backed by the upgraded elevation hierarchy.
        assertEquals(dark.sheetBgArgb, dark.elevatedSurfaceArgb)
        assertEquals(dark.surfaceCardArgb, dark.cardBgArgb)
        assertEquals(dark.surfaceControlArgb, dark.chipBgArgb)
        assertEquals(dark.surfaceWellArgb, dark.inputBgArgb)
        assertEquals(dark.hairlineArgb, dark.borderArgb)
        assertEquals(dark.destructiveArgb, dark.dangerArgb)

        val light = LightOverlayChromeTokens
        assertFalse(light.isDark)
        assertEquals(GmoAccentPreset.MIST_BLUE, light.accentPreset)
        assertEquals(0xFFF2F3F6L, light.sheetBgArgb)
        assertEquals(0xFFFFFFFFL, light.surfaceCardArgb)
        assertEquals(0xFFECEEF2L, light.surfaceWellArgb)
        assertEquals(0xFFE4E7EDL, light.surfaceControlArgb)
        assertEquals(0xFFD5DAE3L, light.surfaceTrackArgb)
        assertEquals(0xFFFFFFFFL, light.segActiveArgb)
        assertEquals(0xFF23262EL, light.ctaPrimaryBgArgb)
        assertEquals(0xFFFFFFFFL, light.ctaPrimaryFgArgb)
        assertEquals(0xFF1D2026L, light.textPrimaryArgb)
        assertEquals(0xFF5F6675L, light.textSecondaryArgb)
        assertEquals(0xFF8A92A2L, light.textMutedArgb)
        assertEquals(0x120F172AL, light.hairlineArgb)
        assertEquals(0x0A0F172AL, light.cardBorderArgb)
        assertEquals(0xFFC84B44L, light.destructiveArgb)
        assertEquals(0x1AC84B44L, light.destructiveSoftArgb)
    }

    @Test
    fun allThreeAccentPresets_resolveExactTokensAndNormalizeStorageKeys() {
        val mistDark = resolveGmoAccentTokens(GmoAccentPreset.MIST_BLUE, isDark = true)
        assertEquals(0xFF6E9BE0L, mistDark.accentArgb)
        assertEquals(0x296E9BE0L, mistDark.softArgb)
        assertEquals(0x706E9BE0L, mistDark.ringArgb)
        assertEquals(0xFF97B9EAL, mistDark.textArgb)
        assertEquals(0xFFFFFFFFL, mistDark.fgArgb)

        val mistLight = resolveGmoAccentTokens(GmoAccentPreset.MIST_BLUE, isDark = false)
        assertEquals(0xFF4E82D6L, mistLight.accentArgb)
        assertEquals(0x1F4E82D6L, mistLight.softArgb)
        assertEquals(0x664E82D6L, mistLight.ringArgb)
        assertEquals(0xFF3B6CC0L, mistLight.textArgb)
        assertEquals(0xFFFFFFFFL, mistLight.fgArgb)

        val sageDark = resolveGmoAccentTokens(GmoAccentPreset.SAGE, isDark = true)
        assertEquals(0xFF5EAFA0L, sageDark.accentArgb)
        assertEquals(0xFF83C9BCL, sageDark.textArgb)
        assertEquals(0xFF0C1F1CL, sageDark.fgArgb)

        val sageLight = resolveGmoAccentTokens(GmoAccentPreset.SAGE, isDark = false)
        assertEquals(0xFF3F9687L, sageLight.accentArgb)
        assertEquals(0xFF2F7A6DL, sageLight.textArgb)

        val amberDark = resolveGmoAccentTokens(GmoAccentPreset.AMBER, isDark = true)
        assertEquals(0xFFD9A05BL, amberDark.accentArgb)
        assertEquals(0xFFE5BA82L, amberDark.textArgb)
        assertEquals(0xFF211507L, amberDark.fgArgb)

        val amberLight = resolveGmoAccentTokens(GmoAccentPreset.AMBER, isDark = false)
        assertEquals(0xFFC7893DL, amberLight.accentArgb)
        assertEquals(0xFFA66E29L, amberLight.textArgb)

        // Storage key normalization and safe fallback to Mist Blue
        assertEquals(GmoAccentPreset.MIST_BLUE, GmoAccentPreset.fromStorageKey("mistBlue"))
        assertEquals(GmoAccentPreset.MIST_BLUE, GmoAccentPreset.fromStorageKey(" MIST_BLUE "))
        assertEquals(GmoAccentPreset.SAGE, GmoAccentPreset.fromStorageKey("sage"))
        assertEquals(GmoAccentPreset.AMBER, GmoAccentPreset.fromStorageKey("AMBER"))
        assertEquals(GmoAccentPreset.MIST_BLUE, GmoAccentPreset.fromStorageKey(null))
        assertEquals(GmoAccentPreset.MIST_BLUE, GmoAccentPreset.fromStorageKey(""))
        assertEquals(GmoAccentPreset.MIST_BLUE, GmoAccentPreset.fromStorageKey("unknown_color"))
    }

    @Test
    fun metricsTypographyAndBridgeLayers_stayAlignedAcrossLayers() {
        assertEquals(26, GmoMetricsDp.SHEET_RADIUS)
        assertEquals(16, GmoMetricsDp.CARD_RADIUS)
        assertEquals(11, GmoMetricsDp.WELL_RADIUS)
        assertEquals(8, GmoMetricsDp.PILL_RADIUS)
        assertEquals(13, GmoMetricsDp.CTA_RADIUS)
        assertEquals(14, GmoMetricsDp.SHEET_HORIZONTAL_PADDING)
        assertEquals(12, GmoMetricsDp.SECTION_GAP)
        assertEquals(12, GmoMetricsDp.CARD_PADDING)
        assertEquals(4, GmoMetricsDp.SLIDER_TRACK_HEIGHT)
        assertEquals(16, GmoMetricsDp.SLIDER_THUMB_SIZE)
        assertEquals(38, GmoMetricsDp.SWITCH_WIDTH)
        assertEquals(22, GmoMetricsDp.SWITCH_HEIGHT)
        assertEquals(52, GmoMetricsDp.EDIT_DOCK_HEIGHT)

        assertEquals(26, OverlayChromeRadiiDp.SHEET)
        assertEquals(16, OverlayChromeRadiiDp.CARD)
        assertEquals(26f, PanelOverlayRadii.Sheet.value, 0.001f)
        assertEquals(16f, PanelOverlayRadii.Card.value, 0.001f)

        assertEquals("tnum", GmoTypography.numericValue.fontFeatureSettings)
        assertEquals("tnum", GmoTypography.numericValueCompact.fontFeatureSettings)

        // AppPrefs registration for accent preset is non-secret backup eligible.
        assertEquals(AppPrefsPolicy.BACKUP_NON_SECRET, AppPrefs.UI_APPEARANCE.policy)
        assertTrue(AppPrefs.UI_APPEARANCE.name in AppPrefs.backupCompanionSpecs)

        // Compose GmoColors and PanelOverlayTokens bridge Layer 1 1:1.
        for (isDark in listOf(true, false)) {
            for (preset in GmoAccentPreset.entries) {
                val raw = resolveOverlayChromeTokens(isDark = isDark, accentPreset = preset)
                val gmo = resolveGmoColors(isDark = isDark, accentPreset = preset)
                val overlay = gmo.toPanelOverlayTokens()
                assertEquals(Color(raw.sheetBgArgb), gmo.sheetBg)
                assertEquals(Color(raw.surfaceCardArgb), gmo.surfaceCard)
                assertEquals(Color(raw.accent.accentArgb), gmo.accent)
                assertEquals(gmo.sheetBg, overlay.sheetBg)
                assertEquals(gmo.surfaceCard, overlay.surfaceCard)
                assertEquals(gmo.surfaceWell, overlay.surfaceWell)
                assertEquals(gmo.ctaPrimaryBg, overlay.ctaPrimaryBg)
                assertEquals(gmo.accent, overlay.accent)
                assertEquals(gmo.destructiveSoft, overlay.destructiveSoft)
            }
        }
    }

    @Test
    fun surfaceContrastAndMaterial3ColorScheme_forbidDefaultPurpleAndPreserveReadability() {
        val m3DefaultPurpleLight = Color(0xFF6750A4)
        val m3DefaultPurpleDark = Color(0xFFD0BCFF)

        for (isDark in listOf(true, false)) {
            val raw = resolveOverlayChromeTokens(isDark = isDark)
            val opaqueSurfaces = listOf(
                raw.sheetBgArgb,
                raw.surfaceCardArgb,
                raw.surfaceWellArgb,
                raw.surfaceControlArgb
            )
            opaqueSurfaces.forEach { surface ->
                assertTrue(
                    "Primary text must exceed 10:1 on surface=${surface.toString(16)}",
                    wcagContrastRatio(raw.textPrimaryArgb, surface) >= 10.0f
                )
                assertTrue(
                    "Secondary text must exceed 4.5:1 on surface=${surface.toString(16)}",
                    wcagContrastRatio(raw.textSecondaryArgb, surface) >= 4.5f
                )
            }
            assertTrue(
                "Calm CTA text must exceed 10:1 on CTA background",
                wcagContrastRatio(raw.ctaPrimaryFgArgb, raw.ctaPrimaryBgArgb) >= 10.0f
            )

            for (preset in GmoAccentPreset.entries) {
                val scheme = gmoColorScheme(darkTheme = isDark, accentPreset = preset)
                val gmo = resolveGmoColors(isDark = isDark, accentPreset = preset)
                assertEquals(gmo.sheetBg, scheme.background)
                assertEquals(gmo.accent, scheme.primary)
                assertEquals(gmo.destructive, scheme.error)
                assertNotEquals(m3DefaultPurpleLight, scheme.primary)
                assertNotEquals(m3DefaultPurpleDark, scheme.primary)
            }
        }
    }

    @Test
    fun dragPeekState_isolatesActiveSliderAndRestoresCleanly() {
        val events = mutableListOf<String?>()
        val peek = GmoDragPeekState { events += it }

        assertFalse(peek.isPeeking)
        assertNull(peek.activeSliderId)
        assertEquals(1f, peek.alphaFor("width"), 0.0001f)
        assertEquals(1f, peek.alphaFor(null), 0.0001f)

        // Blank IDs are ignored.
        peek.beginDrag("   ")
        assertFalse(peek.isPeeking)

        // Dragging "width" keeps "width" crisp (1f) and dims everything else to 6%.
        peek.beginDrag("width")
        assertTrue(peek.isPeeking)
        assertEquals("width", peek.activeSliderId)
        assertEquals(1f, peek.alphaFor("width"), 0.0001f)
        assertEquals(GMO_DRAG_PEEK_DIM_ALPHA, peek.alphaFor("height"), 0.0001f)
        assertEquals(GMO_DRAG_PEEK_DIM_ALPHA, peek.alphaFor(null), 0.0001f)

        // Ending an unrelated slider ID does not prematurely clear the active drag.
        peek.endDrag("height")
        assertTrue(peek.isPeeking)
        assertEquals("width", peek.activeSliderId)

        // Ending the active slider restores 100% opacity everywhere.
        peek.endDrag("width")
        assertFalse(peek.isPeeking)
        assertNull(peek.activeSliderId)
        assertEquals(1f, peek.alphaFor("height"), 0.0001f)
        assertEquals(listOf("width", null), events)

        // Explicit clear() handles abrupt sheet dismissal.
        peek.beginDrag("alpha")
        peek.clear()
        assertFalse(peek.isPeeking)
        assertEquals(1f, peek.alphaFor(null), 0.0001f)
    }

    @Test
    fun slimSliderMath_clampsStepsAndGuardsInvalidInputs() {
        assertEquals(0.5f, fractionForSliderValue(50f, 0f..100f), 0.0001f)
        assertEquals(0f, fractionForSliderValue(-10f, 0f..100f), 0.0001f)
        assertEquals(1f, fractionForSliderValue(150f, 0f..100f), 0.0001f)
        assertEquals(0f, fractionForSliderValue(Float.NaN, 0f..100f), 0.0001f)
        assertEquals(0f, fractionForSliderValue(5f, 5f..5f), 0.0001f)

        assertEquals(25f, stepSliderValue(24.6f, 0f..100f, 5f), 0.0001f)
        assertEquals(100f, stepSliderValue(120f, 0f..100f, 5f), 0.0001f)
        assertEquals(0f, stepSliderValue(Float.NaN, 0f..100f, 5f), 0.0001f)

        assertEquals(30f, valueForSliderFraction(0.304f, 0f..100f, 5f), 0.0001f)
        assertEquals(0f, valueForSliderFraction(Float.NEGATIVE_INFINITY, 0f..100f, 5f), 0.0001f)

        assertEquals(55f, nudgeSliderValue(50f, 5f, 0f..100f, 5f), 0.0001f)
        assertEquals(0f, nudgeSliderValue(2f, -5f, 0f..100f, 1f), 0.0001f)
        assertEquals(100f, nudgeSliderValue(98f, 5f, 0f..100f, 1f), 0.0001f)
    }

    @Test
    fun browserWindowPalette_derivesFromOverlayChromeTokensAcrossAllAccentPresets() {
        val base = calculatePanelPalette(ThemeConfig(isDarkMode = false))
        val legacyColdColors = setOf(
            Color(0xFF8AB4F8),
            Color(0xFF246BCC),
            Color(0xFF181B22),
            Color(0xFF3E4756),
            Color(0xFFDDE2EA)
        )

        for (darkBrowser in listOf(true, false)) {
            for (preset in GmoAccentPreset.entries) {
                val expected = resolveOverlayChromeTokens(isDark = darkBrowser, accentPreset = preset)
                val resolved = resolveBrowserWindowPalette(base, darkBrowser = darkBrowser, accentPreset = preset)
                assertEquals(darkBrowser, resolved.isDark)
                assertEquals(Color(expected.sheetBgArgb), resolved.cardBackground)
                assertEquals(Color(expected.hairlineArgb), resolved.cardBorder)
                assertEquals(Color(expected.textPrimaryArgb), resolved.textPrimary)
                assertEquals(Color(expected.textSecondaryArgb), resolved.textSecondary)
                assertEquals(Color(expected.accent.accentArgb), resolved.accent)
                assertEquals(Color(expected.accent.fgArgb), resolved.onAccent)
                assertFalse(resolved.cardBackground in legacyColdColors)
                assertFalse(resolved.cardBorder in legacyColdColors)
                assertFalse(resolved.accent in legacyColdColors)
            }
        }
    }

    @Test
    fun customCardPreviewTokens_deriveWarmMatteAndSoftLightWithoutColdBlueResidue() {
        val darkAccent = Color(resolveGmoAccentTokens(GmoAccentPreset.SAGE, isDark = true).accentArgb)
        val lightAccent = Color(resolveGmoAccentTokens(GmoAccentPreset.AMBER, isDark = false).accentArgb)

        val darkCard = previewCardColors(isDark = true, accent = darkAccent)
        val darkTokens = resolveOverlayChromeTokens(isDark = true)
        assertEquals(Color(darkTokens.textPrimaryArgb), darkCard.textPrimary)
        assertEquals(Color(darkTokens.textSecondaryArgb), darkCard.textSecondary)
        assertEquals(Color(darkTokens.textMutedArgb), darkCard.textPlaceholder)
        assertEquals(Color(darkTokens.surfaceControlArgb), darkCard.iconBackground)
        assertEquals(Color(darkTokens.surfaceTrackArgb), darkCard.trackColor)
        assertEquals(darkAccent, darkCard.accent)

        val darkWeb = previewWebTokens(isDark = true, accent = darkAccent)
        assertTrue(darkWeb.isDark)
        assertEquals("#26262A", darkWeb.bgHex)
        assertEquals("#1D1D20", darkWeb.surfaceHex)
        assertEquals("#EAEAEF", darkWeb.fgHex)
        assertEquals("#A2A2AB", darkWeb.fgMutedHex)
        assertEquals("#3E3E44", darkWeb.borderHex)
        assertNotEquals("#1E222B", darkWeb.bgHex)
        assertNotEquals("#282E3A", darkWeb.surfaceHex)
        assertNotEquals("#394150", darkWeb.borderHex)

        val lightCard = previewCardColors(isDark = false, accent = lightAccent)
        val lightTokens = resolveOverlayChromeTokens(isDark = false)
        assertEquals(Color(lightTokens.textPrimaryArgb), lightCard.textPrimary)
        assertEquals(Color(lightTokens.surfaceControlArgb), lightCard.iconBackground)
        assertEquals(lightAccent, lightCard.accent)

        val lightWeb = previewWebTokens(isDark = false, accent = lightAccent)
        assertFalse(lightWeb.isDark)
        assertEquals("#FFFFFF", lightWeb.bgHex)
        assertEquals("#ECEEF2", lightWeb.surfaceHex)
        assertEquals("#1D2026", lightWeb.fgHex)
        assertEquals("#5F6675", lightWeb.fgMutedHex)
        assertEquals("#D5DAE3", lightWeb.borderHex)
    }

    @Test
    fun sliderGesturePolicy_guardsMicroJitterVerticalScrollAndPhantomFinishedCallbacks() {
        val slop = 24f

        // 1px..24px horizontal micro-jitter with dy = 0 must NOT prematurely start drag/peek.
        assertEquals(GmoSliderGestureDecision.UNDECIDED, evaluateSliderDragDecision(1f, 0f, slop))
        assertEquals(GmoSliderGestureDecision.UNDECIDED, evaluateSliderDragDecision(12f, 0f, slop))
        assertEquals(GmoSliderGestureDecision.UNDECIDED, evaluateSliderDragDecision(24f, 0f, slop))

        // Vertical scroll with minor horizontal drift must yield to parent vertical scroll.
        assertEquals(GmoSliderGestureDecision.YIELD_TO_VERTICAL_SCROLL, evaluateSliderDragDecision(0f, 25f, slop))
        assertEquals(GmoSliderGestureDecision.YIELD_TO_VERTICAL_SCROLL, evaluateSliderDragDecision(6f, 30f, slop))
        assertEquals(GmoSliderGestureDecision.YIELD_TO_VERTICAL_SCROLL, evaluateSliderDragDecision(30f, 30f, slop))

        // Clear horizontal drag beyond touchSlop and dominant over vertical delta starts drag.
        assertEquals(GmoSliderGestureDecision.START_HORIZONTAL_DRAG, evaluateSliderDragDecision(30f, 4f, slop))
        assertEquals(GmoSliderGestureDecision.START_HORIZONTAL_DRAG, evaluateSliderDragDecision(-32f, 10f, slop))

        // Ambiguous diagonal near 45 deg remains undecided until axis dominates.
        assertEquals(GmoSliderGestureDecision.UNDECIDED, evaluateSliderDragDecision(26f, 24f, slop))

        // Dirty inputs never crash or falsely start drag.
        assertEquals(GmoSliderGestureDecision.UNDECIDED, evaluateSliderDragDecision(Float.NaN, 0f, slop))
        assertEquals(GmoSliderGestureDecision.UNDECIDED, evaluateSliderDragDecision(0.5f, 0f, 0f))

        // Tap commit only allowed for clean, uncancelled, small-travel release.
        assertTrue(shouldCommitSliderTap(startedDrag = false, yieldedToScroll = false, pointerCancelled = false, maxTravelPx = 3f, touchSlop = slop))
        assertFalse(shouldCommitSliderTap(startedDrag = true, yieldedToScroll = false, pointerCancelled = false, maxTravelPx = 3f, touchSlop = slop))
        assertFalse(shouldCommitSliderTap(startedDrag = false, yieldedToScroll = true, pointerCancelled = false, maxTravelPx = 3f, touchSlop = slop))
        assertFalse(shouldCommitSliderTap(startedDrag = false, yieldedToScroll = false, pointerCancelled = true, maxTravelPx = 3f, touchSlop = slop))
        assertFalse(shouldCommitSliderTap(startedDrag = false, yieldedToScroll = false, pointerCancelled = false, maxTravelPx = 28f, touchSlop = slop))
        assertFalse(shouldCommitSliderTap(startedDrag = false, yieldedToScroll = false, pointerCancelled = false, maxTravelPx = Float.NaN, touchSlop = slop))

        // Finished callback only fires when a value was actually dispatched.
        assertFalse(shouldInvokeSliderFinished(dispatchedValue = false))
        assertTrue(shouldInvokeSliderFinished(dispatchedValue = true))
    }

    @Test
    fun dragPeekState_currentAlphaForDelegatesToBoundDrawPhaseProvider() {
        val peek = GmoDragPeekState()
        var animatedDim = 1f
        peek.bindAnimatedDimAlpha { animatedDim }

        assertEquals(1f, peek.currentAlphaFor("alpha"), 0.0001f)
        assertEquals(1f, peek.currentAlphaFor(null), 0.0001f)

        peek.beginDrag("alpha")
        animatedDim = 0.35f
        assertEquals(1f, peek.currentAlphaFor("alpha"), 0.0001f)
        assertEquals(0.35f, peek.currentAlphaFor("blur"), 0.0001f)
        assertEquals(0.35f, peek.currentAlphaFor(null), 0.0001f)

        animatedDim = -0.5f
        assertEquals(0f, peek.currentAlphaFor("blur"), 0.0001f)

        // Unbinding restores direct state-driven alpha fallback.
        peek.bindAnimatedDimAlpha(null)
        assertEquals(GMO_DRAG_PEEK_DIM_ALPHA, peek.currentAlphaFor("blur"), 0.0001f)
        peek.endDrag("alpha")
        assertEquals(1f, peek.currentAlphaFor("blur"), 0.0001f)
    }

    @Test
    fun sliderReleaseTravelAndDirtyRanges_preventFalseTapAndCrashes() {
        val slop = 24f

        // High-refresh batched down -> up without intermediate move must account for release displacement.
        val fastSwipeTravel = sliderReleaseTravelPx(
            downX = 100f,
            downY = 200f,
            releaseX = 100f,
            releaseY = 260f,
            trackedMaxTravelPx = 0f
        )
        assertEquals(60f, fastSwipeTravel, 0.001f)
        assertFalse(
            shouldCommitSliderTap(
                startedDrag = false,
                yieldedToScroll = false,
                pointerCancelled = false,
                maxTravelPx = fastSwipeTravel,
                touchSlop = slop
            )
        )

        // Small single-frame finger tremor within touchSlop still qualifies as a clean tap.
        val microTapTravel = sliderReleaseTravelPx(
            downX = 100f,
            downY = 200f,
            releaseX = 103f,
            releaseY = 204f,
            trackedMaxTravelPx = 0f
        )
        assertEquals(5f, microTapTravel, 0.001f)
        assertTrue(
            shouldCommitSliderTap(
                startedDrag = false,
                yieldedToScroll = false,
                pointerCancelled = false,
                maxTravelPx = microTapTravel,
                touchSlop = slop
            )
        )

        // Pointer returning near downPosition after traveling far still preserves trackedMaxTravelPx.
        val returnedTravel = sliderReleaseTravelPx(100f, 200f, 101f, 200f, trackedMaxTravelPx = 42f)
        assertEquals(42f, returnedTravel, 0.001f)
        assertFalse(shouldCommitSliderTap(false, false, false, returnedTravel, slop))

        // Non-finite release coordinates fail safe and reject tap.
        val nanTravel = sliderReleaseTravelPx(100f, 200f, Float.NaN, 200f, trackedMaxTravelPx = 0f)
        assertFalse(shouldCommitSliderTap(false, false, false, nanTravel, slop))

        // Dirty ranges (start > endInclusive, NaN, Infinite, tiny step overflow) never throw.
        val invertedRange = 100f..0f
        assertEquals(0f, fractionForSliderValue(50f, invertedRange), 0.0001f)
        assertEquals(100f, stepSliderValue(50f, invertedRange, 5f), 0.0001f)
        assertEquals(100f, valueForSliderFraction(0.5f, invertedRange, 5f), 0.0001f)
        assertEquals(100f, nudgeSliderValue(50f, -5f, invertedRange, 5f), 0.0001f)

        val nanStartRange = Float.NaN..100f
        assertEquals(0f, fractionForSliderValue(50f, nanStartRange), 0.0001f)
        assertEquals(50f, stepSliderValue(50f, nanStartRange, 5f), 0.0001f)
        assertEquals(100f, valueForSliderFraction(0.5f, nanStartRange, 5f), 0.0001f)

        val nanBothRange = Float.NaN..Float.NaN
        assertEquals(0f, stepSliderValue(Float.NaN, nanBothRange, 1f), 0.0001f)
        assertEquals(0f, valueForSliderFraction(0.5f, nanBothRange, 1f), 0.0001f)

        val infiniteRange = Float.NEGATIVE_INFINITY..Float.POSITIVE_INFINITY
        assertEquals(0f, fractionForSliderValue(10f, infiniteRange), 0.0001f)
        assertEquals(10f, stepSliderValue(10f, infiniteRange, 1f), 0.0001f)

        // Extremely small step that would overflow roundToInt() degrades cleanly to clamped value.
        assertEquals(50f, stepSliderValue(50f, 0f..100f, 1e-35f), 0.0001f)
    }

    @Test
    fun diagnosticsSnapshot_logsAndSurfacesErrorsInsteadOfSilentlySwallowing() {
        AppRuntimeLogStore.clearLogs()
        try {
            val healthy = RuntimeHealthSnapshot(
                serviceRunning = true,
                accessibilityConnected = true,
                canDrawOverlays = true,
                canWriteSettings = true,
                storageGranted = true,
                notificationPolicyGranted = true,
                usageAccessGranted = true,
                batteryOptIgnored = true,
                overlaySummary = "ok",
                foregroundPackage = "com.example.globalminusone.dev",
                persistenceError = null,
                webDavSummary = "",
                customCardCount = 1,
                customCardErrorCount = 0,
                rootAuthorized = false,
                privilegedCaptureReady = false,
                heapUsedMb = 16L,
                heapMaxMb = 256L
            )

            // listInstalled failure logs warning and surfaces degraded card status instead of pretending 0 broken cards.
            val cardFailSnap = collectDiagnosticsSnapshot(
                collectHealthFn = { healthy },
                listInstalledCardsFn = { throw IllegalStateException("cards index corrupt") }
            )
            assertTrue(cardFailSnap.loaded)
            assertNotNull(cardFailSnap.health)
            assertNull(cardFailSnap.healthError)
            assertEquals("cards index corrupt", cardFailSnap.cardsLoadError)
            assertTrue(formatDiagnosticsCompactSummary(cardFailSnap, 3).contains("卡片状态读取失败"))
            val cardLogs = AppRuntimeLogStore.query(category = RuntimeLogCategory.CUSTOM_CARD, limit = 10)
            assertTrue(cardLogs.any { it.code == "DIAG_CARDS_LIST_FAIL" && it.message.contains("cards index corrupt") })

            // collectHealthFn failure is guarded, logged, and produces readable degraded text.
            val healthFailSnap = collectDiagnosticsSnapshot(
                collectHealthFn = { throw RuntimeException("health binder dead") },
                listInstalledCardsFn = { emptyList() }
            )
            assertTrue(healthFailSnap.loaded)
            assertNull(healthFailSnap.health)
            assertEquals("health binder dead", healthFailSnap.healthError)
            assertTrue(formatDiagnosticsCompactSummary(healthFailSnap, 5).contains("体检采集失败"))
            assertTrue(formatDiagnosticsHealthDetailText(healthFailSnap).contains("health binder dead"))
            val healthLogs = AppRuntimeLogStore.query(category = RuntimeLogCategory.AI_AGENT, limit = 10)
            assertTrue(healthLogs.any { it.code == "DIAG_HEALTH_COLLECT_FAIL" && it.message.contains("health binder dead") })

            // CancellationException is never swallowed by the guards.
            var cancelled = false
            try {
                collectDiagnosticsSnapshot(
                    collectHealthFn = { throw CancellationException("cancelled") },
                    listInstalledCardsFn = { emptyList() }
                )
            } catch (_: CancellationException) {
                cancelled = true
            }
            assertTrue(cancelled)
        } finally {
            AppRuntimeLogStore.clearLogs()
        }
    }

    @Test
    fun analyzerDuplicateSliceAndDeduplication_capLargeGroupsAndPreventKeyCollisions() {
        fun mkEntry(key: String, name: String = key): BrowserEntry = BrowserEntry(
            location = BrowserLocation(title = name, path = "/sdcard/$key"),
            name = name,
            isDirectory = false,
            mimeType = "application/octet-stream",
            size = 0L,
            modified = 1L
        )

        // Single huge duplicate group is capped initially and expands incrementally.
        val hugeEntries = (1..100).map { mkEntry("cache_$it.tmp") } + mkEntry("cache_1.tmp")
        val firstSlice = sliceDuplicateGroupEntries(hugeEntries, MAX_INITIAL_DUPLICATE_GROUP_ITEMS)
        assertEquals(100, firstSlice.totalCount)
        assertEquals(MAX_INITIAL_DUPLICATE_GROUP_ITEMS, firstSlice.visibleEntries.size)
        assertEquals(100 - MAX_INITIAL_DUPLICATE_GROUP_ITEMS, firstSlice.hiddenCount)
        assertEquals(DUPLICATE_GROUP_EXPAND_STEP, firstSlice.nextExpandCount)

        val expandedSlice = sliceDuplicateGroupEntries(
            hugeEntries,
            MAX_INITIAL_DUPLICATE_GROUP_ITEMS + DUPLICATE_GROUP_EXPAND_STEP
        )
        assertEquals(MAX_INITIAL_DUPLICATE_GROUP_ITEMS + DUPLICATE_GROUP_EXPAND_STEP, expandedSlice.visibleEntries.size)
        assertEquals(100 - expandedSlice.visibleEntries.size, expandedSlice.hiddenCount)

        // Deduplication helpers preserve order and guarantee unique LazyColumn keys.
        val dupEntries = listOf(mkEntry("a"), mkEntry("b"), mkEntry("a"), mkEntry("c"), mkEntry("b"))
        assertEquals(listOf("a", "b", "c"), deduplicateAnalyzerEntries(dupEntries).map { it.name })

        val dupLocs = listOf(
            BrowserLocation(title = "d1", path = "/sdcard/d1"),
            BrowserLocation(title = "d1", path = "/sdcard/d1"),
            BrowserLocation(title = "d2", path = "/sdcard/d2")
        )
        assertEquals(listOf("d1", "d2"), deduplicateAnalyzerLocations(dupLocs).map { it.title })

        val dupGroups = listOf(
            DuplicateFileGroup(sizeBytes = 10L, sha256 = "sha1", entries = listOf(mkEntry("a"), mkEntry("a"), mkEntry("b"))),
            DuplicateFileGroup(sizeBytes = 10L, sha256 = "sha1", entries = listOf(mkEntry("c"), mkEntry("d"))),
            DuplicateFileGroup(sizeBytes = 20L, sha256 = "sha2", entries = listOf(mkEntry("e"), mkEntry("f")))
        )
        val cleanedGroups = deduplicateDuplicateGroups(dupGroups)
        assertEquals(2, cleanedGroups.size)
        assertEquals(listOf("a", "b"), cleanedGroups.first().entries.map { it.name })

        // Search publish & append deduplicate even if initial page itself contains duplicate keys.
        val analyzerState = FileManagementAnalyzerState()
        analyzerState.bindRoot("root-a")
        analyzerState.updateQuery("dup")
        val owner = analyzerState.searchOwner()
        analyzerState.publishSearch(
            owner,
            FileSearchResult(listOf(mkEntry("x"), mkEntry("x"), mkEntry("y")), null, 0, null)
        )
        assertEquals(listOf("x", "y"), analyzerState.results.value?.entries?.map { it.name })
        analyzerState.appendSearch(
            owner,
            FileSearchResult(listOf(mkEntry("y"), mkEntry("z"), mkEntry("z")), null, 0, null)
        )
        assertEquals(listOf("x", "y", "z"), analyzerState.results.value?.entries?.map { it.name })
    }
}
