package com.example.globalminusone.browser

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.ValueCallback
import com.example.globalminusone.AppOverlayHostBridge
import com.example.globalminusone.FileAccessActivity
import com.example.globalminusone.FileAccessIntentSpec
import com.example.globalminusone.core.ports.ActivityEntryRequests
import com.example.globalminusone.core.ports.ActivityEntryRequestsOwner
import com.example.globalminusone.core.ports.FileAccessRequest
import com.example.globalminusone.core.ports.PhotoCubePickerRequest
import com.example.globalminusone.core.ports.WidgetPickerRequest
import com.example.globalminusone.service.embedded.ApplicationWindowMode
import com.example.globalminusone.service.embedded.ApplicationWindowPlacement
import com.example.globalminusone.service.embedded.ApplicationWindowRegistration
import com.example.globalminusone.service.embedded.PendingWindowRemovalQueue
import com.example.globalminusone.service.embedded.RootUpdateReentrancyGate
import com.example.globalminusone.service.embedded.SavedApplicationWindowState
import com.example.globalminusone.service.embedded.activateExistingWindowIfRestored
import com.example.globalminusone.service.embedded.isWindowVisiblyHosted
import com.example.globalminusone.service.embedded.rollbackFailedIconToWindow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class Step73BrowserAndEmbeddedHardeningTest {

    @After
    fun tearDown() {
        BrowserFileChooserBridge.resetForTest()
        Thread.interrupted()
    }

    private fun portContext(onFileAccess: (FileAccessRequest) -> Boolean): Context {
        val requests = object : ActivityEntryRequests {
            override fun openMainSettings(openScreen: String?, forceSettings: Boolean): Boolean = false
            override fun openWidgetPicker(request: WidgetPickerRequest): Boolean = false
            override fun openPhotoCubePicker(request: PhotoCubePickerRequest): Boolean = false
            override fun openFileAccess(request: FileAccessRequest): Boolean = onFileAccess(request)
        }
        return object : ContextWrapper(null), ActivityEntryRequestsOwner {
            override fun getApplicationContext(): Context = this
            override val activityEntryRequests: ActivityEntryRequests = requests
        }
    }

    @Test
    fun browserFileChooserRejectsInvalidRequestIdAndRollsBackWhenPortReturnsFalse() {
        val seenRequests = mutableListOf<FileAccessRequest.PickBrowserUpload>()
        val failCtx = portContext { req ->
            if (req is FileAccessRequest.PickBrowserUpload) seenRequests += req
            false
        }
        val callbackCalls = AtomicInteger(0)
        val cb = ValueCallback<Array<Uri>> { callbackCalls.incrementAndGet() }

        val launched = BrowserFileChooserBridge.launch(
            context = failCtx,
            params = null,
            callback = cb,
            ownerId = "private-owner",
            isPrivate = true
        )
        assertFalse("Port returning false must fail launch", launched)
        assertEquals(1, seenRequests.size)
        assertTrue(seenRequests.single().requestId > 0L)
        assertNull("Pending upload must be rolled back on false return", BrowserFileChooserBridge.currentPendingRequestIdForTest())
        assertFalse("Private preserve state must clear on launch failure", BrowserFileChooserBridge.isPreservingPrivate("private-owner"))
        assertEquals("Failed launch must not invoke ValueCallback", 0, callbackCalls.get())

        val okCtx = portContext { true }
        val results = mutableListOf<Array<Uri>?>()
        val liveCb = ValueCallback<Array<Uri>> { results += it }
        assertTrue(BrowserFileChooserBridge.launch(okCtx, null, liveCb, ownerId = "owner-live", isPrivate = true))
        val liveId = BrowserFileChooserBridge.currentPendingRequestIdForTest()!!

        // Malformed / missing requestId (<= 0) must NEVER hijack or cancel a live request.
        assertFalse(BrowserFileChooserBridge.completeFromActivityResult(Activity.RESULT_OK, null, requestId = -1L))
        assertFalse(BrowserFileChooserBridge.completeFromActivityResult(Activity.RESULT_OK, null, requestId = 0L))
        assertFalse(BrowserFileChooserBridge.cancelPending(requestId = -1L))
        assertFalse(BrowserFileChooserBridge.cancelPending(requestId = 0L))
        assertEquals(liveId, BrowserFileChooserBridge.currentPendingRequestIdForTest())
        assertTrue(BrowserFileChooserBridge.isPreservingPrivate("owner-live"))
        assertTrue(results.isEmpty())

        assertTrue(BrowserFileChooserBridge.cancelPending(requestId = liveId))
        assertEquals(1, results.size)
        assertNull(results.single())
        assertFalse(BrowserFileChooserBridge.isPreservingPrivate("owner-live"))
    }

    @Test
    fun browserFileChooserSanitizesAcceptTypesSupersedesOldCallbackAndPropagatesFatalError() {
        val sanitized = BrowserFileChooserBridge.sanitizeAcceptTypes(
            listOf(
                " image/png , application/pdf ",
                "image/png",
                ".docx",
                "bad/mime/extra",
                "text/plain\r\nEvil",
                "video/mp4, , audio/mpeg",
                " /broken",
                "broken/ "
            )
        )
        assertEquals(listOf("image/png", "application/pdf", "video/mp4", "audio/mpeg"), sanitized)

        val firstDelivered = AtomicInteger(0)
        val firstCb = ValueCallback<Array<Uri>> { firstDelivered.incrementAndGet() }
        val secondCb = ValueCallback<Array<Uri>> { }
        assertTrue(BrowserFileChooserBridge.beginLaunch(firstCb, ownerId = "owner-1", isPrivate = true) { })
        assertTrue(BrowserFileChooserBridge.beginLaunch(secondCb, ownerId = "owner-2", isPrivate = false) { })
        assertEquals("Superseded upload callback must receive null once", 1, firstDelivered.get())
        assertFalse(BrowserFileChooserBridge.isPreservingPrivate("owner-1"))

        try {
            BrowserFileChooserBridge.beginLaunch(ValueCallback { }, ownerId = "err") {
                throw AssertionError("fatal vm error")
            }
            fail("Fatal Error must propagate from beginLaunch")
        } catch (expected: AssertionError) {
            assertEquals("fatal vm error", expected.message)
        }
    }

    @Test
    fun appOverlayHostBridgeRoutesPickBrowserUploadWithUniqueRequestCode() {
        val capturedCode = AtomicInteger(-1)
        val capturedSpec = AtomicReference<FileAccessIntentSpec?>(null)
        val bridge = AppOverlayHostBridge(
            appContext = ContextWrapper(null),
            launchFileAccessSpec = { spec, requestCode ->
                capturedSpec.set(spec)
                capturedCode.set(requestCode)
                true
            }
        )
        val launched = bridge.openFileAccess(
            FileAccessRequest.PickBrowserUpload(
                requestId = 42L,
                allowMultiple = true,
                acceptTypes = listOf("image/png", "application/pdf")
            )
        )
        assertTrue(launched)
        assertEquals(0x474D69, capturedCode.get())
        val spec = capturedSpec.get()
        assertNotNull("openFileAccess must construct FileAccessIntentSpec", spec)
        assertEquals(FileAccessActivity.ACTION_PICK_BROWSER_UPLOAD, spec!!.action)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, spec.flags)
        assertEquals(42L, spec.extras[BrowserFileChooserBridge.EXTRA_REQUEST_ID])
        assertEquals(true, spec.extras[BrowserFileChooserBridge.EXTRA_ALLOW_MULTIPLE])
        val acceptTypes = spec.extras[BrowserFileChooserBridge.EXTRA_ACCEPT_TYPES] as? Array<*>
        assertNotNull(acceptTypes)
        assertEquals(listOf("image/png", "application/pdf"), acceptTypes!!.toList())

        // Distinct FileAccessRequest variants must use distinct request codes and picker flags.
        assertTrue(bridge.openFileAccess(FileAccessRequest.PickBackupPageFile))
        assertEquals(0x474D68, capturedCode.get())
        val backupSpec = capturedSpec.get()!!
        assertEquals(FileAccessActivity.ACTION_PICK_BACKUP_PAGE_FILE, backupSpec.action)
        assertEquals(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or Intent.FLAG_ACTIVITY_NO_ANIMATION,
            backupSpec.flags
        )
    }

    @Test
    fun privateGraceControllerPreservesDeadlineAcrossRecompositionsAndTightensOnShorten() {
        val grace = PrivateGraceController()
        assertFalse(grace.isScheduled)
        assertNull(grace.remainingDelayMs(1_000L))

        assertEquals(PrivateHideAction.START_GRACE_TIMER, grace.resolveForHide(60, nowMs = 10_000L))
        assertTrue(grace.isScheduled)
        assertEquals(60_000L, grace.remainingDelayMs(10_000L))

        // Repeated hide evaluation at t=35s must NOT push deadline out to 95s.
        assertEquals(PrivateHideAction.START_GRACE_TIMER, grace.resolveForHide(60, nowMs = 35_000L))
        assertEquals(35_000L, grace.remainingDelayMs(35_000L))
        assertFalse(grace.isExpired(69_999L))
        assertTrue(grace.isExpired(70_000L))

        // Shortening gracePeriodSec tightens deadline; setting to 0 clears immediately.
        grace.cancelOnVisible()
        assertFalse(grace.isScheduled)
        assertEquals(PrivateHideAction.START_GRACE_TIMER, grace.resolveForHide(60, nowMs = 1_000L))
        assertEquals(PrivateHideAction.START_GRACE_TIMER, grace.resolveForHide(10, nowMs = 5_000L))
        assertEquals(10_000L, grace.remainingDelayMs(5_000L))
        assertEquals(PrivateHideAction.CLEAR_IMMEDIATELY, grace.resolveForHide(0, nowMs = 6_000L))
        assertFalse(grace.isScheduled)
    }

    @Test
    fun privateProfileLifecycleDeletesAtMostOnceUnderRepeatedTeardown() {
        val unbound = PrivateProfileLifecycle<Any>()
        var unboundCalls = 0
        assertEquals(true, unbound.finishIfUnbound { unboundCalls++; true })
        assertNull("Second finishIfUnbound must be idempotent no-op", unbound.finishIfUnbound { unboundCalls++; true })
        assertEquals(1, unboundCalls)

        val bound = PrivateProfileLifecycle<Any>()
        val view = Any()
        bound.bind(view)
        var boundCalls = 0
        assertNull(bound.finishIfUnbound { boundCalls++; true })
        assertEquals(true, bound.onViewDestroyed(view) { boundCalls++; true })
        assertNull("Second onViewDestroyed must not delete twice", bound.onViewDestroyed(view) { boundCalls++; true })
        assertNull("finishIfUnbound after view destruction must not delete twice", bound.finishIfUnbound { boundCalls++; true })
        assertEquals(1, boundCalls)
    }

    @Test
    fun embeddedResizeQueueViewportPolicyAndCanvasTransformRejectDirtyAndExtremeDimensions() {
        val queue = EmbeddedViewportResizeQueue()
        // Reject invalid edges, DPI, and pixel budgets (> 8_388_608)
        assertFalse(queue.offer(EmbeddedAppViewportPolicy.Viewport(0, 800, 320)))
        assertFalse(queue.offer(EmbeddedAppViewportPolicy.Viewport(-100, 800, 320)))
        assertFalse(queue.offer(EmbeddedAppViewportPolicy.Viewport(63, 800, 320)))
        assertFalse(queue.offer(EmbeddedAppViewportPolicy.Viewport(4097, 800, 320)))
        assertFalse(queue.offer(EmbeddedAppViewportPolicy.Viewport(800, 800, 71)))
        assertFalse(queue.offer(EmbeddedAppViewportPolicy.Viewport(800, 800, 641)))
        assertFalse(queue.offer(EmbeddedAppViewportPolicy.Viewport(4096, 4096, 320)))
        assertNull(queue.take(EmbeddedAppViewportPolicy.Viewport(720, 1280, 320)))

        // Valid single-flight + hostGestureActive deferral + failure retry
        val v1 = EmbeddedAppViewportPolicy.Viewport(900, 1400, 320)
        val v2 = EmbeddedAppViewportPolicy.Viewport(1000, 1500, 320)
        queue.hostGestureActive = true
        assertTrue(queue.offer(v1))
        assertTrue(queue.offer(v2))
        assertNull("Must not take while host gesture is active", queue.take(EmbeddedAppViewportPolicy.Viewport(720, 1280, 320)))
        queue.hostGestureActive = false
        assertEquals(v2, queue.take(EmbeddedAppViewportPolicy.Viewport(720, 1280, 320)))
        queue.complete(v2, success = false)
        assertTrue(queue.hasFailed)
        assertNull("Failed viewport must not retry automatically", queue.take(EmbeddedAppViewportPolicy.Viewport(720, 1280, 320)))
        queue.retry()
        assertEquals(v2, queue.take(EmbeddedAppViewportPolicy.Viewport(720, 1280, 320)))

        // Reflow policy always stays within engine bounds even on extreme / invalid host metrics
        val extremeInputs = listOf(
            Triple(0, 0, 0),
            Triple(-50, -50, -10),
            Triple(1, 100_000, 640),
            Triple(100_000, 1, 640),
            Triple(4096, 4096, 640),
            Triple(Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE)
        )
        for ((w, h, dpi) in extremeInputs) {
            val vp = EmbeddedAppViewportPolicy.reflow(w, h, dpi)
            assertTrue("width out of range for ($w,$h,$dpi): $vp", vp.width in 64..4096)
            assertTrue("height out of range for ($w,$h,$dpi): $vp", vp.height in 64..4096)
            assertTrue("dpi out of range for ($w,$h,$dpi): $vp", vp.densityDpi in 72..640)
            assertTrue("pixel budget exceeded for ($w,$h,$dpi): $vp", vp.width.toLong() * vp.height <= 8_388_608L)
        }

        // CanvasTransform & ContentViewport guard NaN, Infinity, and zero extents
        val fit = EmbeddedCanvasTransform.fit(400, 800, 1080, 2160)
        assertFalse(fit.contains(Float.NaN, 100f, 400, 800))
        assertFalse(fit.contains(100f, Float.POSITIVE_INFINITY, 400, 800))
        assertFalse(fit.contains(100f, 100f, 0, 800))
        assertEquals(0f, fit.mapHostX(Float.NaN, 400, 1080), 0.0001f)
        assertEquals(0f, fit.mapHostY(Float.NEGATIVE_INFINITY, 800, 2160), 0.0001f)
        assertEquals(0f, EmbeddedCanvasTransform.mapLocal(Float.NaN, 400, 1080), 0.0001f)
        assertEquals(0f, EmbeddedCanvasTransform.mapLocal(50f, 0, 1080), 0.0001f)

        val vp = EmbeddedContentViewport(zoom = 1.5f, panX = 0.2f, panY = -0.3f)
        assertEquals(vp, vp.moved(Float.NaN, 10f, 400, 800, 1080, 2160))
        assertEquals(vp, vp.moved(10f, Float.POSITIVE_INFINITY, 400, 800, 1080, 2160))
        assertEquals(vp, vp.moved(10f, 10f, 0, 800, 1080, 2160))
        assertEquals(vp, vp.moved(10f, 10f, 400, 800, 0, 2160))
    }

    @Test
    fun savedWindowStateAndPlacementSurviveNaNAndNonPositiveMetrics() {
        val dirty = SavedApplicationWindowState(
            xFraction = Float.NaN,
            yFraction = Float.POSITIVE_INFINITY,
            widthFraction = Float.NEGATIVE_INFINITY,
            heightFraction = Float.NaN,
            userUnlockedAspectRatio = true
        )
        val rect = dirty.toRect(1080, 2400)
        assertTrue(rect.x >= 0)
        assertTrue(rect.y >= 0)
        assertTrue(rect.width > 0)
        assertTrue(rect.height > 0)

        val placement = ApplicationWindowPlacement(0, -100, Float.NaN)
        assertEquals(1, placement.screenWidth)
        assertEquals(1, placement.screenHeight)
        assertTrue(placement.window.width >= 1 && placement.window.height >= 1)
    }

    @Test
    fun pendingWindowRemovalQueueDiscardsStaleGenerationAndAllowsReentrantDrain() {
        val queue = PendingWindowRemovalQueue()
        val reg = ApplicationWindowRegistration()
        reg.show(add = {}, update = {})
        var fallbackRan = false
        var failRemove = true
        var removeCalls = 0

        assertFalse(
            queue.enqueueOrRemove(
                registration = reg,
                remove = {
                    removeCalls++
                    if (failRemove) throw IllegalStateException("wm busy")
                },
                hideFallback = { fallbackRan = true }
            )
        )
        assertTrue(fallbackRan)
        assertEquals(1, removeCalls)
        assertEquals(1, queue.pendingCount())

        // Re-showing bumps generation; draining must discard the stale entry without invoking remove() again.
        failRemove = false
        reg.show(add = {}, update = {})
        assertEquals(0, queue.drain())
        assertTrue("Re-shown window must stay registered", reg.registered)
        assertEquals("Stale removal callback must not run after reshow", 1, removeCalls)

        // Re-entrant cancelPending inside remove() during drain() must not deadlock or throw.
        failRemove = true
        val reg2 = ApplicationWindowRegistration()
        reg2.show(add = {}, update = {})
        assertFalse(queue.enqueueOrRemove(reg2, remove = {
            if (failRemove) throw IllegalStateException("transient")
            queue.cancelPending(reg)
        }))
        failRemove = false
        assertEquals(0, queue.drain())
        assertFalse(reg2.registered)
    }

    @Test
    fun embeddedSerialCleanupBoundedReleaseRunsOnceForFastAndWedgedWorkers() {
        // Fast worker path: runs once immediately without duplicate execution after timeout
        val fastWorker = Executors.newSingleThreadExecutor()
        try {
            val count = AtomicInteger(0)
            val ran = CountDownLatch(1)
            EmbeddedSerialCleanup.releaseBounded(fastWorker, {
                count.incrementAndGet()
                ran.countDown()
            }, 60L)
            assertTrue(ran.await(2, TimeUnit.SECONDS))
            Thread.sleep(120L)
            assertEquals("Fast release must execute exactly once", 1, count.get())
        } finally {
            fastWorker.shutdownNow()
        }

        // Wedged worker path: timer triggers fallback once after timeout
        val wedgedWorker = Executors.newSingleThreadExecutor()
        val releaseBlocker = CountDownLatch(1)
        val blockerStarted = CountDownLatch(1)
        try {
            wedgedWorker.execute {
                blockerStarted.countDown()
                releaseBlocker.await(5, TimeUnit.SECONDS)
            }
            assertTrue(blockerStarted.await(2, TimeUnit.SECONDS))
            val fallbackCount = AtomicInteger(0)
            val fallbackDone = CountDownLatch(1)
            EmbeddedSerialCleanup.releaseBounded(wedgedWorker, {
                fallbackCount.incrementAndGet()
                fallbackDone.countDown()
            }, 50L)
            assertTrue("Wedged worker must fall back within bounded timeout", fallbackDone.await(2, TimeUnit.SECONDS))
            releaseBlocker.countDown()
            wedgedWorker.shutdown()
            assertTrue(wedgedWorker.awaitTermination(2, TimeUnit.SECONDS))
            assertEquals("Wedged fallback + drained worker must execute release only once", 1, fallbackCount.get())
        } finally {
            releaseBlocker.countDown()
            wedgedWorker.shutdownNow()
        }
    }

    @Test
    fun embeddedBackendCleanupPropagatesFatalErrorAndSurfaceInputPreventsDoubleRelease() {
        val directExecutor = Executor { it.run() }
        val otherExecutor = Executor { it.run() }
        val cleanup = EmbeddedBackendCleanup(directExecutor, otherExecutor)
        val caught = AtomicReference<Throwable?>(null)
        try {
            cleanup.submit(EmbeddedBackendCleanup.Backend.ROOT, {
                throw AssertionError("fatal close error")
            })
        } catch (err: AssertionError) {
            caught.set(err)
        }
        assertNotNull("Fatal Error must not be swallowed by EmbeddedBackendCleanup", caught.get())

        val released = AtomicInteger(0)
        val input = EmbeddedSurfaceInput("surface-token") { released.incrementAndGet() }
        input.close()
        input.close()
        assertEquals(1, released.get())
        try {
            input.transfer()
            fail("transfer after close must throw")
        } catch (_: IllegalStateException) {
            // expected
        }

        val releasedTransferred = AtomicInteger(0)
        val transferred = EmbeddedSurfaceInput("surface-token-2") { releasedTransferred.incrementAndGet() }
        assertEquals("surface-token-2", transferred.transfer())
        transferred.close()
        assertEquals(0, releasedTransferred.get())
    }

    @Test
    fun privilegedChromeEngineRejectsNullTouchControlCharsAndUnsafeDestinations() {
        val engine = PrivilegedChromeEngine(ContextWrapper(null), false)
        try {
            engine.touch(null)
            fail("null MotionEvent must be rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        assertEquals("about:blank", PrivilegedChromeEngine.checkedUrl(""))
        assertEquals("about:blank", PrivilegedChromeEngine.checkedUrl("   "))
        listOf(
            "https://example.com/\nheader",
            "https://example.com/\u0000null",
            "https://example.com/\u007fdel",
            "https://example.com/" + "a".repeat(8200)
        ).forEach { badUrl ->
            try {
                PrivilegedChromeEngine.checkedUrl(badUrl)
                fail("Control/oversized URL must be rejected: ${badUrl.take(40)}")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }

        // Pure-JVM browser destination guard blocks executable/local/intent schemes & control chars
        assertEquals("https://example.com/a", resolveBrowserDestination("https://example.com/a"))
        listOf(
            "javascript:alert(1)",
            "file:///etc/hosts",
            "intent://scan/#Intent;end",
            "data:text/html,<h1>x</h1>",
            "https://example.com/\nheader",
            "https://example.com/" + "a".repeat(8200)
        ).forEach { unsafe ->
            assertNull("Unsafe destination must be rejected: ${unsafe.take(40)}", resolveBrowserDestination(unsafe))
        }
    }

    @Test
    fun embeddedDisplayResizeTransactionReportsRollbackConfirmationAccurately() {
        val before = EmbeddedDisplayResizeTransaction.Geometry(720, 1280, 320)
        val after = EmbeddedDisplayResizeTransaction.Geometry(1080, 1920, 420)

        // Forward resize fails, rollback succeeds -> rollbackConfirmed == true
        val calls = mutableListOf<String>()
        try {
            EmbeddedDisplayResizeTransaction.replace(before, after, object : EmbeddedDisplayResizeTransaction.Port {
                override fun resizeDisplay(g: EmbeddedDisplayResizeTransaction.Geometry) {
                    calls += "display:${g.width}x${g.height}"
                }
                override fun resizeRoot(g: EmbeddedDisplayResizeTransaction.Geometry) {
                    calls += "root:${g.width}x${g.height}"
                    if (g.width == 1080) throw IllegalStateException("root resize rejected")
                }
            })
            fail("Expected resize transaction failure")
        } catch (failure: EmbeddedDisplayResizeTransaction.Failure) {
            assertTrue("Rollback succeeded so rollbackConfirmed must be true", failure.rollbackConfirmed)
            assertEquals(listOf("display:1080x1920", "root:1080x1920", "display:720x1280", "root:720x1280"), calls)
        }

        // Both forward resize and rollback fail -> rollbackConfirmed == false with suppressed rollback cause
        try {
            EmbeddedDisplayResizeTransaction.replace(before, after, object : EmbeddedDisplayResizeTransaction.Port {
                override fun resizeDisplay(g: EmbeddedDisplayResizeTransaction.Geometry) {
                    throw IllegalStateException("vd dead for ${g.width}")
                }
                override fun resizeRoot(g: EmbeddedDisplayResizeTransaction.Geometry) = Unit
            })
            fail("Expected resize transaction failure")
        } catch (failure: EmbeddedDisplayResizeTransaction.Failure) {
            assertFalse("Failed rollback must keep rollbackConfirmed == false", failure.rollbackConfirmed)
            assertEquals(1, failure.cause!!.suppressed.size)
        }
    }

    @Test
    fun embeddedAppTargetsPropagatesCancellationAndFatalErrorWhileReturningUnsupportedOnException() {
        fun contextWithPm(throwable: Throwable): Context = object : ContextWrapper(null) {
            override fun getPackageManager(): PackageManager = throw throwable
        }

        val comp = ComponentName("com.example.app", "com.example.app.MainActivity")

        // CancellationException MUST propagate
        try {
            runBlocking {
                EmbeddedAppTargets.resolveWithReason(contextWithPm(CancellationException("cancelled")), comp)
            }
            fail("CancellationException must propagate")
        } catch (expected: CancellationException) {
            assertEquals("cancelled", expected.message)
        }

        // Fatal Error MUST propagate
        try {
            runBlocking {
                EmbeddedAppTargets.resolveWithReason(contextWithPm(AssertionError("oom-like error")), comp)
            }
            fail("Fatal Error must propagate")
        } catch (expected: AssertionError) {
            assertEquals("oom-like error", expected.message)
        }

        // Regular Exception converts cleanly to Unsupported
        val unsupported = runBlocking {
            EmbeddedAppTargets.resolveWithReason(contextWithPm(IllegalStateException("pm unavailable")), comp)
        }
        assertTrue(unsupported is EmbeddedAppResolution.Unsupported)
        assertEquals("pm unavailable", (unsupported as EmbeddedAppResolution.Unsupported).reason)
    }

    private class TrackedSurface {
        var releaseCount = 0
        fun release() { releaseCount++ }
    }

    @Test
    fun chromeBridgeAndEngineOpenSurfaceOwnershipNeverDoubleReleasesOrLeaks() {
        // 1. Parcel parse failure before transfer: ChromeBridge releases exactly once.
        val parseFailSurface = TrackedSurface()
        try {
            ChromeBridge.Server.transferSurfaceAfterRead(
                parseFailSurface,
                TrackedSurface::release,
                { throw IllegalArgumentException("truncated parcel") },
                { fail("Engine must not be called on parcel parse failure"); "" }
            )
            fail("Expected parse failure")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        assertEquals("Parcel failure must release Surface once", 1, parseFailSurface.releaseCount)

        // 2. Engine early validation failure after bridge transfer (before adoption): released once, no leak.
        val earlyFailSurface = TrackedSurface()
        try {
            ChromeBridge.Server.transferSurfaceAfterRead(
                earlyFailSurface,
                TrackedSurface::release,
                { },
                { transferred ->
                    PrivilegedChromeEngine.consumeOpenSurface(transferred, TrackedSurface::release) { _ ->
                        throw SecurityException("not privileged")
                    }
                }
            )
            fail("Expected early engine validation failure")
        } catch (_: SecurityException) {
            // expected
        }
        assertEquals("Early engine failure must release transferred Surface once", 1, earlyFailSurface.releaseCount)

        // 3. Engine failure AFTER adopting surface (surface = target -> close() releases it): NEVER double-released.
        val postAdoptFailSurface = TrackedSurface()
        var engineOwnedSurface: TrackedSurface? = null
        try {
            ChromeBridge.Server.transferSurfaceAfterRead(
                postAdoptFailSurface,
                TrackedSurface::release,
                { },
                { transferred ->
                    PrivilegedChromeEngine.consumeOpenSurface(transferred, TrackedSurface::release) { adopt ->
                        try {
                            adopt.accept(transferred)
                            engineOwnedSurface = transferred
                            throw IllegalStateException("createVirtualDisplay failed")
                        } catch (err: Exception) {
                            // Simulates PrivilegedChromeEngine.openWindow catch -> close()
                            engineOwnedSurface?.release()
                            engineOwnedSurface = null
                            throw err
                        }
                    }
                }
            )
            fail("Expected post-adoption failure")
        } catch (_: IllegalStateException) {
            // expected
        }
        assertNull(engineOwnedSurface)
        assertEquals("Post-adoption failure + close() must release Surface once, never twice", 1, postAdoptFailSurface.releaseCount)

        // 4. Concurrent retire()/close() released surface before openWindow throws cancelled: NEVER double-released.
        val concurrentRetireSurface = TrackedSurface()
        try {
            ChromeBridge.Server.transferSurfaceAfterRead(
                concurrentRetireSurface,
                TrackedSurface::release,
                { },
                { transferred ->
                    PrivilegedChromeEngine.consumeOpenSurface(transferred, TrackedSurface::release) { adopt ->
                        adopt.accept(transferred)
                        // Concurrent retire() released the engine-owned surface
                        transferred.release()
                        throw IllegalStateException("Window launch was cancelled")
                    }
                }
            )
            fail("Expected cancellation failure")
        } catch (_: IllegalStateException) {
            // expected
        }
        assertEquals("Concurrent retire during open must release Surface once", 1, concurrentRetireSurface.releaseCount)

        // 5. Successful open keeps Surface alive (0 releases) until explicit close() releases it once.
        val liveSurface = TrackedSurface()
        var retained: TrackedSurface? = null
        val status = ChromeBridge.Server.transferSurfaceAfterRead(
            liveSurface,
            TrackedSurface::release,
            { },
            { transferred ->
                PrivilegedChromeEngine.consumeOpenSurface(transferred, TrackedSurface::release) { adopt ->
                    adopt.accept(transferred)
                    retained = transferred
                    "display=7"
                }
            }
        )
        assertEquals("display=7", status)
        assertEquals(0, liveSurface.releaseCount)
        retained!!.release()
        assertEquals(1, liveSurface.releaseCount)
    }

    @Test
    fun surfaceTextureTrackerNeverRevivesDestroyedTextureBeforeFreshAvailable() {
        val tracker = EmbeddedSurfaceTextureTracker<Any>()
        val st1 = Any()
        val st2 = Any()

        // Before destruction, initial fallback works if View already has a texture.
        assertEquals(st1, tracker.current(st1))
        assertTrue(tracker.onAvailable(st1))
        assertEquals(st1, tracker.acquire(st1))
        assertEquals(st1, tracker.activeOnly())

        // Once onDestroyed(st1) fires, fallback TextureView.surfaceTexture MUST NOT revive st1.
        tracker.onDestroyed(st1)
        assertNull("Destroyed texture must not be treated as ready via fallback", tracker.current(st1))
        assertNull("Destroyed texture must not be acquired via fallback", tracker.acquire(st1))
        assertNull("Active texture must be cleared on destroy", tracker.activeOnly())

        // Stale sizeChanged or re-delivery of destroyed st1 must be rejected until a fresh onAvailable arrives.
        assertFalse(tracker.onSizeChanged(st1))
        assertFalse(tracker.onSizeChanged(st2))
        assertFalse(tracker.onAvailable(st1))
        assertNull(tracker.current(st1))
        assertNull(tracker.current(st2))

        // Fresh onAvailable(st2) restores readiness.
        assertTrue(tracker.onAvailable(st2))
        assertEquals(st2, tracker.current(st2))
        assertEquals(st2, tracker.acquire(st2))
        assertEquals(st2, tracker.activeOnly())

        // Final release prevents any further fallback revival.
        tracker.clearOnRelease()
        assertNull(tracker.current(st2))
        assertNull(tracker.acquire(st2))
    }

    @Test
    fun viewportResizeCompletionClosesOrLosesOutputWithoutCommittingFakeDimensions() {
        val committed = EmbeddedAppViewportPolicy.Viewport(720, 1280, 320)
        val target = EmbeddedAppViewportPolicy.Viewport(1000, 1600, 320)

        // 1. Remote "closed" reply must route to onClosed and never commit fake dimensions.
        val closedQueue = EmbeddedViewportResizeQueue()
        assertTrue(closedQueue.offer(target))
        assertEquals(target, closedQueue.take(committed))
        var committedCalls = 0
        var closedReply: String? = null
        var unavailableReply: String? = null
        val closedOutcome = closedQueue.handleCompletion(
            target = target,
            result = Result.success("closed: 原应用任务已退出"),
            onCommitted = { committedCalls++ },
            onClosed = { closedReply = it },
            onOutputUnavailable = { unavailableReply = it },
            onFailure = { fail("Unexpected onFailure for closed reply") }
        )
        assertEquals(EmbeddedResizeReplyKind.CLOSED, closedOutcome)
        assertEquals(0, committedCalls)
        assertEquals("closed: 原应用任务已退出", closedReply)
        assertNull(unavailableReply)
        assertTrue(closedQueue.hasFailed)
        assertNull(closedQueue.inFlight)

        // 2. Remote "output_unavailable:" reply must lose output, mark failed, and never commit fake dimensions.
        val unavailableQueue = EmbeddedViewportResizeQueue()
        assertTrue(unavailableQueue.offer(target))
        assertEquals(target, unavailableQueue.take(committed))
        var lostReason: String? = null
        var committedAfterUnavailable = 0
        val unavailableOutcome = unavailableQueue.handleCompletion(
            target = target,
            result = Result.success("output_unavailable: 画布回退尚待确认"),
            onCommitted = { committedAfterUnavailable++ },
            onClosed = { fail("output_unavailable must not close session") },
            onOutputUnavailable = { lostReason = it },
            onFailure = { fail("Unexpected onFailure for output_unavailable") }
        )
        assertEquals(EmbeddedResizeReplyKind.OUTPUT_UNAVAILABLE, unavailableOutcome)
        assertEquals(0, committedAfterUnavailable)
        assertEquals("output_unavailable: 画布回退尚待确认", lostReason)
        assertTrue("output_unavailable must mark target failed to avoid tight retry loop", unavailableQueue.hasFailed)
        assertNull(unavailableQueue.take(committed))

        // 3. After retry(), a normal "display=..." reply commits cleanly.
        unavailableQueue.retry()
        assertEquals(target, unavailableQueue.take(committed))
        var okStatus: String? = null
        val okOutcome = unavailableQueue.handleCompletion(
            target = target,
            result = Result.success("display=5; size=1000x1600; density=320"),
            onCommitted = { okStatus = it },
            onClosed = { fail("Unexpected onClosed") },
            onOutputUnavailable = { fail("Unexpected onOutputUnavailable") },
            onFailure = { fail("Unexpected onFailure") }
        )
        assertEquals(EmbeddedResizeReplyKind.COMMITTED, okOutcome)
        assertEquals("display=5; size=1000x1600; density=320", okStatus)
        assertFalse(unavailableQueue.hasFailed)
    }

    @Test
    fun embeddedWindowRollbackAttachesRootBeforeFocusAndSurvivesUpdateRootFailure() {
        // 1. RootUpdateReentrancyGate blocks direct reentrancy during WM call, but releases before onFailure
        // so recovery/rollback updateRoot() triggered from handleUpdateRootFailure() is NOT swallowed.
        val gate = RootUpdateReentrancyGate()
        var nestedInsideBodyRan = false
        var rollbackRootUpdateRan = false
        val firstOk = gate.run(
            shouldPropagateFailure = { false },
            body = {
                assertTrue(gate.updating)
                // Direct reentrancy inside WM body must be ignored.
                val blocked = gate.run(
                    shouldPropagateFailure = { false },
                    body = { nestedInsideBodyRan = true },
                    onFailure = { fail("Blocked reentrant call should not fail") }
                )
                assertFalse(blocked)
                throw IllegalStateException("wm update failed")
            },
            onFailure = {
                assertFalse("Gate must release updating before onFailure runs", gate.updating)
                val recovered = gate.run(
                    shouldPropagateFailure = { false },
                    body = { rollbackRootUpdateRan = true },
                    onFailure = { fail("Recovery update should succeed") }
                )
                assertTrue(recovered)
            }
        )
        assertFalse(firstOk)
        assertFalse("Direct reentrancy inside WM body must be blocked", nestedInsideBodyRan)
        assertTrue("Rollback updateRoot triggered by handleUpdateRootFailure must NOT be swallowed", rollbackRootUpdateRan)

        // 2. Icon rollback success: root MUST attach BEFORE host.setActiveWindow checks isVisibleWindow.
        val rootReg = ApplicationWindowRegistration()
        var minimized = true
        var activeWindow: String? = "other-window"
        val steps = mutableListOf<String>()
        val rolledBackOk = rollbackFailedIconToWindow(
            previousMode = ApplicationWindowMode.ICON,
            isVisiblyHosted = { isWindowVisiblyHosted(disposed = false, updateFailed = false, hidden = minimized, rootRegistered = rootReg.registered) },
            restoreToWindow = {
                steps += "restore_root"
                minimized = false
                rootReg.show(add = {}, update = {})
            },
            activateWindow = {
                steps += "activate_focus"
                assertTrue("Root must already be registered before activating focus", rootReg.registered)
                activeWindow = "this-window"
            },
            revertToMinimized = { fail("Should not revert when root attach succeeded") }
        )
        assertTrue(rolledBackOk)
        assertEquals(listOf("restore_root", "activate_focus"), steps)
        assertEquals("this-window", activeWindow)
        assertFalse(minimized)
        assertTrue(rootReg.registered)

        // 3. Icon rollback failure (root attach fails): MUST NOT clear other active window focus or drift minimized=false.
        val failedRootReg = ApplicationWindowRegistration()
        var failedMinimized = true
        var failedMode = ApplicationWindowMode.LEFT_EDGE
        var otherActiveWindow: String? = "other-window"
        var activateCalled = false
        val rolledBackFail = rollbackFailedIconToWindow(
            previousMode = failedMode,
            isVisiblyHosted = { isWindowVisiblyHosted(disposed = false, updateFailed = false, hidden = failedMinimized, rootRegistered = failedRootReg.registered) },
            restoreToWindow = {
                failedMinimized = false
                failedMode = ApplicationWindowMode.WINDOW
                // Simulate wm.addView failure -> failedRootReg remains unregistered.
            },
            activateWindow = {
                activateCalled = true
                otherActiveWindow = null
            },
            revertToMinimized = { prev ->
                failedMode = prev
                failedMinimized = true
            }
        )
        assertFalse(rolledBackFail)
        assertFalse("Must not call setActiveWindow when root failed to attach", activateCalled)
        assertEquals("Other active window focus must remain intact", "other-window", otherActiveWindow)
        assertTrue("minimized must revert to true to match parked root", failedMinimized)
        assertEquals(ApplicationWindowMode.LEFT_EDGE, failedMode)

        // 4. Host open(existing): failed existing.restore() must NOT clear active window focus.
        var hostActive: String? = "focused-other"
        assertFalse(
            activateExistingWindowIfRestored(
                existing = "minimized-target",
                restore = { false },
                isVisible = { false },
                setActive = { hostActive = it }
            )
        )
        assertEquals("Failed existing.restore() must not clear current active window", "focused-other", hostActive)
        assertTrue(
            activateExistingWindowIfRestored(
                existing = "minimized-target",
                restore = { true },
                isVisible = { true },
                setActive = { hostActive = it }
            )
        )
        assertEquals("minimized-target", hostActive)
    }

    @Test
    fun embeddedSerialCleanupHandlesNonPositiveTimeoutAndCloseActionExceptions() {
        // timeoutMs <= 0 on a wedged worker must execute release once immediately rather than wedging forever.
        val wedged = Executors.newSingleThreadExecutor()
        val blocker = CountDownLatch(1)
        val started = CountDownLatch(1)
        try {
            wedged.execute {
                started.countDown()
                blocker.await(5, TimeUnit.SECONDS)
            }
            assertTrue(started.await(2, TimeUnit.SECONDS))
            val zeroCalls = AtomicInteger(0)
            EmbeddedSerialCleanup.releaseBounded(wedged, { zeroCalls.incrementAndGet() }, 0L)
            assertEquals("timeoutMs=0 must run release immediately once", 1, zeroCalls.get())

            val negCalls = AtomicInteger(0)
            EmbeddedSerialCleanup.releaseBounded(wedged, { negCalls.incrementAndGet() }, -50L)
            assertEquals("timeoutMs<0 must run release immediately once", 1, negCalls.get())
        } finally {
            blocker.countDown()
            wedged.shutdownNow()
        }

        // closeAndFinish must run finalizeAction even when closeAction throws RuntimeException.
        val worker = Executors.newSingleThreadExecutor()
        val finalized = CountDownLatch(1)
        val closeRan = AtomicBoolean(false)
        EmbeddedSerialCleanup.closeAndFinish(
            worker,
            {
                closeRan.set(true)
                throw IllegalStateException("remote close failed")
            },
            { finalized.countDown() },
            200L
        )
        assertTrue("finalizeAction must run despite RuntimeException in closeAction", finalized.await(3, TimeUnit.SECONDS))
        assertTrue(closeRan.get())
        assertTrue(worker.isShutdown)
    }
}
