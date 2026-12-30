package com.example.globalminusone.ui.panel.layout

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import com.example.globalminusone.ui.panel.LocalPageViewportActive
import com.example.globalminusone.ui.panel.gesture.isMeasuredScrollable
import com.example.globalminusone.ui.panel.gesture.stableContentExtent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal const val DEFAULT_VIEWPORT_RESTORE_WAIT_MS = 250L

/** Screen position belongs to the real page, not one of the pager's equivalent virtual copies. */
internal class PageViewportMemory(initialRevision: Long = 0L) {
    var freeScrollPx: Int = 0
    var gridScrollPx: Int = 0
    var editScrollPx: Int = 0
    var linearAnchor: LinearViewportAnchor? = null
    private var restoreRevisionState by mutableLongStateOf(initialRevision)
    val restoreRevision: Long get() = restoreRevisionState

    fun recordFreeScroll(scrollPx: Int, expectedRevision: Long): Boolean {
        if (restoreRevision != expectedRevision) return false
        freeScrollPx = scrollPx.coerceAtLeast(0)
        return true
    }

    fun recordGridScroll(scrollPx: Int, expectedRevision: Long): Boolean {
        if (restoreRevision != expectedRevision) return false
        gridScrollPx = scrollPx.coerceAtLeast(0)
        return true
    }

    fun recordLinearAnchor(anchor: LinearViewportAnchor, expectedRevision: Long): Boolean {
        if (restoreRevision != expectedRevision) return false
        linearAnchor = anchor
        return true
    }

    fun recordEditingViewport(scrollPx: Int, anchor: LinearViewportAnchor?, expectedRevision: Long): Boolean {
        if (restoreRevision != expectedRevision) return false
        editScrollPx = scrollPx.coerceAtLeast(0)
        if (anchor != null) linearAnchor = anchor
        return true
    }

    internal fun checkpoint() = PageViewportCheckpoint(freeScrollPx, gridScrollPx, editScrollPx, linearAnchor)

    internal fun restore(checkpoint: PageViewportCheckpoint) {
        freeScrollPx = checkpoint.freeScrollPx.coerceAtLeast(0)
        gridScrollPx = checkpoint.gridScrollPx.coerceAtLeast(0)
        editScrollPx = checkpoint.editScrollPx.coerceAtLeast(0)
        linearAnchor = checkpoint.linearAnchor
        restoreRevisionState++ // invalidate collectors from the discarded editing canvas.
    }

    internal fun reset(nextRevision: Long = restoreRevisionState + 1L) {
        freeScrollPx = 0
        gridScrollPx = 0
        editScrollPx = 0
        linearAnchor = null
        restoreRevisionState = maxOf(restoreRevisionState + 1L, nextRevision)
    }
}

internal data class PageViewportCheckpoint(
    val freeScrollPx: Int,
    val gridScrollPx: Int = 0,
    val editScrollPx: Int,
    val linearAnchor: LinearViewportAnchor?
)

internal class PageViewportStore {
    private val pages = mutableMapOf<String, PageViewportMemory>()
    private var editingCheckpoint: MutableMap<String, PageViewportCheckpoint>? = null
    private var storeRevision: Long = 0L
    private var appliedRestoreGeneration: Long = 0L

    fun page(id: String): PageViewportMemory = pages.getOrPut(id) {
        PageViewportMemory(initialRevision = storeRevision).also {
            editingCheckpoint?.putIfAbsent(id, it.checkpoint())
        }
    }

    fun retain(ids: Set<String>) {
        // Keep editingCheckpoint intact during an active edit session so discarding a page deletion
        // restores that page's pre-edit scroll position (see DiscardViewportRegressionTest).
        pages.keys.retainAll(ids)
    }

    /** Clears all cached scroll offsets, invalidates old memory revisions, and clears checkpoints. */
    fun clear() {
        editingCheckpoint = null
        val maxPageRevision = pages.values.maxOfOrNull { it.restoreRevision } ?: storeRevision
        storeRevision = maxOf(storeRevision, maxPageRevision) + 1L
        pages.values.forEach { it.reset(storeRevision) }
        pages.clear()
    }

    /** Synchronously resets viewports before child pages compose on a newer restore generation. */
    fun syncRestoreGeneration(generation: Long): Boolean {
        if (generation <= appliedRestoreGeneration) return false
        appliedRestoreGeneration = generation
        clear()
        return true
    }

    /** Capture before editing children can publish anchors for their draft list. Repeated entry is harmless. */
    fun beginEditing() {
        if (editingCheckpoint == null) editingCheckpoint = pages.mapValues { it.value.checkpoint() }.toMutableMap()
    }

