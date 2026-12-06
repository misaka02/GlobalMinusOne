package com.example.globalminusone

import android.content.ContextWrapper
import android.content.SharedPreferences
import android.media.AudioDeviceInfo
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LinearReorderOutcome
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.policy.TriggerPauseClock
import com.example.globalminusone.data.storage.AtomicStateFileStore
import com.example.globalminusone.data.storage.ConfigurationCodec
import com.example.globalminusone.service.overlay.ActiveWindowTracker
import com.example.globalminusone.service.overlay.OverlayPowerGuard
import com.example.globalminusone.service.overlay.OverlayStartReceipt
import com.example.globalminusone.service.overlay.ScenarioAdjustmentTracker
import com.example.globalminusone.service.overlay.ScenarioPendingRestore
import com.example.globalminusone.service.overlay.ScenarioRestorePersistence
import com.example.globalminusone.service.overlay.SecondSlideGuard
import com.example.globalminusone.service.overlay.SecondSlideStrokeResult
import com.example.globalminusone.service.overlay.WidgetAuthorizationGuard
import com.example.globalminusone.service.overlay.WidgetLifecycleReconciler
import com.example.globalminusone.service.overlay.resolveOverlayTileSnapshot
import com.example.globalminusone.service.overlay.shouldFinishSettingsOnReturn
import com.example.globalminusone.system.ScenarioSignalProbe
import com.example.globalminusone.system.agent.POD_TARGET_BROWSER
import com.example.globalminusone.system.agent.POD_TARGET_BROWSER_PREFIX
import com.example.globalminusone.system.media.ArtworkEncodeCoordinator
import com.example.globalminusone.ui.panel.PanelActions
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.agent.PodDispatchResult
import com.example.globalminusone.ui.panel.agent.PodDispatchStatus
import com.example.globalminusone.ui.panel.agent.dispatchAgentPanelPodDetailed
import com.example.globalminusone.ui.settings.PendingOverlayTransition
import com.example.globalminusone.ui.settings.evaluatePendingOverlayAck
import com.example.globalminusone.ui.settings.resolveOverlayHeroLabels
import com.example.globalminusone.ui.settings.resolvePendingTimeoutMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private class Wave3MemoryPreferences(
    initial: Map<String, Any?> = emptyMap(),
    var throwOnWrite: Boolean = false
) : SharedPreferences {
    private val map = LinkedHashMap<String, Any?>(initial)
    override fun getAll(): MutableMap<String, *> = LinkedHashMap(map)
    override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? {
        @Suppress("UNCHECKED_CAST")
        return (map[key] as? Set<String>)?.toMutableSet() ?: defValues
    }
    override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
    override fun contains(key: String?): Boolean = map.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, Any?>()
        private var clear = false
        override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
        override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
            if (key != null) pending[key] = values?.toSet()
        }
        override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
        override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
        override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
        override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
        override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean {
            if (throwOnWrite) return false
            if (clear) map.clear()
            pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
            return true
        }
        override fun apply() {
            if (throwOnWrite) error("Simulated synchronous write failure")
            commit()
        }
    }
}

private class InMemoryScenarioPersistence : ScenarioRestorePersistence {
    var saved: ScenarioPendingRestore? = null
    override fun save(snapshot: ScenarioPendingRestore) { saved = snapshot }
    override fun load(): ScenarioPendingRestore? = saved
    override fun clear() { saved = null }
}

class V2310Wave3OverlayWidgetTest {

    private fun testPalette() = PanelPalette(
        panelBackgroundBrush = SolidColor(Color.Black),
        cardBackground = Color.Black,
        cardBorder = Color.Gray,
        textPrimary = Color.White,
        textSecondary = Color.Gray,
        accent = Color.Cyan,
        isDark = true
    )

