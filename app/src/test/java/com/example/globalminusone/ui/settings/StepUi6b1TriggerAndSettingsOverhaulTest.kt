package com.example.globalminusone.ui.settings

import androidx.compose.ui.graphics.Color
import com.example.globalminusone.data.ConfigProfile
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.agent.AppSettingsDictionary
import com.example.globalminusone.data.backup.WebDavEncryptedArchiveCodec
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.operations.ConfigProfileOperations
import com.example.globalminusone.data.policy.CustomSpotlightPrefix
import com.example.globalminusone.data.policy.EdgeTriggerModeProfile
import com.example.globalminusone.data.policy.EndpointUrlPolicy
import com.example.globalminusone.data.policy.MAX_BALL_RADIUS_DP
import com.example.globalminusone.data.policy.MAX_SECOND_SLIDE_TIMEOUT_MS
import com.example.globalminusone.data.policy.MAX_SIDE_PULL_OFFSET_DP
import com.example.globalminusone.data.policy.MAX_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MAX_TOUCH_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.MAX_TOUCH_OFFSET_PERCENT
import com.example.globalminusone.data.policy.MAX_TOUCH_WIDTH_PERCENT
import com.example.globalminusone.data.policy.MAX_TRIGGER_SWIPE_DP
import com.example.globalminusone.data.policy.MIN_SECOND_SLIDE_TIMEOUT_MS
import com.example.globalminusone.data.policy.MIN_SIDE_PULL_OFFSET_DP
import com.example.globalminusone.data.policy.MIN_TOUCH_ALPHA
import com.example.globalminusone.data.policy.MIN_TOUCH_HEIGHT_PERCENT
import com.example.globalminusone.data.policy.MIN_TOUCH_OFFSET_PERCENT
import com.example.globalminusone.data.policy.MIN_TOUCH_WIDTH_PERCENT
import com.example.globalminusone.data.policy.MIN_TRIGGER_SWIPE_DP
import com.example.globalminusone.data.policy.PRIMARY_BALL_SPOT_ID
import com.example.globalminusone.data.policy.ScenarioSystemCondition
import com.example.globalminusone.data.policy.SuspensionBallInteractionMode
import com.example.globalminusone.data.policy.TriggerModeProfilePolicy
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotOperations
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.data.policy.applySuspensionBallConfigUpdate
import com.example.globalminusone.data.policy.applyTriggerConfigUpdate
import com.example.globalminusone.data.policy.canDisableTriggerSpot
import com.example.globalminusone.data.policy.canRemoveTriggerSpot
import com.example.globalminusone.data.policy.edgeSpotSlotKey
import com.example.globalminusone.data.policy.expandEdgeSpotPositions
import com.example.globalminusone.data.policy.parseSpotIdFromEdgeSlotKey
import com.example.globalminusone.data.policy.resolveSpotOpenAnchor
import com.example.globalminusone.data.policy.sanitizeSuspensionBallConfig
import com.example.globalminusone.data.policy.spotToSuspensionBallConfig
import com.example.globalminusone.data.policy.spotToTriggerConfig
import com.example.globalminusone.data.storage.ConfigurationCodec
import com.example.globalminusone.data.storage.ConfigurationStateValidator
import java.net.URL
import com.example.globalminusone.service.overlay.GestureMode
import com.example.globalminusone.service.overlay.SidePullTriggerPolicy
import com.example.globalminusone.service.overlay.TrackedPointerEvent
import com.example.globalminusone.service.overlay.TriggerSafeAreaInsets
import com.example.globalminusone.service.overlay.areTriggerSpotsAttached
import com.example.globalminusone.service.overlay.calculateEdgeTriggerWindowLayout
import com.example.globalminusone.service.overlay.resolveActionDownInterruptedTermination
import com.example.globalminusone.theme.harmonizeGmoColorsWithDynamicAccent
import com.example.globalminusone.theme.resolveGmoColors
import com.example.globalminusone.theme.wcagContrastRatio
import com.example.globalminusone.ui.panel.agent.parseDailyBudgetAlertInputs
import com.example.globalminusone.ui.panel.editor.TriggerZoneOverlayDraftState
import com.example.globalminusone.ui.panel.editor.computeSuspensionBallPreviewPlacement
import com.example.globalminusone.ui.panel.editor.computeTriggerDragExclusionBands
import com.example.globalminusone.ui.panel.editor.computeTriggerZonePreviewGeometry
import com.example.globalminusone.ui.panel.editor.resolveTriggerDragEdgeChoices
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.math.roundToInt

class StepUi6b1TriggerAndSettingsOverhaulTest {

    @Test
    fun multiSpotBothEdge_expandsToLeftAndRightSlotsAndResolvesTriggeredAnchor() {
        val bothSpot = TriggerSpotConfig(
            id = "spot-both",
            name = "双侧入口",
            enabled = true,
            spotType = TriggerSpotType.EDGE_BAR,
            edge = TriggerPosition.BOTH,
            triggerWay = TriggerWay.SLIDE,
            openAnchorMode = ShowSideMode.FOLLOW_TRIGGER,
            vibrate = false,
            useSystemVibrate = true,
            minimumSwipeDistanceDp = 72
        )

        assertEquals(listOf(TriggerPosition.LEFT, TriggerPosition.RIGHT), expandEdgeSpotPositions(bothSpot))

        val leftKey = edgeSpotSlotKey(bothSpot.id, TriggerPosition.LEFT)
        val rightKey = edgeSpotSlotKey(bothSpot.id, TriggerPosition.RIGHT)
        assertFalse(
            areTriggerSpotsAttached(
                spots = listOf(bothSpot),
                isEdgeAttached = { it == leftKey },
                isBallAttached = { false }
            )
        )
        assertTrue(
            areTriggerSpotsAttached(
                spots = listOf(bothSpot),
                isEdgeAttached = { it == leftKey || it == rightKey },
                isBallAttached = { false }
            )
        )

        val projected = spotToTriggerConfig(bothSpot, TriggerConfig(vibrate = true, minimumSwipeDistanceDp = 48))
        assertEquals(TriggerPosition.BOTH, projected.triggerPosition)
        assertFalse(projected.vibrate)
        assertTrue(projected.useSystemVibrate)
        assertEquals(72, projected.minimumSwipeDistanceDp)

        val rightProjected = spotToTriggerConfig(bothSpot, TriggerConfig(), edgeOverride = TriggerPosition.RIGHT)
        assertEquals(TriggerPosition.RIGHT, rightProjected.triggerPosition)

        assertEquals(
            PanelAnchor.LEFT,
            resolveSpotOpenAnchor(bothSpot, action = null, currentAnchor = PanelAnchor.RIGHT, triggeredEdge = TriggerPosition.LEFT)
        )
        assertEquals(
            PanelAnchor.RIGHT,
            resolveSpotOpenAnchor(bothSpot, action = null, currentAnchor = PanelAnchor.LEFT, triggeredEdge = TriggerPosition.RIGHT)
        )
    }