    /** A save keeps the final viewport. Only an explicit discard rolls back page-local screen positions. */
    fun finishEditing(save: Boolean) {
        val checkpoint = editingCheckpoint ?: return
        editingCheckpoint = null
        if (!save) checkpoint.forEach { (id, position) -> page(id).restore(position) }
    }
}

internal class ViewportVisit {
    var active = false
    var editing = false
    var layoutAtRequest: Any? = null
    var restoreRevision: Long = -1
    var observedScrollState: Any? = null
}

internal fun initialLinearViewport(memory: PageViewportMemory, ids: List<String>): LazyListState {
    val position = memory.linearAnchor?.let { lazyPositionForAnchor(it, ids) } ?: (0 to 0)
    return LazyListState(position.first, position.second)
}

internal fun initialFreeViewport(memory: PageViewportMemory) = ScrollState(memory.freeScrollPx.coerceAtLeast(0))

internal fun initialGridViewport(memory: PageViewportMemory) = ScrollState(memory.gridScrollPx.coerceAtLeast(0))

internal fun resolveFreeCanvasViewportExtentPx(
    baseCanvasHeightPx: Float,
    scrollValue: Int,
    viewportMaxHeightPx: Float,
    isEditMode: Boolean,
    overflowBottomClearancePx: Float
): Float {
    val cleanBase = baseCanvasHeightPx.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val cleanViewport = viewportMaxHeightPx.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val cleanClearance = overflowBottomClearancePx.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val effectiveContent = if (!isEditMode && cleanBase > cleanViewport + 1f) {
        cleanBase + cleanClearance
    } else {
        cleanBase
    }
    return stableContentExtent(effectiveContent, scrollValue, cleanViewport)
}

internal fun canFreeCanvasScrollVertically(
    scrollMaxValue: Int,
    scrollValue: Int,
    canvasHeightPx: Float,
    viewportMaxHeightPx: Float
): Boolean {
    val cleanCanvas = canvasHeightPx.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val cleanViewport = viewportMaxHeightPx.takeIf { it.isFinite() && it >= 0f } ?: 0f
    return isMeasuredScrollable(scrollMaxValue) || scrollValue > 0 || cleanCanvas > cleanViewport + 1f
}

internal val LocalPageViewport = staticCompositionLocalOf<PageViewportMemory?> { null }

/**
 * Isolated leaf observer so `LocalPageViewportActive` transitions during page
 * swipes never recompose the parent layout tree or its cards.
 */
@Composable
internal fun FreePageViewportObserver(
    pageId: String,
    viewportMemory: PageViewportMemory,
    viewportRevision: Long,
    scrollState: ScrollState
) {
    ScrollablePageViewportObserver(
        pageId = pageId,
        viewportRevision = viewportRevision,
        scrollState = scrollState,
        readSavedOffset = { viewportMemory.freeScrollPx },
        recordOffset = { offset -> viewportMemory.recordFreeScroll(offset, viewportRevision) }
    )
}

@Composable
internal fun GridPageViewportObserver(
    pageId: String,
    viewportMemory: PageViewportMemory,
    viewportRevision: Long,
    scrollState: ScrollState
) {
    ScrollablePageViewportObserver(
        pageId = pageId,
        viewportRevision = viewportRevision,
        scrollState = scrollState,
        readSavedOffset = { viewportMemory.gridScrollPx },
        recordOffset = { offset -> viewportMemory.recordGridScroll(offset, viewportRevision) }
    )
}

internal fun isExplicitViewportRevisionReset(
    visit: ViewportVisit,
    viewportRevision: Long
): Boolean = visit.restoreRevision >= 0L && visit.restoreRevision != viewportRevision

/**
 * Only restore a mounted scrollable page on initial attach (`visit.restoreRevision == -1`),
 * explicit revision reset (edit discard or configuration restore), or `ScrollState` swap.
 * Routine `pageActive` transitions (`true -> false -> true`) on a resident page keep the
 * live `ScrollState` untouched as the single source of truth.
 */
internal fun shouldRestoreScrollableViewport(
    visit: ViewportVisit,
    pageActive: Boolean,
    viewportRevision: Long,
    scrollState: Any? = visit.observedScrollState
): Boolean = pageActive && (
    visit.restoreRevision != viewportRevision ||
        visit.observedScrollState !== scrollState
    )

