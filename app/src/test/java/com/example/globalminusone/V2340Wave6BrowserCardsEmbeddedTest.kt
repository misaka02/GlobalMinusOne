package com.example.globalminusone

import com.example.globalminusone.browser.BrowserCallbackLease
import com.example.globalminusone.browser.BrowserDataClearStatus
import com.example.globalminusone.browser.BrowserDataCleaner
import com.example.globalminusone.browser.EmbeddedAppViewportPolicy
import com.example.globalminusone.browser.EmbeddedSerialCleanup
import com.example.globalminusone.browser.EmbeddedTaskCloseState
import com.example.globalminusone.browser.EmbeddedViewportResizeQueue
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.service.embedded.ApplicationWindowRegistration
import com.example.globalminusone.service.embedded.PendingWindowRemovalQueue
import com.example.globalminusone.service.embedded.isWindowVisiblyHosted
import com.example.globalminusone.service.embedded.shouldPropagateInitialAttachFailure
import com.example.globalminusone.system.TodayAppUsageSummary
import com.example.globalminusone.system.TodayUsageSnapshot
import com.example.globalminusone.system.TodayUsageTransition
import com.example.globalminusone.system.UsageTodayStatsProvider
import com.example.globalminusone.system.customcard.CustomCardImageLoader
import com.example.globalminusone.system.customcard.CustomCardWebBridgeHandler
import com.example.globalminusone.system.customcard.DeclarativeHostActionExecutor
import com.example.globalminusone.system.customcard.WebCardHostCallbacks
import com.example.globalminusone.ui.panel.cards.AppUsageTransition
import com.example.globalminusone.ui.panel.cards.summarizeAppUsage
import com.example.globalminusone.ui.panel.customcard.CustomCardSlotState
import com.example.globalminusone.ui.panel.customcard.DeclarativeLifecycleCoordinator
import com.example.globalminusone.ui.panel.customcard.MountLifecycleState
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V2340Wave6BrowserCardsEmbeddedTest {

    @Test
    fun `a083 storage_list_update ignores default delta outside list context`() {
        val defaultAction = DeclarativeAction(type = "storage_list_update", key = "items", value = "x")
        val indices = 0..2
        assertEquals(-1, DeclarativeHostActionExecutor.resolveStorageListUpdateIndex(defaultAction, -1, indices))
        assertEquals(2, DeclarativeHostActionExecutor.resolveStorageListUpdateIndex(defaultAction, 2, indices))
        val explicitIdx = DeclarativeAction(type = "storage_list_update", key = "items", value = "x", index = 1)
        assertEquals(1, DeclarativeHostActionExecutor.resolveStorageListUpdateIndex(explicitIdx, -1, indices))
    }

    @Test
    fun `a050 previewStorage synchronized concurrent get and set does not fail`() = runBlocking {
        val manifest = CustomCardManifest(id = "test.preview.sync", name = "Sync", version = "1.0.0", permissions = listOf("storage"))
        val previewStorage = mutableMapOf("k0" to "v0")
        val callbacks = object : WebCardHostCallbacks {
            override fun readActivePackage() = ""
            override fun readThemeJson() = JsonObject(emptyMap())
            override fun showToast(message: String) = Unit
            override fun copyText(text: String) = Unit
            override fun readClipboard() = ""
            override fun writeStash(text: String) = false
            override fun openUri(url: String) = false
            override fun requestExpandPod() = Unit
        }
        val jobs = (1..24).map { idx ->
            async(Dispatchers.Default) {
                CustomCardWebBridgeHandler.dispatch(
                    "storage.set", "{\"key\":\"k$idx\",\"value\":\"v$idx\"}", manifest, emptyMap(),
                    null, callbacks, previewStorage = previewStorage
                ).getOrThrow()
                CustomCardWebBridgeHandler.dispatch(
                    "storage.get", "{}", manifest, emptyMap(), null, callbacks, previewStorage = previewStorage
                ).getOrThrow()
            }
        }
        val results = jobs.awaitAll()
        assertEquals(24, results.size)
        val all = CustomCardWebBridgeHandler.dispatch(
            "storage.get", "{}", manifest, emptyMap(), null, callbacks, previewStorage = previewStorage
        ).getOrThrow() as JsonObject
        assertEquals("v24", all["k24"]?.jsonPrimitive?.content)
    }

    @Test
    fun `r20_03 image cache TTL helper expires old timestamps and clearCache by cardId is safe`() {
        val ttl = CustomCardImageLoader.REMOTE_CACHE_TTL_MS
        assertTrue(ttl > 0L)
        assertTrue(CustomCardImageLoader.CachedRemoteBitmap.isFreshTimestamp(cachedAtMs = 1_000L, nowMs = 1_000L + 60_000L))
        assertFalse(CustomCardImageLoader.CachedRemoteBitmap.isFreshTimestamp(cachedAtMs = 1_000L, nowMs = 1_000L + ttl))
        assertFalse(CustomCardImageLoader.CachedRemoteBitmap.isFreshTimestamp(cachedAtMs = 5_000L, nowMs = 4_000L))
        CustomCardImageLoader.clearCache("test.card.a")
        CustomCardImageLoader.clearCache("  ")
    }

    @Test
    fun `r18_03 and r18_05 parallel split screen merges union totalMinutes and queryFailed flag is explicit`() {
        val base = 1_700_000_000_000L
        val m = 60_000L
        // Two apps open simultaneously in split-screen for 10 minutes: per-app is 10m each, union total is 10m!
        val snapshot = UsageTodayStatsProvider.summarizeTransitions(
            events = listOf(
                TodayUsageTransition("app.a", base, true, "A1"),
                TodayUsageTransition("app.b", base, true, "B1"),
                TodayUsageTransition("app.a", base + 10 * m, false, "A1"),
                TodayUsageTransition("app.b", base + 10 * m, false, "B1")
            ),
            startMs = base,
            endMs = base + 20 * m
        )
        assertEquals(10, snapshot.totalMinutes)
        assertEquals(10 * m, snapshot.topApps.first { it.packageName == "app.a" }.foregroundMillis)
        assertEquals(10 * m, snapshot.topApps.first { it.packageName == "app.b" }.foregroundMillis)

        val panelSummary = summarizeAppUsage(
            events = listOf(
                AppUsageTransition("app.a", base, true, "A1"),
                AppUsageTransition("app.b", base, true, "B1"),
                AppUsageTransition("app.a", base + 10 * m, false, "A1"),
                AppUsageTransition("app.b", base + 10 * m, false, "B1")
            ),
            start = base,
            end = base + 20 * m
        )
        assertEquals(10 * m, panelSummary.foregroundMillis)

        val failedSnap = TodayUsageSnapshot(granted = true, totalMinutes = 0, topApps = emptyList<TodayAppUsageSummary>(), queryFailed = true, errorMessage = "boom")
        assertTrue(failedSnap.queryFailed)
        assertEquals("boom", failedSnap.errorMessage)
    }

    @Test
    fun `r11_06 and r8_13 mount failure halts onPanelOpen and cancellation resumes from unfinished suffix`() = runBlocking {
        // 1) Failure in onMount marks FAILED and does NOT invoke onPanelOpen.
        val failSlot = CustomCardSlotState(emptyMap())
        val failLog = mutableListOf<String>()
        DeclarativeLifecycleCoordinator.runOrderedLifecycleStepChecked(
            panelActive = true, initialDataReady = true,
            onMountActions = listOf(DeclarativeAction(type = "toast", message = "m1"), DeclarativeAction(type = "toast", message = "m2")),
            onPanelOpenActions = listOf(DeclarativeAction(type = "toast", message = "open")),
            slotState = failSlot
        ) { actions ->
            failLog += actions.first().message
            actions.first().message != "m2"
        }
        assertEquals(MountLifecycleState.FAILED, failSlot.mountState)
        assertEquals(1, failSlot.mountCompletedCount)
        assertEquals(listOf("m1", "m2"), failLog)
        assertFalse(failSlot.lastPanelActive)

        // 2) Cancellation at step 2 resumes only steps 2 & 3 on reopen without repeating step 1!
        val resumeSlot = CustomCardSlotState(emptyMap())
        val resumeLog = mutableListOf<String>()
        val threeMountSteps = listOf(
            DeclarativeAction(type = "toast", message = "s1"),
            DeclarativeAction(type = "toast", message = "s2"),
            DeclarativeAction(type = "toast", message = "s3")
        )
        val cancelled = runCatching {
            DeclarativeLifecycleCoordinator.runOrderedLifecycleStepChecked(
                panelActive = true, initialDataReady = true,
                onMountActions = threeMountSteps,
                onPanelOpenActions = listOf(DeclarativeAction(type = "toast", message = "open")),
                slotState = resumeSlot
            ) { actions ->
                val msg = actions.first().message
                resumeLog += msg
                if (msg == "s2") throw CancellationException("panel dismissed")
                true
            }
        }
        assertTrue(cancelled.exceptionOrNull() is CancellationException)
        assertEquals(MountLifecycleState.CANCELLED, resumeSlot.mountState)
        assertEquals(1, resumeSlot.mountCompletedCount)

        DeclarativeLifecycleCoordinator.runOrderedLifecycleStepChecked(
            panelActive = true, initialDataReady = true,
            onMountActions = threeMountSteps,
            onPanelOpenActions = listOf(DeclarativeAction(type = "toast", message = "open")),
            slotState = resumeSlot
        ) { actions ->
            resumeLog += actions.first().message
            true
        }
        assertEquals(MountLifecycleState.COMPLETED, resumeSlot.mountState)
        assertEquals(listOf("s1", "s2", "s2", "s3", "open"), resumeLog)
    }

    @Test
    fun `r11_01 and r11_03 page lease rejects stale same-webview callback and cleaner clears webStorage`() {
        val lease = BrowserCallbackLease()
        val viewToken = lease.attach()
        val firstPage = lease.currentPageToken()
        assertTrue(lease.acceptsPage(viewToken, firstPage))
        val secondPage = lease.advancePage()
        assertFalse(lease.acceptsPage(viewToken, firstPage))
        assertTrue(lease.acceptsPage(viewToken, secondPage))

        var webStorageCleared = false
        var capturedStatus: BrowserDataClearStatus? = null
        var capturedWebStorageFlag = false
        BrowserDataCleaner.clearBrowserWebData(
            hasWebView = true,
            clearCacheAction = {},
            clearFormDataAction = {},
            removeCookiesAsync = { cb -> cb(true) },
            flushCookies = {},
            clearWebStorageAction = { webStorageCleared = true },
            onResult = { receipt ->
                capturedStatus = receipt.status
                capturedWebStorageFlag = receipt.webStorageCleared
            }
        )
        assertTrue(webStorageCleared)
        assertEquals(BrowserDataClearStatus.COMPLETED, capturedStatus)
        assertTrue(capturedWebStorageFlag)
    }

    @Test
    fun `r17_03 releaseBounded and closeAndFinish proceed when worker is blocked`() {
        val blockedWorker = Executors.newSingleThreadExecutor()
        val started = CountDownLatch(1)
        val releaseBlock = CountDownLatch(1)
        val releasedCount = AtomicInteger(0)
        val releaseDone = CountDownLatch(1)
        val finalized = CountDownLatch(1)
        try {
            blockedWorker.execute {
                started.countDown()
                releaseBlock.await(3, TimeUnit.SECONDS)
            }
            assertTrue(started.await(1, TimeUnit.SECONDS))
            EmbeddedSerialCleanup.releaseBounded(blockedWorker, {
                releasedCount.incrementAndGet()
                releaseDone.countDown()
            }, 80L)
            assertTrue(releaseDone.await(1, TimeUnit.SECONDS))
            assertEquals(1, releasedCount.get())

            EmbeddedSerialCleanup.closeAndFinish(blockedWorker, null, { finalized.countDown() }, 80L)
            assertTrue(finalized.await(1, TimeUnit.SECONDS))
        } finally {
            releaseBlock.countDown()
            blockedWorker.shutdownNow()
        }
    }

    @Test
    fun `r17_05 resizeQueue clears failure when dragged back to committed size`() {
        val q = EmbeddedViewportResizeQueue()
        val a = EmbeddedAppViewportPolicy.Viewport(500, 900, 320)
        val b = EmbeddedAppViewportPolicy.Viewport(700, 900, 320)
        assertTrue(q.offer(b))
        assertEquals(b, q.take(a))
        q.complete(b, false)
        assertTrue(q.hasFailed)
        assertNull(q.take(a)) // While staying at failed B, do not spin.

        // Dragging back to committed A clears failed flag!
        assertTrue(q.offer(a))
        assertFalse(q.hasFailed)
        assertNull(q.take(a))
        assertFalse(q.hasFailed)

        // Dragging back to B again is no longer silently rejected.
        assertTrue(q.offer(b))
        assertNotNull(q.take(a))
    }

    @Test
    fun `r17_06 absent task in pass 1 reappearing in pass 2 is revalidated and removed`() {
        val tasks = mutableMapOf<Int, EmbeddedTaskCloseState.Evidence>()
        val removed = mutableListOf<Int>()
        val closeState = EmbeddedTaskCloseState("s1", "pkg.app", emptySet(), setOf(42))
        val port = object : EmbeddedTaskCloseState.Port {
            override fun snapshot() = EmbeddedTaskCloseState.Snapshot(tasks, true)
            override fun revalidate(taskId: Int) = tasks[taskId]
            override fun remove(taskId: Int): Boolean { removed += taskId; return true }
        }
        val first = closeState.verify(port)
        assertEquals(EmbeddedTaskCloseState.Outcome.ABSENT, first.outcomes[42])

        tasks[42] = EmbeddedTaskCloseState.Evidence(false, "s1", "pkg.app")
        val second = closeState.verify(port)
        assertEquals(listOf(42), removed)
        assertEquals(EmbeddedTaskCloseState.Outcome.REMOVED, second.outcomes[42])
        assertTrue(second.confirmed())
    }

    @Test
    fun `a121 r17_01 and r17_02 attach failure visibility and pending removal queue drain`() {
        assertTrue(shouldPropagateInitialAttachFailure(initialAttach = true, registered = false))
        assertFalse(shouldPropagateInitialAttachFailure(initialAttach = true, registered = true))
        assertFalse(shouldPropagateInitialAttachFailure(initialAttach = false, registered = false))

        assertTrue(isWindowVisiblyHosted(disposed = false, updateFailed = false, hidden = false, rootRegistered = true))
        assertFalse(isWindowVisiblyHosted(disposed = false, updateFailed = false, hidden = false, rootRegistered = false))

        val reg = ApplicationWindowRegistration()
        reg.show({}, {})
        val queue = PendingWindowRemovalQueue()
        var failRemove = true
        var fallbackRan = false
        val removedImmediate = queue.enqueueOrRemove(
            registration = reg,
            remove = { if (failRemove) throw IllegalStateException("wm busy") },
            hideFallback = { fallbackRan = true }
        )
        assertFalse(removedImmediate)
        assertTrue(fallbackRan)
        assertTrue(reg.registered)
        assertEquals(1, queue.pendingCount())

        failRemove = false
        assertEquals(0, queue.drain())
        assertFalse(reg.registered)
        assertEquals(0, queue.pendingCount())
    }
}