    @Test
    fun `c1_1 scenario tracker skips redundant writes when target already matches last applied`() {
        var volume = 30
        var volumeWrites = 0
        val tracker = ScenarioAdjustmentTracker()

        tracker.apply(
            pkg = "com.example.video",
            volumeTarget = 80,
            brightnessTarget = -1,
            readVolume = { volume },
            writeVolume = { volumeWrites++; volume = it; true },
            readBrightness = { 50 },
            writeBrightness = { true }
        )
        assertEquals(1, volumeWrites)
        assertEquals(80, volume)

        tracker.apply(
            pkg = "com.example.video",
            volumeTarget = 80,
            brightnessTarget = -1,
            readVolume = { volume },
            writeVolume = { volumeWrites++; volume = it; true },
            readBrightness = { 50 },
            writeBrightness = { true }
        )
        assertEquals(1, volumeWrites)
    }

    @Test
    fun `c1_2 rule exit preserves manual user override and persists failed restores across instances`() {
        val store = InMemoryScenarioPersistence()
        val tracker1 = ScenarioAdjustmentTracker(store)
        var volume = 25
        var brightness = 40

        tracker1.apply(
            pkg = "com.example.player",
            volumeTarget = 75,
            brightnessTarget = 90,
            readVolume = { volume },
            writeVolume = { volume = it; true },
            readBrightness = { brightness },
            writeBrightness = { brightness = it; true }
        )
        assertEquals(75, volume)
        assertEquals(90, brightness)
        assertNotNull(store.load())

        // User manually changes volume to 55 while scenario stays active; brightness stays at 90.
        volume = 55
        // Brightness restore fails on first exit attempt -> failure tracked & persisted; volume NOT overwritten!
        val restored = tracker1.restoreAll(
            writeVolume = { volume = it; true },
            writeBrightness = { false },
            readVolume = { volume },
            readBrightness = { brightness }
        )
        assertFalse(restored)
        assertTrue(tracker1.lastRestoreFailed)
        assertEquals(55, volume)
        assertNull(store.load()?.volume)
        assertEquals(40, store.load()?.brightness?.baseline)

        // New instance (after AccessibilityService restart) recovers brightness baseline while respecting manual edits.
        val tracker2 = ScenarioAdjustmentTracker(store)
        assertTrue(
            tracker2.recoverPendingOnStartup(
                readVolume = { volume },
                writeVolume = { volume = it; true },
                readBrightness = { brightness },
                writeBrightness = { brightness = it; true }
            )
        )
        assertEquals(55, volume)
        assertEquals(40, brightness)
        assertNull(store.load())
    }