internal fun shouldRestoreLinearViewport(
    visit: ViewportVisit,
    active: Boolean,
    restoreRevision: Long
): Boolean = active && (visit.editing || visit.restoreRevision != restoreRevision)

internal fun shouldRecordScrollableViewportOffset(
    restoreCompleted: Boolean,
    currentOffsetPx: Int,
    maxValuePx: Int,
    savedOffsetPx: Int
): Boolean {
    if (restoreCompleted) return true
    if (savedOffsetPx <= 0) return true
    // Before initial restore finishes, never clobber a saved non-zero offset with 0
    // (including touch/drag-start frames or unmeasured Int.MAX_VALUE sentinel frames).
    return isMeasuredScrollable(maxValuePx) && currentOffsetPx > 0
}

internal fun shouldRequestLinearViewportRestore(
    needsRestore: Boolean,
    isScrollInProgress: Boolean
): Boolean = needsRestore && !isScrollInProgress

internal fun resolveLinearRestoreTarget(
    anchor: LinearViewportAnchor?,
    componentIds: List<String>,
    currentFirstIndex: Int,
    currentFirstOffset: Int,
    allowZeroReset: Boolean = true,
    allowOverwriteLivePosition: Boolean = allowZeroReset
): Pair<Int, Int>? {
    if (anchor != null) {
        if (!allowOverwriteLivePosition && (currentFirstIndex != 0 || currentFirstOffset != 0)) {
            return null
        }
        return lazyPositionForAnchor(anchor, componentIds)
    }
    if (!allowZeroReset) return null
    return if (currentFirstIndex != 0 || currentFirstOffset != 0) 0 to 0 else null
}

internal fun shouldCommitLinearRestoreRevision(componentCount: Int, hasAnchor: Boolean): Boolean =
    componentCount > 0 || !hasAnchor

private suspend fun tryCompletePendingScrollableRestore(
    scrollState: ScrollState,
    maxVal: Int,
    scrolling: Boolean,
    allowZeroReset: Boolean,
    savedOffsetPx: Int,
    markRestoreCompleted: () -> Unit
): Boolean {
    if (!allowZeroReset && scrolling) {
        // User started interacting before late layout finished; user's live position wins.
        markRestoreCompleted()
        return false
    }
    val canRetryNow = !scrolling && (isMeasuredScrollable(maxVal) || (allowZeroReset && savedOffsetPx <= 0))
    if (!canRetryNow) return false
    val restored = restoreSavedScrollOffset(
        scrollState = scrollState,
        savedOffsetPx = savedOffsetPx,
        maxWaitMs = 0L,
        allowZeroReset = allowZeroReset
    )
    if (restored) markRestoreCompleted()
    return restored
}

private suspend fun observeScrollableViewportOffsets(
    visit: ViewportVisit,
    viewportRevision: Long,
    scrollState: ScrollState,
    readRestoreCompleted: () -> Boolean,
    markRestoreCompleted: () -> Unit,
    readAllowZeroReset: () -> Boolean,
    readSavedOffset: () -> Int,
    recordOffset: (Int) -> Unit
) {
    snapshotFlow {
        Triple(scrollState.value, scrollState.maxValue, scrollState.isScrollInProgress)
    }.collect { (offset, maxVal, scrolling) ->
        if (visit.restoreRevision != viewportRevision || visit.observedScrollState !== scrollState) {
            return@collect
        }
        val savedOffset = readSavedOffset()
        if (!readRestoreCompleted()) {
            val appliedRestore = tryCompletePendingScrollableRestore(
                scrollState = scrollState,
                maxVal = maxVal,
                scrolling = scrolling,
                allowZeroReset = readAllowZeroReset(),
                savedOffsetPx = savedOffset,
                markRestoreCompleted = markRestoreCompleted
            )
            if (appliedRestore) return@collect
        }
        val completed = readRestoreCompleted()
        if (shouldRecordScrollableViewportOffset(completed, offset, maxVal, savedOffset)) {
            if (!completed) markRestoreCompleted()
            recordOffset(offset)
        }
    }
}