    @Test
    fun triggerSpotOperations_blocksDisablingLastEnabledSpot() {
        val onlySpot = TriggerSpotConfig(id = "spot-1", name = "左入口", enabled = true)
        val singleState = GlobalMinusOneState(triggerSpots = listOf(onlySpot))
        assertFalse(canDisableTriggerSpot(listOf(onlySpot), onlySpot.id))
        assertNull(TriggerSpotOperations.updateSpot(singleState, onlySpot.id) { it.copy(enabled = false) })

        val secondSpot = TriggerSpotConfig(id = "spot-2", name = "右入口", enabled = true, edge = TriggerPosition.RIGHT)
        val multiState = GlobalMinusOneState(triggerSpots = listOf(onlySpot, secondSpot))
        assertTrue(canDisableTriggerSpot(multiState.triggerSpots, onlySpot.id))
        val afterDisableFirst = TriggerSpotOperations.updateSpot(multiState, onlySpot.id) { it.copy(enabled = false) }
        assertNotNull(afterDisableFirst)
        assertFalse(afterDisableFirst!!.triggerSpots.first { it.id == onlySpot.id }.enabled)
        assertNull(TriggerSpotOperations.updateSpot(afterDisableFirst, secondSpot.id) { it.copy(enabled = false) })
    }

    @Test
    fun sidePullPreviewGeometry_matchesRuntimeLayoutAndPreventsStartJump() {
        val cfg = TriggerConfig(
            triggerWay = TriggerWay.SIDE_PULLDOWN,
            triggerPosition = TriggerPosition.RIGHT,
            touchWidthPercent = 4,
            touchHeightPercent = 30,
            touchOffsetPercent = 40,
            sidePullHorizontalOffsetDp = 42
        )
        val screenW = 1080
        val screenH = 2400
        val density = 3f
        val insets = 72 to 72
        val runtimeLeft = calculateEdgeTriggerWindowLayout(
            position = TriggerPosition.LEFT,
            screenWidth = screenW,
            screenHeight = screenH,
            density = density,
            config = cfg,
            systemGestureInsets = insets,
            imeBottomPx = 0
        )
        val previewLeft = computeTriggerZonePreviewGeometry(
            position = TriggerPosition.LEFT,
            screenWidthPx = screenW.toFloat(),
            screenHeightPx = screenH.toFloat(),
            density = density,
            config = cfg,
            systemGestureInsets = insets
        )
        assertEquals(runtimeLeft.x, previewLeft.xPx.roundToInt())

        val runtimeRight = calculateEdgeTriggerWindowLayout(
            position = TriggerPosition.RIGHT,
            screenWidth = screenW,
            screenHeight = screenH,
            density = density,
            config = cfg,
            systemGestureInsets = insets,
            imeBottomPx = 0
        )
        val previewRight = computeTriggerZonePreviewGeometry(
            position = TriggerPosition.RIGHT,
            screenWidthPx = screenW.toFloat(),
            screenHeightPx = screenH.toFloat(),
            density = density,
            config = cfg,
            systemGestureInsets = insets
        )
        assertEquals(runtimeRight.x, previewRight.xPx.roundToInt())

        // Fast downward stroke past minDistanceDp preserves excess travel rather than snapping to 0.
        val minDp = 48
        val startDySlow = SidePullTriggerPolicy.resolveInitialSidePullStartDy(145f, minDp, density, 24f)
        assertEquals(144f, startDySlow, 0.01f)
        val startDyFast = SidePullTriggerPolicy.resolveInitialSidePullStartDy(240f, minDp, density, 24f)
        assertEquals(144f, startDyFast, 0.01f)
        val fastProgress = SidePullTriggerPolicy.followProgressWithInward(240f, startDyFast, 0f, screenH, 800f)
        assertTrue("Expected positive initial progress on fast flick, got $fastProgress", fastProgress > 0.05f)

        // Tall bar exclusion shifts dynamically to active pointer Y while respecting 200dp budget.
        val tallCfg = cfg.copy(triggerWay = TriggerWay.SLIDE, touchHeightPercent = 90, touchOffsetPercent = 50)
        val tallGeom = computeTriggerZonePreviewGeometry(TriggerPosition.LEFT, 1080f, 2400f, density, tallCfg)
        val topGrabBand = computeTriggerDragExclusionBands(listOf(tallGeom), 1080f, 2400f, density, activeDragPointerY = tallGeom.yPx + 40f).single()
        val bottomGrabBand = computeTriggerDragExclusionBands(listOf(tallGeom), 1080f, 2400f, density, activeDragPointerY = tallGeom.yPx + tallGeom.heightPx - 40f).single()
        assertTrue(topGrabBand.bottom - topGrabBand.top <= (200 * density).roundToInt())
        assertTrue(bottomGrabBand.top > topGrabBand.top)

        assertEquals(5, resolveTriggerDragEdgeChoices(TriggerWay.SLIDE).size)
        assertEquals(3, resolveTriggerDragEdgeChoices(TriggerWay.SIDE_PULLDOWN).size)
    }

    @Test
    fun suspensionBall_blocksHiddenLongPressInSimpleTapAndUnifiesRadiusCeiling() {
        val simpleLocked = SuspensionBallConfig(
            interactionMode = SuspensionBallInteractionMode.SIMPLE_TAP,
            positionLocked = true,
            longPressAction = GestureAction.LOCK,
            radiusDp = 60
        )
        assertNull(TriggerModeProfilePolicy.resolveBallLongPressOutcome(simpleLocked, dragged = false))

        val customLocked = simpleLocked.copy(interactionMode = SuspensionBallInteractionMode.CUSTOM_GESTURES)
        assertEquals(GestureAction.LOCK, TriggerModeProfilePolicy.resolveBallLongPressOutcome(customLocked, dragged = false))

        val sanitized = sanitizeSuspensionBallConfig(simpleLocked)
        assertEquals(MAX_BALL_RADIUS_DP, sanitized.radiusDp)
        val placementOversized = computeSuspensionBallPreviewPlacement(simpleLocked, 1080f, 2400f, 3f)
        val placementMax = computeSuspensionBallPreviewPlacement(simpleLocked.copy(radiusDp = MAX_BALL_RADIUS_DP), 1080f, 2400f, 3f)
        assertEquals(placementMax.spanX, placementOversized.spanX, 0.01f)
        assertEquals(placementMax.spanY, placementOversized.spanY, 0.01f)
    }

    @Test
    fun materialYouHarmonization_syncsGmoColorsAccentWithDynamicPrimary() {
        val baseDark = resolveGmoColors(isDark = true)
        val dynPrimary = Color(0xFF4CAF50)
        val dynOnPrimary = Color(0xFF002107)
        val harmonized = harmonizeGmoColorsWithDynamicAccent(baseDark, dynPrimary, dynOnPrimary)
        assertEquals(dynPrimary, harmonized.accent)
        assertEquals(dynPrimary, harmonized.accentText)
        assertEquals(dynOnPrimary, harmonized.accentFg)
    }

