package com.example.globalminusone.system

import android.content.Intent
import com.example.globalminusone.data.CURRENT_STATE_SCHEMA_VERSION
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.storage.ConfigurationStore
import com.example.globalminusone.service.isAcceptedBootIntent
import com.example.globalminusone.service.overlay.GestureMode
import com.example.globalminusone.service.overlay.OverlayWindowCoordination
import com.example.globalminusone.service.overlay.ScenarioAdjustmentTracker
import com.example.globalminusone.service.overlay.ScenarioDimensionOwnership
import com.example.globalminusone.service.overlay.TriggerGesturePolicy
import com.example.globalminusone.service.overlay.WidgetLifecycleReconciler
import com.example.globalminusone.service.shouldAutoStartOverlayOnBoot
import com.example.globalminusone.system.InstalledAppInfo
import com.example.globalminusone.system.accessibility.AccessibilityKeepAliveEnv
import com.example.globalminusone.system.accessibility.AccessibilityKeepAliveManager
import com.example.globalminusone.system.accessibility.FailureCounterUpdate
import com.example.globalminusone.system.accessibility.KeepAliveCheckResult
import com.example.globalminusone.system.media.computeMediaVolumeIndex
import com.example.globalminusone.system.media.computeMediaVolumePercent
import com.example.globalminusone.system.privilege.ExternalAuthorizationGate
import com.example.globalminusone.system.privilege.RootExecutor
import com.example.globalminusone.system.privilege.RootProcessOutcome
import com.example.globalminusone.system.privilege.ShizukuPermissions
import com.example.globalminusone.system.privilege.UserRootSession
import com.example.globalminusone.ui.settings.ScenarioRuleDraft
import com.example.globalminusone.ui.settings.selectScenarioDraftApp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.example.globalminusone.testsupport.MemoryPreferences

private class FakeKeepAliveEnv(
    initialServices: Result<String?>,
    var keepAliveEnabled: Boolean = true,
    var hasPerm: Boolean = true
) : AccessibilityKeepAliveEnv {
    override val packageName: String = "com.example.globalminusone"
    var currentServices: Result<String?> = initialServices
    val writes = mutableListOf<String>()
    var failures = 0
    var lastAttemptMs = 0L
    var lastStatus = ""
    var resets = 0
    var beforeDelayHook: (() -> Unit)? = null

    override val isKeepAliveEnabled: () -> Boolean = { keepAliveEnabled }
    override val hasWriteSecureSettings: () -> Boolean = { hasPerm }
    override val readEnabledServices: () -> Result<String?> = { currentServices }
    override val writeEnabledServices: (String) -> Boolean = { value ->
        writes += value
        currentServices = Result.success(value)
        true
    }
    override val lastAutoAttemptMs: () -> Long = { lastAttemptMs }
    override val consecutivePulseFailures: () -> Int = { failures }
    override val recordAttempt: (String, FailureCounterUpdate, Boolean, Long) -> Unit =
        { status, failureUpdate, updateAttemptTimestamp, attemptNowMs ->
            lastStatus = status
            if (updateAttemptTimestamp) lastAttemptMs = attemptNowMs
            failures = when (failureUpdate) {
                FailureCounterUpdate.KEEP -> failures
                FailureCounterUpdate.INCREMENT -> failures + 1
                FailureCounterUpdate.RESET -> 0
            }
        }
    override val resetPulseFailures: () -> Unit = {
        failures = 0
        resets++
    }
    override val delayPulse: suspend (Long) -> Unit = {
        beforeDelayHook?.invoke()
        yield()
    }
}

class KeepAliveBootAuthAndScenarioEdgeTest {
    @After
    fun tearDown() {
        UserRootSession.resetForTests()
        ExternalAuthorizationGate.resetForTests()
    }