@Composable
private fun ScrollablePageViewportObserver(
    pageId: String,
    viewportRevision: Long,
    scrollState: ScrollState,
    readSavedOffset: () -> Int,
    recordOffset: (Int) -> Unit
) {
    val pageActive = LocalPageViewportActive.current
    val visit = remember(pageId) { ViewportVisit() }
    val latestReadSavedOffset by rememberUpdatedState(readSavedOffset)
    val latestRecordOffset by rememberUpdatedState(recordOffset)
    var restoreCompleted by remember(pageId, viewportRevision, scrollState) { mutableStateOf(false) }
    var allowZeroReset by remember(pageId, viewportRevision, scrollState) { mutableStateOf(false) }

    LaunchedEffect(pageId, pageActive, viewportRevision, scrollState) {
        visit.active = pageActive
        if (!pageActive) return@LaunchedEffect
        if (shouldRestoreScrollableViewport(visit, pageActive, viewportRevision, scrollState)) {
            val explicitReset = isExplicitViewportRevisionReset(visit, viewportRevision)
            allowZeroReset = explicitReset
            val completed = restoreSavedScrollOffset(
                scrollState = scrollState,
                savedOffsetPx = latestReadSavedOffset(),
                allowZeroReset = explicitReset
            )
            restoreCompleted = completed
            visit.restoreRevision = viewportRevision
            visit.observedScrollState = scrollState
            if (completed && !explicitReset && scrollState.value > 0) {
                latestRecordOffset(scrollState.value)
            }
        }
    }

    LaunchedEffect(pageId, viewportRevision, scrollState) {
        observeScrollableViewportOffsets(
            visit = visit,
            viewportRevision = viewportRevision,
            scrollState = scrollState,
            readRestoreCompleted = { restoreCompleted },
            markRestoreCompleted = { restoreCompleted = true },
            readAllowZeroReset = { allowZeroReset },
            readSavedOffset = { latestReadSavedOffset() },
            recordOffset = { latestRecordOffset(it) }
        )
    }
}

internal suspend fun restoreSavedScrollOffset(
    scrollState: ScrollState,
    savedOffsetPx: Int,
    maxWaitMs: Long = DEFAULT_VIEWPORT_RESTORE_WAIT_MS,
    allowZeroReset: Boolean = true
): Boolean = restoreSavedScrollOffset(
    readValue = { scrollState.value },
    readMaxValue = { scrollState.maxValue },
    isScrollInProgress = { scrollState.isScrollInProgress },
    scrollTo = { scrollState.scrollTo(it) },
    savedOffsetPx = savedOffsetPx,
    maxWaitMs = maxWaitMs,
    allowZeroReset = allowZeroReset
)

private suspend fun restoreZeroScrollOffset(
    readValue: () -> Int,
    isScrollInProgress: () -> Boolean,
    scrollTo: suspend (Int) -> Unit,
    allowZeroReset: Boolean
): Boolean {
    if (!allowZeroReset || readValue() == 0) return true
    if (isScrollInProgress()) return false
    scrollTo(0)
    return true
}

private suspend fun awaitScrollableMeasurementOrInteraction(
    readMaxValue: () -> Int,
    isScrollInProgress: () -> Boolean,
    maxWaitMs: Long
) {
    val waitMs = maxWaitMs.coerceAtLeast(0L)
    if (isMeasuredScrollable(readMaxValue()) || waitMs <= 0L) return
    withTimeoutOrNull(waitMs) {
        snapshotFlow { readMaxValue() to isScrollInProgress() }
            .first { (max, dragging) -> isMeasuredScrollable(max) || dragging }
    }
}

private fun userOwnsLiveScroll(
    allowZeroReset: Boolean,
    readValue: () -> Int,
    isScrollInProgress: () -> Boolean
): Boolean = !allowZeroReset && (isScrollInProgress() || readValue() > 0)

internal suspend fun restoreSavedScrollOffset(
    readValue: () -> Int,
    readMaxValue: () -> Int,
    isScrollInProgress: () -> Boolean,
    scrollTo: suspend (Int) -> Unit,
    savedOffsetPx: Int,
    maxWaitMs: Long = DEFAULT_VIEWPORT_RESTORE_WAIT_MS,
    allowZeroReset: Boolean = true
): Boolean {
    val target = savedOffsetPx.coerceAtLeast(0)
    if (target == 0) {
        return restoreZeroScrollOffset(readValue, isScrollInProgress, scrollTo, allowZeroReset)
    }
    if (userOwnsLiveScroll(allowZeroReset, readValue, isScrollInProgress)) return true
    awaitScrollableMeasurementOrInteraction(readMaxValue, isScrollInProgress, maxWaitMs)
    if (userOwnsLiveScroll(allowZeroReset, readValue, isScrollInProgress)) return true
    val maxScroll = readMaxValue()
    if (!isMeasuredScrollable(maxScroll) || isScrollInProgress()) return false
    val clamped = target.coerceAtMost(maxScroll)
    if (readValue() != clamped) scrollTo(clamped)
    return true
}

