package com.example.globalminusone.ui.panel.layout

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.PageTransition
import com.example.globalminusone.data.policy.PageGridMetrics
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PanelLayoutGeometryAndViewportTest {

    @Test
    fun residentPagerHandlesEmptySingleAndNonFiniteDirtyInputsSafely() {
        assertEquals(emptyList<ResidentVisibleSlot>(), resolveResidentVisiblePages(0.3f, pageCount = 0))
        assertEquals(emptyList<ResidentVisibleSlot>(), resolveResidentVisiblePages(Float.NaN, pageCount = -2))
        assertEquals(listOf(ResidentVisibleSlot(0, 0f, 1f)), resolveResidentVisiblePages(Float.NaN, pageCount = 3))
        assertEquals(listOf(ResidentVisibleSlot(0, 0f, 1f)), resolveResidentVisiblePages(Float.POSITIVE_INFINITY, pageCount = 3))
        assertEquals(listOf(ResidentVisibleSlot(0, 0f, 1f)), resolveResidentVisiblePages(Float.NEGATIVE_INFINITY, pageCount = 2))

        assertEquals(1, resolveResidentSnapTarget(Float.NaN, dragStartPage = 1, velocityPagesPerSec = 5f))
        assertEquals(1, resolveResidentSnapTarget(1.2f, dragStartPage = 1, velocityPagesPerSec = Float.NaN))
        assertEquals(1, resolveResidentSnapTarget(1.2f, dragStartPage = 1, velocityPagesPerSec = Float.POSITIVE_INFINITY))
        assertEquals(2, resolveResidentSnapTarget(1.5f, dragStartPage = 1, velocityPagesPerSec = 0f, positionalThreshold = Float.NaN))

        val state = ResidentLoopPagerState(initialRealPage = 99, pageCount = 0)
        assertEquals(0, state.currentRealPage)
        assertEquals(0, state.settledRealPage)
        assertEquals(0f, state.scrollableState.dispatchRawDelta(120f), 0.001f)

        val multi = ResidentLoopPagerState(initialRealPage = 1, pageCount = 3)
        multi.pageWidthPx = 0f
        assertEquals(0f, multi.scrollableState.dispatchRawDelta(100f), 0.001f)
        multi.pageWidthPx = Float.NaN
        assertEquals(0f, multi.scrollableState.dispatchRawDelta(100f), 0.001f)
        multi.pageWidthPx = 400f
        assertEquals(0f, multi.scrollableState.dispatchRawDelta(Float.NaN), 0.001f)
        assertEquals(0f, multi.scrollableState.dispatchRawDelta(Float.POSITIVE_INFINITY), 0.001f)
        multi.canScrollNow = { false }
        assertEquals(0f, multi.scrollableState.dispatchRawDelta(50f), 0.001f)
        multi.canScrollNow = { true }
        assertEquals(200f, multi.scrollableState.dispatchRawDelta(200f), 0.001f)
        assertEquals(1.5f, multi.position, 0.001f)
    }

    @Test
    fun pageTransitionSpecsRemainFiniteAcrossAllTransitionsWithDirtyMetrics() {
        val offsets = listOf(-1.5f, -0.5f, 0f, 0.5f, 1.5f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)
        val dims = listOf(0f to 0f, -100f to -50f, Float.NaN to Float.POSITIVE_INFINITY, 360f to 720f)
        val densities = listOf(0f, -2f, Float.NaN, Float.POSITIVE_INFINITY, 3f)
        for (transition in PageTransition.entries) {
            for (offset in offsets) {
                for ((w, h) in dims) {
                    for (density in densities) {
                        val spec = computePageTransitionSpec(transition, offset, w, h, density)
                        assertTrue("tx finite for $transition", spec.translationX.isFinite())
                        assertTrue("ty finite for $transition", spec.translationY.isFinite())
                        assertTrue("sx finite for $transition", spec.scaleX.isFinite())
                        assertTrue("sy finite for $transition", spec.scaleY.isFinite())
                        assertTrue("alpha finite for $transition", spec.alpha.isFinite() && spec.alpha in 0f..1f)
                        assertTrue("rotX finite for $transition", spec.rotationX.isFinite())
                        assertTrue("rotY finite for $transition", spec.rotationY.isFinite())
                        assertTrue("rotZ finite for $transition", spec.rotationZ.isFinite())
                        assertTrue("cam finite for $transition", spec.cameraDistance.isFinite() && spec.cameraDistance > 0f)
                    }
                }
            }
        }
    }

    @Test
    fun freePageLayoutCalculatorHandlesEmptyZeroWidthNonFiniteAndCompactPush() {
        val empty = computeFreePageDisplayLayout(emptyList(), 0f, 24, 0, Float.NaN, Float.NaN, emptyMap())
        assertTrue(empty.items.isEmpty())
        assertTrue(empty.bounds.isEmpty())
        assertEquals(0f, empty.maxContentPx, 0.001f)

        val topCompact = ComponentItem(
            id = "box",
            type = ComponentType.CONTAINER_BOX,
            x = 0,
            y = 0,
            w = 24,
            h = 4,
            containerCompact = true,
            containerComponents = listOf(
                ComponentItem(id = "c1", type = ComponentType.NOTE_CARD, x = 0, y = 0, w = 24, h = 8)
            )
        )
        val below = ComponentItem(id = "note", type = ComponentType.NOTE_CARD, x = 0, y = 10, w = 24, h = 6)

        val collapsed = computeFreePageDisplayLayout(
            listOf(topCompact, below), pageWidthPx = 720f, gridColumns = 24, heightUnitDp = 16,
            density = 3f, fontScale = 1f, compactExpansion = emptyMap()
        )
        val expanded = computeFreePageDisplayLayout(
            listOf(topCompact, below), pageWidthPx = 720f, gridColumns = 24, heightUnitDp = 16,
            density = 3f, fontScale = 1f, compactExpansion = mapOf("box" to 1f)
        )
        assertTrue(expanded.bounds[0].height > collapsed.bounds[0].height)
        assertTrue(expanded.bounds[1].top > collapsed.bounds[1].top)

        // Dirty 0-width / NaN density & fontScale must remain finite without throwing.
        val dirty = computeFreePageDisplayLayout(
            listOf(below), pageWidthPx = 0f, gridColumns = 0, heightUnitDp = -10,
            density = Float.NaN, fontScale = Float.NEGATIVE_INFINITY, compactExpansion = emptyMap()
        )
        assertEquals(1, dirty.bounds.size)
        assertTrue(dirty.maxContentPx.isFinite() && dirty.maxContentPx >= 0f)
    }

    @Test
    fun freeDragResizeAndClampGuardAgainstNaNAndZeroStep() {
        assertEquals(
            2 to 3,
            computeFreeDraggedCell(
                itemX = 2, itemY = 3, itemW = 6, isDragging = true,
                dragOriginPx = Offset(Float.NaN, Float.POSITIVE_INFINITY),
                dxPx = Float.NaN, dyPx = Float.NEGATIVE_INFINITY,
                stepX = 0f, stepY = -5f, gridCols = 24
            )
        )
        val resized = computeFreeResizedBounds(
            itemX = 4, itemY = 5, itemW = 6, itemH = 4,
            dxPx = Float.NaN, dyPx = Float.POSITIVE_INFINITY,
            dwPx = Float.NaN, dhPx = Float.NEGATIVE_INFINITY,
            stepX = 0f, stepY = Float.NaN, gridCols = 24
        )
        assertEquals(FreeGridCellBounds(4, 5, 6, 4), resized)

        val clamped = clampDraggedPixelOffset(
            originPx = Offset(Float.NaN, -20f),
            deltaPx = Offset(Float.POSITIVE_INFINITY, -50f),
            scrollDeltaPx = Float.NaN,
            maxCanvasXPx = -10f
        )
        assertEquals(Offset(0f, 0f), clamped)

        // Out-of-bounds itemX and extreme Float.MAX_VALUE deltas must remain clamped inside gridCols without Int overflow.
        val outOfBoundsResize = computeFreeResizedBounds(
            itemX = 30, itemY = 5, itemW = 8, itemH = 4,
            dxPx = 0f, dyPx = 0f, dwPx = Float.MAX_VALUE, dhPx = Float.MAX_VALUE,
            stepX = 10f, stepY = 10f, gridCols = 24
        )
        assertEquals(22, outOfBoundsResize.x)
        assertEquals(2, outOfBoundsResize.w)
        assertTrue(outOfBoundsResize.x + outOfBoundsResize.w <= 24)
        assertEquals(120, outOfBoundsResize.h)

        val extremeDrag = computeFreeDraggedCell(
            itemX = 2, itemY = 3, itemW = 6, isDragging = true,
            dragOriginPx = Offset(20f, 30f),
            dxPx = Float.MAX_VALUE, dyPx = -Float.MAX_VALUE,
            stepX = 10f, stepY = 10f, gridCols = 24
        )
        assertEquals(18 to 0, extremeDrag)
    }

    @Test
    fun gridAndLinearLayoutPoliciesHandleEmptyNarrowAndDirtyInputs() {
        val metrics = PageGridMetrics(
            columns = 4, availableWidthDp = 280f, itemSizeDp = 64,
            cellWidthDp = 64f, cellHeightDp = 72f,
            itemGapDp = 8, rowGapDp = 10, iconRenderSizeDp = 44
        )
        assertTrue(computeGridCanvasHeightDp(Float.NaN, metrics, visualRows = 3, showGridGuides = true, autoRows = true) > 200f)
        assertEquals(0f, computeGridCanvasHeightDp(-10f, metrics, visualRows = 0, showGridGuides = false, autoRows = true), 0.001f)
        // Int.MIN_VALUE visualRows must not underflow (Int.MIN_VALUE - 1 == Int.MAX_VALUE).
        val minIntManualHeight = computeGridManualHeightDp(metrics, visualRows = Int.MIN_VALUE)
        assertTrue(minIntManualHeight.isFinite())
        assertEquals(72f, minIntManualHeight, 0.001f)
        assertTrue(isBareSingleCellGridIcon(ComponentItem(id = "a", type = ComponentType.APP_ICON), 1, 1))
        assertFalse(isBareSingleCellGridIcon(ComponentItem(id = "a", type = ComponentType.APP_ICON), 2, 1))

        val emptyLinear = computeLinearCanvasLayout(
            components = emptyList(), previewOrder = listOf("ghost"), selectedId = null, sizePreview = null,
            availableWidthPx = 0f, columns = 24, heightUnitDp = 0, gapPx = Float.NaN,
            density = 0f, fontScale = Float.NaN, compactExpansion = emptyMap()
        )
        assertTrue(emptyLinear.order.isEmpty())
        assertTrue(emptyLinear.anchorSpans.isEmpty())

        val c1 = ComponentItem(id = "c1", type = ComponentType.NOTE_CARD, w = 24, h = 6)
        val c2 = ComponentItem(id = "c2", type = ComponentType.APP_ICON, w = 8, h = 4)
        // Stale previewOrder with missing/extra IDs must fall back cleanly to actual components.
        val linear = computeLinearCanvasLayout(
            components = listOf(c1, c2), previewOrder = listOf("stale", "c2"),
            selectedId = "c1", sizePreview = 12 to 8, availableWidthPx = 12f, columns = 24,
            heightUnitDp = 0, gapPx = 10f, density = 2f, fontScale = 1f, compactExpansion = emptyMap()
        )
        assertEquals(listOf("c1", "c2"), linear.order)
        assertEquals(2, linear.anchorSpans.size)
        assertEquals(0, linear.anchorSpans[0].startPx)
        assertTrue(linear.anchorSpans[1].startPx > 0)

        val extent = computeLinearDragExtentPx(
            contentEndPx = linear.contentEndPx, movingId = "c1", dragY = Float.NaN,
            heightsPx = linear.heightsPx, fallbackStepY = 0f, gapPx = Float.NaN, toolsInsetPx = 40f
        )
        assertTrue(extent.isFinite() && extent >= linear.contentEndPx + 40f)
    }

    @Test
    fun viewportStoreCheckpointsGridFreeAndLinearAndClampsNegativeAndNonFiniteExtents() {
        val store = PageViewportStore()
        val page = store.page("grid-1")
        val initialAnchor = LinearViewportAnchor(cardId = "c2", offsetPx = 42, fallbackIndex = 1)
        assertTrue(page.recordGridScroll(340, page.restoreRevision))
        assertTrue(page.recordFreeScroll(-50, page.restoreRevision))
        assertEquals(0, page.freeScrollPx)
        assertTrue(page.recordFreeScroll(180, page.restoreRevision))
        assertTrue(page.recordLinearAnchor(initialAnchor, page.restoreRevision))
        assertEquals(340, page.gridScrollPx)
        assertEquals(340, initialGridViewport(page).value)
        assertEquals(180, initialFreeViewport(page).value)

        store.beginEditing()
        val revBeforeDiscard = page.restoreRevision
        val draftAnchor = LinearViewportAnchor(cardId = "c5", offsetPx = 128, fallbackIndex = 4)
        assertTrue(page.recordGridScroll(900, revBeforeDiscard))
        assertTrue(page.recordFreeScroll(720, revBeforeDiscard))
        assertTrue(page.recordEditingViewport(640, draftAnchor, revBeforeDiscard))
        assertEquals(900, page.gridScrollPx)
        assertEquals(720, page.freeScrollPx)
        assertEquals(draftAnchor, page.linearAnchor)

        // Discarding edit rolls back Free, Grid, and Linear anchors and rejects stale-revision writes.
        store.finishEditing(save = false)
        assertEquals(340, page.gridScrollPx)
        assertEquals(180, page.freeScrollPx)
        assertEquals(initialAnchor, page.linearAnchor)
        assertTrue(page.restoreRevision > revBeforeDiscard)
        assertFalse(page.recordGridScroll(1200, revBeforeDiscard))
        assertFalse(page.recordFreeScroll(1200, revBeforeDiscard))
        assertFalse(page.recordLinearAnchor(draftAnchor, revBeforeDiscard))
        assertFalse(page.recordEditingViewport(1200, draftAnchor, revBeforeDiscard))
        assertEquals(340, page.gridScrollPx)
        assertEquals(180, page.freeScrollPx)
        assertEquals(initialAnchor, page.linearAnchor)

        // Saving edit keeps all updated offsets/anchors without bumping restoreRevision.
        store.beginEditing()
        val revBeforeSave = page.restoreRevision
        val savedAnchor = LinearViewportAnchor(cardId = "c4", offsetPx = 16, fallbackIndex = 3)
        assertTrue(page.recordGridScroll(510, revBeforeSave))
        assertTrue(page.recordFreeScroll(410, revBeforeSave))
        assertTrue(page.recordLinearAnchor(savedAnchor, revBeforeSave))
        store.finishEditing(save = true)
        assertEquals(revBeforeSave, page.restoreRevision)
        assertEquals(510, page.gridScrollPx)
        assertEquals(410, page.freeScrollPx)
        assertEquals(savedAnchor, page.linearAnchor)

        // NaN/Infinity canvas extents fail closed without crashing.
        val extent = resolveFreeCanvasViewportExtentPx(
            baseCanvasHeightPx = Float.NaN, scrollValue = -20,
            viewportMaxHeightPx = Float.POSITIVE_INFINITY, isEditMode = false, overflowBottomClearancePx = Float.NaN
        )
        assertEquals(0f, extent, 0.001f)
        assertFalse(canFreeCanvasScrollVertically(0, 0, Float.NaN, 500f))
        assertNull(anchorFromLazyPosition(emptyList(), 0, 0))
    }

    @Test
    fun activeScrollablePageDiscardRestoresCheckpointAndNonScrollablePageExitsBounded() = runTest {
        val store = PageViewportStore()
        val memory = store.page("free-1")
        memory.recordFreeScroll(300, memory.restoreRevision)
        val visit = ViewportVisit().apply {
            active = true
            restoreRevision = memory.restoreRevision
        }
        assertFalse(shouldRestoreScrollableViewport(visit, pageActive = true, viewportRevision = memory.restoreRevision))

        store.beginEditing()
        memory.recordFreeScroll(900, memory.restoreRevision)
        store.finishEditing(save = false)

        // Even though the page remained active, restoreRevision changed so restore MUST run instead of overwriting checkpoint.
        assertTrue(shouldRestoreScrollableViewport(visit, pageActive = true, viewportRevision = memory.restoreRevision))
        var scrollValue = 900
        val restored = restoreSavedScrollOffset(
            readValue = { scrollValue },
            readMaxValue = { 1200 },
            isScrollInProgress = { false },
            scrollTo = { scrollValue = it },
            savedOffsetPx = memory.freeScrollPx
        )
        assertTrue(restored)
        assertEquals(300, scrollValue)

        // Discarding back to a top-of-page (0px) checkpoint must also scroll back to 0 instead of staying at 900.
        scrollValue = 900
        assertTrue(
            restoreSavedScrollOffset(
                readValue = { scrollValue },
                readMaxValue = { 1200 },
                isScrollInProgress = { false },
                scrollTo = { scrollValue = it },
                savedOffsetPx = 0
            )
        )
        assertEquals(0, scrollValue)

        // Permanently non-scrollable page (maxValue == 0) must exit cleanly after maxWaitMs instead of hanging forever.
        val nonScrollableMax = mutableIntStateOf(0)
        var nonScrollableValue = 0
        var restoreCompleted = false
        var restoreResult = true
        val job = launch {
            restoreResult = restoreSavedScrollOffset(
                readValue = { nonScrollableValue },
                readMaxValue = { nonScrollableMax.intValue },
                isScrollInProgress = { false },
                scrollTo = { nonScrollableValue = it },
                savedOffsetPx = 420,
                maxWaitMs = 250L
            )
            restoreCompleted = true
        }
        runCurrent()
        assertFalse(restoreCompleted)
        advanceTimeBy(251L)
        runCurrent()
        assertTrue(restoreCompleted)
        assertFalse(restoreResult)
        job.join()

        // If layout finishes measuring maxValue > 0 before timeout, restore succeeds immediately.
        val lateMeasuredMax = mutableIntStateOf(0)
        var lateValue = 0
        var lateResult = false
        val lateJob = launch {
            lateResult = restoreSavedScrollOffset(
                readValue = { lateValue },
                readMaxValue = { lateMeasuredMax.intValue },
                isScrollInProgress = { false },
                scrollTo = { lateValue = it },
                savedOffsetPx = 420,
                maxWaitMs = 250L
            )
        }
        runCurrent()
        launch {
            delay(50L)
            lateMeasuredMax.intValue = 600
            Snapshot.sendApplyNotifications()
        }
        advanceTimeBy(60L)
        runCurrent()
        lateJob.join()
        assertTrue(lateResult)
        assertEquals(420, lateValue)
    }

    @Test
    fun residentPagerIdleRecoverySnapsFractionalPositionsAfterCancelledAnimation() = runTest {
        val state = ResidentLoopPagerState(initialRealPage = 0, pageCount = 3)
        // Simulate animation cancelled mid-flight at fractional offset after finally cleared isAnimatingOrDragging.
        state.positionState.floatValue = 0.45f
        state.isAnimatingOrDragging = false
        state.dragActive = false

        assertEquals(
            ResidentPagerIdleAction.ANIMATE_TO_NEAREST,
            resolveResidentPagerIdleRecovery(
                isScrollInProgress = false,
                position = state.position,
                settledRealPage = state.settledRealPage,
                pageCount = state.pageCount,
                hasPendingFlags = false
            )
        )
        state.recoverIfUnsettled(animMs = 0)
        assertEquals(0f, state.position, 0.001f)
        assertEquals(0, state.settledRealPage)

        // Past halfway (1.7f) snaps forward to page 2.
        state.positionState.floatValue = 1.7f
        state.recoverIfUnsettled(animMs = 0)
        assertEquals(2f, state.position, 0.001f)
        assertEquals(2, state.settledRealPage)

        // Negative wrap-around fractional (-0.6f on 3-page pager) snaps cleanly to real page 2.
        state.positionState.floatValue = -0.6f
        state.recoverIfUnsettled(animMs = 0)
        assertEquals(2f, state.position, 0.001f)
        assertEquals(2, state.settledRealPage)

        // Unwrapped integer position (3.0f on 3-page pager) normalizes to 0f.
        state.positionState.floatValue = 3f
        assertEquals(
            ResidentPagerIdleAction.NORMALIZE_SETTLED,
            resolveResidentPagerIdleRecovery(
                isScrollInProgress = false,
                position = 3f,
                settledRealPage = 2,
                pageCount = 3,
                hasPendingFlags = false
            )
        )
        state.recoverIfUnsettled(animMs = 0)
        assertEquals(0f, state.position, 0.001f)
        assertEquals(0, state.settledRealPage)
    }

    @Test
    fun freeLayoutActiveInteractingIdIsOnlyReleasedByOwningCard() {
        var activeId: String? = null
        activeId = resolveNextActiveInteractingId(activeId, itemId = "card-a", interacting = true)
        assertEquals("card-a", activeId)

        // Non-dragging sibling card emitting interacting=false must NOT unlock parent verticalScroll.
        activeId = resolveNextActiveInteractingId(activeId, itemId = "card-b", interacting = false)
        assertEquals("card-a", activeId)

        // Owning card releasing interaction clears activeId cleanly.
        activeId = resolveNextActiveInteractingId(activeId, itemId = "card-a", interacting = false)
        assertNull(activeId)
    }
}