    @Test
    fun cloudSyncAndBudgetAndSettingsValidators_rejectMalformedInputs() {
        // Google Drive
        assertFalse(validateGoogleDriveConfigInput("", "built-in-id", "12345").canSave)
        assertFalse(validateGoogleDriveConfigInput("bad client id", "", "123456").canSave)
        assertTrue(validateGoogleDriveConfigInput("", "built-in-id", "123456").canSave)

        // GitHub
        assertFalse(validateGitHubConfigInput("..", "snapshots/a.enc", "123456").canSave)
        assertFalse(validateGitHubConfigInput("repo/invalid", "snapshots/a.enc", "123456").canSave)
        assertFalse(validateGitHubConfigInput("my-sync", "../escape.enc", "123456").canSave)
        assertFalse(validateGitHubConfigInput("my-sync", "snapshots/a.enc", "123").canSave)
        assertTrue(validateGitHubConfigInput("my-sync", "snapshots/a.enc", "123456").canSave)

        // WebDAV
        assertFalse(validateWebDavConfigInput("http://public.example.com/dav", "a.enc", "123456").canSave)
        assertTrue(validateWebDavConfigInput("http://192.168.1.50/dav", "a.enc", "123456").canSave)
        assertFalse(validateWebDavConfigInput("https://dav.example.com/dav", "../bad.enc", "123456").canSave)
        assertFalse(validateWebDavConfigInput("https://dav.example.com/dav", "a.enc", "short").canSave)
        assertTrue(validateWebDavConfigInput("https://dav.example.com/dav", "gmo/a.enc", "123456").canSave)

        // Daily budget
        assertFalse(parseDailyBudgetAlertInputs("10元", "").isValid)
        assertFalse(parseDailyBudgetAlertInputs("-5", "2").isValid)
        assertFalse(parseDailyBudgetAlertInputs("NaN", "").isValid)
        val validBudget = parseDailyBudgetAlertInputs("12.5", "")
        assertTrue(validBudget.isValid)
        assertEquals(12.5, validBudget.alertCny!!, 0.001)
        assertEquals(0.0, validBudget.alertUsd!!, 0.001)

        // HTTP endpoint & SHA-256
        assertNotNull(validateHttpEndpointUrl("javascript:alert(1)", allowEmpty = false))
        assertNotNull(validateHttpEndpointUrl("http://example.com/lex.tsv", allowEmpty = false, httpsOnly = true))
        assertNull(validateHttpEndpointUrl("https://api.deepseek.com/v1", allowEmpty = false))
        assertNotNull(validateOptionalSha256("not-a-sha"))
        assertNull(validateOptionalSha256("a".repeat(64)))

        // Spotlight prefix
        val existingPrefixes = listOf(CustomSpotlightPrefix("xhs ", "小红书", "https://s.example.com?q={q}"))
        assertNotNull(validateSpotlightPrefixInput("gh", "GitHub", "https://github.com/search", existingPrefixes).templateError)
        assertNotNull(validateSpotlightPrefixInput("xhs", "重复", "https://s.example.com?q={q}", existingPrefixes).prefixError)
        assertTrue(validateSpotlightPrefixInput("xhs", "小红书编辑", "https://s.example.com?q={q}", existingPrefixes, editingOriginalPrefix = "xhs ").isValid)

        // Config profile rename & duplicate validation
        val profiles = listOf(
            ConfigProfile(id = "default", name = "默认方案"),
            ConfigProfile(id = "work", name = "工作模式")
        )
        assertNotNull(validateConfigProfileName("   ", profiles))
        assertNotNull(validateConfigProfileName("工作模式", profiles))
        assertNull(validateConfigProfileName("工作模式", profiles, excludingProfileId = "work"))
        assertNull(ConfigProfileOperations.rename(profiles, "work", "默认方案", 100L))
        val renamed = ConfigProfileOperations.rename(profiles, "work", "极简办公", 200L)
        assertNotNull(renamed)
        assertEquals("极简办公", renamed!!.first { it.id == "work" }.name)

        // Notification package whitelist parser
        val parsedPkgs = parseNotificationPackageWhitelist("com.tencent.mm\ninvalid_pkg\ncom.eg.android.AlipayGphone")
        assertEquals(setOf("com.tencent.mm", "com.eg.android.AlipayGphone"), parsedPkgs.validPackages)
        assertEquals(listOf("invalid_pkg"), parsedPkgs.invalidTokens)

        // Scenario rule edit upsert
        val rule1 = ScenarioModeItem("com.a", "AppA", volumePercent = 30, brightnessPercent = 40, enabled = false)
        val draft1 = scenarioRuleToDraft(rule1)
        assertFalse(draft1.enabled)
        val edited = rule1.copy(volumePercent = 70, enabled = true)
        val updatedList = upsertScenarioRuleList(listOf(rule1), edited, editingOriginalKey = "com.a" to ScenarioSystemCondition.ANY)
        assertEquals(1, updatedList.size)
        assertEquals(70, updatedList.single().volumePercent)
        assertTrue(updatedList.single().enabled)

        // Privacy consent summary
        assertTrue(formatPrivacyConsentSummary(0, 0L).contains("待阅读"))
        assertTrue(formatPrivacyConsentSummary(CURRENT_PRIVACY_POLICY_VERSION, 1_700_000_000_000L).contains("已确认"))
    }

    @Test
    fun navigationScrollIndicesPendingGroupConsumptionAndSearchFallback_workReliably() {
        assertEquals(6, resolveGestureScrollIndex("多呼出口", TriggerWay.SUSPENSION_BALL))
        assertEquals(4, resolveAppearanceScrollIndex("底部工具栏底框"))

        val ctrl = WorkspaceRouteController(resolveWorkspaceDestination("MAIN"), null)
        ctrl.applyRoute("THEME", group = "底部工具栏底框")
        assertEquals("底部工具栏底框", ctrl.pendingGroup)
        val nonce = ctrl.pendingJumpNonce
        // Stale nonce must not clear newer jump.
        ctrl.consumePendingGroup(nonce - 1L)
        assertEquals("底部工具栏底框", ctrl.pendingGroup)
        ctrl.consumePendingGroup(nonce)
        assertEquals("", ctrl.pendingGroup)

        // Manual tab switch clears pendingGroup and Escape/Back dismisses tutorial consistently.
        ctrl.applyRoute("OPERATION", group = "多呼出口")
        ctrl.selectTab(MainWorkspaceTab.OVERVIEW)
        assertEquals("", ctrl.pendingGroup)
        ctrl.openTutorial()
        assertTrue(ctrl.hasDismissibleLayer(includeTab = true, includeTutorial = true))
        assertTrue(ctrl.dismissTopLayer(includeTutorial = true))
        assertFalse(ctrl.showTutorial)

        // Missing or failing catalog stream must degrade gracefully to emptyList.
        assertTrue(loadSettingsSearchEntries { null }.isEmpty())
        assertTrue(loadSettingsSearchEntries { throw IOException("corrupt") }.isEmpty())
    }

