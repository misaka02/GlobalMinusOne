package com.example.globalminusone.ui.panel

import android.content.ActivityNotFoundException
import android.view.Gravity
import android.view.WindowManager
import com.example.globalminusone.data.AppAppearanceOverride
import com.example.globalminusone.data.OverlayWindowLayer
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardRuntime
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.policy.AppQuickSearchMatcher
import com.example.globalminusone.data.policy.IndexedSearchApp
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.TriggerSpotType
import com.example.globalminusone.data.policy.edgeSpotSlotKey
import com.example.globalminusone.service.overlay.EdgeTriggerWindowLayout
import com.example.globalminusone.service.overlay.ManagedOverlaySlot
import com.example.globalminusone.service.overlay.ScenarioAdjustmentTracker
import com.example.globalminusone.service.overlay.ScenarioDimensionOwnership
import com.example.globalminusone.service.overlay.ScenarioPendingRestore
import com.example.globalminusone.service.overlay.ScenarioRestorePersistence
import com.example.globalminusone.service.overlay.buildOverlayLayerStatus
import com.example.globalminusone.service.overlay.computeBallPercentFromWindowOrigin
import com.example.globalminusone.service.overlay.evictOverlaySlots
import com.example.globalminusone.service.overlay.resolveActiveTriggerSlotWindowTypes
import com.example.globalminusone.service.overlay.resolveEdgeTriggerWindowGravity
import com.example.globalminusone.service.overlay.shouldRefreshEdgeTriggerWindowLayout
import com.example.globalminusone.system.InstalledAppInfo
import com.example.globalminusone.system.media.RadioController
import com.example.globalminusone.system.privilege.AppShellResult
import com.example.globalminusone.system.privilege.RootCommandResult
import com.example.globalminusone.system.privilege.RootStatus
import com.example.globalminusone.system.privilege.ShellExecutionStatus
import com.example.globalminusone.data.policy.ShellExecutionMode
import com.example.globalminusone.ui.PlatformPinyinProvider
import com.example.globalminusone.ui.panel.cards.AppLetterGroup
import com.example.globalminusone.ui.panel.cards.formatShellExecutionStatus
import com.example.globalminusone.ui.panel.cards.rebuildAppGroupsWithDisplayNames
import com.example.globalminusone.ui.panel.cards.resolveRootAuthOutcome
import com.example.globalminusone.ui.panel.cards.resolveShizukuAuthOutcome
import com.example.globalminusone.ui.panel.customcard.addCustomCardComponent
import com.example.globalminusone.ui.panel.gesture.buildUniqueLazyKeys
import com.example.globalminusone.ui.panel.keyboard.KeyboardCandidateEntry
import com.example.globalminusone.ui.panel.keyboard.KeyboardLauncherRecencyStore
import com.example.globalminusone.ui.panel.keyboard.KeyboardSharedAppIndexCache
import com.example.globalminusone.ui.panel.keyboard.applyFloatingPodHexChange
import com.example.globalminusone.ui.panel.keyboard.isFloatingPodHexInputInvalid
import com.example.globalminusone.ui.panel.keyboard.resolveSlidePreviewBubbleOffset
import com.example.globalminusone.ui.panel.layout.gridEmptyCellKey
import com.example.globalminusone.ui.settings.CloudBusyGate
import com.example.globalminusone.ui.settings.WebDavAutoSyncToggleGuard
import com.example.globalminusone.ui.settings.resolveNativeBackupRestoreFailure
import com.example.globalminusone.ui.settings.resolveNativeBackupRestoreGuardRejection
import com.example.globalminusone.ui.settings.resolveSpotlightLabelError
import com.example.globalminusone.ui.settings.shouldShowBottomBarSearchButton
import com.example.globalminusone.ui.settings.startActivitySafelyForExternalUrl
import com.example.globalminusone.ui.settings.validateSpotlightPrefixInput
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class Step93dWave3RemainingAuditTest {

    @Test
    fun bottomBarSearchButton_remainsEnabledAlongsideTopHeaderSearch() {
        assertTrue(shouldShowBottomBarSearchButton(topHeaderHasSearch = true))
        assertTrue(shouldShowBottomBarSearchButton(topHeaderHasSearch = false))
    }

    @Test
    fun multiSpotOverlayLayerStatus_expandsBothEdgesAndAlignsBySlotKey() {
        val bothEdgeSpot = TriggerSpotConfig(
            id = "primary_edge",
            enabled = true,
            spotType = TriggerSpotType.EDGE_BAR,
            edge = TriggerPosition.BOTH
        )
        val ballSpot = TriggerSpotConfig(
            id = "ball_1",
            enabled = true,
            spotType = TriggerSpotType.FLOATING_BALL
        )
        val spots = listOf(bothEdgeSpot, ballSpot)

        val accType = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        val appType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

        // Right edge degraded to APPLICATION_OVERLAY while left edge is ACCESSIBILITY_OVERLAY.
        val degradedTypes = resolveActiveTriggerSlotWindowTypes(
            enabledSpots = spots,
            edgeSlotTypes = linkedMapOf(
                edgeSpotSlotKey("primary_edge", TriggerPosition.RIGHT) to appType,
                edgeSpotSlotKey("primary_edge", TriggerPosition.LEFT) to accType
            ),
            ballSlotTypes = mapOf("ball_1" to accType)
        )
        assertEquals(listOf<Int?>(accType, appType, accType), degradedTypes)
        val degradedStatus = buildOverlayLayerStatus(
            requestedAccessibilityLayer = true,
            accessibilityConnected = true,
            panelWindowType = accType,
            activeTriggerTypes = degradedTypes,
            lastError = null
        )
        assertEquals(OverlayWindowLayer.APPLICATION, degradedStatus.triggerLayer)

        // Second edge slot missing (null) must report UNREGISTERED rather than ACCESSIBILITY.
        val missingRightTypes = resolveActiveTriggerSlotWindowTypes(
            enabledSpots = spots,
            edgeSlotTypes = mapOf(edgeSpotSlotKey("primary_edge", TriggerPosition.LEFT) to accType),
            ballSlotTypes = mapOf("ball_1" to accType)
        )
        assertEquals(listOf<Int?>(accType, null, accType), missingRightTypes)
        val missingStatus = buildOverlayLayerStatus(
            requestedAccessibilityLayer = true,
            accessibilityConnected = true,
            panelWindowType = accType,
            activeTriggerTypes = missingRightTypes,
            lastError = null
        )
        assertEquals(OverlayWindowLayer.UNREGISTERED, missingStatus.triggerLayer)
    }

    @Test
    fun managedOverlaySlot_abortsSyncOnNonIaeRemoveFailureToPreventZombieDuplicateWindow() {
        val slot = ManagedOverlaySlot<Any, String>("default-wm")
        var addCalls = 0
        val firstView = slot.sync(
            highestOverlay = false,
            accessibilityAvailable = true,
            resolveAccessibilityManager = { "acc-wm" },
            createView = { Any() },
            add = { _, _, _ -> addCalls++ },
            update = { _, _, _ -> },
            removeImmediate = { _, _ -> }
        )
        assertNotNull(firstView)
        assertEquals(1, addCalls)

        val failures = mutableListOf<Throwable>()
        val migrated = slot.sync(
            highestOverlay = true,
            accessibilityAvailable = true,
            resolveAccessibilityManager = { "acc-wm" },
            createView = { Any() },
            add = { _, _, _ -> addCalls++ },
            update = { _, _, _ -> },
            removeImmediate = { _, _ -> throw IllegalStateException("wm busy") },
            onFailure = { failures += it }
        )
        assertNull(migrated)
        assertEquals(1, addCalls)
        assertSame(firstView, slot.view)
        assertEquals("default-wm", slot.registeredManager)
        assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, slot.registeredType)
        assertEquals(1, failures.size)

        // IllegalArgumentException (already detached) still clears and adds replacement cleanly.
        val recovered = slot.sync(
            highestOverlay = true,
            accessibilityAvailable = true,
            resolveAccessibilityManager = { "acc-wm" },
            createView = { Any() },
            add = { _, _, _ -> addCalls++ },
            update = { _, _, _ -> },
            removeImmediate = { _, _ -> throw IllegalArgumentException("not attached") }
        )
        assertNotNull(recovered)
        assertEquals(2, addCalls)
        assertEquals(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, slot.registeredType)
    }

    @Test
    fun edgeTriggerWindowLayout_checksWidthDeltaAndUsesPhysicalLeftGravity() {
        val current = EdgeTriggerWindowLayout(width = 24, height = 200, x = 0, y = 100)
        assertFalse(shouldRefreshEdgeTriggerWindowLayout(current, current.copy()))
        assertTrue(shouldRefreshEdgeTriggerWindowLayout(current, current.copy(width = 36)))
        assertTrue(shouldRefreshEdgeTriggerWindowLayout(null, current))

        assertEquals(Gravity.LEFT or Gravity.TOP, resolveEdgeTriggerWindowGravity(TriggerPosition.TOP))
        assertEquals(Gravity.LEFT or Gravity.BOTTOM, resolveEdgeTriggerWindowGravity(TriggerPosition.BOTTOM))
        assertEquals(Gravity.LEFT or Gravity.TOP, resolveEdgeTriggerWindowGravity(TriggerPosition.LEFT))
    }

    @Test
    fun scenarioAdjustmentTracker_clearsProvisionalSnapshotWhenWriteThrows() {
        var persisted: ScenarioPendingRestore? = null
        val store = object : ScenarioRestorePersistence {
            override fun save(snapshot: ScenarioPendingRestore) { persisted = snapshot }
            override fun load(): ScenarioPendingRestore? = persisted
            override fun clear() { persisted = null }
        }
        val tracker = ScenarioAdjustmentTracker(store)

        var threw = false
        try {
            tracker.apply(
                pkg = "com.example.game",
                volumeTarget = 20,
                brightnessTarget = -1,
                readVolume = { 60 },
                writeVolume = { throw IllegalStateException("audio service crashed") },
                readBrightness = { 50 },
                writeBrightness = { true }
            )
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue(threw)
        assertNull(persisted)
        assertFalse(tracker.hasPendingPersistedRestore())
    }

    @Test
    fun suspensionBallPercent_sanitizesNonFiniteDensityAndZeroRadius() {
        val (nanX, nanY) = computeBallPercentFromWindowOrigin(
            windowX = 120,
            windowY = 300,
            screenWidth = 1080,
            screenHeight = 2400,
            radiusDp = 0,
            density = Float.NaN
        )
        assertTrue(nanX.isFinite() && nanX in 0f..1f)
        assertTrue(nanY.isFinite() && nanY in 0f..1f)

        val (negX, negY) = computeBallPercentFromWindowOrigin(
            windowX = 50,
            windowY = 50,
            screenWidth = 1080,
            screenHeight = 2400,
            radiusDp = -10,
            density = -2f
        )
        assertTrue(negX.isFinite() && negX in 0f..1f)
        assertTrue(negY.isFinite() && negY in 0f..1f)
    }

    @Test
    fun gridEmptyCellKey_producesUniqueKeysBeyond32Columns() {
        assertNotEquals(gridEmptyCellKey(row = 0, col = 32), gridEmptyCellKey(row = 1, col = 0))
        val keys = HashSet<Long>()
        for (row in 0 until 16) {
            for (col in 0 until 64) {
                assertTrue("Duplicate key at ($row, $col)", keys.add(gridEmptyCellKey(row, col)))
            }
        }
        assertEquals(16 * 64, keys.size)
    }

    @Test
    fun duplicateComponentAndSearchIds_areDeduplicatedForLazyKeys() {
        val duplicateIds = listOf("card-1", "card-2", "card-1", "card-1", "")
        val unique = buildUniqueLazyKeys(duplicateIds) { it }
        assertEquals(duplicateIds.size, unique.size)
        assertEquals(duplicateIds.size, unique.toSet().size)
    }

    @Test
    fun floatingPodHexChange_normalizesTrailingSpaceAndEightDigitHexConsistently() {
        val oldColor = 0xFF000000L

        val (trimmedDisplay, trimmedColor) = applyFloatingPodHexChange("  #1E222B  ", oldColor)
        assertEquals("#1E222B", trimmedDisplay)
        assertEquals(0xFF1E222BL, trimmedColor)
        assertFalse(isFloatingPodHexInputInvalid(trimmedDisplay))

        val (eightDigitDisplay, eightDigitColor) = applyFloatingPodHexChange("#1E222BFF", oldColor)
        assertEquals("#1E222B", eightDigitDisplay)
        assertEquals(0xFF1E222BL, eightDigitColor)
        assertFalse(isFloatingPodHexInputInvalid(eightDigitDisplay))

        val (invalidDisplay, preservedColor) = applyFloatingPodHexChange("#12GG56", oldColor)
        assertEquals("#12GG56", invalidDisplay)
        assertEquals(oldColor, preservedColor)
        assertTrue(isFloatingPodHexInputInvalid(invalidDisplay))

        val (blankDisplay, clearedColor) = applyFloatingPodHexChange("   ", oldColor)
        assertEquals("", blankDisplay)
        assertNull(clearedColor)
        assertFalse(isFloatingPodHexInputInvalid(blankDisplay))
    }

    @Test
    fun slidePreviewBubbleOffset_clampsTopToZeroOnTopRowAndShortCards() {
        val topRow = resolveSlidePreviewBubbleOffset(
            hoveredCenterX = 10f,
            hoveredTop = 8f,
            bubbleWidthPx = 72,
            bubbleHeightPx = 72,
            containerWidthPx = 300,
            liftGapPx = 12f
        )
        assertEquals(0, topRow.y)
        assertEquals(0, topRow.x)

        val rightEdge = resolveSlidePreviewBubbleOffset(
            hoveredCenterX = 295f,
            hoveredTop = 120f,
            bubbleWidthPx = 72,
            bubbleHeightPx = 40,
            containerWidthPx = 300,
            liftGapPx = 10f
        )
        assertEquals(228, rightEdge.x)
        assertEquals(70, rightEdge.y)

        val nanSafe = resolveSlidePreviewBubbleOffset(
            hoveredCenterX = Float.NaN,
            hoveredTop = Float.NaN,
            bubbleWidthPx = 72,
            bubbleHeightPx = 40,
            containerWidthPx = 300,
            liftGapPx = Float.NaN
        )
        assertEquals(0, nanSafe.x)
        assertEquals(0, nanSafe.y)
    }

    @Test
    fun addCustomCardComponent_propagatesRejectionSoCallerDoesNotClosePrematurely() {
        val manifest = CustomCardManifest(
            id = "sample-card",
            name = "示例卡片",
            runtime = CustomCardRuntime.DECLARATIVE,
            defaultW = 8,
            defaultH = 6
        )
        var receivedTitle = ""
        val rejected = addCustomCardComponent(manifest) { item, _ ->
            receivedTitle = item.title
            false
        }
        assertFalse(rejected)
        assertEquals("示例卡片", receivedTitle)

        val accepted = addCustomCardComponent(manifest) { _, _ -> true }
        assertTrue(accepted)
    }

    @Test
    fun radioAuthOutcome_switchesBackendOnlyAfterAuthorizationGranted() {
        val shizukuDenied = resolveShizukuAuthOutcome(granted = false)
        assertNull(shizukuDenied.nextBackend)
        assertTrue(shizukuDenied.message.isNotBlank())

        val shizukuGranted = resolveShizukuAuthOutcome(granted = true)
        assertEquals(RadioController.Backend.SHIZUKU, shizukuGranted.nextBackend)

        val rootDenied = resolveRootAuthOutcome(
            RootCommandResult(RootStatus.Denied, 1, "", "", "用户拒绝了 Root 授权")
        )
        assertNull(rootDenied.nextBackend)
        assertEquals("用户拒绝了 Root 授权", rootDenied.message)

        val rootTimedOut = resolveRootAuthOutcome(
            RootCommandResult(RootStatus.TimedOut, null, "", "", "")
        )
        assertNull(rootTimedOut.nextBackend)
        assertTrue(rootTimedOut.message.isNotBlank())

        val rootGranted = resolveRootAuthOutcome(
            RootCommandResult(RootStatus.Granted, 0, "ok", "", "已授权")
        )
        assertEquals(RadioController.Backend.ROOT, rootGranted.nextBackend)
    }

    @Test
    fun indexedAppDrawer_rebuildsGroupsUsingCustomDisplayNameOverrides() {
        val alpha = InstalledAppInfo(packageName = "com.example.alpha", label = "Alpha", icon = null)
        val beta = InstalledAppInfo(packageName = "com.example.beta", label = "Beta", icon = null)
        val baseGroups = listOf(
            AppLetterGroup("A", listOf(alpha)),
            AppLetterGroup("B", listOf(beta))
        )
        val overrides = mapOf("com.example.alpha" to AppAppearanceOverride(displayName = "Zeta"))
        val rebuilt = rebuildAppGroupsWithDisplayNames(baseGroups, overrides) { label ->
            label.firstOrNull()?.uppercaseChar()?.toString() ?: "#"
        }
        assertEquals(listOf("B", "Z"), rebuilt.map { it.letter })
        assertEquals("Zeta", rebuilt.last().apps.single().label)

        // Blank overrides short-circuit to original groups without work.
        val unchanged = rebuildAppGroupsWithDisplayNames(
            baseGroups,
            mapOf("com.example.alpha" to AppAppearanceOverride(displayName = "   "))
        ) { "#" }
        assertSame(baseGroups, unchanged)
    }

    @Test
    fun nativeBackupRestoreOutcomes_closePendingOptionsDialogToAvoidStackedModals() {
        val guardOutcome = resolveNativeBackupRestoreGuardRejection()
        assertFalse(guardOutcome.keepPendingDialogOpen)
        assertTrue(guardOutcome.message.contains("解锁布局"))

        val failureOutcome = resolveNativeBackupRestoreFailure(IllegalStateException("校验失败"))
        assertFalse(failureOutcome.keepPendingDialogOpen)
        assertEquals("校验失败", failureOutcome.message)

        val emptyMsgFailure = resolveNativeBackupRestoreFailure(IllegalStateException(""))
        assertFalse(emptyMsgFailure.keepPendingDialogOpen)
        assertEquals("恢复失败", emptyMsgFailure.message)
    }

    @Test
    fun cloudBusyGateAndExternalBrowserHelper_guardConcurrentDeletesAndSecurityException() = runBlocking {
        val gate = CloudBusyGate()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            // Not loaded (canStart = false) must reject without running.
            assertFalse(gate.tryLaunch(scope, canStart = false, onBusyChanged = {}) {})

            val blocker = CompletableDeferred<Unit>()
            var busyState = false
            assertTrue(
                gate.tryLaunch(scope, canStart = true, onBusyChanged = { busyState = it }) {
                    blocker.await()
                }
            )
            assertTrue(busyState)

            // Concurrent delete attempt while busy must return false so dialog does not silently close.
            assertFalse(gate.tryLaunch(scope, canStart = true, onBusyChanged = {}) {})

            blocker.complete(Unit)
            assertFalse(busyState)

            // Once released, subsequent operation succeeds.
            var secondRan = false
            assertTrue(
                gate.tryLaunch(scope, canStart = true, onBusyChanged = { busyState = it }) {
                    secondRan = true
                }
            )
            assertTrue(secondRan)
        } finally {
            scope.cancel()
        }

        assertTrue(startActivitySafelyForExternalUrl { })
        assertFalse(startActivitySafelyForExternalUrl { throw ActivityNotFoundException("no browser") })
        assertFalse(startActivitySafelyForExternalUrl { throw SecurityException("blocked by policy") })
    }

    @Test
    fun spotlightLabelError_becomesVisibleWhenOtherFieldsEnteredBeforeSubmit() {
        val pristineValidation = validateSpotlightPrefixInput("", "", "", emptyList())
        assertNull(resolveSpotlightLabelError("", "", "", attemptedSubmit = false, validation = pristineValidation))

        val missingLabelValidation = validateSpotlightPrefixInput(
            prefixInput = "gh",
            labelInput = "",
            templateInput = "https://github.com/search?q={q}",
            existing = emptyList()
        )
        assertFalse(missingLabelValidation.isValid)
        val shownError = resolveSpotlightLabelError(
            prefixInput = "gh",
            labelInput = "",
            templateInput = "https://github.com/search?q={q}",
            attemptedSubmit = false,
            validation = missingLabelValidation
        )
        assertNotNull(shownError)
    }

    @Test
    fun webDavAutoSyncToggleGuard_ignoresStaleFailuresAfterNewerToggleSucceeds() {
        val guard = WebDavAutoSyncToggleGuard()
        val tokenOnSlowFail = guard.nextToken()
        val tokenOffFastFail = guard.nextToken()
        val tokenOnSuccess = guard.nextToken()

        // Current UI state is ON (from tokenOnSuccess). Older failed callbacks must NOT roll back.
        assertFalse(guard.shouldApplyRollback(tokenOffFastFail, currentChecked = true, failedTarget = false))
        assertFalse(guard.shouldApplyRollback(tokenOnSlowFail, currentChecked = true, failedTarget = true))

        // Only the latest token matching currentChecked is eligible to roll back.
        assertTrue(guard.shouldApplyRollback(tokenOnSuccess, currentChecked = true, failedTarget = true))
        assertFalse(guard.shouldApplyRollback(tokenOnSuccess, currentChecked = false, failedTarget = true))
    }

    @Test
    fun overlaySlotEviction_retainsFailedSlotsUntilRemovalSucceedsToPreventZombieWindows() {
        val leftSlot = ManagedOverlaySlot<Any, String>("default-wm")
        val rightSlot = ManagedOverlaySlot<Any, String>("default-wm")
        var addCalls = 0
        val leftView = leftSlot.sync(
            highestOverlay = false,
            accessibilityAvailable = false,
            resolveAccessibilityManager = { null },
            createView = { Any() },
            add = { _, _, _ -> addCalls++ },
            update = { _, _, _ -> },
            removeImmediate = { _, _ -> }
        )!!
        val rightView = rightSlot.sync(
            highestOverlay = false,
            accessibilityAvailable = false,
            resolveAccessibilityManager = { null },
            createView = { Any() },
            add = { _, _, _ -> addCalls++ },
            update = { _, _, _ -> },
            removeImmediate = { _, _ -> }
        )!!
        assertEquals(2, addCalls)

        val slots = linkedMapOf("spot:LEFT" to leftSlot, "spot:RIGHT" to rightSlot)
        var failRightRemove = true

        // Selective eviction (e.g. RIGHT spot disabled) fails with non-IAE -> must retain slot in map!
        val retainedSelective = evictOverlaySlots(slots, shouldRemove = { it != "spot:LEFT" }) { slot ->
            slot.remove(removeImmediate = { _, v ->
                if (v === rightView && failRightRemove) throw IllegalStateException("wm busy")
            })
        }
        assertEquals(1, retainedSelective)
        assertTrue("spot:RIGHT" in slots)
        assertSame(rightSlot, slots["spot:RIGHT"])
        assertSame(rightView, rightSlot.view)
        assertEquals("default-wm", rightSlot.registeredManager)

        // Re-enabling RIGHT reuses the retained slot in place without adding a duplicate zombie window.
        val reused = slots.getOrPut("spot:RIGHT") { ManagedOverlaySlot("default-wm") }
        assertSame(rightSlot, reused)
        val synced = reused.sync(
            highestOverlay = false,
            accessibilityAvailable = false,
            resolveAccessibilityManager = { null },
            createView = { Any() },
            add = { _, _, _ -> addCalls++ },
            update = { _, _, _ -> },
            removeImmediate = { _, _ -> }
        )
        assertSame(rightView, synced)
        assertEquals(2, addCalls)

        // Full eviction (removeAll / recreate) removes LEFT cleanly while retaining failing RIGHT.
        val retainedAll = evictOverlaySlots(slots) { slot ->
            slot.remove(removeImmediate = { _, v ->
                if (v === rightView && failRightRemove) throw SecurityException("temporary wm denial")
            })
        }
        assertEquals(1, retainedAll)
        assertFalse("spot:LEFT" in slots)
        assertNull(leftSlot.view)
        assertTrue("spot:RIGHT" in slots)
        assertSame(rightView, rightSlot.view)

        // Once WM recovers (or reports IAE already-detached), retry evicts RIGHT cleanly.
        failRightRemove = false
        val retainedAfterRetry = evictOverlaySlots(slots) { slot ->
            slot.remove(removeImmediate = { _, _ -> throw IllegalArgumentException("not attached") })
        }
        assertEquals(0, retainedAfterRetry)
        assertTrue(slots.isEmpty())
        assertNull(rightSlot.view)
        assertNull(rightSlot.registeredManager)
        assertTrue(rightSlot.remove(removeImmediate = { _, _ -> }))
    }

    @Test
    fun scenarioAdjustmentTracker_alignsActivePackageOnSecondDimensionThrowWithoutFalseAdoption() {
        var persisted: ScenarioPendingRestore? = null
        val store = object : ScenarioRestorePersistence {
            override fun save(snapshot: ScenarioPendingRestore) { persisted = snapshot }
            override fun load(): ScenarioPendingRestore? = persisted
            override fun clear() { persisted = null }
        }
        val tracker = ScenarioAdjustmentTracker(store)
        var vol = 60

        // Volume succeeds, then brightness write throws -> activePackage must match owned volume,
        // and stale provisional brightness must be purged from persisted snapshot.
        var brightnessThrew = false
        try {
            tracker.apply(
                pkg = "com.example.game",
                volumeTarget = 20,
                brightnessTarget = 85,
                readVolume = { vol },
                writeVolume = { vol = it; true },
                readBrightness = { 50 },
                writeBrightness = { throw IllegalStateException("brightness service dead") }
            )
        } catch (_: IllegalStateException) {
            brightnessThrew = true
        }
        assertTrue(brightnessThrew)
        assertEquals(20, vol)
        assertEquals("com.example.game", tracker.activePackage)
        assertFalse(tracker.lastPersistenceSyncFailed)
        assertEquals(60, persisted?.volume?.baseline)
        assertEquals(20, persisted?.volume?.lastApplied)
        assertEquals(-1, persisted?.volume?.transitionTarget)
        assertNull(persisted?.brightness)

        // Exiting the app now sees activePackage != null and cleanly restores owned volume.
        assertTrue(tracker.restoreAll({ vol = it; true }, { true }, { vol }, { 50 }))
        assertEquals(60, vol)
        assertNull(tracker.activePackage)
        assertNull(persisted)

        // Failed provisional write with zero actual ownership must NOT permanently mark hasAdoptedOwnership.
        val freshTracker = ScenarioAdjustmentTracker(store)
        var volThrew = false
        try {
            freshTracker.apply(
                pkg = "com.example.fail",
                volumeTarget = 30,
                brightnessTarget = -1,
                readVolume = { 60 },
                writeVolume = { throw IllegalStateException("audio dead") },
                readBrightness = { 50 },
                writeBrightness = { true }
            )
        } catch (_: IllegalStateException) {
            volThrew = true
        }
        assertTrue(volThrew)
        assertNull(freshTracker.activePackage)
        assertNull(persisted)

        // Place an unrecovered snapshot externally: restoreAll must not wipe it since no ownership was adopted.
        persisted = ScenarioPendingRestore(volume = ScenarioDimensionOwnership(baseline = 25, lastApplied = 75))
        assertTrue(freshTracker.restoreAll({ true }, { true }, { 75 }, { 50 }))
        assertNotNull(persisted)
    }

    @Test
    fun scenarioAdjustmentTracker_surfacesPersistenceSyncFailureAndRetriesPendingClear() {
        AppRuntimeLogStore.clearLogs()
        try {
            var persisted: ScenarioPendingRestore? = null
            var failClear = true
            var failSaveCount = 0
            val store = object : ScenarioRestorePersistence {
                override fun save(snapshot: ScenarioPendingRestore) { saveSync(snapshot) }
                override fun saveSync(snapshot: ScenarioPendingRestore): Boolean {
                    if (failSaveCount > 0) {
                        failSaveCount -= 1
                        return false
                    }
                    persisted = snapshot
                    return true
                }
                override fun load(): ScenarioPendingRestore? = persisted
                override fun clear() { clearSync() }
                override fun clearSync(): Boolean {
                    if (failClear) return false
                    persisted = null
                    return true
                }
            }

            // 1) clearSync() returns false after provisional write + writeVolume throw -> flagged & retried on restoreAll.
            val tracker = ScenarioAdjustmentTracker(store)
            try {
                tracker.apply(
                    pkg = "com.example.game",
                    volumeTarget = 20,
                    brightnessTarget = -1,
                    readVolume = { 60 },
                    writeVolume = { throw IllegalStateException("audio fail") },
                    readBrightness = { 50 },
                    writeBrightness = { true }
                )
            } catch (_: IllegalStateException) {
                // expected
            }
            assertNull(tracker.activePackage)
            assertTrue(tracker.lastPersistenceSyncFailed)
            assertNotNull(persisted)
            assertTrue(
                AppRuntimeLogStore.query(category = RuntimeLogCategory.SCENARIO, limit = 10)
                    .any { it.code == "SCENARIO_PERSIST_SYNC_FAIL" && it.message.contains("clearSync") }
            )

            // Retry while clearSync still fails -> returns false and keeps retry state.
            assertFalse(tracker.restoreAll({ true }, { true }, { 60 }, { 50 }))
            assertTrue(tracker.lastPersistenceSyncFailed)
            assertNotNull(persisted)

            // Once disk recovers, restoreAll retries clearSync and succeeds.
            failClear = false
            assertTrue(tracker.restoreAll({ true }, { true }, { 60 }, { 50 }))
            assertFalse(tracker.lastPersistenceSyncFailed)
            assertNull(persisted)

            // 2) Final saveSync() returns false after volume acquire -> flagged and logged.
            AppRuntimeLogStore.clearLogs()
            var vol = 50
            var saveCalls = 0
            val saveFailStore = object : ScenarioRestorePersistence {
                override fun save(snapshot: ScenarioPendingRestore) { saveSync(snapshot) }
                override fun saveSync(snapshot: ScenarioPendingRestore): Boolean {
                    saveCalls += 1
                    // First call is write-ahead provisional (succeeds); second call is final syncPersistence (fails).
                    if (saveCalls == 2) return false
                    persisted = snapshot
                    return true
                }
                override fun load(): ScenarioPendingRestore? = persisted
                override fun clear() { persisted = null }
            }
            val tracker2 = ScenarioAdjustmentTracker(saveFailStore)
            tracker2.apply(
                pkg = "com.example.video",
                volumeTarget = 70,
                brightnessTarget = -1,
                readVolume = { vol },
                writeVolume = { vol = it; true },
                readBrightness = { 50 },
                writeBrightness = { true }
            )
            assertEquals("com.example.video", tracker2.activePackage)
            assertTrue(tracker2.lastPersistenceSyncFailed)
            assertTrue(
                AppRuntimeLogStore.query(category = RuntimeLogCategory.SCENARIO, limit = 10)
                    .any { it.code == "SCENARIO_PERSIST_SYNC_FAIL" && it.message.contains("saveSync") }
            )
        } finally {
            AppRuntimeLogStore.clearLogs()
        }
    }

    @Test
    fun keyboardRecencyAndSharedIndexCache_preserveAtomicSnapshotsUnderConcurrency() {
        KeyboardLauncherRecencyStore.resetForTests()
        KeyboardSharedAppIndexCache.resetForTests()
        val pool = Executors.newFixedThreadPool(3)
        try {
            // 1) KeyboardLauncherRecencyStore.snapshot() never tears revision and ranked list.
            val recencyDone = AtomicBoolean(false)
            val recencyFailure = AtomicReference<Throwable?>(null)
            val startRecency = CountDownLatch(1)
            val recencyReadersDone = CountDownLatch(2)
            repeat(2) {
                pool.execute {
                    try {
                        startRecency.await(3, TimeUnit.SECONDS)
                        while (!recencyDone.get() && recencyFailure.get() == null) {
                            val (rev, ranked) = KeyboardLauncherRecencyStore.snapshot()
                            if (rev == 0) {
                                if (ranked.isNotEmpty()) error("rev=0 returned non-empty list: $ranked")
                            } else {
                                val expectedSize = minOf(rev, 36)
                                if (ranked.size != expectedSize) {
                                    error("torn snapshot: rev=$rev size=${ranked.size}")
                                }
                                if ("pkg.$rev" !in ranked) {
                                    error("torn snapshot: rev=$rev missing pkg.$rev in $ranked")
                                }
                                val maxSeen = ranked.maxOf { it.removePrefix("pkg.").toInt() }
                                if (maxSeen > rev) {
                                    error("torn snapshot: rev=$rev observed future pkg.$maxSeen")
                                }
                            }
                        }
                    } catch (t: Throwable) {
                        recencyFailure.compareAndSet(null, t)
                    } finally {
                        recencyReadersDone.countDown()
                    }
                }
            }
            startRecency.countDown()
            for (i in 1..400) {
                KeyboardLauncherRecencyStore.recordLaunchInMemory("pkg.$i")
                if (i % 7 == 0) KeyboardLauncherRecencyStore.snapshot()
            }
            recencyDone.set(true)
            assertTrue(recencyReadersDone.await(5, TimeUnit.SECONDS))
            recencyFailure.get()?.let { throw AssertionError("Recency concurrency tear detected", it) }

            // 2) KeyboardSharedAppIndexCache.peekCached() never returns an old key's index for a new key.
            val indexesByGen: List<List<IndexedSearchApp<KeyboardCandidateEntry>>> = (0..31).map { gen ->
                AppQuickSearchMatcher.indexApps(
                    apps = listOf(KeyboardCandidateEntry(packageName = "app.gen.$gen", label = "App$gen", iconUri = "")),
                    label = { it.label },
                    packageName = { it.packageName },
                    provider = PlatformPinyinProvider.instance
                )
            }
            val cacheDone = AtomicBoolean(false)
            val cacheFailure = AtomicReference<Throwable?>(null)
            val startCache = CountDownLatch(1)
            val cacheReadersDone = CountDownLatch(2)
            repeat(2) {
                pool.execute {
                    try {
                        startCache.await(3, TimeUnit.SECONDS)
                        var probe = 0
                        while (!cacheDone.get() && cacheFailure.get() == null) {
                            val gen = probe and 31
                            probe += 1
                            val hit = KeyboardSharedAppIndexCache.peekCached(gen, gen * 31)
                            if (hit != null) {
                                val actualPkg = hit.singleOrNull()?.item?.packageName
                                if (actualPkg != "app.gen.$gen") {
                                    error("stale index hit: requested gen=$gen got $actualPkg")
                                }
                            }
                        }
                    } catch (t: Throwable) {
                        cacheFailure.compareAndSet(null, t)
                    } finally {
                        cacheReadersDone.countDown()
                    }
                }
            }
            startCache.countDown()
            for (step in 1..1500) {
                val gen = step and 31
                KeyboardSharedAppIndexCache.publishCachedIndex(gen to (gen * 31), indexesByGen[gen])
                if (step % 25 == 0) KeyboardSharedAppIndexCache.clear()
            }
            cacheDone.set(true)
            assertTrue(cacheReadersDone.await(5, TimeUnit.SECONDS))
            cacheFailure.get()?.let { throw AssertionError("Shared index concurrency tear detected", it) }

            // 3) clear() invalidates in-flight publish from a prior epoch atomically.
            val staleEpoch = KeyboardSharedAppIndexCache.currentClearEpoch()
            KeyboardSharedAppIndexCache.clear()
            assertFalse(
                KeyboardSharedAppIndexCache.publishCachedIndex(
                    key = 1 to 31,
                    index = indexesByGen[1],
                    expectedClearEpoch = staleEpoch
                )
            )
            assertNull(KeyboardSharedAppIndexCache.peekCached(1, 31))
        } finally {
            pool.shutdownNow()
            KeyboardLauncherRecencyStore.resetForTests()
            KeyboardSharedAppIndexCache.resetForTests()
        }
    }

    @Test
    fun shellCommandStatusFormat_reusesIsShellExecutionSuccessForCompletedBranch() {
        val ok = AppShellResult(
            exitCode = 0,
            output = "done",
            timedOut = false,
            modeUsed = ShellExecutionMode.NORMAL,
            elapsedMs = 42L,
            status = ShellExecutionStatus.COMPLETED
        )
        assertTrue(formatShellExecutionStatus(ok).contains("执行成功"))

        val completedNonZero = ok.copy(exitCode = 2)
        assertFalse(formatShellExecutionStatus(completedNonZero).contains("执行成功"))
        assertTrue(formatShellExecutionStatus(completedNonZero).contains("退出码 2"))

        val completedTimedOut = ok.copy(timedOut = true)
        assertFalse(formatShellExecutionStatus(completedTimedOut).contains("执行成功"))
        assertTrue(formatShellExecutionStatus(completedTimedOut).contains("执行超时"))

        val completedNullExit = ok.copy(exitCode = null)
        assertEquals("未能完成执行", formatShellExecutionStatus(completedNullExit))
    }
}