    @Test
    fun `c1_3 bluetooth audio output classifier and condition monitor backoff retry`() {
        assertTrue(ScenarioSignalProbe.isBluetoothAudioOutputType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 30))
        assertTrue(ScenarioSignalProbe.isBluetoothAudioOutputType(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 30))
        assertFalse(ScenarioSignalProbe.isBluetoothAudioOutputType(AudioDeviceInfo.TYPE_BLE_HEADSET, 30))
        assertTrue(ScenarioSignalProbe.isBluetoothAudioOutputType(AudioDeviceInfo.TYPE_BLE_HEADSET, Build.VERSION_CODES.S))
        assertTrue(ScenarioSignalProbe.isBluetoothAudioOutputType(AudioDeviceInfo.TYPE_BLE_SPEAKER, Build.VERSION_CODES.S))
        assertFalse(ScenarioSignalProbe.isBluetoothAudioOutputType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, Build.VERSION_CODES.S))

        assertEquals(2_000L, com.example.globalminusone.service.overlay.ScenarioConditionMonitor.computeRetryDelayMs(0))
        assertEquals(6_000L, com.example.globalminusone.service.overlay.ScenarioConditionMonitor.computeRetryDelayMs(1))
        assertEquals(15_000L, com.example.globalminusone.service.overlay.ScenarioConditionMonitor.computeRetryDelayMs(2))
        assertNull(com.example.globalminusone.service.overlay.ScenarioConditionMonitor.computeRetryDelayMs(3))
    }

    @Test
    fun `c1_4 cross-app transient overlay does not replace trusted foreground package`() {
        val tracker = ActiveWindowTracker()
        tracker.record("com.example.notes", "com.example.notes.EditorActivity", isVerifiedActivity = true, nowMs = 100L)

        // Cross-app system/IME/popup Dialog arrives without Activity verification -> transient only.
        val afterDialog = tracker.record(
            "com.example.assistant", "android.app.Dialog", isVerifiedActivity = false, nowMs = 200L
        )
        assertFalse(afterDialog.foregroundAdopted)
        assertEquals("com.example.notes", afterDialog.current.packageName)
        assertEquals("com.example.notes.EditorActivity", afterDialog.current.className)
        assertEquals("com.example.assistant", afterDialog.transientOverlay?.packageName)
        assertEquals("com.example.notes", tracker.currentTrustedPackage())

        // Same-package dialog updates timestamp cleanly without dropping class name.
        val sameAppDialog = tracker.record(
            "com.example.notes", "android.app.AlertDialog", isVerifiedActivity = false, nowMs = 250L
        )
        assertTrue(sameAppDialog.foregroundAdopted)
        assertEquals("com.example.notes.EditorActivity", sameAppDialog.current.className)
    }

    @Test
    fun `c1_5 overlay tile snapshot, return policy, and boot receiver user-unlocked contract`() {
        val enabledNotReady = resolveOverlayTileSnapshot(
            overlayGranted = true, serviceEnabled = true, isServiceRunning = false, isPanelExpanded = false
        )
        assertFalse(enabledNotReady.active)

        val ready = resolveOverlayTileSnapshot(
            overlayGranted = true, serviceEnabled = true, isServiceRunning = true, isPanelExpanded = false
        )
        assertTrue(ready.active)

        assertFalse(shouldFinishSettingsOnReturn(canOpen = false, receipt = OverlayStartReceipt.REQUEST_ACCEPTED))
        assertFalse(shouldFinishSettingsOnReturn(canOpen = true, receipt = OverlayStartReceipt.REQUEST_REJECTED))
        assertTrue(shouldFinishSettingsOnReturn(canOpen = true, receipt = OverlayStartReceipt.REQUEST_ACCEPTED))
        assertTrue(shouldFinishSettingsOnReturn(canOpen = true, receipt = OverlayStartReceipt.ALREADY_SHOWN))

        val manifest = File("app/src/main/AndroidManifest.xml")
        if (manifest.exists()) {
            assertFalse(manifest.readText().contains("android.intent.action.USER_UNLOCKED"))
        }
    }

    @Test
    fun `c1_6 suspension ball accessibility contract exposes performClick and exit-mouse delegate`() {
        val ballSrc = File("src/main/java/com/example/globalminusone/service/overlay/SuspensionBallView.kt")
            .takeIf { it.exists() }
            ?: File("app/src/main/java/com/example/globalminusone/service/overlay/SuspensionBallView.kt")
        val visualsSrc = File(ballSrc.parentFile, "SuspensionBallVisuals.kt")
        val ballText = ballSrc.readText()
        val visualsText = visualsSrc.readText()
        assertTrue(ballText.contains("override fun performClick(): Boolean"))
        assertTrue(ballText.contains("super.performClick()"))
        assertTrue(visualsText.contains("AccessibilityNodeInfoCompat.ACTION_CLICK"))
        assertTrue(visualsText.contains("ACTION_ID_BALL_EXIT_MOUSE"))
    }

    @Test
    fun `c1_7 trigger pause clock is monotonic in-session and re-anchors wall deadline across restart`() {
        val clock = TriggerPauseClock()
        val wallDeadline = clock.recordSessionPause(durationMs = 60_000L, wallNowMs = 1_000_000L, monotonicNowMs = 10_000L)
        assertEquals(1_060_000L, wallDeadline)

        // Wall clock rolls backward by 1 hour: in-session monotonic clock still sees 45s remaining!
        val backward = clock.evaluate(wallDeadline, wallNowMs = 1_000_000L - 3_600_000L, monotonicNowMs = 25_000L)
        assertTrue(backward.paused)
        assertEquals(45_000L, backward.remainingMs)

        // Monotonic clock passes 60s -> expires reliably even if wall clock is behind.
        val expired = clock.evaluate(wallDeadline, wallNowMs = 500_000L, monotonicNowMs = 70_000L)
        assertFalse(expired.paused)
        assertEquals(0L, expired.remainingMs)

        // Fresh clock instance after process restart re-anchors from persisted wall deadline.
        val restartedClock = TriggerPauseClock()
        val resumed = restartedClock.evaluate(wallDeadlineMs = 2_050_000L, wallNowMs = 2_010_000L, monotonicNowMs = 5_000L)
        assertTrue(resumed.paused)
        assertEquals(40_000L, resumed.remainingMs)
    }

    @Test
    fun `c2_1 widget lifecycle defers unbind until disk revision commits and protects authorizing ids`() {
        val deleted = ArrayList<Int>()
        val reconciler = WidgetLifecycleReconciler { deleted += it; true }

        // Remove widget 101 in memory for pending revision 4: MUST NOT unbind yet!
        reconciler.onMemoryRetainedChanged(setOf(101, 102), setOf(102), requiredDiskRevision = 4L)
        assertTrue(deleted.isEmpty())

        // Revision 3 commits (still older than removal revision 4) -> still retained.
        reconciler.onDiskRevisionCommitted(committedRevision = 3L, committedDiskWidgetIds = setOf(101, 102), currentMemoryRetainedIds = setOf(102))
        assertTrue(deleted.isEmpty())

        // Revision 4 commits with 101 no longer on disk or in memory -> NOW deleted!
        reconciler.onDiskRevisionCommitted(committedRevision = 4L, committedDiskWidgetIds = setOf(102), currentMemoryRetainedIds = setOf(102))
        assertEquals(listOf(101), deleted)

        // Startup orphan sweep deletes abandoned host ID 205, never touches authorizing ID 206 or disk ID 102.
        WidgetAuthorizationGuard.markAuthorizing(206)
        try {
            val orphans = reconciler.reconcileStartupOrphans(
                hostAllocatedIds = setOf(102, 205, 206),
                committedDiskWidgetIds = setOf(102),
                currentMemoryRetainedIds = setOf(102)
            )
            assertEquals(listOf(205), orphans)
        } finally {
            WidgetAuthorizationGuard.unmarkAuthorizing(206)
        }
    }

    @Test
    fun `c2_2 power guard queries live screen interactive state on registration`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            var interactiveReported: Boolean? = null
            var pauseCalls = 0
            val guard = OverlayPowerGuard(
                context = ContextWrapper(null),
                scope = scope,
                widgetHostManager = null,
                hasWidgets = { true },
                onScreenInteractiveChanged = { interactiveReported = it },
                readScreenInteractive = { false },
                onPauseWidgets = { pauseCalls++ }
            )
            guard.register()
            assertFalse(guard.isScreenInteractive)
            assertEquals(false, interactiveReported)
            assertEquals(1, pauseCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `c2_3 artwork encoder deduplicates active key, caps queue to latest slot, and skips stale before encode`() {
        val queued = ArrayDeque<Runnable>()
        val encodedKeys = ArrayList<String>()
        val delivered = ArrayList<String>()
        val worker = Executor { queued.addLast(it) }

        val coordinator = ArtworkEncodeCoordinator<String>(
            worker = worker,
            encode = { key -> encodedKeys += key; key.encodeToByteArray() },
            onEncoded = { key, _, _ -> delivered += key }
        )

        assertTrue(coordinator.enqueue("art-A", "art-A"))
        assertFalse(coordinator.enqueue("art-A", "art-A")) // Duplicate pending key dropped
        assertTrue(coordinator.enqueue("art-B", "art-B"))  // Latest supersedes A
        assertTrue(coordinator.enqueue("art-C", "art-C"))  // Latest supersedes B
        assertEquals(1, queued.size) // Bounded queue starts only one drain task

        queued.removeFirst().run()
        assertEquals(listOf("art-C"), encodedKeys) // A and B never even ran encode!
        assertEquals(listOf("art-C"), delivered)

        // Invalidate supersedes pending before worker runs.
        assertTrue(coordinator.enqueue("art-D", "art-D"))
        coordinator.invalidate()
        queued.removeFirst().run()
        assertEquals(listOf("art-C"), encodedKeys)
    }

    @Test
    fun `c2_4 pod router checks open result before closing old pod and honors queued async results`() {
        val repo = MinusOneRepository(Wave3MemoryPreferences())
        var closedOldPod = 0
        val results = ArrayList<PodDispatchResult>()

        // Full tab / rejected browser open MUST return REJECTED synchronously and keep old Pod open.
        val rejected = dispatchAgentPanelPodDetailed(
            context = ContextWrapper(null),
            repository = repo,
            overlayHost = null,
            panelActions = PanelActions(openBrowser = { true }, openBrowserUrl = { false }),
            palette = testPalette(),
            activeSide = TriggerSide.LEFT,
            ownerToken = Any(),
            target = "${POD_TARGET_BROWSER_PREFIX}https://example.com",
            sessionToken = 7L,
            isMainThread = { true },
            onResult = { results += it },
            onAfterOpenSuccess = { closedOldPod++ },
            onClosePanel = {}
        )
        assertEquals(PodDispatchStatus.REJECTED, rejected.status)
        assertEquals(0, closedOldPod)

        // Invalid URL is rejected before ever scheduling or closing old Pod.
        val badUrl = dispatchAgentPanelPodDetailed(
            context = ContextWrapper(null),
            repository = repo,
            overlayHost = null,
            panelActions = PanelActions(openBrowser = { true }, openBrowserUrl = { true }),
            palette = testPalette(),
            activeSide = TriggerSide.LEFT,
            ownerToken = Any(),
            target = "${POD_TARGET_BROWSER_PREFIX}javascript:alert(1)",
            sessionToken = 8L,
            isMainThread = { false },
            onAfterOpenSuccess = { closedOldPod++ },
            onClosePanel = {}
        )
        assertEquals(PodDispatchStatus.REJECTED, badUrl.status)
        assertEquals(0, closedOldPod)

        // Background thread call returns QUEUED synchronously, then delivers SHOWN & closes old pod on main drain.
        var scheduled: Runnable? = null
        val queued = dispatchAgentPanelPodDetailed(
            context = ContextWrapper(null),
            repository = repo,
            overlayHost = null,
            panelActions = PanelActions(openBrowser = { true }),
            palette = testPalette(),
            activeSide = TriggerSide.LEFT,
            ownerToken = Any(),
            target = POD_TARGET_BROWSER,
            sessionToken = 9L,
            isMainThread = { false },
            postToMain = { block -> scheduled = Runnable { block() } },
            onResult = { results += it },
            onAfterOpenSuccess = { closedOldPod++ },
            onClosePanel = {}
        )
        assertEquals(PodDispatchStatus.QUEUED, queued.status)
        assertEquals(0, closedOldPod)
        scheduled?.run()
        assertEquals(1, closedOldPod)
        assertEquals(PodDispatchStatus.SHOWN, results.last().status)
        assertEquals(9L, results.last().sessionToken)
    }

    @Test
    fun `c2_5 second slide guard rejects tap or outward drag on first stroke and clears on cancel`() {
        val guard = SecondSlideGuard()

        // Bare tap on DOWN+UP without inward distance does NOT arm.
        guard.beginPriming(10f, 500f)
        val tapResult = guard.finishPriming(
            x = 14f, y = 502f, foregroundPkg = "com.game", position = TriggerPosition.LEFT,
            minDistanceDp = 36, density = 2f, nowMs = 1_000L
        )
        assertEquals(SecondSlideStrokeResult.DISCARDED, tapResult)
        assertFalse(guard.isArmed)

        // Qualified inward swipe from LEFT (dx = +90 >= 72px) arms guard.
        guard.beginPriming(10f, 500f)
        assertTrue(guard.updatePriming(100f, 505f, TriggerPosition.LEFT, minDistanceDp = 36, density = 2f))
        val armedResult = guard.finishPriming(
            x = 100f, y = 505f, foregroundPkg = "com.game", position = TriggerPosition.LEFT,
            minDistanceDp = 36, density = 2f, nowMs = 2_000L
        )
        assertEquals(SecondSlideStrokeResult.ARMED, armedResult)
        assertTrue(guard.isArmed)

        // Cancelled stroke clears priming + arming cleanly.
        guard.cancel()
        assertFalse(guard.isArmed)
        assertFalse(guard.tryConsumeArmed(100f, 505f, "com.game", nowMs = 2_300L, timeoutMs = 1_200L, maxDriftPx = 96f))

        // Re-arm and verify second touch near start edge within timeout & proximity succeeds once.
        guard.beginPriming(10f, 500f)
        assertEquals(
            SecondSlideStrokeResult.ARMED,
            guard.finishPriming(190f, 500f, "com.game", TriggerPosition.LEFT, 36, 2f, 3_000L)
        )
        assertTrue(guard.tryConsumeArmed(18f, 505f, "com.game", nowMs = 3_500L, timeoutMs = 1_200L, maxDriftPx = 96f))
        assertFalse(guard.isArmed)
    }

    @Test
    fun `c2_6 flushAsync returns immediately off IO lock and advances committed disk revision asynchronously`() {
        val dir = Files.createTempDirectory("gmo-w3-flush-").toFile()
        try {
            val file = File(dir, "state_v5.json")
            val committed = CountDownLatch(1)
            val revCounter = AtomicInteger(0)
            val store = AtomicStateFileStore(
                targetFile = file,
                debounceMs = 60_000L,
                onRevisionCommitted = { rev ->
                    revCounter.set(rev.toInt())
                    committed.countDown()
                }
            )
            val rev = store.scheduleWriteWithRevision(ConfigurationCodec.encode(GlobalMinusOneState()))
            assertEquals(0, revCounter.get())

            val scheduledRev = store.flushAsync()
            assertEquals(rev, scheduledRev)
            assertTrue("Async flush should commit quickly without caller blocking", committed.await(3, TimeUnit.SECONDS))
            assertEquals(rev.toInt(), revCounter.get())
            assertTrue(file.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `c2_7 repository commitLinearReorderDetailed reports locked, unchanged, stale, and write-rejected outcomes`() {
        val page = PageConfig(
            id = "p1",
            name = "Main",
            layoutType = PageLayoutType.LINEAR,
            components = listOf(
                ComponentItem(id = "a", type = ComponentType.SWITCH_WIFI, title = "WiFi"),
                ComponentItem(id = "b", type = ComponentType.SWITCH_BLUETOOTH, title = "BT")
            )
        )
        val initialRaw = ConfigurationCodec.encode(GlobalMinusOneState(pages = listOf(page)))
        val prefs = Wave3MemoryPreferences(mapOf("state_json_v5" to initialRaw))
        val repo = MinusOneRepository(prefs)
        assertTrue(repo.setEditMode(true))

        val session = repo.beginLinearReorder("p1")
        assertNotNull(session)
        assertEquals(LinearReorderOutcome.NO_CHANGE, repo.commitLinearReorderDetailed(session!!, listOf("a", "b")))
        assertEquals(LinearReorderOutcome.TARGET_CHANGED, repo.commitLinearReorderDetailed(session, listOf("a", "a")))

        // Simulate synchronous persistence write rejection on commit.
        prefs.throwOnWrite = true
        repo.addTodo("trigger-persist-retry")
        assertEquals(LinearReorderOutcome.WRITE_REJECTED, repo.commitLinearReorderDetailed(session, listOf("b", "a")))

        // Lock prevents commit.
        prefs.throwOnWrite = false
        repo.setLayoutLocked(true)
        assertEquals(LinearReorderOutcome.LOCKED_OR_INACTIVE, repo.commitLinearReorderDetailed(session, listOf("b", "a")))
    }

    @Test
    fun `c2_8 overview hero feedback tracks real window ACK and timeout messages`() {
        val pendingOpen = resolveOverlayHeroLabels(
            isServiceRunning = true, isPanelExpanded = false, serviceEnabled = true,
            canDrawOverlays = true, pending = PendingOverlayTransition.OPENING_PANEL
        )
        assertTrue(pendingOpen.first.contains("正在呼出"))
        assertFalse(evaluatePendingOverlayAck(PendingOverlayTransition.OPENING_PANEL, isServiceRunning = true, isPanelExpanded = false))
        assertTrue(evaluatePendingOverlayAck(PendingOverlayTransition.OPENING_PANEL, isServiceRunning = true, isPanelExpanded = true))
        assertTrue(evaluatePendingOverlayAck(PendingOverlayTransition.STOPPING, isServiceRunning = false, isPanelExpanded = false))
        assertFalse(resolvePendingTimeoutMessage(PendingOverlayTransition.STOPPING).isEmpty())
    }
}