    @Test
    fun urlAndPathValidation_blocksLanPrefixSpoofingUserInfoEncodedTraversalAndNormalizesBackslashes() {
        // P0: LAN prefix spoofing & invalid IPv4 must NOT bypass HTTPS enforcement.
        listOf(
            "http://192.168.1.1.evil.com/dav",
            "http://10.evil.com/dav",
            "http://172.16.evil.com/dav",
            "http://10.999.1.1/dav",
            "http://172.15.0.1/dav",
            "http://172.32.0.1/dav",
            "http://127.0.0.1.evil.com/dav",
            "http://[2001:db8::1]/dav",
            "http://.local/dav"
        ).forEach { spoofed ->
            assertFalse("Expected spoofed URL rejected: $spoofed", validateWebDavConfigInput(spoofed, "a.enc", "123456").canTest)
        }

        // P1: IPv6 loopback, ULA (fc00::/7), link-local (fe80::/10) and RFC-1918 IPv4 are allowed over HTTP.
        listOf(
            "http://[::1]:8080/dav",
            "http://[fc00::1]/dav",
            "http://[fd12:3456::1]:5244/dav",
            "http://[fe80::1]/dav",
            "http://127.0.0.1:8080/dav",
            "http://10.0.0.5/dav",
            "http://172.16.0.1/dav",
            "http://172.31.255.1/dav",
            "http://192.168.1.50/dav",
            "http://nas.local/dav"
        ).forEach { localUrl ->
            assertTrue("Expected valid local URL accepted: $localUrl", validateWebDavConfigInput(localUrl, "a.enc", "123456").canSave)
        }

        // P1: userInfo & URL path traversal rejected on both WebDAV and HTTP endpoints.
        assertFalse(validateWebDavConfigInput("http://user:pass@127.0.0.1/dav", "a.enc", "123456").canTest)
        assertFalse(validateWebDavConfigInput("https://user:pass@dav.example.com/dav", "a.enc", "123456").canTest)
        assertFalse(validateWebDavConfigInput("https://dav.example.com/dav/../secret", "a.enc", "123456").canTest)
        assertFalse(validateWebDavConfigInput("https://dav.example.com/dav/%2e%2e/secret", "a.enc", "123456").canTest)
        assertNotNull(validateHttpEndpointUrl("https://user:pass@api.example.com/v1", allowEmpty = false))
        assertNotNull(validateHttpEndpointUrl("http://user:pass@127.0.0.1:8080/ocr", allowEmpty = false))
        assertNotNull(validateHttpEndpointUrl("https://api.example.com/v1/%2e%2e/secret", allowEmpty = false))

        // P1: GitHub & WebDAV paths reject encoded traversal, encoded separators, whitespace, and control chars.
        listOf(
            "snapshots/%2e%2e/a.enc",
            "snapshots/%2E%2E/a.enc",
            "snapshots/%2f/a.enc",
            "snapshots/%5c/a.enc",
            "snapshots/%252e%252e/a.enc",
            "snapshots/%252f/a.enc",
            "snapshots/a b.enc",
            "snapshots/a\nb.enc",
            "snapshots/a\u0000b.enc"
        ).forEach { badPath ->
            assertFalse("Expected GitHub path rejected: $badPath", validateGitHubConfigInput("my-sync", badPath, "123456").canSave)
            assertFalse("Expected WebDAV path rejected: $badPath", validateWebDavConfigInput("https://dav.example.com/dav", badPath, "123456").canSave)
        }

        // P1: Backslash normalization in validation matches canonical persisted path.
        val ghBackslash = validateGitHubConfigInput("my-sync", "snapshots\\sub\\a.enc", "123456")
        assertTrue(ghBackslash.canSave)
        assertEquals("snapshots/sub/a.enc", ghBackslash.normalizedSnapshotPath)
        val davBackslash = validateWebDavConfigInput("https://dav.example.com/dav", "dir\\a.enc", "123456")
        assertTrue(davBackslash.canSave)
        assertEquals("dir/a.enc", davBackslash.normalizedRemotePath)
    }

    @Test
    fun triggerSpotPolicy_handlesDelimiterCollisionBallHapticsRemoveDeadStateAndSingleSourceBounds() {
        // P1: spotId containing "::" must not be truncated.
        val complexId = "custom::group::spot-1"
        val slotKey = edgeSpotSlotKey(complexId, TriggerPosition.RIGHT)
        assertEquals(complexId, parseSpotIdFromEdgeSlotKey(slotKey))

        // P1: spotToSuspensionBallConfig preserves per-spot vibrate/useSystemVibrate and inherits when null.
        val baseBall = SuspensionBallConfig(vibrate = true, useSystemVibrate = false)
        val ballSpotExplicit = TriggerSpotConfig(
            id = "ball-1",
            spotType = TriggerSpotType.FLOATING_BALL,
            vibrate = false,
            useSystemVibrate = true
        )
        val projectedExplicit = spotToSuspensionBallConfig(ballSpotExplicit, baseBall)
        assertFalse(projectedExplicit.vibrate)
        assertTrue(projectedExplicit.useSystemVibrate)
        val ballSpotInherit = ballSpotExplicit.copy(vibrate = null, useSystemVibrate = null)
        val projectedInherit = spotToSuspensionBallConfig(ballSpotInherit, baseBall)
        assertTrue(projectedInherit.vibrate)
        assertFalse(projectedInherit.useSystemVibrate)

        // Global ball haptic update syncs into primary ball spot.
        val stateWithPrimaryBall = GlobalMinusOneState(
            triggerSpots = listOf(
                TriggerSpotConfig(
                    id = com.example.globalminusone.data.policy.PRIMARY_BALL_SPOT_ID,
                    spotType = TriggerSpotType.FLOATING_BALL,
                    vibrate = true,
                    useSystemVibrate = false
                )
            )
        )
        val syncedBallState = applySuspensionBallConfigUpdate(stateWithPrimaryBall) {
            it.copy(vibrate = false, useSystemVibrate = true)
        }
        val syncedPrimaryBall = syncedBallState.triggerSpots.single()
        assertNull(syncedPrimaryBall.vibrate)
        assertNull(syncedPrimaryBall.useSystemVibrate)
        val projectedPrimaryBall = spotToSuspensionBallConfig(syncedPrimaryBall, syncedBallState.suspensionBallConfig)
        assertFalse(projectedPrimaryBall.vibrate)
        assertTrue(projectedPrimaryBall.useSystemVibrate)

        // P1: Deleting sole enabled spot A when B is disabled must be blocked to prevent 0-enabled dead state.
        val spotA = TriggerSpotConfig(id = "spot-a", name = "左入口", enabled = true)
        val spotBDisabled = TriggerSpotConfig(id = "spot-b", name = "右入口", enabled = false, edge = TriggerPosition.RIGHT)
        val twoSpotState = GlobalMinusOneState(triggerSpots = listOf(spotA, spotBDisabled))
        assertFalse(canRemoveTriggerSpot(twoSpotState.triggerSpots, spotA.id))
        assertNull(TriggerSpotOperations.removeSpot(twoSpotState, spotA.id))
        assertTrue(canRemoveTriggerSpot(twoSpotState.triggerSpots, spotBDisabled.id))
        val afterRemoveDisabled = TriggerSpotOperations.removeSpot(twoSpotState, spotBDisabled.id)
        assertNotNull(afterRemoveDisabled)
        assertEquals(TriggerWay.SLIDE, afterRemoveDisabled!!.triggerConfig.triggerWay)

        // P1: Single source of truth for trigger bounds across ConfigModels/@SettingMeta/policy/repository.
        val triggerMeta = AppSettingsDictionary.entriesForSection("trigger").associateBy { it.key }
        assertEquals(MIN_TRIGGER_SWIPE_DP.toFloat(), triggerMeta.getValue("minimumSwipeDistanceDp").min, 0.001f)
        assertEquals(MAX_TRIGGER_SWIPE_DP.toFloat(), triggerMeta.getValue("minimumSwipeDistanceDp").max, 0.001f)
        assertEquals(MIN_SIDE_PULL_OFFSET_DP.toFloat(), triggerMeta.getValue("sidePullHorizontalOffsetDp").min, 0.001f)
        assertEquals(MAX_SIDE_PULL_OFFSET_DP.toFloat(), triggerMeta.getValue("sidePullHorizontalOffsetDp").max, 0.001f)
        assertEquals(MIN_TOUCH_ALPHA, triggerMeta.getValue("touchAlpha").min, 0.001f)
        assertEquals(MAX_TOUCH_ALPHA, triggerMeta.getValue("touchAlpha").max, 0.001f)

        val clampedState = applyTriggerConfigUpdate(GlobalMinusOneState()) {
            it.copy(minimumSwipeDistanceDp = 5, sidePullHorizontalOffsetDp = 500, touchAlpha = 0f)
        }
        assertEquals(MIN_TRIGGER_SWIPE_DP, clampedState.triggerConfig.minimumSwipeDistanceDp)
        assertEquals(MAX_SIDE_PULL_OFFSET_DP, clampedState.triggerConfig.sidePullHorizontalOffsetDp)
        assertEquals(MIN_TOUCH_ALPHA, clampedState.triggerConfig.touchAlpha, 0.001f)
    }