    @Test
    fun `r16_01 read error never overwrites existing third-party accessibility services`() = runBlocking {
        val env = FakeKeepAliveEnv(Result.failure(SecurityException("settings read blocked")))
        val result = AccessibilityKeepAliveManager.ensureAccessibilityAliveWithEnv(
            serviceEnabled = true,
            isConnected = { false },
            allowZombiePulse = true,
            nowMs = 10_000L,
            env = env
        )
        assertEquals(KeepAliveCheckResult.FAILED, result)
        assertTrue(env.writes.isEmpty())

        val other = "com.other.svc/.Monitor"
        val present = AccessibilityKeepAliveEnvWrapperCheck.runRestore(other)
        assertEquals(KeepAliveCheckResult.RESTORED_MISSING, present.first)
        assertEquals(listOf("$other:${AccessibilityKeepAliveManager.buildFullComponentEntry("com.example.globalminusone")}"), present.second)
    }

    @Test
    fun `r16_02 live connection check inside lock prevents spurious pulse and failure count`() = runBlocking {
        val full = AccessibilityKeepAliveManager.buildFullComponentEntry("com.example.globalminusone")
        val env = FakeKeepAliveEnv(Result.success("com.third/.Svc:$full")).apply { failures = 1 }
        var connectedNow = false
        val firstRead = env.readEnabledServices
        env.currentServices = Result.success("com.third/.Svc:$full")
        val gatedEnv = object : AccessibilityKeepAliveEnv by env {
            override val readEnabledServices: () -> Result<String?> = {
                connectedNow = true
                firstRead()
            }
        }
        val result = AccessibilityKeepAliveManager.ensureAccessibilityAliveWithEnv(
            serviceEnabled = true,
            isConnected = { connectedNow },
            allowZombiePulse = true,
            nowMs = 50_000L,
            env = gatedEnv
        )
        assertEquals(KeepAliveCheckResult.ALREADY_CONNECTED, result)
        assertTrue(env.writes.isEmpty())
        assertEquals(0, env.failures)
        assertEquals(1, env.resets)
    }

    @Test
    fun `a018 cooldown preserves failure counter and blocks endless pulse retries`() = runBlocking {
        val full = AccessibilityKeepAliveManager.buildFullComponentEntry("com.example.globalminusone")
        val env = FakeKeepAliveEnv(Result.success("com.other/.Access:$full"))

        val r1 = AccessibilityKeepAliveManager.ensureAccessibilityAliveWithEnv(
            serviceEnabled = true, isConnected = { false }, allowZombiePulse = true, nowMs = 100_000L, env = env
        )
        assertEquals(KeepAliveCheckResult.PULSED_REBIND, r1)
        assertEquals(1, env.failures)
        assertEquals(100_000L, env.lastAttemptMs)

        val r2 = AccessibilityKeepAliveManager.ensureAccessibilityAliveWithEnv(
            serviceEnabled = true, isConnected = { false }, allowZombiePulse = true, nowMs = 125_000L, env = env
        )
        assertEquals(KeepAliveCheckResult.PULSED_REBIND, r2)
        assertEquals(2, env.failures)
        assertEquals(125_000L, env.lastAttemptMs)

        val r3 = AccessibilityKeepAliveManager.ensureAccessibilityAliveWithEnv(
            serviceEnabled = true, isConnected = { false }, allowZombiePulse = true, nowMs = 150_000L, env = env
        )
        assertEquals(KeepAliveCheckResult.PULSE_COOLDOWN, r3)
        assertEquals(2, env.failures)
        assertEquals(125_000L, env.lastAttemptMs)
        assertEquals(4, env.writes.size)

        val r4 = AccessibilityKeepAliveManager.ensureAccessibilityAliveWithEnv(
            serviceEnabled = true, isConnected = { false }, allowZombiePulse = true, nowMs = 200_000L, env = env
        )
        assertEquals(KeepAliveCheckResult.PULSE_COOLDOWN, r4)
        assertEquals(2, env.failures)
        assertEquals(4, env.writes.size)
    }

