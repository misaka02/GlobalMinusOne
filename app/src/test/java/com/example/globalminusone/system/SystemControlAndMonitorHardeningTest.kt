package com.example.globalminusone.system

import android.os.BatteryManager
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.core.result.AppErrorKind
import com.example.globalminusone.core.result.AppResult
import com.example.globalminusone.core.result.toAppError
import com.example.globalminusone.core.result.toAppResult
import com.example.globalminusone.data.BatteryCurrentUnitMode
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.media.ActiveMediaTrack
import com.example.globalminusone.system.media.ArtworkEncodeCoordinator
import com.example.globalminusone.system.media.AsyncBrightnessWriter
import com.example.globalminusone.system.media.MediaSessionMetadataBridge
import com.example.globalminusone.system.media.MediaVolumeBackend
import com.example.globalminusone.system.media.MediaVolumeController
import com.example.globalminusone.system.media.isVolumeReadbackAcceptable
import com.example.globalminusone.system.media.normalizePlaybackSpeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class SystemControlAndMonitorHardeningTest {

    @Before
    fun setUp() {
        AppRuntimeLogStore.clearLogs()
        SystemDiagnostics.resetThrottleForTests()
    }

    @After
    fun tearDown() {
        AppRuntimeLogStore.clearLogs()
        SystemDiagnostics.resetThrottleForTests()
    }

    @Test
    fun runCatchingCancellable_andToAppError_alwaysPropagateCancellationAndFatalErrors() {
        assertThrows(CancellationException::class.java) {
            runCatchingCancellable { throw CancellationException("cancelled") }
        }
        assertThrows(OutOfMemoryError::class.java) {
            runCatchingCancellable { throw OutOfMemoryError("oom") }
        }
        assertThrows(AssertionError::class.java) {
            runCatchingCancellable { throw AssertionError("invariant broken") }
        }
        assertThrows(LinkageError::class.java) {
            runCatchingCancellable { throw LinkageError("abi mismatch") }
        }
        assertThrows(CancellationException::class.java) {
            CancellationException("cancelled").toAppError(AppErrorKind.PLATFORM, "E_CANCEL", "cancelled")
        }
        assertThrows(OutOfMemoryError::class.java) {
            OutOfMemoryError("fatal").toAppError(AppErrorKind.PLATFORM, "E_FATAL", "fatal")
        }
        assertThrows(AssertionError::class.java) {
            AssertionError("assert").toAppError(AppErrorKind.PLATFORM, "E_ASSERT", "assert")
        }
        assertEquals(
            AppResult.Success("ok"),
            Result.success("ok").toAppResult(AppErrorKind.NETWORK, "E_NET", "net")
        )
        val mappedFailure = Result.failure<String>(IOException("offline"))
            .toAppResult(AppErrorKind.NETWORK, "E_NET", "network offline")
        assertTrue(mappedFailure is AppResult.Failure)
        assertEquals("E_NET", (mappedFailure as AppResult.Failure).error.code)
        assertThrows(CancellationException::class.java) {
            Result.failure<String>(CancellationException("cancel"))
                .toAppResult(AppErrorKind.NETWORK, "E_NET", "cancel")
        }
        assertThrows(OutOfMemoryError::class.java) {
            Result.failure<String>(OutOfMemoryError("oom"))
                .toAppResult(AppErrorKind.PLATFORM, "E_OOM", "oom")
        }
        val normal = runCatchingCancellable { throw IOException("transient") }
        assertTrue(normal.isFailure)
        assertTrue(normal.exceptionOrNull() is IOException)
    }

    @Test
    fun systemMonitor_batterySnapshot_sanitizesDirtyBroadcastValues() {
        val dirty = parseBatterySnapshot(
            rawLevel = -10,
            rawScale = 0,
            rawStatus = -99,
            rawTempTenths = Int.MIN_VALUE,
            rawVoltageMv = -500
        )
        assertEquals(0, dirty.level)
        assertFalse(dirty.charging)
        assertEquals(0f, dirty.tempC, 0.0001f)
        assertEquals(0, dirty.voltageMv)

        val overRange = parseBatterySnapshot(
            rawLevel = 180,
            rawScale = 100,
            rawStatus = BatteryManager.BATTERY_STATUS_FULL,
            rawTempTenths = 2_500,
            rawVoltageMv = 99_999
        )
        assertEquals(100, overRange.level)
        assertTrue(overRange.charging)
        assertEquals(0f, overRange.tempC, 0.0001f)
        assertEquals(0, overRange.voltageMv)

        val valid = parseBatterySnapshot(
            rawLevel = 42,
            rawScale = 100,
            rawStatus = BatteryManager.BATTERY_STATUS_CHARGING,
            rawTempTenths = 365,
            rawVoltageMv = 4_250
        )
        assertEquals(42, valid.level)
        assertTrue(valid.charging)
        assertEquals(36.5f, valid.tempC, 0.01f)
        assertEquals(4_250, valid.voltageMv)
    }

    @Test
    fun systemMonitor_batteryCurrentAndPower_preventIntMinValueOverflowAndNegativeWatts() {
        assertEquals(0, normalizeBatteryCurrentMa(Int.MIN_VALUE, isCharging = false))
        assertEquals(0, normalizeBatteryCurrentMa(0, isCharging = true))
        assertEquals(2_500, normalizeBatteryCurrentMa(-2_500_000, isCharging = true, mode = BatteryCurrentUnitMode.AUTO))
        assertEquals(-1_200, normalizeBatteryCurrentMa(1_200, isCharging = false, mode = BatteryCurrentUnitMode.MILLI_AMP))

        val minIntWatts = computeBatteryPowerWatts(Int.MIN_VALUE, 4_000)
        assertTrue("Power must be finite and non-negative even for Int.MIN_VALUE", minIntWatts.isFinite() && minIntWatts >= 0f)
        assertEquals(0f, computeBatteryPowerWatts(1_500, -4_000), 0.0001f)
        assertEquals(0f, computeBatteryPowerWatts(1_500, 50_000), 0.0001f)
        assertEquals(10.0f, computeBatteryPowerWatts(-2_500, 4_000), 0.01f)
    }

    @Test
    fun systemMonitor_networkRateAndStorage_handleOverflowResetsAndInvertedBounds() {
        assertEquals(0L, computeSpeedBytesPerSec(-100L, 1_000L))
        assertEquals(0L, computeSpeedBytesPerSec(1_000L, 0L))
        assertEquals(0L, computeSpeedBytesPerSec(1_000L, -500L))
        val saturated = computeSpeedBytesPerSec(Long.MAX_VALUE, 100L)
        assertEquals(Long.MAX_VALUE, saturated)

        val calc = NetworkRateCalculator()
        // Unsupported traffic stats (-1) yield clean zero rates.
        val unsupported = calc.sample(nowMs = 1_000L, totalRx = -1L, totalTx = -1L)
        assertEquals(0L, unsupported.rxRate)
        assertEquals(-1L, unsupported.totalRx)

        // Baseline sample establishes anchor with 0 rate.
        assertEquals(0L, calc.sample(nowMs = 1_000L, totalRx = 10_000L, totalTx = 5_000L).rxRate)
        // Normal 2s delta -> 2000 B/s rx, 500 B/s tx.
        val normal = calc.sample(nowMs = 3_000L, totalRx = 14_000L, totalTx = 6_000L)
        assertEquals(2_000L, normal.rxRate)
        assertEquals(500L, normal.txRate)
        // Counter reset (lower total) must not produce negative rate.
        val reset = calc.sample(nowMs = 5_000L, totalRx = 500L, totalTx = 200L)
        assertEquals(0L, reset.rxRate)
        assertEquals(0L, reset.txRate)
        // Non-monotonic timestamp or huge stale gap (>60s) yields 0 rate.
        assertEquals(0L, calc.sample(nowMs = 4_000L, totalRx = 5_000L, totalTx = 2_000L).rxRate)
        assertEquals(0L, calc.sample(nowMs = 200_000L, totalRx = 50_000L, totalTx = 20_000L).rxRate)

        assertEquals(Triple(0f, 0f, 0), computeStorageUsageGbAndPercent(totalBytes = 0L, availBytes = 100L))
        assertEquals(Triple(0f, 0f, 0), computeStorageUsageGbAndPercent(totalBytes = -10L, availBytes = -5L))
        val availExceedsTotal = computeStorageUsageGbAndPercent(totalBytes = 10_000_000_000L, availBytes = 99_000_000_000L)
        assertEquals(0, availExceedsTotal.third)
        assertTrue(availExceedsTotal.first == 0f && availExceedsTotal.second > 0f)
    }

    @Test
    fun mediaSessionBridge_sanitizesNonFinitePlaybackSpeedAndOverflowingPosition() {
        assertEquals(1f, normalizePlaybackSpeed(Float.NaN, isPlaying = true, isStatePlaying = true), 0.0001f)
        assertEquals(0f, normalizePlaybackSpeed(Float.NaN, isPlaying = false, isStatePlaying = false), 0.0001f)
        assertEquals(1f, normalizePlaybackSpeed(Float.POSITIVE_INFINITY, isPlaying = true, isStatePlaying = true), 0.0001f)
        assertEquals(0f, normalizePlaybackSpeed(Float.NEGATIVE_INFINITY, isPlaying = false, isStatePlaying = false), 0.0001f)
        assertEquals(1f, normalizePlaybackSpeed(-3.5f, isPlaying = true, isStatePlaying = true), 0.0001f)
        assertEquals(16f, normalizePlaybackSpeed(250f, isPlaying = true, isStatePlaying = true), 0.0001f)

        val overflowTrack = ActiveMediaTrack(
            title = "Track",
            artist = "Artist",
            packageName = "com.example.music",
            isPlaying = true,
            positionMs = Long.MAX_VALUE - 500L,
            durationMs = 0L,
            positionUpdatedAtElapsedMs = 1_000L,
            playbackSpeed = 16f
        )
        val estimated = MediaSessionMetadataBridge.estimateTrackPositionMs(overflowTrack, nowElapsedMs = 100_000L)
        assertEquals(Long.MAX_VALUE, estimated)

        val nanSpeedTrack = overflowTrack.copy(positionMs = 12_000L, durationMs = 60_000L, playbackSpeed = Float.NaN)
        assertEquals(12_000L, MediaSessionMetadataBridge.estimateTrackPositionMs(nanSpeedTrack, nowElapsedMs = 20_000L))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun mediaVolumeController_andAsyncBrightnessWriter_isolateNonFatalExceptionsAndLogDiagnostics() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val failingBackend = object : MediaVolumeBackend {
            override fun isVolumeFixed(): Boolean = false
            override fun bounds(): Pair<Int, Int> = 0 to 15
            override fun currentIndex(): Int = 5
            override fun setStreamVolume(index: Int): Boolean = throw IllegalStateException("audio binder offline")
            override fun adjustStreamVolumeStep(direction: Int): Boolean = false
            override suspend fun setViaAuthorizedRoot(index: Int): Boolean = false
            override fun openSystemVolumePanel() = Unit
        }
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val volumeController = MediaVolumeController(
                backend = failingBackend,
                scope = scope,
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher
            )
            assertFalse(volumeController.setPercentSync(80))
            assertTrue(
                AppRuntimeLogStore.query(category = RuntimeLogCategory.OVERLAY, limit = 20)
                    .any { it.code == "MEDIA_VOLUME_SYNC_FAIL" }
            )

            AppRuntimeLogStore.clearLogs()
            val commitRef = AtomicReference<com.example.globalminusone.system.media.MediaVolumeCommitResult?>()
            volumeController.commitPercentAsync(80) { res -> commitRef.set(res) }
            advanceUntilIdle()
            assertFalse(commitRef.get()!!.succeeded)
            assertTrue(
                AppRuntimeLogStore.query(category = RuntimeLogCategory.OVERLAY, limit = 20)
                    .any { it.code == "MEDIA_VOLUME_COMMIT_FAIL" }
            )

            AppRuntimeLogStore.clearLogs()
            val brightnessOk = AtomicReference<Boolean?>(null)
            val writer = AsyncBrightnessWriter(
                scope = scope,
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher,
                writePercent = { throw SecurityException("WRITE_SETTINGS revoked") }
            )
            writer.commit(65) { ok -> brightnessOk.set(ok) }
            advanceUntilIdle()
            assertEquals(false, brightnessOk.get())
            assertTrue(
                AppRuntimeLogStore.query(category = RuntimeLogCategory.OVERLAY, limit = 20)
                    .any { it.code == "BRIGHTNESS_COMMIT_FAIL" }
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun usageTodayStatsProvider_clearsPendingPausesAndIgnoresOrphanPauseEvents() {
        // 1. Orphan PAUSED (without prior RESUMED) must not swallow a later ACTIVITY_STOPPED.
        val afterOrphanPause = UsageTodayStatsProvider.summarizeTransitions(
            events = listOf(
                TodayUsageTransition("com.demo.app", 10_000L, false, "Main", isStopEvent = false),
                TodayUsageTransition("com.demo.app", 100_000L, true, "Main"),
                TodayUsageTransition("com.demo.app", 160_000L, false, "Main", isStopEvent = true)
            ),
            startMs = 0L,
            endMs = 300_000L
        )
        assertEquals(60_000L, afterOrphanPause.topApps.single().foregroundMillis)

        // 2. Screen-off (clearAll) must clear pendingPauses so post-unlock STOPPED closes normally.
        val afterScreenOff = UsageTodayStatsProvider.summarizeTransitions(
            events = listOf(
                TodayUsageTransition("com.demo.app", 10_000L, true, "Main"),
                TodayUsageTransition("com.demo.app", 20_000L, true, "Detail"),
                TodayUsageTransition("com.demo.app", 30_000L, false, "Main", isStopEvent = false),
                TodayUsageTransition(null, 50_000L, false),
                TodayUsageTransition("com.demo.app", 100_000L, true, "Main"),
                TodayUsageTransition("com.demo.app", 140_000L, false, "Main", isStopEvent = true)
            ),
            startMs = 0L,
            endMs = 300_000L
        )
        assertEquals(80_000L, afterScreenOff.topApps.single().foregroundMillis)

        // 3. Delayed STOP from a previous pause within the same screen-on session still consumes its
        //    matching pendingPause (preserving cr_r2_01), while a subsequent pause closes normally.
        val rapidReResume = UsageTodayStatsProvider.summarizeTransitions(
            events = listOf(
                TodayUsageTransition("com.demo.app", 10_000L, true, "Main"),
                TodayUsageTransition("com.demo.app", 30_000L, false, "Main", isStopEvent = false),
                TodayUsageTransition("com.demo.app", 40_000L, true, "Main"),
                TodayUsageTransition("com.demo.app", 45_000L, false, "Main", isStopEvent = true),
                TodayUsageTransition("com.demo.app", 100_000L, false, "Main", isStopEvent = false)
            ),
            startMs = 0L,
            endMs = 300_000L
        )
        assertEquals(80_000L, rapidReResume.topApps.single().foregroundMillis)
    }

    @Test
    fun artworkEncodeCoordinator_recoversAfterExceptionAndOomAndRejectsEmptyBytes() {
        val encodedKeys = CopyOnWriteArrayList<String>()
        val directExecutor = Executor { runnable -> runnable.run() }

        // 1. Non-fatal exception + 0-byte encode never wedge coordinator or publish empty bytes.
        val coordinator = ArtworkEncodeCoordinator<String>(
            worker = directExecutor,
            encode = { payload ->
                when (payload) {
                    "throw-ex" -> throw IllegalStateException("corrupt bitmap")
                    "empty" -> ByteArray(0)
                    else -> byteArrayOf(1, 2, 3)
                }
            },
            onEncoded = { key, _, _ -> encodedKeys += key }
        )
        assertTrue(coordinator.enqueue("k1", "throw-ex"))
        assertTrue(coordinator.enqueue("k2", "empty"))
        assertTrue(coordinator.enqueue("k3", "good"))
        assertEquals(listOf("k3"), encodedKeys)
        assertTrue(
            AppRuntimeLogStore.query(category = RuntimeLogCategory.OVERLAY, limit = 20)
                .any { it.code == "MEDIA_ART_ENCODE_FAIL" }
        )

        // 2. Fatal OOM propagates out of worker AND finally resets running/inFlightKey so next key runs.
        val oomCoordinator = ArtworkEncodeCoordinator<String>(
            worker = directExecutor,
            encode = { payload ->
                if (payload == "oom") throw OutOfMemoryError("bitmap alloc failed")
                byteArrayOf(9, 8)
            },
            onEncoded = { key, _, _ -> encodedKeys += key }
        )
        assertThrows(OutOfMemoryError::class.java) {
            oomCoordinator.enqueue("k-oom", "oom")
        }
        assertTrue(oomCoordinator.enqueue("k-after-oom", "ok"))
        assertEquals(listOf("k3", "k-after-oom"), encodedKeys)

        // 3. compressBitmapToNonEmptyJpegBytes rejects false return and 0-byte output.
        assertNull(MediaSessionMetadataBridge.compressBitmapToNonEmptyJpegBytes { false })
        assertNull(MediaSessionMetadataBridge.compressBitmapToNonEmptyJpegBytes { true })
        assertArrayEquals(
            byteArrayOf(0xFF.toByte(), 0xD8.toByte()),
            MediaSessionMetadataBridge.compressBitmapToNonEmptyJpegBytes { out ->
                out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
                true
            }
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun mediaVolumeReadback_andAsyncBrightnessWriter_enforceSafeBoundsAndPreventStaleOverwrite() = runTest {
        // OEM safe-volume clamp (before=5, target=14, after=6) must NOT pass as acceptable.
        assertFalse(isVolumeReadbackAcceptable(before = 5, target = 14, after = 6, minVol = 0, maxVol = 15))
        assertFalse(isVolumeReadbackAcceptable(before = 30, target = 150, after = 100, minVol = 0, maxVol = 150))
        // Moving opposite direction within tolerance must NOT pass.
        assertFalse(isVolumeReadbackAcceptable(before = 50, target = 55, after = 48, minVol = 0, maxVol = 150))
        // Quantized close readback in the target direction still passes.
        assertTrue(isVolumeReadbackAcceptable(before = 30, target = 73, after = 70, minVol = 0, maxVol = 150))

        // Commit falls back to authorized Root when OEM clamps direct setStreamVolume.
        val rootCalls = AtomicInteger(0)
        val clampedBackend = object : MediaVolumeBackend {
            var vol = 5
            override fun isVolumeFixed(): Boolean = false
            override fun bounds(): Pair<Int, Int> = 0 to 15
            override fun currentIndex(): Int = vol
            override fun setStreamVolume(index: Int): Boolean {
                vol = minOf(index, 6)
                return true
            }
            override fun adjustStreamVolumeStep(direction: Int): Boolean = false
            override suspend fun setViaAuthorizedRoot(index: Int): Boolean {
                rootCalls.incrementAndGet()
                vol = index
                return true
            }
            override fun openSystemVolumePanel() = Unit
        }
        val dispatcher = StandardTestDispatcher(testScheduler)
        val volScope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val controller = MediaVolumeController(clampedBackend, volScope, dispatcher, dispatcher)
            var result: com.example.globalminusone.system.media.MediaVolumeCommitResult? = null
            controller.commitPercentAsync(93) { result = it }
            advanceUntilIdle()
            assertEquals(1, rootCalls.get())
            assertTrue(result!!.succeeded)
            assertEquals(14, clampedBackend.vol)
        } finally {
            volScope.cancel()
        }

        // AsyncBrightnessWriter: commit(50) queued behind an active drag must not overwrite a newer enqueue(90).
        val firstWriteStarted = CountDownLatch(1)
        val releaseFirstWrite = CountDownLatch(1)
        val finalWriteDone = CountDownLatch(1)
        val written = CopyOnWriteArrayList<Int>()
        val ioExecutor = Executors.newSingleThreadExecutor()
        val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val writer = AsyncBrightnessWriter(
                scope = ioScope,
                ioDispatcher = Dispatchers.IO,
                mainDispatcher = Dispatchers.Unconfined,
                writePercent = { pct ->
                    written += pct
                    if (pct == 30) {
                        firstWriteStarted.countDown()
                        releaseFirstWrite.await(3, TimeUnit.SECONDS)
                    } else if (pct == 90) {
                        finalWriteDone.countDown()
                    }
                    true
                }
            )
            writer.enqueue(30)
            assertTrue(firstWriteStarted.await(3, TimeUnit.SECONDS))
            val commitLatch = CountDownLatch(1)
            val commitResult = AtomicReference<Boolean?>(null)
            writer.commit(50) { ok ->
                commitResult.set(ok)
                commitLatch.countDown()
            }
            writer.enqueue(90)
            releaseFirstWrite.countDown()
            assertTrue(commitLatch.await(3, TimeUnit.SECONDS))
            assertTrue(finalWriteDone.await(3, TimeUnit.SECONDS))
            assertEquals(true, commitResult.get())
            assertEquals(listOf(30, 90), written)
        } finally {
            ioScope.cancel()
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun usageTodayStatsProvider_ignoresBlankPackageNamesAndInvertedTimeWindow() {
        val inverted = UsageTodayStatsProvider.summarizeTransitions(
            events = listOf(TodayUsageTransition("com.demo.app", 1_000L, true)),
            startMs = 10_000L,
            endMs = 5_000L
        )
        assertEquals(0, inverted.totalMinutes)
        assertTrue(inverted.topApps.isEmpty())

        val snapshot = UsageTodayStatsProvider.summarizeTransitions(
            events = listOf(
                TodayUsageTransition("", 1_000L, true),
                TodayUsageTransition("   ", 2_000L, true),
                TodayUsageTransition(" com.demo.app ", 60_000L, true),
                TodayUsageTransition(null, 180_000L, false)
            ),
            startMs = 0L,
            endMs = 300_000L
        )
        assertEquals(2, snapshot.totalMinutes)
        assertEquals(listOf("com.demo.app"), snapshot.topApps.map { it.packageName })
    }

    @Test
    fun systemDiagnostics_warnThrottled_respectsWindowAndClockRollback() {
        assertTrue(
            SystemDiagnostics.warnThrottled(
                RuntimeLogCategory.OVERLAY,
                "POLL_ERR",
                "first\nline",
                IllegalStateException("boom\r\ndetail"),
                minIntervalMs = 10_000L,
                nowMs = 1_000L
            )
        )
        assertFalse(
            SystemDiagnostics.warnThrottled(
                RuntimeLogCategory.OVERLAY,
                "POLL_ERR",
                "suppressed",
                minIntervalMs = 10_000L,
                nowMs = 5_000L
            )
        )
        assertTrue(
            SystemDiagnostics.warnThrottled(
                RuntimeLogCategory.OVERLAY,
                "POLL_ERR",
                "after window",
                minIntervalMs = 10_000L,
                nowMs = 12_000L
            )
        )
        // Clock rollback must not permanently wedge logging.
        assertTrue(
            SystemDiagnostics.warnThrottled(
                RuntimeLogCategory.OVERLAY,
                "POLL_ERR",
                "after rollback",
                minIntervalMs = 10_000L,
                nowMs = 500L
            )
        )
        val entries = AppRuntimeLogStore.query(category = RuntimeLogCategory.OVERLAY, limit = 20)
            .filter { it.code == "POLL_ERR" }
        assertEquals(3, entries.size)
        assertFalse(entries.any { '\n' in it.message || '\r' in it.message })
    }
}