    @Test
    fun edgeTriggerMissedCancelAndPreviewTinySizes_neverLeakOrCrash() {
        // P1: Missed ACTION_CANCEL before fresh ACTION_DOWN settles active FOLLOW_PANEL_DRAG.
        assertNull(
            resolveActionDownInterruptedTermination(
                gestureMode = GestureMode.IDLE,
                isTouched = false,
                activePointerId = TrackedPointerEvent.INVALID_POINTER_ID,
                position = TriggerPosition.LEFT,
                lastFollowProgress = 0f
            )
        )
        val term = resolveActionDownInterruptedTermination(
            gestureMode = GestureMode.FOLLOW_PANEL_DRAG,
            isTouched = true,
            activePointerId = 0,
            position = TriggerPosition.LEFT,
            lastFollowProgress = 0.62f
        )
        assertNotNull(term)
        assertTrue(term!!.shouldAnimateClose)
        assertTrue(term.shouldNotifyDragFinished)
        assertEquals(GestureMode.IDLE, term.nextMode)
        assertEquals(0f, term.nextProgress, 0.001f)

        // P1: WorkspaceTriggerPreview handles tiny positive sizes (1f, 17.5f) and NaN safely without IAE.
        val tinySizes = listOf(0f to 0f, 1f to 1f, 1.5f to 1.5f, 2f to 10f, 10f to 2f, 17f to 17f, Float.NaN to 100f)
        val edgeConfigs = listOf(
            TriggerPosition.LEFT to TriggerConfig(triggerWay = TriggerWay.SLIDE),
            TriggerPosition.TOP to TriggerConfig(triggerWay = TriggerWay.SLIDE, triggerPosition = TriggerPosition.TOP),
            TriggerPosition.RIGHT to TriggerConfig(triggerWay = TriggerWay.SIDE_PULLDOWN, touchAlpha = Float.NaN)
        )
        tinySizes.forEach { (w, h) ->
            edgeConfigs.forEach { (edge, cfg) ->
                val rect = computePreviewEdgeBarRect(edge, cfg, w, h)
                if (!w.isFinite() || !h.isFinite() || w <= 1f || h <= 1f) {
                    assertNull(rect)
                } else {
                    assertNotNull(rect)
                    assertTrue(rect!!.width in 0f..w && rect.height in 0f..h)
                }
            }
            val ballGeom = computePreviewBallGeometry(
                SuspensionBallConfig(posXPercent = Float.NaN, posYPercent = Float.NaN, alpha = Float.NaN),
                canvasWidth = w,
                canvasHeight = h,
                minRadiusPx = 12f
            )
            if (!w.isFinite() || !h.isFinite() || w <= 1f || h <= 1f) {
                assertNull(ballGeom)
            } else {
                assertNotNull(ballGeom)
                assertTrue(ballGeom!!.radius.isFinite() && ballGeom.radius > 0f)
                assertTrue(ballGeom.centerX.isFinite() && ballGeom.centerY.isFinite())
            }
        }
    }