    @Test
    fun `cr_r1 pulseRebind aborts restoration write when final readEnabledServices fails`() = runBlocking {
        val full = AccessibilityKeepAliveManager.buildFullComponentEntry("com.example.globalminusone")
        val initialOther = "com.other.svc/.Monitor"
        val env = FakeKeepAliveEnv(Result.success("$initialOther:$full")).apply {
            beforeDelayHook = { currentServices = Result.failure(SecurityException("final read blocked")) }
        }
        val result = AccessibilityKeepAliveManager.ensureAccessibilityAliveWithEnv(
            serviceEnabled = true, isConnected = { false }, allowZombiePulse = true, nowMs = 300_000L, env = env
        )
        assertEquals(KeepAliveCheckResult.FAILED, result)
        assertEquals(1, env.writes.size)
        assertEquals(initialOther, env.writes.single())
    }

    @Test
    fun `r22_01 degraded config load protects startup widgets from orphan deletion`() {
        val deleted = mutableListOf<Int>()
        val reconciler = WidgetLifecycleReconciler { id -> deleted += id; true }
        val kept = reconciler.reconcileStartupOrphans(
            hostAllocatedIds = setOf(101, 102),
            committedDiskWidgetIds = emptySet(),
            currentMemoryRetainedIds = emptySet(),
            configLoadDegraded = true
        )
        assertTrue(kept.isEmpty())
        assertTrue(deleted.isEmpty())

        val corruptRepo = MinusOneRepository(MemoryPreferences(mapOf("state_json_v5" to "{broken")))
        assertTrue(corruptRepo.isStartupConfigDegraded)

        val futureRaw = """{"schemaVersion":${CURRENT_STATE_SCHEMA_VERSION + 10},"pages":[{"id":"p1","name":"P1"}]}"""
        val futureStore = ConfigurationStore(MemoryPreferences(mapOf("state_json_v5" to futureRaw)))
        val futureLoaded = futureStore.loadInitialState()
        assertEquals(CURRENT_STATE_SCHEMA_VERSION + 10, futureLoaded.futureSchemaVersion)
        assertTrue(futureStore.isStartupConfigDegraded)

        val normalStore = ConfigurationStore(MemoryPreferences(mapOf("state_json_v5" to "{broken")))
        assertTrue(normalStore.loadInitialState().corruptRecovered)
        assertTrue(normalStore.isStartupConfigDegraded)
        assertTrue(normalStore.accept(GlobalMinusOneState(pages = listOf(PageConfig(id = "clean", name = "Clean")))).isSuccess)
        assertFalse(normalStore.isStartupConfigDegraded)

        val removed = reconciler.reconcileStartupOrphans(
            hostAllocatedIds = setOf(101),
            committedDiskWidgetIds = emptySet(),
            currentMemoryRetainedIds = emptySet(),
            configLoadDegraded = false
        )
        assertEquals(listOf(101), removed)
    }

    @Test
    fun `sr09 boot receiver validates intent action whitelist and skips degraded auto-start`() {
        assertTrue(isAcceptedBootIntent(Intent.ACTION_BOOT_COMPLETED, hasDataUri = false))
        assertTrue(isAcceptedBootIntent(Intent.ACTION_MY_PACKAGE_REPLACED, hasDataUri = false))
        assertFalse(isAcceptedBootIntent(null, hasDataUri = false))
        assertFalse(isAcceptedBootIntent("", hasDataUri = false))
        assertFalse(isAcceptedBootIntent("android.intent.action.USER_UNLOCKED", hasDataUri = false))
        assertFalse(isAcceptedBootIntent(Intent.ACTION_PACKAGE_REPLACED, hasDataUri = false))
        assertFalse(isAcceptedBootIntent(Intent.ACTION_BOOT_COMPLETED, hasDataUri = true))

        assertTrue(shouldAutoStartOverlayOnBoot(serviceEnabled = true, autoStartOnBoot = true, canDrawOverlays = true, configDegraded = false))
        assertFalse(shouldAutoStartOverlayOnBoot(serviceEnabled = true, autoStartOnBoot = true, canDrawOverlays = true, configDegraded = true))
        assertFalse(shouldAutoStartOverlayOnBoot(serviceEnabled = false, autoStartOnBoot = true, canDrawOverlays = true, configDegraded = false))
    }