private fun applyLinearRestorePosition(
    list: LazyListState,
    visit: ViewportVisit,
    target: Pair<Int, Int>?
) {
    val (index, offset) = target ?: return
    visit.layoutAtRequest = list.layoutInfo
    list.requestScrollToItem(index, offset)
}

private fun commitLinearVisitRestore(
    visit: ViewportVisit,
    componentCount: Int,
    hasAnchor: Boolean,
    restoreRevision: Long
) {
    visit.editing = false
    if (shouldCommitLinearRestoreRevision(componentCount, hasAnchor)) {
        visit.restoreRevision = restoreRevision
    }
}

private suspend fun awaitDeferredLinearRestore(
    list: LazyListState,
    visit: ViewportVisit,
    viewport: PageViewportMemory,
    restoreRevision: Long,
    readComponentIds: () -> List<String>
) {
    snapshotFlow { list.isScrollInProgress }.first { !it }
    val componentIds = readComponentIds()
    val deferredExplicit = isExplicitViewportRevisionReset(visit, restoreRevision)
    val target = resolveLinearRestoreTarget(
        anchor = viewport.linearAnchor,
        componentIds = componentIds,
        currentFirstIndex = list.firstVisibleItemIndex,
        currentFirstOffset = list.firstVisibleItemScrollOffset,
        allowZeroReset = deferredExplicit,
        allowOverwriteLivePosition = deferredExplicit || visit.editing
    )
    applyLinearRestorePosition(list, visit, target)
    commitLinearVisitRestore(visit, componentIds.size, viewport.linearAnchor != null, restoreRevision)
}

private suspend fun observeLinearViewportAnchors(
    list: LazyListState,
    visit: ViewportVisit,
    viewport: PageViewportMemory,
    restoreRevision: Long,
    readComponentIds: () -> List<String>
) {
    snapshotFlow { list.layoutInfo }.collect { info ->
        val readyToRecord = !visit.editing &&
            visit.restoreRevision == restoreRevision &&
            info !== visit.layoutAtRequest &&
            info.visibleItemsInfo.isNotEmpty()
        if (!readyToRecord) return@collect
        anchorFromLazyPosition(
            readComponentIds(),
            list.firstVisibleItemIndex,
            list.firstVisibleItemScrollOffset
        )?.let { viewport.recordLinearAnchor(it, restoreRevision) }
    }
}

@Composable
internal fun LinearPageViewportObserver(
    pageId: String,
    componentIds: List<String>,
    viewport: PageViewportMemory,
    list: LazyListState,
    visit: ViewportVisit
) {
    val active = LocalPageViewportActive.current
    val restoreRevision = viewport.restoreRevision
    val latestComponentIds by rememberUpdatedState(componentIds)
    val needsRestore = shouldRestoreLinearViewport(visit, active, restoreRevision)
    val explicitReset = isExplicitViewportRevisionReset(visit, restoreRevision)
    val mustPreserveRestore = explicitReset || visit.editing
    var pendingDeferredRestore by remember(pageId, restoreRevision) { mutableStateOf(false) }
    val restorePosition = if (needsRestore) {
        resolveLinearRestoreTarget(
            anchor = viewport.linearAnchor,
            componentIds = componentIds,
            currentFirstIndex = list.firstVisibleItemIndex,
            currentFirstOffset = list.firstVisibleItemScrollOffset,
            allowZeroReset = explicitReset,
            allowOverwriteLivePosition = mustPreserveRestore
        )
    } else null
    SideEffect {
        val applyNow = shouldRequestLinearViewportRestore(needsRestore, list.isScrollInProgress)
        if (applyNow) {
            // A remeasure request applies the saved position before painting; never yank an active scroll.
            applyLinearRestorePosition(list, visit, restorePosition)
            pendingDeferredRestore = false
        } else if (needsRestore && mustPreserveRestore) {
            pendingDeferredRestore = true
        }
        visit.active = active
        if (!needsRestore || applyNow || !mustPreserveRestore) {
            commitLinearVisitRestore(visit, componentIds.size, viewport.linearAnchor != null, restoreRevision)
        }
    }
    LaunchedEffect(pageId, active, restoreRevision, pendingDeferredRestore) {
        if (!active || !pendingDeferredRestore) return@LaunchedEffect
        awaitDeferredLinearRestore(list, visit, viewport, restoreRevision) { latestComponentIds }
        pendingDeferredRestore = false
    }
    LaunchedEffect(pageId, restoreRevision) {
        observeLinearViewportAnchors(list, visit, viewport, restoreRevision) { latestComponentIds }
    }
}
