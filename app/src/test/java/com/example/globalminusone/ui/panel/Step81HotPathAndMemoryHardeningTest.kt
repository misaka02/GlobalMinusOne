package com.example.globalminusone.ui.panel

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import com.example.globalminusone.data.policy.BoundedImageInputStream
import com.example.globalminusone.data.policy.DEFAULT_MAX_RAW_IMAGE_PIXELS
import com.example.globalminusone.data.policy.DEFAULT_MAX_RAW_IMAGE_SIDE_PX
import com.example.globalminusone.data.policy.computeBoundedImageSampleSize
import com.example.globalminusone.service.screenassistant.clampPositiveBitmapRect
import com.example.globalminusone.system.BoundedMemoryLruCache
import com.example.globalminusone.system.InstalledAppInfo
import com.example.globalminusone.system.customcard.CustomCardImageLoader
import com.example.globalminusone.system.launch.AppCatalogIconCache
import com.example.globalminusone.system.media.ArtworkEncodeCoordinator
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.ScrollGestureArbitrationTracker
import com.example.globalminusone.ui.panel.gesture.resolveFreeCanvasBaseHeightPx
import com.example.globalminusone.ui.panel.gesture.stableContentExtent
import com.example.globalminusone.ui.panel.layout.LinearViewportAnchor
import com.example.globalminusone.ui.panel.layout.PageCardInteractionState
import com.example.globalminusone.ui.panel.layout.ResidentLoopPagerReconciler
import com.example.globalminusone.ui.panel.layout.ResidentPagerDecision
import com.example.globalminusone.ui.panel.layout.ResidentPagerReconcileInput
import com.example.globalminusone.ui.panel.layout.ViewportVisit
import com.example.globalminusone.ui.panel.layout.resolveFreeSlotInteractionCleanup
import com.example.globalminusone.ui.panel.layout.resolveLinearRestoreTarget
import com.example.globalminusone.ui.panel.layout.shouldRecordScrollableViewportOffset
import com.example.globalminusone.ui.panel.layout.shouldRestoreScrollableViewport
import com.example.globalminusone.ui.panel.tools.TRACK_ART_MAX_ENCODED_BYTES
import com.example.globalminusone.ui.panel.tools.decodeBoundedTrackArtBytes
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class Step81HotPathAndMemoryHardeningTest {

    @Test
    fun computeBoundedImageSampleSizeHandlesPanoramasAndRejectsBombs() {
        // Panoramic 10000x120 for 192px thumbnail must scale by longest edge, not keep sample=1.
        val panoramaSample = computeBoundedImageSampleSize(10_000, 120, maxEdgePx = 192)
        assertNotNull(panoramaSample)
        assertEquals(64, panoramaSample)
        assertTrue(10_000 / panoramaSample!! <= 192)

        assertEquals(1, computeBoundedImageSampleSize(192, 120, maxEdgePx = 192))
        assertEquals(2, computeBoundedImageSampleSize(193, 120, maxEdgePx = 192))
        assertEquals(32, computeBoundedImageSampleSize(4000, 3000, maxEdgePx = 192))

        // Invalid dimensions and non-positive maxEdge rejected.
        assertNull(computeBoundedImageSampleSize(0, 100, maxEdgePx = 192))
        assertNull(computeBoundedImageSampleSize(100, -1, maxEdgePx = 192))
        assertNull(computeBoundedImageSampleSize(100, 100, maxEdgePx = 0))

        // Decompression-bomb raw dimensions rejected; exact limits accepted.
        assertNull(computeBoundedImageSampleSize(DEFAULT_MAX_RAW_IMAGE_SIDE_PX + 1, 100, maxEdgePx = 192))
        assertNull(computeBoundedImageSampleSize(9000, 9000, maxEdgePx = 192)) // 81M > 64M
        val exactPixelBoundary = computeBoundedImageSampleSize(8000, 8000, maxEdgePx = 192)
        assertNotNull(exactPixelBoundary)
        assertTrue(8000L * 8000L == DEFAULT_MAX_RAW_IMAGE_PIXELS)
        assertNotNull(computeBoundedImageSampleSize(DEFAULT_MAX_RAW_IMAGE_SIDE_PX, 1, maxEdgePx = 192))
    }

    @Test
    fun boundedImageInputStreamAllowsExactCapAndRejectsOverflow() {
        val exact = ByteArray(16) { it.toByte() }
        BoundedImageInputStream(ByteArrayInputStream(exact), maxBytes = 16L).use { stream ->
            val buf = ByteArray(8)
            assertEquals(8, stream.read(buf, 0, buf.size))
            assertEquals(8, stream.read(buf, 0, buf.size))
            // Zero-length read must always return 0 without triggering EOF or overflow.
            assertEquals(0, stream.read(buf, 0, 0))
            // Exact cap reached at EOF must return -1 cleanly, never throw.
            assertEquals(-1, stream.read())
            assertEquals(-1, stream.read(buf, 0, buf.size))
            assertEquals(0L, stream.skip(4L))
        }

        val oversized = ByteArray(17) { it.toByte() }
        BoundedImageInputStream(ByteArrayInputStream(oversized), maxBytes = 16L).use { stream ->
            val buf = ByteArray(32)
            assertEquals(16, stream.read(buf, 0, buf.size))
            assertEquals(0, stream.read(buf, 0, 0))
            try {
                stream.read(buf, 0, buf.size)
                fail("Expected IOException on 17th byte of oversized stream")
            } catch (_: IOException) {
                // Expected
            }
        }
        BoundedImageInputStream(ByteArrayInputStream(oversized), maxBytes = 16L).use { stream ->
            repeat(16) { index -> assertEquals(index, stream.read()) }
            try {
                stream.read()
                fail("Expected IOException on single-byte read past cap")
            } catch (_: IOException) {
                // Expected
            }
        }

        // skip(n) honors exact cap EOF and blocks skipping past the byte limit.
        BoundedImageInputStream(ByteArrayInputStream(exact), maxBytes = 16L).use { stream ->
            assertEquals(10L, stream.skip(10L))
            val tail = ByteArray(8)
            assertEquals(6, stream.read(tail, 0, tail.size))
            assertEquals(-1, stream.read())
        }
        BoundedImageInputStream(ByteArrayInputStream(exact), maxBytes = 16L).use { stream ->
            assertEquals(16L, stream.skip(24L))
            assertEquals(-1, stream.read())
        }
        val twenty = ByteArray(20) { it.toByte() }
        BoundedImageInputStream(ByteArrayInputStream(twenty), maxBytes = 16L).use { stream ->
            assertEquals(10L, stream.skip(10L))
            val tail = ByteArray(10)
            assertEquals(6, stream.read(tail, 0, tail.size))
            try {
                stream.read()
                fail("Expected IOException after skip + read exceeds cap")
            } catch (_: IOException) {
                // Expected
            }
        }
        BoundedImageInputStream(ByteArrayInputStream(twenty), maxBytes = 16L).use { stream ->
            try {
                stream.skip(17L)
                fail("Expected IOException when skipping past cap on oversized stream")
            } catch (_: IOException) {
                // Expected
            }
        }
        BoundedImageInputStream(ByteArrayInputStream(twenty), maxBytes = 16L).use { stream ->
            assertEquals(16L, stream.skip(16L))
            try {
                stream.skip(1L)
                fail("Expected IOException when skipping 17th byte after hitting cap")
            } catch (_: IOException) {
                // Expected
            }
        }

        // mark()/reset() restores byte counter so header sniffing + rewind never false-positives valid images.
        BoundedImageInputStream(ByteArrayInputStream(exact), maxBytes = 16L).use { stream ->
            assertTrue(stream.markSupported())
            stream.mark(16)
            val sniff = ByteArray(8)
            assertEquals(8, stream.read(sniff, 0, sniff.size))
            stream.reset()
            val full = ByteArray(16)
            assertEquals(16, stream.read(full, 0, full.size))
            assertEquals(-1, stream.read())
        }
        BoundedImageInputStream(BufferedInputStream(ByteArrayInputStream(exact), 32), maxBytes = 16L).use { stream ->
            val prefix = ByteArray(4)
            assertEquals(4, stream.read(prefix, 0, 4))
            stream.mark(16)
            val rest = ByteArray(12)
            assertEquals(12, stream.read(rest, 0, 12))
            assertEquals(-1, stream.read())
            stream.reset()
            assertEquals(12, stream.read(rest, 0, 12))
            assertEquals(-1, stream.read())
        }
        BoundedImageInputStream(ByteArrayInputStream(oversized), maxBytes = 16L).use { stream ->
            stream.mark(16)
            assertEquals(8, stream.read(ByteArray(8), 0, 8))
            stream.reset()
            assertEquals(16, stream.read(ByteArray(16), 0, 16))
            try {
                stream.read()
                fail("Expected IOException on oversized stream even after mark/reset")
            } catch (_: IOException) {
                // Expected
            }
        }
    }

    @Test
    fun decodeBoundedTrackArtBytesEnforcesBoundsAndDecodesValidPayloads() {
        var probeCalls = 0
        var decodeCalls = 0

        // Empty and >4 MiB buffers are rejected before touching bounds probe or decoder.
        assertNull(decodeBoundedTrackArtBytes(ByteArray(0)))
        assertNull(decodeBoundedTrackArtBytes(ByteArray(TRACK_ART_MAX_ENCODED_BYTES + 1)))
        assertNull(
            decodeBoundedTrackArtBytes(
                bytes = ByteArray(0),
                probeBounds = { probeCalls++; 100 to 100 },
                decodeSampled = { _, _ -> decodeCalls++; "decoded" }
            )
        )
        assertNull(
            decodeBoundedTrackArtBytes(
                bytes = ByteArray(TRACK_ART_MAX_ENCODED_BYTES + 1),
                probeBounds = { probeCalls++; 100 to 100 },
                decodeSampled = { _, _ -> decodeCalls++; "decoded" }
            )
        )
        assertEquals(0, probeCalls)
        assertEquals(0, decodeCalls)

        // Exact 4 MiB boundary is accepted and downsampled to maxEdgePx = 192.
        val exactCapBytes = ByteArray(TRACK_ART_MAX_ENCODED_BYTES) { 1 }
        var observedSample = -1
        val exactResult = decodeBoundedTrackArtBytes(
            bytes = exactCapBytes,
            maxEdgePx = 192,
            probeBounds = { probeCalls++; 800 to 400 },
            decodeSampled = { data, sample ->
                decodeCalls++
                observedSample = sample
                "decoded:${data.size}:$sample"
            }
        )
        assertEquals("decoded:$TRACK_ART_MAX_ENCODED_BYTES:8", exactResult)
        assertEquals(8, observedSample)
        assertEquals(1, probeCalls)
        assertEquals(1, decodeCalls)

        // Small valid image decodes with sample = 1.
        val smallResult = decodeBoundedTrackArtBytes(
            bytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47),
            maxEdgePx = 192,
            probeBounds = { 128 to 96 },
            decodeSampled = { _, sample -> "small:$sample" }
        )
        assertEquals("small:1", smallResult)

        // Corrupted header dimensions and decompression bombs abort before second pass.
        var bombDecodeCalls = 0
        assertNull(
            decodeBoundedTrackArtBytes(
                bytes = byteArrayOf(1, 2, 3, 4),
                probeBounds = { -1 to -1 },
                decodeSampled = { _, _ -> bombDecodeCalls++; "unexpected" }
            )
        )
        assertNull(
            decodeBoundedTrackArtBytes(
                bytes = byteArrayOf(1, 2, 3, 4),
                probeBounds = { 20_000 to 20_000 },
                decodeSampled = { _, _ -> bombDecodeCalls++; "unexpected" }
            )
        )
        assertEquals(0, bombDecodeCalls)

        // Pass-2 decode failure (corrupted body) propagates null cleanly.
        assertNull(
            decodeBoundedTrackArtBytes(
                bytes = byteArrayOf(1, 2, 3, 4),
                probeBounds = { 120 to 120 },
                decodeSampled = { _, _ -> null as String? }
            )
        )
    }

    @Test
    fun appCatalogIconCacheTrimMemoryDistinguishesSoftAndSevereModes() {
        val pinnedPkg = "com.example.pinned.step81"
        val unpinnedPkgs = listOf("com.example.u1", "com.example.u2", "com.example.u3", "com.example.u4")
        val missingPkgs = listOf("com.example.m1", "com.example.m2", "com.example.m3", "com.example.m4")

        AppCatalogIconCache.syncPinnedPackages(emptyList())
        AppCatalogIconCache.trimMemoryCaches(severe = true)
        try {
            AppCatalogIconCache.syncPinnedPackages(listOf(pinnedPkg))
            AppCatalogIconCache.seedCacheForTest(
                packageName = pinnedPkg,
                app = InstalledAppInfo(pinnedPkg, "Pinned", null),
                bitmap = fakeImageBitmap()
            )
            unpinnedPkgs.forEach { pkg ->
                AppCatalogIconCache.seedCacheForTest(
                    packageName = pkg,
                    app = InstalledAppInfo(pkg, pkg, null),
                    bitmap = fakeImageBitmap()
                )
            }
            missingPkgs.forEach { pkg ->
                AppCatalogIconCache.seedCacheForTest(packageName = pkg, missing = true)
            }

            val genBeforeSoft = AppCatalogIconCache.cacheGeneration.value
            AppCatalogIconCache.trimMemoryCaches(severe = false)

            // Soft trim preserves smoothness (no generation bump) and keeps pinned + warm half of all LRU caches.
            assertEquals(genBeforeSoft, AppCatalogIconCache.cacheGeneration.value)
            assertNotNull(AppCatalogIconCache.peekAppInfoCached(pinnedPkg))
            assertNotNull(AppCatalogIconCache.peekAppIconBitmap(pinnedPkg))
            val (iconAfter1, bitmapAfter1, missingAfter1) = AppCatalogIconCache.cacheSizesForTest()
            assertEquals(2, iconAfter1)
            assertEquals(2, bitmapAfter1)
            assertEquals(2, missingAfter1)
            assertNull(AppCatalogIconCache.peekAppInfoCached("com.example.u1"))
            assertNull(AppCatalogIconCache.peekAppInfoCached("com.example.u2"))
            assertNotNull(AppCatalogIconCache.peekAppInfoCached("com.example.u3"))
            assertNotNull(AppCatalogIconCache.peekAppInfoCached("com.example.u4"))
            assertNotNull(AppCatalogIconCache.peekAppIconBitmap("com.example.u3"))
            assertNotNull(AppCatalogIconCache.peekAppIconBitmap("com.example.u4"))
            assertFalse(AppCatalogIconCache.isKnownMissingPackage("com.example.m1"))
            assertTrue(AppCatalogIconCache.isKnownMissingPackage("com.example.m4"))

            // Subsequent soft trims shrink 2 -> 1 and retain the last warm item instead of wiping to 0.
            AppCatalogIconCache.trimMemoryCaches(severe = false)
            assertEquals(Triple(1, 1, 1), AppCatalogIconCache.cacheSizesForTest())
            AppCatalogIconCache.trimMemoryCaches(severe = false)
            assertEquals(Triple(1, 1, 1), AppCatalogIconCache.cacheSizesForTest())
            assertNotNull(AppCatalogIconCache.peekAppInfoCached("com.example.u4"))
            assertNotNull(AppCatalogIconCache.peekAppIconBitmap("com.example.u4"))

            // Severe trim clears everything including pinned caches and notifies subscribers.
            AppCatalogIconCache.trimMemoryCaches(severe = true)
            assertEquals(genBeforeSoft + 1, AppCatalogIconCache.cacheGeneration.value)
            assertEquals(Triple(0, 0, 0), AppCatalogIconCache.cacheSizesForTest())
            assertNull(AppCatalogIconCache.peekAppInfoCached(pinnedPkg))
            assertNull(AppCatalogIconCache.peekAppIconBitmap(pinnedPkg))
            assertFalse(AppCatalogIconCache.isKnownMissingPackage("com.example.m4"))
        } finally {
            AppCatalogIconCache.syncPinnedPackages(emptyList())
            AppCatalogIconCache.trimMemoryCaches(severe = true)
        }
    }

    @Test
    fun boundedMemoryLruCacheTrimToSizeEvictsEldestAndPreservesRecentlyAccessed() {
        val cache = BoundedMemoryLruCache<String, Int>(8)
        cache.put("a", 1)
        cache.put("b", 2)
        cache.put("c", 3)
        cache.put("d", 4)
        // Touch "a" so LRU order from eldest to newest becomes: b, c, d, a
        assertEquals(1, cache.get("a"))

        cache.trimToSize(2)
        assertEquals(2, cache.size())
        assertEquals(1, cache.get("a"))
        assertEquals(4, cache.get("d"))
        assertNull(cache.get("b"))
        assertNull(cache.get("c"))

        // Larger target is a no-op; zero/negative clears cleanly.
        cache.trimToSize(10)
        assertEquals(2, cache.size())
        cache.trimToSize(-1)
        assertEquals(0, cache.size())
    }

    @Test
    fun artworkEncodeCoordinatorClearsPendingAfterFatalErrorAndRecovers() {
        val worker = Executors.newSingleThreadExecutor()
        try {
            val firstStarted = CountDownLatch(1)
            val releaseFirst = CountDownLatch(1)
            val secondEncoded = CountDownLatch(1)
            val attempts = AtomicInteger(0)
            val deliveredKey = AtomicReference<String?>(null)

            val coordinator = ArtworkEncodeCoordinator<String>(
                worker = worker,
                encode = { payload ->
                    if (payload == "crash-payload") {
                        firstStarted.countDown()
                        releaseFirst.await(2, TimeUnit.SECONDS)
                        throw AssertionError("simulated fatal encode error")
                    }
                    attempts.incrementAndGet()
                    byteArrayOf(1, 2, 3)
                },
                onEncoded = { key, _, _ ->
                    deliveredKey.set(key)
                    secondEncoded.countDown()
                }
            )

            assertTrue(coordinator.enqueue("k1", "crash-payload"))
            assertTrue(firstStarted.await(2, TimeUnit.SECONDS))
            // Queue "k2" as pending while "k1" is in-flight, then let "k1" fail with a fatal Error.
            assertTrue(coordinator.enqueue("k2", "good-payload"))
            releaseFirst.countDown()

            // Wait for the worker thread to finish the crashing task by submitting a barrier runnable.
            val drained = CountDownLatch(1)
            worker.execute { drained.countDown() }
            assertTrue(drained.await(2, TimeUnit.SECONDS))

            // Re-enqueueing the previously pending key "k2" must succeed (not permanently blocked by stale pending).
            assertTrue(coordinator.enqueue("k2", "good-payload"))
            assertTrue(secondEncoded.await(2, TimeUnit.SECONDS))
            assertEquals("k2", deliveredKey.get())
            assertEquals(1, attempts.get())
        } finally {
            worker.shutdownNow()
        }
    }

    @Test
    fun scrollableViewportDoesNotClobberSavedOffsetWithZeroWhenRestoreIncomplete() {
        // Restore incomplete + offset == 0 must NEVER overwrite saved non-zero offset,
        // even when the container is unmeasured (maxValue == 0) or touched (scrolling at offset 0).
        assertFalse(
            shouldRecordScrollableViewportOffset(
                restoreCompleted = false,
                currentOffsetPx = 0,
                maxValuePx = 0,
                savedOffsetPx = 420
            )
        )
        assertFalse(
            shouldRecordScrollableViewportOffset(
                restoreCompleted = false,
                currentOffsetPx = 0,
                maxValuePx = 800,
                savedOffsetPx = 420
            )
        )
        assertFalse(
            shouldRecordScrollableViewportOffset(
                restoreCompleted = false,
                currentOffsetPx = 180,
                maxValuePx = 0,
                savedOffsetPx = 420
            )
        )
        // Once measurable AND user actually scrolled to a positive offset, recording takes over.
        assertTrue(
            shouldRecordScrollableViewportOffset(
                restoreCompleted = false,
                currentOffsetPx = 180,
                maxValuePx = 800,
                savedOffsetPx = 420
            )
        )
        // Zero saved offset or already-restored viewport may record 0 freely.
        assertTrue(
            shouldRecordScrollableViewportOffset(
                restoreCompleted = false,
                currentOffsetPx = 0,
                maxValuePx = 0,
                savedOffsetPx = 0
            )
        )
        assertTrue(
            shouldRecordScrollableViewportOffset(
                restoreCompleted = true,
                currentOffsetPx = 0,
                maxValuePx = 800,
                savedOffsetPx = 420
            )
        )

        // Switching scrollState instance while active with same revision still triggers restore.
        val firstState = Any()
        val secondState = Any()
        val visit = ViewportVisit().apply {
            active = true
            restoreRevision = 3L
            observedScrollState = firstState
        }
        assertFalse(shouldRestoreScrollableViewport(visit, pageActive = true, viewportRevision = 3L, scrollState = firstState))
        assertTrue(shouldRestoreScrollableViewport(visit, pageActive = true, viewportRevision = 3L, scrollState = secondState))
    }

    @Test
    fun linearViewportRestoreScrollsBackToTopWhenDiscardingFromNullAnchor() {
        val ids = listOf("c1", "c2", "c3")
        assertEquals(0 to 0, resolveLinearRestoreTarget(null, ids, currentFirstIndex = 2, currentFirstOffset = 40))
        assertEquals(0 to 0, resolveLinearRestoreTarget(null, ids, currentFirstIndex = 0, currentFirstOffset = 18))
        assertNull(resolveLinearRestoreTarget(null, ids, currentFirstIndex = 0, currentFirstOffset = 0))

        val anchor = LinearViewportAnchor(cardId = "c2", offsetPx = 24, fallbackIndex = 1)
        assertEquals(1 to 24, resolveLinearRestoreTarget(anchor, ids, currentFirstIndex = 0, currentFirstOffset = 0))
    }

    @Test
    fun loopPagerReconcilerAbsorbsStaleDelayedEchoDuringRapidMultiPageSwipes() {
        val reconciler = ResidentLoopPagerReconciler(pageCount = 4, initialRealPage = 0)

        // Rapid swipe 0 -> 1 (debounced persist queued)
        assertEquals(
            ResidentPagerDecision.Persist(1),
            reconciler.reconcile(
                ResidentPagerReconcileInput(
                    repositoryIndex = 0,
                    currentRealPage = 1,
                    position = 1f,
                    settledRealPage = 1,
                    scrolling = false,
                    navigation = null
                )
            )
        )
        // Rapid swipe 1 -> 2 before repo echoes 1
        assertEquals(
            ResidentPagerDecision.Persist(2),
            reconciler.reconcile(
                ResidentPagerReconcileInput(
                    repositoryIndex = 0,
                    currentRealPage = 2,
                    position = 2f,
                    settledRealPage = 2,
                    scrolling = false,
                    navigation = null
                )
            )
        )
        // Delayed echo of 1 arrives while settled on 2 -> must absorb without bouncing back to 1
        assertNull(
            reconciler.reconcile(
                ResidentPagerReconcileInput(
                    repositoryIndex = 1,
                    currentRealPage = 2,
                    position = 2f,
                    settledRealPage = 2,
                    scrolling = false,
                    navigation = null
                )
            )
        )
        // Echo of 2 arrives -> absorbed cleanly
        assertNull(
            reconciler.reconcile(
                ResidentPagerReconcileInput(
                    repositoryIndex = 2,
                    currentRealPage = 2,
                    position = 2f,
                    settledRealPage = 2,
                    scrolling = false,
                    navigation = null
                )
            )
        )
        // Genuine external jump to 3 still navigates immediately
        assertEquals(
            ResidentPagerDecision.Navigate(targetReal = 3, direction = 0),
            reconciler.reconcile(
                ResidentPagerReconcileInput(
                    repositoryIndex = 3,
                    currentRealPage = 2,
                    position = 2f,
                    settledRealPage = 2,
                    scrolling = false,
                    navigation = null
                )
            )
        )
    }

    @Test
    fun pageCardInteractionStateKeepsLockUntilBothConcurrentDragAndResizeFinish() {
        var state = PageCardInteractionState()
        state = state.startDrag("card-1")
        state = state.startResize("card-1")
        assertTrue(state.isInteracting)

        // Finishing drag while resize is still active must NOT unlock parent scroll.
        state = state.endDrag("card-1")
        assertTrue(state.isInteracting)
        assertEquals("card-1", state.activeInteractingId)
        assertNull(state.draggingId)
        assertEquals("card-1", state.resizingId)

        // Finishing resize unlocks cleanly.
        state = state.endResize("card-1")
        assertFalse(state.isInteracting)
        assertNull(state.activeInteractingId)

        // Reverse order: end resize first while drag remains active.
        state = PageCardInteractionState().startDrag("card-1").startResize("card-1")
        state = state.endResize("card-1")
        assertTrue(state.isInteracting)
        assertEquals("card-1", state.draggingId)

        // Leaving edit mode clears resize while retaining valid direct drag; removing card clears both.
        state = state.startResize("card-1").retainValid(setOf("card-1"), allowResize = false)
        assertEquals("card-1", state.draggingId)
        assertNull(state.resizingId)
        state = state.retainValid(emptySet(), allowResize = true)
        assertFalse(state.isInteracting)

        // FreeLayoutComponentSlot cleanup: cancelling only resize while drag remains active keeps lock = true.
        val resizeOnlyCancelled = resolveFreeSlotInteractionCleanup(
            isDragging = true,
            isResizing = true,
            effectiveEditMode = false,
            dragOutsideEdit = true,
            isSelected = false,
            pageActive = true,
            layoutLocked = false
        )
        assertFalse(resizeOnlyCancelled.cancelDrag)
        assertTrue(resizeOnlyCancelled.cancelResize)
        assertEquals(true, resizeOnlyCancelled.nextInteracting)

        // Cancelling both drag and resize together (e.g. page deactivated or locked) unlocks = false.
        val bothCancelled = resolveFreeSlotInteractionCleanup(
            isDragging = true,
            isResizing = true,
            effectiveEditMode = true,
            dragOutsideEdit = true,
            isSelected = true,
            pageActive = false,
            layoutLocked = false
        )
        assertTrue(bothCancelled.cancelDrag)
        assertTrue(bothCancelled.cancelResize)
        assertEquals(false, bothCancelled.nextInteracting)

        // Cancelling inactive gestures produces no redundant interaction callback.
        val idleCleanup = resolveFreeSlotInteractionCleanup(
            isDragging = false,
            isResizing = false,
            effectiveEditMode = false,
            dragOutsideEdit = false,
            isSelected = false,
            pageActive = false,
            layoutLocked = true
        )
        assertNull(idleCleanup.nextInteracting)
    }

    @Test
    fun gestureTrackerAndCanvasExtentClampExtremeFiniteFloatOverflow() {
        val tracker = ScrollGestureArbitrationTracker(touchSlopPx = 8f)
        val first = tracker.observe(
            dx = 0f,
            dy = Float.MAX_VALUE,
            pressed = true,
            consumed = true,
            canScrollVertically = { it.isFinite() }
        )
        val second = tracker.observe(
            dx = 0f,
            dy = Float.MAX_VALUE,
            pressed = true,
            consumed = true,
            canScrollVertically = { it.isFinite() }
        )
        assertEquals(PanelGestureAxis.Vertical, first)
        assertEquals(PanelGestureAxis.Vertical, second)

        // Pause frame after overflow still supplies a finite dy direction.
        val pause = tracker.observe(
            dx = 0f,
            dy = 0f,
            pressed = true,
            consumed = false,
            canScrollVertically = { it.isFinite() && it > 0f }
        )
        assertEquals(PanelGestureAxis.Vertical, pause)

        val baseHeight = resolveFreeCanvasBaseHeightPx(
            maxContentPx = Float.MAX_VALUE,
            stepY = Float.MAX_VALUE,
            isEditMode = true,
            isInteracting = true,
            editBottomBufferPx = Float.MAX_VALUE
        )
        assertTrue(baseHeight.isFinite())
        assertEquals(Float.MAX_VALUE, baseHeight)

        val extent = stableContentExtent(
            content = 0f,
            scroll = Int.MAX_VALUE,
            viewport = Float.MAX_VALUE
        )
        assertTrue(extent.isFinite())
        assertEquals(Float.MAX_VALUE, extent)
    }

    @Test
    fun screenAssistantRectClampAndCustomCardSoftTrimHandleEdgeCases() {
        val out = IntArray(4)
        assertFalse(clampPositiveBitmapRect(0, 0, 10, 10, bitmapWidth = 0, bitmapHeight = 100, out = out))
        assertFalse(clampPositiveBitmapRect(0, 0, 10, 10, bitmapWidth = 100, bitmapHeight = 0, out = out))

        // Inverted and out-of-range coordinates normalize to a strictly positive in-bounds rect.
        assertTrue(clampPositiveBitmapRect(120, 90, 80, 40, bitmapWidth = 100, bitmapHeight = 80, out = out))
        assertEquals(80, out[0])
        assertEquals(40, out[1])
        assertEquals(100, out[2])
        assertEquals(80, out[3])

        // 1x1 bitmap stays valid for in-bounds rect, and rejects completely out-of-bounds rects without 1px edge artifacts.
        assertTrue(clampPositiveBitmapRect(0, 0, 1, 1, bitmapWidth = 1, bitmapHeight = 1, out = out))
        assertEquals(0, out[0])
        assertEquals(0, out[1])
        assertEquals(1, out[2])
        assertEquals(1, out[3])
        assertFalse(clampPositiveBitmapRect(5, 5, 5, 5, bitmapWidth = 1, bitmapHeight = 1, out = out))

        assertEquals(0, CustomCardImageLoader.computeSoftTrimTargetKb(0))
        assertEquals(1, CustomCardImageLoader.computeSoftTrimTargetKb(1))
        assertEquals(1, CustomCardImageLoader.computeSoftTrimTargetKb(2))
        assertEquals(2000, CustomCardImageLoader.computeSoftTrimTargetKb(4000))
    }

    private fun fakeImageBitmap(): ImageBitmap = object : ImageBitmap {
        override val width: Int = 1
        override val height: Int = 1
        override val config: ImageBitmapConfig = ImageBitmapConfig.Argb8888
        override val colorSpace: ColorSpace = ColorSpaces.Srgb
        override val hasAlpha: Boolean = true
        override fun readPixels(
            buffer: IntArray,
            startX: Int,
            startY: Int,
            width: Int,
            height: Int,
            bufferOffset: Int,
            stride: Int
        ) = Unit
        override fun prepareToDraw() = Unit
    }
}