    @Test
    fun `a011 and a014 root and shizuku prompts toggle ExternalAuthorizationGate around prompt`() = runBlocking {
        ExternalAuthorizationGate.resetForTests()
        var pendingInsideSu = false
        UserRootSession.resetForTests(
            executor = RootExecutor {
                pendingInsideSu = ExternalAuthorizationGate.pending.value
                RootProcessOutcome(0, "0".toByteArray())
            },
            probe = { "/synthetic/su" }
        )
        assertFalse(ExternalAuthorizationGate.pending.value)
        assertTrue(UserRootSession.requestAuthorization().succeeded)
        assertTrue(pendingInsideSu)
        assertFalse(ExternalAuthorizationGate.pending.value)

        // Already-authorized fast path does not re-hide the overlay.
        pendingInsideSu = false
        assertTrue(UserRootSession.requestAuthorization().succeeded)
        assertFalse(pendingInsideSu)
        assertFalse(ExternalAuthorizationGate.pending.value)

        val promptEntered = CompletableDeferred<Boolean>()
        val releasePrompt = CompletableDeferred<Boolean>()
        val shizukuJob = async {
            ShizukuPermissions.requestAuthorizationWithBridge(
                isAuthorized = { false },
                isAvailable = { true },
                requestPrompt = {
                    promptEntered.complete(ExternalAuthorizationGate.pending.value)
                    releasePrompt.await()
                }
            )
        }
        assertTrue(promptEntered.await())
        assertTrue(ExternalAuthorizationGate.pending.value)
        releasePrompt.complete(true)
        assertTrue(shizukuJob.await())
        assertFalse(ExternalAuthorizationGate.pending.value)

        val coord = OverlayWindowCoordination()
        assertTrue(coord.requestAuthorization(OverlayWindowCoordination.AuthorizationSource.SYSTEM_CONTROLS, true))
        assertTrue(coord.transitionAuthorization(true, 0.85f))
        assertTrue(coord.requestAuthorization(OverlayWindowCoordination.AuthorizationSource.PRIVILEGED_PROMPTS, true))
        assertFalse(coord.transitionAuthorization(true, 0f))
        assertEquals(0.85f, coord.authorizationAlpha)
    }

    @Test
    fun `a012 scenario quantized volume readback allows exit restore while keeping manual override`() {
        var stepIndex = computeMediaVolumeIndex(27, 0, 15) // index=4 -> 27%
        fun readVol() = computeMediaVolumePercent(stepIndex, 0, 15)
        fun writeVol(target: Int): Boolean {
            stepIndex = computeMediaVolumeIndex(target, 0, 15)
            return true
        }

        val tracker = ScenarioAdjustmentTracker()
        var writes = 0
        tracker.apply(
            pkg = "com.video",
            volumeTarget = 50,
            brightnessTarget = -1,
            readVolume = ::readVol,
            writeVolume = { writes++; writeVol(it) },
            readBrightness = { 50 },
            writeBrightness = { true }
        )
        assertEquals(1, writes)
        assertEquals(53, readVol()) // 8/15 = 53%

        // Re-applying same rule target 50 must not double-write.
        tracker.apply(
            pkg = "com.video",
            volumeTarget = 50,
            brightnessTarget = -1,
            readVolume = ::readVol,
            writeVolume = { writes++; writeVol(it) },
            readBrightness = { 50 },
            writeBrightness = { true }
        )
        assertEquals(1, writes)

        // Exiting scenario restores original 27% baseline because readVol() == lastApplied (53%).
        assertTrue(
            tracker.restoreAll(
                writeVolume = ::writeVol,
                writeBrightness = { true },
                readVolume = ::readVol,
                readBrightness = { 50 }
            )
        )
        assertEquals(27, readVol())
        assertNull(tracker.activePackage)

        // Re-enter then manual change to 80% -> preserved on exit.
        tracker.apply("com.video", 50, -1, ::readVol, ::writeVol, { 50 }, { true })
        stepIndex = computeMediaVolumeIndex(80, 0, 15)
        tracker.restoreAll(::writeVol, { true }, ::readVol, { 50 })
        assertEquals(80, readVol())
        assertEquals(53, ScenarioDimensionOwnership(baseline = 27, lastApplied = 53).lastRequested)
    }