    @Test
    fun dragOverlayDraftState_preservesBaselinesAcrossSpotSwitchesSupportsCancelAndAlignsSafeArea() {
        val spotA = TriggerSpotConfig(id = "spot-a", name = "左入口", edge = TriggerPosition.LEFT, touchOffsetPercent = 30)
        val spotB = TriggerSpotConfig(id = "spot-b", name = "右入口", edge = TriggerPosition.RIGHT, touchOffsetPercent = 70)
        val draft = TriggerZoneOverlayDraftState(
            initialTrigger = TriggerConfig(),
            initialBall = SuspensionBallConfig(),
            initialTriggerSpots = listOf(spotA, spotB),
            multiSpotWritable = true
        )

        // Mutate A, switch to B, mutate B, switch back to A -> A's baseline MUST still be 30%.
        draft.updateSelectedTrigger { it.withTouchGeometry(offsetPercent = 80) }
        assertTrue(draft.hasChangesForSelected())
        draft.selectSpot(spotB.id)
        assertFalse(draft.hasChangesForSelected())
        draft.updateSelectedTrigger { it.withTouchGeometry(offsetPercent = 20) }
        assertTrue(draft.hasChangesForSelected())

        draft.selectSpot(spotA.id)
        assertTrue("Switching away and back must retain spot A baseline", draft.hasChangesForSelected())
        draft.resetSelected()
        assertFalse(draft.hasChangesForSelected())
        assertEquals(30, draft.effectiveTrigger.touchOffsetPercent)

        // Commit writes ONLY modified spot B (spot A was reset; cancel would call commit 0 times).
        val writtenIds = mutableListOf<String>()
        assertTrue(
            draft.commit(
                onUpdateTrigger = { error("Should not write single trigger in multi-spot mode") },
                onUpdateBall = { error("Should not write single ball in multi-spot mode") },
                onUpdateTriggerSpot = { id, transform ->
                    writtenIds += id
                    val updated = transform(spotB)
                    assertEquals(20, updated.touchOffsetPercent)
                    true
                }
            )
        )
        assertEquals(listOf(spotB.id), writtenIds)

        // SafeAreaInsets alignment: landscape cutout & portrait bottom mandatory gesture lift.
        val landscapeSafe = TriggerSafeAreaInsets(cutoutLeftPx = 96, cutoutRightPx = 84, isLandscape = true)
        val landCfg = TriggerConfig(triggerWay = TriggerWay.SLIDE, triggerPosition = TriggerPosition.LEFT)
        val runtimeLand = calculateEdgeTriggerWindowLayout(
            TriggerPosition.LEFT, 2400, 1080, 3f, landCfg, 0 to 0, 0, safeAreaInsets = landscapeSafe
        )
        val previewLand = computeTriggerZonePreviewGeometry(
            TriggerPosition.LEFT, 2400f, 1080f, 3f, landCfg, 0 to 0, safeAreaInsets = landscapeSafe
        )
        assertEquals(runtimeLand.x, previewLand.xPx.roundToInt())
        assertTrue("Expected landscape cutout offset applied", previewLand.xPx >= 96f)

        val bottomSafe = TriggerSafeAreaInsets(mandatoryBottomGesturePx = 72, isLandscape = false)
        val bottomCfg = TriggerConfig(
            triggerWay = TriggerWay.SLIDE,
            triggerPosition = TriggerPosition.BOTTOM,
            touchOffsetPercent = 50,
            touchHeightPercent = 30
        )
        val runtimeBottom = calculateEdgeTriggerWindowLayout(
            TriggerPosition.BOTTOM, 1080, 2400, 3f, bottomCfg, 0 to 0, 0, safeAreaInsets = bottomSafe
        )
        val previewBottom = computeTriggerZonePreviewGeometry(
            TriggerPosition.BOTTOM, 1080f, 2400f, 3f, bottomCfg, 0 to 0, safeAreaInsets = bottomSafe
        )
        assertEquals(2400 - runtimeBottom.height - runtimeBottom.y, previewBottom.yPx.roundToInt())
        assertTrue("Expected bottom bar lifted above home gesture bar", runtimeBottom.y > 0)
    }

    @Test
    fun materialYouContrastSliderDisabledDraftOcrCancelRaceScenarioAndProfileLimits_workDeterministically() = runBlocking {
        // P1: Material You WCAG AA contrast protection on low-contrast accents.
        val baseDark = resolveGmoColors(isDark = true)
        val tooDarkAccent = Color(0xFF1A1B1E)
        val darkHarmonized = harmonizeGmoColorsWithDynamicAccent(baseDark, tooDarkAccent, tooDarkAccent)
        assertTrue(wcagContrastRatio(darkHarmonized.accentText, baseDark.surfaceCard) >= 4.5f)
        assertTrue(wcagContrastRatio(darkHarmonized.accentFg, darkHarmonized.accent) >= 4.5f)

        val baseLight = resolveGmoColors(isDark = false)
        val tooLightAccent = Color(0xFFFFF59D)
        val lightHarmonized = harmonizeGmoColorsWithDynamicAccent(baseLight, tooLightAccent, tooLightAccent)
        assertTrue(wcagContrastRatio(lightHarmonized.accentText, baseLight.surfaceCard) >= 4.5f)
        assertTrue(wcagContrastRatio(lightHarmonized.accentFg, lightHarmonized.accent) >= 4.5f)

        // P1: WorkspaceSliderRow ignores stale draftValue immediately when disabled.
        val disabledDisplay = resolveWorkspaceSliderDisplay(
            enabled = false,
            value = 40f,
            draftValue = 88f,
            valueText = "40%",
            range = 0f..100f,
            valueTextFormatter = { "${it.toInt()}%" }
        )
        assertEquals(40f, disabledDisplay.first, 0.001f)
        assertEquals("40%", disabledDisplay.second)
        val enabledDisplay = resolveWorkspaceSliderDisplay(
            enabled = true,
            value = 40f,
            draftValue = 88f,
            valueText = "40%",
            range = 0f..100f,
            valueTextFormatter = { "${it.toInt()}%" }
        )
        assertEquals(88f, enabledDisplay.first, 0.001f)
        assertEquals("88%", enabledDisplay.second)

        // P1: OcrTaskSlotCoordinator cancel + immediate relaunch must NOT let task 1 clobber task 2.
        val coordinator = OcrTaskSlotCoordinator(this)
        val task1Started = CompletableDeferred<Unit>()
        val allowTask1Cleanup = CompletableDeferred<Unit>()
        val task2Release = CompletableDeferred<Unit>()
        assertTrue(
            coordinator.launch { reportProgress ->
                reportProgress(0.2f, "task1-20%")
                task1Started.complete(Unit)
                try {
                    CompletableDeferred<Unit>().await()
                } finally {
                    withContext(NonCancellable) {
                        allowTask1Cleanup.await()
                        reportProgress(0.99f, "stale-task1")
                    }
                }
                "task1-done"
            }
        )
        task1Started.await()
        coordinator.cancel()
        assertTrue(
            coordinator.launch { reportProgress ->
                reportProgress(0.5f, "task2-50%")
                task2Release.await()
                "task2-done"
            }
        )
        yield()
        assertTrue(coordinator.isBusy)
        assertEquals("task2-50%", coordinator.progressText)

        // Now let task 1 unwind its NonCancellable cleanup & finally block.
        allowTask1Cleanup.complete(Unit)
        yield()
        yield()
        assertTrue("Task 1 cleanup must not clear Task 2 busy state", coordinator.isBusy)
        assertEquals("task2-50%", coordinator.progressText)
        assertEquals("", coordinator.statusText)

        task2Release.complete(Unit)
        yield()
        yield()
        assertFalse(coordinator.isBusy)
        assertEquals("task2-done", coordinator.statusText)

        // P1: Scenario duplicate composite keys stay unique and write failure preserves form draft.
        val dupRule = ScenarioModeItem("com.dup", "DupApp", systemCondition = ScenarioSystemCondition.CHARGING)
        assertNotEquals(scenarioRuleListItemKey(0, dupRule), scenarioRuleListItemKey(1, dupRule))
        var formClosed = false
        var errorShown = false
        assertFalse(applyScenarioRuleWriteOutcome(saved = false, onSuccess = { formClosed = true }, onFailure = { errorShown = true }))
        assertFalse(formClosed)
        assertTrue(errorShown)

        // P1: Spotlight dirty prefix without trailing space duplicate detection & case-insensitive deletion.
        val dirtyPrefixes = listOf(CustomSpotlightPrefix("xhs", "小红书", "https://s.example.com?q={q}"))
        assertNotNull(validateSpotlightPrefixInput("XHS", "重复", "https://s.example.com?q={q}", dirtyPrefixes).prefixError)
        assertTrue(removeSpotlightPrefixFromList(dirtyPrefixes, "XHS ").isEmpty())

        // P1: Repository/ConfigProfileOperations 32-char upper bound enforcement.
        val profiles = listOf(ConfigProfile(id = "work", name = "工作模式"))
        assertNull(ConfigProfileOperations.rename(profiles, "work", "a".repeat(33), 500L))
        assertNotNull(ConfigProfileOperations.rename(profiles, "work", "a".repeat(32), 500L))
        assertNotNull(ConfigProfileOperations.validateProfileName("a".repeat(33), profiles))
    }

