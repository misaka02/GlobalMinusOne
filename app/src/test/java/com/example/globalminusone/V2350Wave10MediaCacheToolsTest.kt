package com.example.globalminusone

import com.example.globalminusone.data.policy.CountdownTimerController
import com.example.globalminusone.data.policy.CountdownTimerScheduler
import com.example.globalminusone.data.policy.QuickCalculatorEngine
import com.example.globalminusone.data.policy.runWithInterruptibleDecodeTimeout
import com.example.globalminusone.system.TodayUsageTransition
import com.example.globalminusone.system.UsageTodayStatsProvider
import com.example.globalminusone.system.media.ActiveMediaTrack
import com.example.globalminusone.system.media.MediaSessionMetadataBridge
import com.example.globalminusone.system.media.RadioState
import com.example.globalminusone.system.media.resolveEffectiveMediaPlaying
import com.example.globalminusone.system.media.shouldCommitRadioRefresh
import com.example.globalminusone.system.media.verifyRadioChange
import com.example.globalminusone.ui.panel.cards.AppUsageTransition
import com.example.globalminusone.ui.panel.cards.UserIconCache
import com.example.globalminusone.ui.panel.cards.summarizeAppUsage
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class V2350Wave10MediaCacheToolsTest {

    private fun readSource(relativeFromAppRoot: String): String {
        val candidates = listOf(File(relativeFromAppRoot), File("app", relativeFromAppRoot))
        val target = candidates.firstOrNull { it.isFile }
            ?: error("Source file not found from ${File(".").absolutePath}: $relativeFromAppRoot")
        return target.readText()
    }

    @Test
    fun `r18_01 media position extrapolates with elapsed time and speed and respects bounds`() {
        val track = ActiveMediaTrack(
            title = "Song",
            artist = "Artist",
            packageName = "com.music",
            isPlaying = true,
            positionMs = 10_000L,
            durationMs = 60_000L,
            positionUpdatedAtElapsedMs = 1_000L,
            playbackSpeed = 1.5f
        )
        assertEquals(16_000L, MediaSessionMetadataBridge.estimateTrackPositionMs(track, nowElapsedMs = 5_000L))
        assertEquals(60_000L, MediaSessionMetadataBridge.estimateTrackPositionMs(track, nowElapsedMs = 100_000L))
        assertEquals(
            10_000L,
            MediaSessionMetadataBridge.estimateTrackPositionMs(track.copy(isPlaying = false), nowElapsedMs = 5_000L)
        )
        assertEquals(
            10_000L,
            MediaSessionMetadataBridge.estimateTrackPositionMs(track.copy(playbackSpeed = 0f), nowElapsedMs = 5_000L)
        )
        assertEquals(
            10_000L,
            MediaSessionMetadataBridge.estimateTrackPositionMs(
                track.copy(positionUpdatedAtElapsedMs = 0L),
                nowElapsedMs = 5_000L
            )
        )
        assertNotEquals(track, track.copy(playbackSpeed = 1.0f))
        assertNotEquals(track, track.copy(positionUpdatedAtElapsedMs = 2_000L))
    }

    @Test
    fun `r18_02 effective media playing prefers selected session state over global audio active`() {
        val paused = ActiveMediaTrack("S", "A", "com.m", isPlaying = false, positionMs = 0L, durationMs = 1000L)
        val playing = paused.copy(isPlaying = true)
        assertFalse(resolveEffectiveMediaPlaying(paused, globalMusicActive = true))
        assertTrue(resolveEffectiveMediaPlaying(playing, globalMusicActive = false))
        assertTrue(resolveEffectiveMediaPlaying(null, globalMusicActive = true))
        assertFalse(resolveEffectiveMediaPlaying(null, globalMusicActive = false))
    }

    @Test
    fun `r18_04 usage trackers handle multi instance same activity and ignore stale stopped`() {
        val today = UsageTodayStatsProvider.summarizeTransitions(
            events = listOf(
                TodayUsageTransition("com.app", 100L, true, "Main", instanceId = 1),
                TodayUsageTransition("com.app", 120L, true, "Main", instanceId = 2),
                TodayUsageTransition("com.app", 150L, false, "Main", instanceId = 1, isStopEvent = false),
                TodayUsageTransition("com.app", 160L, false, "Main", instanceId = 1, isStopEvent = true),
                TodayUsageTransition("com.app", 200L, false, "Main", instanceId = 2, isStopEvent = false)
            ),
            startMs = 0L,
            endMs = 300L
        )
        assertEquals(100L, today.topApps.single().foregroundMillis)

        val fallback = summarizeAppUsage(
            events = listOf(
                AppUsageTransition("com.app", 100L, true, "Main"),
                AppUsageTransition("com.app", 105L, true, "Detail"),
                AppUsageTransition("com.app", 115L, false, "Main"),
                AppUsageTransition("com.app", 120L, true, "Main"),
                AppUsageTransition("com.app", 130L, false, "Detail"),
                AppUsageTransition("com.app", 140L, false, "Main", isStopEvent = true),
                AppUsageTransition("com.app", 200L, false, "Main")
            ),
            start = 0L,
            end = 300L
        )
        assertEquals(100L, fallback.foregroundMillis)
    }

    @Test
    fun `r18_07 radio epoch guard prevents stale commit and aborts verification`() = runBlocking {
        assertTrue(shouldCommitRadioRefresh(startedEpoch = 3L, currentEpoch = 3L))
        assertFalse(shouldCommitRadioRefresh(startedEpoch = 3L, currentEpoch = 4L))

        val continueFlag = AtomicBoolean(true)
        val observations = AtomicInteger(0)
        val result = verifyRadioChange(
            targetOn = true,
            command = { true },
            observe = {
                if (observations.incrementAndGet() >= 2) continueFlag.set(false)
                RadioState.Off
            },
            attempts = 10,
            waitStep = {},
            shouldContinue = { continueFlag.get() }
        )
        assertFalse(result.succeeded)
        assertTrue(result.message.contains("切换"))
        assertEquals(2, observations.get())
    }

    @Test
    fun `r20_01 interruptible decode timeout and cancellation close stream and release semaphore`() = runBlocking {
        val executor = Executors.newCachedThreadPool()
        val semaphore = Semaphore(2)
        try {
            val closedOnTimeout = AtomicBoolean(false)
            val gate1 = CountDownLatch(1)
            val timedOut = try {
                semaphore.withPermit {
                    val active = AtomicReference<Closeable?>(null)
                    val stream = object : InputStream() {
                        override fun read(): Int {
                            gate1.await(5, TimeUnit.SECONDS)
                            return -1
                        }

                        override fun close() {
                            closedOnTimeout.set(true)
                            gate1.countDown()
                        }
                    }
                    active.set(stream)
                    runWithInterruptibleDecodeTimeout(executor, 120L, active) {
                        stream.read()
                    }
                }
                false
            } catch (_: TimeoutCancellationException) {
                true
            }
            assertTrue(timedOut)
            assertTrue(closedOnTimeout.get())
            assertEquals(2, semaphore.availablePermits)

            val closedOnCancel = AtomicBoolean(false)
            val started = CountDownLatch(1)
            val gate2 = CountDownLatch(1)
            val job = launch(Dispatchers.Default) {
                semaphore.withPermit {
                    val active = AtomicReference<Closeable?>(null)
                    val stream = object : InputStream() {
                        override fun read(): Int {
                            started.countDown()
                            gate2.await(5, TimeUnit.SECONDS)
                            return -1
                        }

                        override fun close() {
                            closedOnCancel.set(true)
                            gate2.countDown()
                        }
                    }
                    active.set(stream)
                    runWithInterruptibleDecodeTimeout(executor, 5_000L, active) {
                        stream.read()
                    }
                }
            }
            assertTrue(started.await(2, TimeUnit.SECONDS))
            delay(30L)
            job.cancelAndJoin()
            assertTrue(closedOnCancel.get())
            assertEquals(2, semaphore.availablePermits)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `r20_02 photo cube card binds remember key to running and clears bitmap when paused`() {
        val src = readSource("src/main/java/com/example/globalminusone/ui/panel/cards/PhotoCubeCard.kt")
        assertTrue(src.contains("remember(running, requestedUri, currentRevision)"))
        assertTrue(src.contains("if (running) (cachedBitmap ?: frame?.second) else null"))
    }

    @Test
    fun `r20_04 user icon negative cache expires by ttl for transient vs missing failures`() {
        val origClock = UserIconCache.clockMs
        var now = 1_000L
        UserIconCache.trimMemory(clearAll = true)
        UserIconCache.clockMs = { now }
        try {
            UserIconCache.recordFailure("content://test/transient.png", 1L, transient = true)
            UserIconCache.recordFailure("content://test/missing.png", 1L, transient = false)
            assertTrue(UserIconCache.isKnownMissing("content://test/transient.png", 1L))
            assertTrue(UserIconCache.isKnownMissing("content://test/missing.png", 1L))

            now += 10_000L
            assertFalse(UserIconCache.isKnownMissing("content://test/transient.png", 1L))
            assertTrue(UserIconCache.isKnownMissing("content://test/missing.png", 1L))

            now += 50_000L
            assertFalse(UserIconCache.isKnownMissing("content://test/missing.png", 1L))
        } finally {
            UserIconCache.clockMs = origClock
            UserIconCache.trimMemory(clearAll = true)
        }
    }

    @Test
    fun `r21_01 r21_02 a057 countdown schedules background alerts and handles running minus safely`() {
        var now = 10_000L
        var lastScheduledDelay = -1L
        val cancelCalls = AtomicInteger(0)
        val finishCallbacks = AtomicInteger(0)
        val scheduler = object : CountdownTimerScheduler {
            override fun schedule(delayMs: Long, onDue: () -> Unit) {
                lastScheduledDelay = delayMs
            }

            override fun cancel() {
                cancelCalls.incrementAndGet()
            }
        }
        val controller = CountdownTimerController({ now }, scheduler)
        controller.setOnFinishedListener {
            finishCallbacks.incrementAndGet()
            true
        }
        controller.selectPresetSeconds(10)
        controller.startOrResume()
        assertEquals(10_000L, lastScheduledDelay)

        now += 5_000L
        controller.adjustSeconds(-2)
        val adjusted = controller.state.value
        assertTrue(adjusted.running)
        assertEquals(3_000L, adjusted.remainingMs)
        assertEquals(3_000L, lastScheduledDelay)

        controller.adjustSeconds(-60)
        val completed = controller.state.value
        assertFalse(completed.running)
        assertEquals(0L, completed.remainingMs)
        assertFalse(completed.finished)
        assertEquals(1, finishCallbacks.get())
        assertTrue(cancelCalls.get() >= 1)

        val engineSrc = readSource("src/main/java/com/example/globalminusone/data/policy/CountdownTimerEngine.kt")
        assertTrue(engineSrc.contains("SystemClock.elapsedRealtime()"))
        assertFalse(engineSrc.contains("System.nanoTime()"))
    }

    @Test
    fun `r21_03 r21_04 calculator supports unary minus after mul div and scientific notation chaining`() {
        var expr = ""
        listOf("2", "×", "-", "3").forEach { expr = QuickCalculatorEngine.appendToken(expr, it) }
        assertEquals("2×-3", expr)
        assertEquals("-6", QuickCalculatorEngine.evaluate(expr))

        assertEquals("-5", QuickCalculatorEngine.evaluate("10÷-2"))
        assertEquals("2+", QuickCalculatorEngine.appendToken("2×-", "+"))
        assertEquals("0.000000000001", QuickCalculatorEngine.evaluate("1÷1000000000000"))

        val largeCommit = QuickCalculatorEngine.commitExpression("10000000000×10000000000")
        assertEquals("1E+20", largeCommit)
        assertEquals("2E+20", QuickCalculatorEngine.evaluate("${largeCommit}×2"))
        assertEquals("1", QuickCalculatorEngine.evaluate("1E-20×100000000000000000000"))

        val thirdCommit = QuickCalculatorEngine.commitExpression("1÷3")
        assertEquals("0.33333333333333", thirdCommit)
        assertEquals("1", QuickCalculatorEngine.evaluate("${thirdCommit}×3"))
    }

    @Test
    fun `a029 a074 a105 source guards verify popup and panel close triggers`() {
        val cardsSrc = readSource("src/main/java/com/example/globalminusone/ui/panel/cards/PanelCards.kt")
        assertTrue(cardsSrc.contains("closeContainerPopup(); openFiles?.invoke()"))
        assertTrue(cardsSrc.contains("StatScreenTimeComponent(onRequestClose = onRequestClose)"))

        val menuSrc = readSource("src/main/java/com/example/globalminusone/ui/panel/cards/AppContextMenu.kt")
        assertTrue(menuSrc.contains("ACTION_APPLICATION_DETAILS_SETTINGS"))
        assertTrue(menuSrc.contains("closePanel?.invoke()"))

        val usageSrc = readSource("src/main/java/com/example/globalminusone/ui/panel/cards/UsageDataComponents.kt")
        assertTrue(usageSrc.contains("Settings.ACTION_USAGE_ACCESS_SETTINGS"))
        assertTrue(usageSrc.contains("onRequestClose()"))
    }
}