    @Test
    fun `a013 edge trigger long press rejects IDLE detached or moved state and cancels detector`() {
        assertFalse(
            TriggerGesturePolicy.shouldTriggerEdgeLongPress(
                attached = true, isTouched = true, hasMoved = false,
                gestureMode = GestureMode.IDLE, triggerWay = TriggerWay.SLIDE, action = GestureAction.LEFT_OPEN_NOS
            )
        )
        assertFalse(
            TriggerGesturePolicy.shouldTriggerEdgeLongPress(
                attached = false, isTouched = true, hasMoved = false,
                gestureMode = GestureMode.CLICK_WAITING, triggerWay = TriggerWay.SLIDE, action = GestureAction.LEFT_OPEN_NOS
            )
        )
        assertFalse(
            TriggerGesturePolicy.shouldTriggerEdgeLongPress(
                attached = true, isTouched = false, hasMoved = false,
                gestureMode = GestureMode.CLICK_WAITING, triggerWay = TriggerWay.SLIDE, action = GestureAction.LEFT_OPEN_NOS
            )
        )
        assertFalse(
            TriggerGesturePolicy.shouldTriggerEdgeLongPress(
                attached = true, isTouched = true, hasMoved = true,
                gestureMode = GestureMode.CLICK_WAITING, triggerWay = TriggerWay.SLIDE, action = GestureAction.LEFT_OPEN_NOS
            )
        )
        assertTrue(
            TriggerGesturePolicy.shouldTriggerEdgeLongPress(
                attached = true, isTouched = true, hasMoved = false,
                gestureMode = GestureMode.CLICK_WAITING, triggerWay = TriggerWay.SLIDE, action = GestureAction.LEFT_OPEN_NOS
            )
        )
        assertTrue(TriggerGesturePolicy.shouldCancelGestureDetectorOnActionUp(GestureMode.CLICK_WAITING, handledDirectSingleTap = true))
        assertTrue(TriggerGesturePolicy.shouldCancelGestureDetectorOnActionUp(GestureMode.SWIPE_ACTION_TRIGGERED, handledDirectSingleTap = false))
        assertFalse(TriggerGesturePolicy.shouldCancelGestureDetectorOnActionUp(GestureMode.CLICK_WAITING, handledDirectSingleTap = false))
    }

    @Test
    fun `a021 selecting app in scenario rule draft clears useAllApps`() {
        val globalDraft = ScenarioRuleDraft(useAllApps = true, selectedApp = null)
        val app = InstalledAppInfo(packageName = "com.example.reader", label = "Reader", icon = null)
        val updated = selectScenarioDraftApp(globalDraft, app)
        assertFalse(updated.useAllApps)
        assertEquals(app, updated.selectedApp)
    }
}

private object AccessibilityKeepAliveEnvWrapperCheck {
    suspend fun runRestore(other: String): Pair<KeepAliveCheckResult, List<String>> {
        val env = FakeKeepAliveEnv(Result.success(other))
        val res = AccessibilityKeepAliveManager.ensureAccessibilityAliveWithEnv(
            serviceEnabled = true,
            isConnected = { false },
            allowZombiePulse = true,
            nowMs = 20_000L,
            env = env
        )
        return res to env.writes.toList()
    }
}