    @Test
    fun legacyStateV5TriggerBoundsAndModeProfiles_migrateAndNormalizeWithoutCrashing() {
        // Pre-v2 legacy state_v5.json with old valid minimumSwipeDistanceDp (12..15), touchAlpha=0f,
        // out-of-range geometry/timeout, and dirty modeProfiles must decode & pass full validation cleanly.
        for (legacyDist in 12..15) {
            val legacyJson = """
                {
                  "triggerConfig": {
                    "triggerWay": "SLIDE",
                    "minimumSwipeDistanceDp": $legacyDist,
                    "touchWidthPercent": 0,
                    "touchHeightPercent": 150,
                    "touchOffsetPercent": -5,
                    "touchAlpha": 0.0,
                    "secondSlideTimeoutMs": 100,
                    "sidePullHorizontalOffsetDp": 260,
                    "modeProfiles": {
                      "SLIDE": {
                        "minimumSwipeDistanceDp": $legacyDist,
                        "touchWidthPercent": 99,
                        "touchHeightPercent": 1,
                        "touchOffsetPercent": 140,
                        "touchAlpha": 0.0,
                        "secondSlideTimeoutMs": 9999,
                        "sidePullHorizontalOffsetDp": -20
                      },
                      "SIDE_PULLDOWN": {
                        "triggerPosition": "BOTTOM",
                        "minimumSwipeDistanceDp": 12
                      }
                    }
                  },
                  "pages": [{"id": "p1", "name": "主页", "components": []}]
                }
            """.trimIndent()
            val decoded = ConfigurationCodec.decodeValidatedState(legacyJson)
            ConfigurationStateValidator.validateFullState(decoded)

            assertEquals(MIN_TRIGGER_SWIPE_DP, decoded.triggerConfig.minimumSwipeDistanceDp)
            assertEquals(MIN_TOUCH_WIDTH_PERCENT, decoded.triggerConfig.touchWidthPercent)
            assertEquals(MAX_TOUCH_HEIGHT_PERCENT, decoded.triggerConfig.touchHeightPercent)
            assertEquals(MIN_TOUCH_OFFSET_PERCENT, decoded.triggerConfig.touchOffsetPercent)
            assertEquals(MIN_TOUCH_ALPHA, decoded.triggerConfig.touchAlpha, 0.001f)
            assertEquals(MIN_SECOND_SLIDE_TIMEOUT_MS, decoded.triggerConfig.secondSlideTimeoutMs)
            assertEquals(MAX_SIDE_PULL_OFFSET_DP, decoded.triggerConfig.sidePullHorizontalOffsetDp)

            val slideProfile = decoded.triggerConfig.modeProfiles.getValue("SLIDE")
            assertEquals(MIN_TRIGGER_SWIPE_DP, slideProfile.minimumSwipeDistanceDp)
            assertEquals(MAX_TOUCH_WIDTH_PERCENT, slideProfile.touchWidthPercent)
            assertEquals(MIN_TOUCH_HEIGHT_PERCENT, slideProfile.touchHeightPercent)
            assertEquals(MAX_TOUCH_OFFSET_PERCENT, slideProfile.touchOffsetPercent)
            assertEquals(MIN_TOUCH_ALPHA, slideProfile.touchAlpha, 0.001f)
            assertEquals(MAX_SECOND_SLIDE_TIMEOUT_MS, slideProfile.secondSlideTimeoutMs)
            assertEquals(MIN_SIDE_PULL_OFFSET_DP, slideProfile.sidePullHorizontalOffsetDp)

            val sidePullProfile = decoded.triggerConfig.modeProfiles.getValue("SIDE_PULLDOWN")
            assertEquals(TriggerPosition.LEFT, sidePullProfile.triggerPosition)
            assertEquals(MIN_TRIGGER_SWIPE_DP, sidePullProfile.minimumSwipeDistanceDp)
        }

        // Switching into a mode profile with legacy minimumSwipeDistanceDp=12 must clamp before activating.
        val rawWithLegacyProfile = TriggerConfig(
            triggerWay = TriggerWay.SECOND_SLIDE,
            modeProfiles = mapOf(
                TriggerWay.SLIDE.name to EdgeTriggerModeProfile(
                    minimumSwipeDistanceDp = 12,
                    touchAlpha = 0f,
                    touchWidthPercent = 0
                )
            )
        )
        val switched = TriggerModeProfilePolicy.switchTriggerWay(rawWithLegacyProfile, TriggerWay.SLIDE)
        assertEquals(MIN_TRIGGER_SWIPE_DP, switched.minimumSwipeDistanceDp)
        assertEquals(MIN_TOUCH_ALPHA, switched.touchAlpha, 0.001f)
        assertEquals(MIN_TOUCH_WIDTH_PERCENT, switched.touchWidthPercent)
    }

