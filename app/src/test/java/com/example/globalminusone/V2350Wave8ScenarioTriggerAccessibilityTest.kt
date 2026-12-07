package com.example.globalminusone

import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.policy.ScenarioSystemCondition
import com.example.globalminusone.data.policy.TriggerModeProfilePolicy
import com.example.globalminusone.screenassistant.AccessibilityScreenSnapshot
import com.example.globalminusone.screenassistant.BreenoLaunchOutcome
import com.example.globalminusone.screenassistant.ExtractedSubImageCandidate
import com.example.globalminusone.service.capture.CapturedFrame
import com.example.globalminusone.service.capture.OverlayCaptureBackend
import com.example.globalminusone.service.capture.OverlayCaptureConfig
import com.example.globalminusone.service.capture.OverlayCaptureSession
import com.example.globalminusone.service.capture.OverlayCaptureSettings
import com.example.globalminusone.service.capture.OverlayCaptureUi
import com.example.globalminusone.service.capture.OverlayScreenCapturePipeline
import com.example.globalminusone.service.capture.CaptureSurfaceState
import com.example.globalminusone.service.capture.runBoundedBlockingWork
import com.example.globalminusone.service.overlay.EXTRA_FORCE_SETTINGS
import com.example.globalminusone.service.overlay.NotificationEventGate
import com.example.globalminusone.service.overlay.OverlayCommandOutcome
import com.example.globalminusone.service.overlay.OverlayStartOutcomeBus
import com.example.globalminusone.service.overlay.OverlayStartReceipt
import com.example.globalminusone.service.overlay.ScenarioAdjustmentTracker
import com.example.globalminusone.service.overlay.ScenarioDimensionOwnership
import com.example.globalminusone.service.overlay.ScenarioPendingRestore
import com.example.globalminusone.service.overlay.ScenarioRestorePersistence
import com.example.globalminusone.service.overlay.SilentScreenshotRetryCoordinator
import com.example.globalminusone.service.overlay.awaitOverlayStartReady
import com.example.globalminusone.service.overlay.buildNotificationDedupKey
import com.example.globalminusone.service.overlay.calculateEdgeTriggerWindowLayout
import com.example.globalminusone.service.overlay.shouldFinishSettingsOnReturn
import com.example.globalminusone.service.overlay.shouldMonitorEdgeTriggerImeInsets
import com.example.globalminusone.system.ScenarioSignalProbe
import com.example.globalminusone.system.media.PublicBrightnessScaleGuard
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V2350Wave8ScenarioTriggerAccessibilityTest {

    private fun readAppSource(relativePathUnderApp: String): String =
        listOf(File(relativePathUnderApp), File("app", relativePathUnderApp)).first { it.exists() }.readText()

    private class RecordingScenarioPersistence(
        private val failSave: () -> Boolean = { false }
    ) : ScenarioRestorePersistence {
        var current: ScenarioPendingRestore? = null
        val events = mutableListOf<String>()

        override fun save(snapshot: ScenarioPendingRestore) {
            saveSync(snapshot)
        }

        override fun saveSync(snapshot: ScenarioPendingRestore): Boolean {
            if (failSave()) {
                events += "save_fail"
                return false
            }
            current = snapshot
            events += "save:${snapshot.volume?.baseline}/${snapshot.volume?.lastApplied}"
            return true
        }

        override fun load(): ScenarioPendingRestore? = current

        override fun clear() {
            clearSync()
        }

        override fun clearSync(): Boolean {
            current = null
            events += "clear"
            return true
        }
    }

    @Test
    fun `r9_03 bounded worker accepts new work when 4 binder threads hang`() = runBlocking {
        val blockers = CountDownLatch(4)
        val releaseBlockers = CountDownLatch(1)
        val jobs = (1..4).map {
            async(Dispatchers.IO) {
                runBoundedBlockingWork(timeoutMs = 80L) {
                    blockers.countDown()
                    releaseBlockers.await(3, TimeUnit.SECONDS)
                    "hung-$it"
                }
            }
        }
        assertTrue(blockers.await(2, TimeUnit.SECONDS))
        try {
            val fresh = async(Dispatchers.IO) {
                runBoundedBlockingWork(timeoutMs = 500L) { "fresh-ok" }
            }
            assertEquals("fresh-ok", fresh.await())
            assertEquals(listOf(null, null, null, null), jobs.awaitAll())
        } finally {
            releaseBlockers.countDown()
        }
    }

    @Test
    fun `r9_06 retry coordinator cancels pending delayed screenshot on cancel or new generation`() {
        val scheduled = linkedMapOf<Runnable, Long>()
        var executed = 0
        val coordinator = SilentScreenshotRetryCoordinator(
            postDelayed = { r, d -> scheduled[r] = d },
            removeCallbacks = { r -> scheduled.remove(r) }
        )

        val token1 = coordinator.beginRequest()
        assertTrue(coordinator.scheduleRetry(token1, 1050L) { executed++ })
        assertEquals(1, scheduled.size)
        token1.cancel()
        assertTrue(scheduled.isEmpty())
        assertFalse(token1.isActive())

        val token2 = coordinator.beginRequest()
        var staleRunnable: Runnable? = null
        val interceptCoordinator = SilentScreenshotRetryCoordinator(
            postDelayed = { r, _ -> staleRunnable = r },
            removeCallbacks = {}
        )
        val staleToken = interceptCoordinator.beginRequest()
        assertTrue(interceptCoordinator.scheduleRetry(staleToken, 1050L) { executed++ })
        val newerToken = interceptCoordinator.beginRequest()
        assertTrue(newerToken.isActive())
        assertFalse(staleToken.isActive())
        staleRunnable?.run()
        assertEquals(0, executed)
        interceptCoordinator.cancelAll()
        assertFalse(newerToken.isActive())
        assertFalse(token2.isActive().not())
    }

    @Test
    fun `r9_06 capture pipeline invokes native cancel handle when region capture cancelled`() = runBlocking {
        val parentJob = SupervisorJob(coroutineContext[Job])
        val scope = CoroutineScope(coroutineContext + parentJob)
        var cancelledCalls = 0
        try {
            val backend = object : OverlayCaptureBackend<String, String> {
                override val sdkInt: Int = 36
                override val hasOverlayPermission: Boolean = true
                override val currentAccessibility: String = "a11y"
                override val supportsFastDeferredCapture: Boolean = false
                override suspend fun capturePrivileged(
                    baseSnapshot: AccessibilityScreenSnapshot,
                    extraObstructions: List<ExtractedSubImageCandidate>,
                    allowRootPrompt: Boolean
                ): CapturedFrame<String>? = null
                override fun captureNative(source: String, reply: (String?, Int) -> Unit) {}
                override fun captureNativeCancellable(source: String, reply: (String?, Int) -> Unit): () -> Unit {
                    return { cancelledCalls++ }
                }
                override fun isRecycled(frame: String) = false
                override fun recycle(frame: String) {}
                override suspend fun launchBreeno(allowPrivilegedShell: Boolean) =
                    BreenoLaunchOutcome(true, false, "ok", emptyList())
            }
            val settings = object : OverlayCaptureSettings {
                override fun readCaptureConfig() = OverlayCaptureConfig(false, false)
                override fun trackedForegroundPackage() = "com.demo"
                override fun allowBreenoPrivilegedShell() = false
            }
            val ui = object : OverlayCaptureUi {
                override val destroying = false
                override val panelVisible = false
                override fun dismissCaptureTools() {}
                override fun prepareCaptureSurface() = CaptureSurfaceState(false, false, emptyList())
                override fun restoreCaptureSurface() {}
                override fun requestAccessibilityPermission(closePanel: Boolean) {}
                override fun animateClosePanel() {}
                override fun showMessage(message: String, long: Boolean) {}
                override fun reportCaptureFailure(failure: Throwable) {}
            }
            val session = OverlayCaptureSession()
            val pipeline = OverlayScreenCapturePipeline(scope, session, backend, settings, ui)
            val job = pipeline.capture("区域截屏") { _, _ -> }!!
            delay(80L)
            job.cancel()
            job.join()
            assertEquals(1, cancelledCalls)
        } finally {
            parentJob.cancelAndJoin()
        }
    }

    @Test
    fun `a123 system controller openAiWindowFromGesture honors caller defaultPanelSide and ball policy`() {
        val leftBall = SuspensionBallConfig(defaultShowSide = ShowSideMode.FOLLOW_TRIGGER, posXPercent = 0.1f)
        val rightBall = SuspensionBallConfig(defaultShowSide = ShowSideMode.FOLLOW_TRIGGER, posXPercent = 0.9f)
        assertEquals(TriggerSide.LEFT, TriggerModeProfilePolicy.resolveBallOpenSide(leftBall))
        assertEquals(TriggerSide.RIGHT, TriggerModeProfilePolicy.resolveBallOpenSide(rightBall))

        val src = readAppSource("src/main/java/com/example/globalminusone/system/SystemController.kt")
        assertTrue(src.contains("defaultPanelSide: TriggerSide = TriggerSide.RIGHT"))
        assertTrue(src.contains("onOpenPanelSide(defaultPanelSide)"))
    }

    @Test
    fun `r23_01 bottom edge trigger monitors IME insets and shifts up above keyboard`() {
        val cfg = TriggerConfig(triggerWay = TriggerWay.SLIDE, avoidInputMethod = true)
        assertTrue(shouldMonitorEdgeTriggerImeInsets(cfg, TriggerPosition.BOTTOM))
        assertFalse(shouldMonitorEdgeTriggerImeInsets(cfg, TriggerPosition.TOP))
        assertFalse(shouldMonitorEdgeTriggerImeInsets(cfg.copy(avoidInputMethod = false), TriggerPosition.BOTTOM))

        val shifted = calculateEdgeTriggerWindowLayout(
            position = TriggerPosition.BOTTOM,
            screenWidth = 1080,
            screenHeight = 2400,
            density = 3f,
            config = cfg,
            systemGestureInsets = 0 to 0,
            imeBottomPx = 780
        )
        assertEquals(780, shifted.y)
    }

    @Test
    fun `r22_03 notification dedup key distinguishes titles and reminder gate is separate from autoJump gate`() {
        val k1 = buildNotificationDedupKey("com.chat", 1000L, "Alice", "Hi", contentIntentHash = 42)
        val k2 = buildNotificationDedupKey("com.chat", 1000L, "Bob", "Hi", contentIntentHash = 42)
        assertNotEquals(k1, k2)

        val reminderGate = NotificationEventGate()
        val autoJumpGate = NotificationEventGate()
        assertTrue(reminderGate.accept(k1, 100L))
        // Preconditions rejected first arrival -> reminder fired, autoJump was NOT consumed yet.
        assertTrue(autoJumpGate.accept(k1, 200L))
        assertFalse(autoJumpGate.accept(k1, 500L))
    }

    @Test
    fun `r16_05 and r16_07 overlay start outcome awaits readiness and tile injects force_settings`() = runBlocking {
        assertFalse(shouldFinishSettingsOnReturn(canOpen = true, receipt = OverlayStartReceipt.REQUEST_ACCEPTED, windowsReady = false))
        assertTrue(shouldFinishSettingsOnReturn(canOpen = true, receipt = OverlayStartReceipt.REQUEST_ACCEPTED, windowsReady = true))

        val bus = MutableStateFlow(OverlayCommandOutcome(sequence = 5L, ready = false))
        val waiter = async {
            awaitOverlayStartReady(
                receipt = OverlayStartReceipt.REQUEST_ACCEPTED,
                baselineSequence = 5L,
                isAlreadyReady = { false },
                outcomeFlow = bus,
                timeoutMs = 1_000L
            )
        }
        delay(30L)
        bus.value = OverlayCommandOutcome(sequence = 6L, ready = false)
        assertFalse(waiter.await())

        val baseline = OverlayStartOutcomeBus.currentSequence()
        OverlayStartOutcomeBus.publish(true)
        assertTrue(OverlayStartOutcomeBus.outcome.value.sequence > baseline)
        assertTrue(OverlayStartOutcomeBus.outcome.value.ready)

        val tileSrc = readAppSource("src/main/java/com/example/globalminusone/service/MinusOneTileService.kt")
        assertTrue(tileSrc.contains("buildForceSettingsIntent"))
        val policySrc = readAppSource("src/main/java/com/example/globalminusone/service/overlay/OverlayStartPolicy.kt")
        assertTrue(policySrc.contains(EXTRA_FORCE_SETTINGS))
    }

    @Test
    fun `r15_02 switching rules checks current value first and preserves manual user edits`() {
        val store = RecordingScenarioPersistence()
        val tracker = ScenarioAdjustmentTracker(store)
        var vol = 30
        tracker.apply(
            pkg = "com.app.a",
            volumeTarget = 80,
            brightnessTarget = -1,
            readVolume = { vol },
            writeVolume = { vol = it; true },
            readBrightness = { 50 },
            writeBrightness = { true }
        )
        assertEquals(80, vol)

        // User manually turns volume down to 55 during rule A, then switches directly to rule B (65).
        vol = 55
        tracker.apply(
            pkg = "com.app.b",
            volumeTarget = 65,
            brightnessTarget = -1,
            readVolume = { vol },
            writeVolume = { vol = it; true },
            readBrightness = { 50 },
            writeBrightness = { true }
        )
        assertEquals(65, vol)
        // Baseline must now be user's manual 55, NOT rule A's old 30!
        assertEquals(55, store.load()?.volume?.baseline)

        assertTrue(tracker.restoreAll({ vol = it; true }, { true }, { vol }, { 50 }))
        assertEquals(55, vol)
    }

    @Test
    fun `r15_03 lockscreen restore without prior ownership preserves persisted snapshot across disconnect`() {
        val store = RecordingScenarioPersistence()
        store.current = ScenarioPendingRestore(
            volume = ScenarioDimensionOwnership(baseline = 25, lastApplied = 75)
        )
        val tracker = ScenarioAdjustmentTracker(store)
        var vol = 75
        // Locked/disconnected restore before startup recovery must NOT clear persisted snapshot!
        assertTrue(tracker.restoreAll({ vol = it; true }, { true }, { vol }, { 50 }))
        assertNotNull(store.load())
        assertEquals(75, vol)

        // After unlock, pending startup recovery restores 25 and clears persistence.
        assertTrue(tracker.hasPendingPersistedRestore())
        assertTrue(tracker.recoverPendingOnStartup({ vol }, { vol = it; true }, { 50 }, { true }))
        assertEquals(25, vol)
        assertNull(store.load())
    }

    @Test
    fun `r15_04 write-ahead persistence runs before mutating system and aborts if commit fails`() {
        var vol = 40
        val events = mutableListOf<String>()
        val failingStore = RecordingScenarioPersistence(failSave = { true })
        val blockedTracker = ScenarioAdjustmentTracker(failingStore)
        blockedTracker.apply(
            pkg = "com.game",
            volumeTarget = 90,
            brightnessTarget = -1,
            readVolume = { vol },
            writeVolume = { events += "write:$it"; vol = it; true },
            readBrightness = { 50 },
            writeBrightness = { true }
        )
        assertEquals(40, vol)
        assertTrue(events.isEmpty())

        val okStore = RecordingScenarioPersistence()
        val okTracker = ScenarioAdjustmentTracker(okStore)
        okTracker.apply(
            pkg = "com.game",
            volumeTarget = 90,
            brightnessTarget = -1,
            readVolume = { vol },
            writeVolume = { okStore.events += "write:$it"; vol = it; true },
            readBrightness = { 50 },
            writeBrightness = { true }
        )
        val saveIdx = okStore.events.indexOfFirst { it.startsWith("save:40/") }
        val writeIdx = okStore.events.indexOf("write:90")
        assertTrue(saveIdx in 0 until writeIdx)
    }

    @Test
    fun `r15_05 unreadable media volume returns null and restore aborts write on null read`() {
        val store = RecordingScenarioPersistence()
        store.current = ScenarioPendingRestore(volume = ScenarioDimensionOwnership(35, 80))
        val tracker = ScenarioAdjustmentTracker(store)
        val writeCount = AtomicInteger(0)
        val ok = tracker.recoverPendingOnStartup(
            readVolume = { null },
            writeVolume = { writeCount.incrementAndGet(); true },
            readBrightness = { 50 },
            writeBrightness = { true }
        )
        assertFalse(ok)
        assertEquals(0, writeCount.get())
        assertEquals(35, store.load()?.volume?.baseline)

        val nullableReader: (android.content.Context) -> Int? = ScenarioSignalProbe::getMediaVolumePercent
        assertNotNull(nullableReader)
    }

    @Test
    fun `r8_16 shared brightness scale guard remembers high oem scale across low raw reads`() {
        val originalGuard = ScenarioSignalProbe.brightnessScaleGuard
        val sharedGuard = PublicBrightnessScaleGuard()
        try {
            ScenarioSignalProbe.brightnessScaleGuard = sharedGuard
            assertEquals(null, sharedGuard.percent(raw = 2048, resourceMin = 1, resourceMax = 4095))
            // Subsequent low raw value 120 must still be rejected while bounds remain un-recovered.
            assertEquals(null, sharedGuard.percent(raw = 120, resourceMin = 1, resourceMax = 4095))
            val probeSrc = readAppSource("src/main/java/com/example/globalminusone/system/ScenarioSignalProbe.kt")
            assertTrue(probeSrc.contains("SharedBrightnessScaleGuard.instance"))
        } finally {
            ScenarioSignalProbe.brightnessScaleGuard = originalGuard
        }
    }

    @Test
    fun `r15_06 and r15_07 accessibility owns condition monitor and unbind resets foreground package`() {
        val a11ySrc = readAppSource("src/main/java/com/example/globalminusone/service/GlobalAccessibilityService.kt")
        assertTrue(a11ySrc.contains("scenarioConditionMonitor = ScenarioConditionMonitor"))
        assertTrue(a11ySrc.contains("MinusOneRepository.getInstance(this).updateForegroundPackage(\"\")"))
        assertTrue(a11ySrc.contains("tryRecoverPendingStartupScenario()"))

        val item = ScenarioModeItem(packageName = "*", appLabel = "Night", enabled = true, systemCondition = ScenarioSystemCondition.NIGHT)
        assertEquals(ScenarioSystemCondition.NIGHT, item.systemCondition)
        val overlaySrc = readAppSource("src/main/java/com/example/globalminusone/service/OverlayService.kt")
        assertTrue(overlaySrc.contains("repository.updateForegroundPackage(\"\")"))
        assertTrue(overlaySrc.contains("OverlayStartOutcomeBus.publish(accepted)"))
    }
}