    @Test
    fun secondaryBallHaptics_preservesExplicitOverrideInheritsNullAndEliminatesFieldCrossTalk() {
        val initialBall = SuspensionBallConfig(vibrate = true, useSystemVibrate = false)
        val primarySpot = TriggerSpotConfig(
            id = PRIMARY_BALL_SPOT_ID,
            spotType = TriggerSpotType.FLOATING_BALL,
            vibrate = true,
            useSystemVibrate = false
        )
        val explicitSecondary = TriggerSpotConfig(
            id = "ball-explicit",
            spotType = TriggerSpotType.FLOATING_BALL,
            vibrate = false,
            useSystemVibrate = true
        )
        val inheritingSecondary = TriggerSpotConfig(
            id = "ball-inherit",
            spotType = TriggerSpotType.FLOATING_BALL,
            vibrate = null,
            useSystemVibrate = null
        )
        val state = GlobalMinusOneState(
            suspensionBallConfig = initialBall,
            triggerSpots = listOf(primarySpot, explicitSecondary, inheritingSecondary)
        )

        // 1. Toggle ONLY global useSystemVibrate (false -> true):
        //    - primary updates only useSystemVibrate (no vibrate cross-talk)
        //    - explicitSecondary keeps vibrate=false and useSystemVibrate=true untouched
        //    - inheritingSecondary stays null so runtime projection follows updated global useSystemVibrate=true
        val afterSysToggle = applySuspensionBallConfigUpdate(state) { it.copy(useSystemVibrate = true) }
        val p1 = afterSysToggle.triggerSpots.first { it.id == PRIMARY_BALL_SPOT_ID }
        val e1 = afterSysToggle.triggerSpots.first { it.id == explicitSecondary.id }
        val i1 = afterSysToggle.triggerSpots.first { it.id == inheritingSecondary.id }
        assertEquals(true, p1.vibrate)
        assertNull("Primary ball resets changed global useSystemVibrate to null for dynamic inheritance", p1.useSystemVibrate)
        assertTrue(spotToSuspensionBallConfig(p1, afterSysToggle.suspensionBallConfig).useSystemVibrate)
        assertEquals(false, e1.vibrate)
        assertEquals(true, e1.useSystemVibrate)
        assertNull(i1.vibrate)
        assertNull(i1.useSystemVibrate)
        val projectedInherit1 = spotToSuspensionBallConfig(i1, afterSysToggle.suspensionBallConfig)
        assertTrue(projectedInherit1.vibrate)
        assertTrue(projectedInherit1.useSystemVibrate)

        // 2. Toggle ONLY global vibrate (true -> false) while primary has explicit useSystemVibrate=false override:
        val primaryCustomSys = afterSysToggle.copy(
            triggerSpots = afterSysToggle.triggerSpots.map {
                if (it.id == PRIMARY_BALL_SPOT_ID) it.copy(useSystemVibrate = false) else it
            }
        )
        val afterVibrateToggle = applySuspensionBallConfigUpdate(primaryCustomSys) { it.copy(vibrate = false) }
        val p2 = afterVibrateToggle.triggerSpots.first { it.id == PRIMARY_BALL_SPOT_ID }
        val e2 = afterVibrateToggle.triggerSpots.first { it.id == explicitSecondary.id }
        val i2 = afterVibrateToggle.triggerSpots.first { it.id == inheritingSecondary.id }
        assertNull("Primary ball resets changed global vibrate to null for dynamic inheritance", p2.vibrate)
        assertFalse(spotToSuspensionBallConfig(p2, afterVibrateToggle.suspensionBallConfig).vibrate)
        assertEquals(false, p2.useSystemVibrate)
        assertEquals(false, e2.vibrate)
        assertEquals(true, e2.useSystemVibrate)
        val projectedExplicit2 = spotToSuspensionBallConfig(e2, afterVibrateToggle.suspensionBallConfig)
        assertFalse(projectedExplicit2.vibrate)
        assertTrue(projectedExplicit2.useSystemVibrate)
        assertNull(i2.vibrate)
        assertNull(i2.useSystemVibrate)
        val projectedInherit2 = spotToSuspensionBallConfig(i2, afterVibrateToggle.suspensionBallConfig)
        assertFalse(projectedInherit2.vibrate)
        assertTrue(projectedInherit2.useSystemVibrate)

        // 3. Toggle global vibrate back (false -> true): explicitSecondary MUST still stay false (not overwritten!).
        val afterVibrateRestore = applySuspensionBallConfigUpdate(afterVibrateToggle) { it.copy(vibrate = true) }
        val e3 = afterVibrateRestore.triggerSpots.first { it.id == explicitSecondary.id }
        val i3 = afterVibrateRestore.triggerSpots.first { it.id == inheritingSecondary.id }
        assertEquals(false, e3.vibrate)
        assertEquals(true, e3.useSystemVibrate)
        assertTrue(spotToSuspensionBallConfig(i3, afterVibrateRestore.suspensionBallConfig).vibrate)
    }

    @Test
    fun endpointUrlPolicyAndWebDavStatusLine_stripUserInfoAndRejectEmptyUserInfoQueryFragment() {
        // Empty userInfo / query / fragment must all be rejected when rejectUserInfoAndQuery = true.
        listOf(
            "http://@127.0.0.1/dav",
            "https://@dav.example.com/dav",
            "http://   @127.0.0.1/dav",
            "http://user:pass@127.0.0.1/dav",
            "http://127.0.0.1/dav?",
            "https://dav.example.com/dav#",
            "https://dav.example.com/dav?#",
            "http://127.0.0.1/dav?a=1",
            "https://dav.example.com/dav#section"
        ).forEach { badUrl ->
            assertTrue(
                "Expected EndpointUrlPolicy to reject: $badUrl",
                EndpointUrlPolicy.validateSyntactic(
                    rawUrl = badUrl,
                    invalidUrlMessage = "invalid",
                    publicHttpsMessage = "https",
                    rejectUserInfoAndQuery = true
                ).isFailure
            )
            assertTrue(
                "Expected WebDavEncryptedArchiveCodec to reject: $badUrl",
                WebDavEncryptedArchiveCodec.validateWebDavBaseUrl(badUrl).isFailure
            )
        }

        // Redirect target with empty userInfo must also be blocked.
        assertTrue(
            WebDavEncryptedArchiveCodec.verifySameOriginRedirect(
                URL("https://dav.example.com/dav"),
                URL("https://@dav.example.com/dav/")
            ).isFailure
        )

        // Safe display formatting strips credentials, query, and fragment for valid, IPv6, and malformed legacy URLs.
        assertEquals(
            "https://dav.example.com:8443/dav",
            EndpointUrlPolicy.formatForSafeDisplay("https://alice:s3cr3t@dav.example.com:8443/dav?token=xyz#top")
        )
        assertEquals(
            "http://[::1]:8080/dav",
            EndpointUrlPolicy.formatForSafeDisplay("http://admin:pass@[::1]:8080/dav?k=1")
        )
        assertEquals(
            "http://127.0.0.1/dav",
            EndpointUrlPolicy.formatForSafeDisplay("http://@127.0.0.1/dav?")
        )
        assertEquals(
            "https://dav.example.com/dav",
            EndpointUrlPolicy.formatForSafeDisplay("https://alice:p@ss word@dav.example.com/dav?secret=1#frag")
        )

        // CloudSyncCommonUi.resolveWebDavStatusLine never leaks legacy userInfo/query/fragment.
        val legacyConfig = WebDavSyncConfig(
            serverUrl = "https://alice:topSecret123@dav.example.com/dav?key=leak#frag",
            encryptionPassphrase = "strong-passphrase"
        )
        val statusLine = resolveWebDavStatusLine(legacyConfig)
        assertTrue(statusLine.startsWith("https://dav.example.com/dav"))
        assertFalse(statusLine.contains("alice"))
        assertFalse(statusLine.contains("topSecret123"))
        assertFalse(statusLine.contains("key=leak"))
        assertFalse(statusLine.contains("#frag"))
    }
}
