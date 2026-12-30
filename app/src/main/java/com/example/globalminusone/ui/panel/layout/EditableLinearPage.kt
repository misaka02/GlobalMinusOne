package com.example.globalminusone.ui.panel.layout

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.globalminusone.data.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.state.PanelPageLayoutState
import com.example.globalminusone.data.state.LinearReorderOutcome
import com.example.globalminusone.data.state.LinearReorderSession
import com.example.globalminusone.data.MAX_CARD_SPACING_DP
import com.example.globalminusone.data.MIN_CARD_SPACING_DP
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.ui.panel.shell.LocalEditStudioInsets
import com.example.globalminusone.data.policy.componentDisplayHeightDp
import com.example.globalminusone.data.policy.resolveLinearDragOrder
import com.example.globalminusone.data.resolvedCardReorderMs
import com.example.globalminusone.ui.panel.editor.CardResizeGripMark
import com.example.globalminusone.ui.panel.editor.ContainerDragHint
import com.example.globalminusone.ui.panel.editor.LocalCardDragTrashState
import com.example.globalminusone.ui.panel.gesture.LocalPanelGestureOwnership
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.gesture.LocalPanelScrollTarget
import com.example.globalminusone.ui.panel.editor.cardEditDragTarget
import com.example.globalminusone.ui.panel.gesture.commitCardGeometry
import com.example.globalminusone.ui.panel.container.compactCurtainFractions
import com.example.globalminusone.ui.panel.editor.detectStationaryDragGestures
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.editor.rememberEditDragViewport
import com.example.globalminusone.ui.panel.editor.resolveCardResizeHandleSpec
import com.example.globalminusone.ui.panel.gesture.rememberPanelFlingBehavior
import com.example.globalminusone.ui.panel.gesture.rememberPanelScrollTarget
import com.example.globalminusone.ui.panel.gesture.resizedCardSize
import com.example.globalminusone.ui.panel.LocalPageViewportActive

/** Editing mounts every card once. A drag cannot disappear when a lazy row leaves the viewport. */
@Composable
internal fun EditableLinearPage(page: PageConfig, layoutState: PanelPageLayoutState,
    repository: MinusOneRepository, viewportAnchor: LinearViewportAnchor?,
    onViewportAnchorChanged: (LinearViewportAnchor) -> Unit, content: @Composable (ComponentItem) -> Unit) {
    val palette = LocalPanelPalette.current
    val context = LocalContext.current
    val dragTrash = LocalCardDragTrashState.current
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val ownership = LocalPanelGestureOwnership.current
    val expansion = compactCurtainFractions(page.components)
    val memory = LocalPageViewport.current ?: remember(page.id) { PageViewportMemory() }
    val recordingRevision = memory.restoreRevision
    val pageActive = LocalPageViewportActive.current
    val scroll = remember(page.id) { androidx.compose.foundation.ScrollState(memory.editScrollPx) }
    val scrollTarget = rememberPanelScrollTarget(scroll)
    val initialRevision = remember(page.id) { recordingRevision }
    val entryAnchor = remember(page.id, recordingRevision) { viewportAnchor }
    var viewportHeightPx by remember(page.id) { mutableIntStateOf(0) }
    var restoredAnchor by remember(page.id, recordingRevision) { mutableStateOf(false) }
    val viewport = rememberEditDragViewport(scrollBy = { scroll.scrollBy(it) })
    var moving by remember(page.id) { mutableStateOf<String?>(null) }
    var previewOrder by remember(page.id) { mutableStateOf<List<String>?>(null) }
    var reorderSession by remember(page.id) { mutableStateOf<LinearReorderSession?>(null) }
    var origin by remember { mutableFloatStateOf(0f) }
    var pointerOrigin by remember { mutableFloatStateOf(0f) }
    var scrollOrigin by remember { mutableFloatStateOf(0f) }
    val selected = page.components.firstOrNull { it.id == layoutState.selectedComponentId }
    var sizePreview by remember(selected?.id) { mutableStateOf<Pair<Int, Int>?>(null) }
    fun saveSize(w: Int, h: Int, heightChanged: Boolean) {
        val item = selected
        if (item != null) {
            val targetIdx = repository.state.value.pages.indexOfFirst { it.id == page.id }
            val updated = targetIdx >= 0 && repository.updateComponent(targetIdx, item.id) {
                commitCardGeometry(it, it.x, it.y, w, h, resizeWidth = true, resizeHeight = heightChanged)
            }
            if (!updated) {
                android.widget.Toast.makeText(
                    context, "保存卡片尺寸失败，页面已变动或布局已锁定", android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
        sizePreview = null
    }
    val columns = layoutState.gridColumns.coerceIn(8, 64)
    val componentIdSet = remember(page.components) { page.components.mapTo(HashSet()) { it.id } }
    DisposableEffect(page.id) { onDispose { viewport.end(); dragTrash?.cancelDrag() } }
    LaunchedEffect(pageActive, layoutState.layoutLocked, componentIdSet, moving) {
        val dragRemoved = moving != null && moving !in componentIdSet
        if (!pageActive || layoutState.layoutLocked || dragRemoved) {
            moving = null; previewOrder = null; reorderSession = null; viewport.end(); dragTrash?.cancelDrag()
        }
    }
    val dockBottomClearance = LocalEditStudioInsets.current.bottomDp
    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val padding = with(density) { 12.dp.toPx() }
            val gap = with(density) {
                layoutState.cardSpacingDp.coerceIn(
                    com.example.globalminusone.data.MIN_CARD_SPACING_DP,
                    com.example.globalminusone.data.MAX_CARD_SPACING_DP
                ).dp.toPx()
            }
            val inset = gap.coerceAtLeast(0f)
            val availableWidth = (constraints.maxWidth - padding * 2).coerceAtLeast(1f)
            val (sx, sy) = safeGridStepPx(availableWidth, columns, layoutState.heightUnitDp, density.density)
            val canvasLayout = remember(
                page.components, previewOrder, selected?.id, sizePreview, availableWidth, columns,
                layoutState.heightUnitDp, gap, density.density, density.fontScale, expansion
            ) {
                computeLinearCanvasLayout(
                    components = page.components,
                    previewOrder = previewOrder,
                    selectedId = selected?.id,
                    sizePreview = sizePreview,
                    availableWidthPx = availableWidth,
                    columns = columns,
                    heightUnitDp = layoutState.heightUnitDp,
                    gapPx = gap,
                    density = density.density,
                    fontScale = density.fontScale,
                    compactExpansion = expansion
                )
            }
            val order = canvasLayout.order
            val heights = canvasLayout.heightsPx
            val starts = canvasLayout.startsPx
            val anchorSpans = canvasLayout.anchorSpans
            val latestAnchorSpans by rememberUpdatedState(anchorSpans)
            val latestOnViewportAnchorChanged by rememberUpdatedState(onViewportAnchorChanged)
            LaunchedEffect(page.id, recordingRevision, entryAnchor) {
                if (!restoredAnchor) {
                    val explicitReset = recordingRevision != initialRevision
                    val target = entryAnchor?.let { linearScrollForAnchor(it, latestAnchorSpans) }
                        ?: if (explicitReset) memory.editScrollPx else 0
                    if (explicitReset || target > 0) {
                        val applied = restoreSavedScrollOffset(scroll, target, allowZeroReset = explicitReset)
                        if (explicitReset && !applied) {
                            snapshotFlow { scroll.isScrollInProgress }.first { !it }
                            restoreSavedScrollOffset(scroll, target, allowZeroReset = true)
                        }
                    }
                    restoredAnchor = true
                }
            }
            LaunchedEffect(page.id, pageActive, recordingRevision, restoredAnchor) {
                if (!pageActive || !restoredAnchor) return@LaunchedEffect
                snapshotFlow { scroll.value }.collect { scrollPx ->
                    val anchor = anchorAtLinearScroll(latestAnchorSpans, scrollPx)
                    if (memory.recordEditingViewport(scrollPx, anchor, recordingRevision)) {
                        anchor?.let(latestOnViewportAnchorChanged)
                    }
                }
            }
            val latestStarts by rememberUpdatedState(starts)
            val latestHeights by rememberUpdatedState(heights)
            val latestOrder by rememberUpdatedState(order)
            LaunchedEffect(moving) {
                val id = moving ?: return@LaunchedEffect
                snapshotFlow { viewport.pointer to viewport.consumedScroll }.collect { (point, consumed) ->
                    point ?: return@collect
                    if (dragTrash?.isHoveringTrash == true) return@collect
                    val currentTopY = (origin + (point.y - pointerOrigin) + consumed - scrollOrigin).coerceAtLeast(0f)
                    val draggedCenterY = currentTopY + (latestHeights[id] ?: sy) * 0.5f
                    val nextOrder = resolveLinearDragOrder(latestOrder, id, draggedCenterY, latestStarts, latestHeights)
                    if (nextOrder != latestOrder) {
                        previewOrder = nextOrder
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                }
            }
            val dragY = origin + ((viewport.pointer?.y ?: pointerOrigin) - pointerOrigin) + viewport.consumedScroll - scrollOrigin
            val toolsInset = with(density) { (dockBottomClearance + 28.dp).toPx() }
            val baseExtent = computeLinearDragExtentPx(
                contentEndPx = canvasLayout.contentEndPx,
                movingId = moving,
                dragY = dragY,
                heightsPx = heights,
                fallbackStepY = sy,
                gapPx = gap,
                toolsInsetPx = toolsInset
            )
            val viewportMaxHeightPx = constraints.maxHeight.toFloat()
            val extent = maxOf(baseExtent, viewportMaxHeightPx)
            val latestLayoutLocked by rememberUpdatedState(layoutState.layoutLocked)
            Box(Modifier.fillMaxSize().onGloballyPositioned {
                viewport.bounds = it.boundsInRoot()
                viewportHeightPx = it.size.height
            }
                .verticalScroll(scroll, enabled = true, flingBehavior = rememberPanelFlingBehavior())) {
                Box(Modifier.fillMaxWidth().height(with(density) { extent.toDp() })) {
                    page.components.forEach { item -> key(item.id) {
                        val latestItem by rememberUpdatedState(item)
                        var dragTargetCoordinates by remember(item.id) { mutableStateOf<LayoutCoordinates?>(null) }
                        val dragging = moving == item.id
                        val slotStartY = starts[item.id] ?: inset
                        val targetY = if (dragging) dragY.coerceAtLeast(0f) else slotStartY
                        val animMs = layoutState.cardReorderMs
                        val reorderStyle = layoutState.cardReorderStyle
                        val slotOffset = Offset(padding, slotStartY)
                        val motionController = rememberCardSlotMotionController(
                            key = item.id,
                            initialOffsetPx = slotOffset,
                            targetOffsetPx = slotOffset,
                            isDragging = dragging,
                            isResizing = false,
                            animateMoves = true,
                            animMs = animMs,
                            style = reorderStyle
                        )
                        val w = (if (selected?.id == item.id) sizePreview?.first ?: item.w else item.w).coerceIn(1, columns)
                        val h = heights[item.id] ?: sy
                        if (dragging) Box(Modifier.offset { IntOffset(padding.roundToInt(), slotStartY.roundToInt()) }
                            .size(with(density) { (w * sx).toDp() }, with(density) { h.toDp() })
                            .border(1.dp, palette.accent.copy(alpha = .6f), RoundedCornerShape(10.dp)))
                        Box(Modifier.offset {
                                val drawnY = if (dragging) targetY else motionController.currentOffsetPx.y
                                IntOffset(padding.roundToInt(), drawnY.roundToInt())
                            }
                            .size(with(density) { (w * sx).toDp() }, with(density) { h.toDp() })
                            .zIndex(if (dragging) 2f else 0f)
                            .cardPickupVisuals(motionController, rotationDeg = 0f, isDragging = dragging, maxLiftScale = 0.025f, maxShadowDp = 10f)
                            .then(if (layoutState.selectedComponentId == item.id) Modifier.border(2.dp, palette.accent, RoundedCornerShape(10.dp)) else Modifier)) {
                            CompositionLocalProvider(LocalPanelScrollTarget provides scrollTarget) { content(item) }
                            Box(cardEditDragTarget(item)
                                .onGloballyPositioned { dragTargetCoordinates = it }
                                .pointerInput(page.id, item.id) {
                                    detectStationaryDragGestures(ownership, onTap = { repository.selectComponent(latestItem.id) }, onDragStart = start@{ point ->
                                        motionController.snapToCurrent()
                                        reorderSession = repository.beginLinearReorder(page.id)
                                        if (reorderSession == null) {
                                            if (latestLayoutLocked) {
                                                android.widget.Toast.makeText(
                                                    context, "布局已锁定，请先解锁后再拖拽排序", android.widget.Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                            return@start
                                        }
                                        val curItem = latestItem
                                        val itemStart = latestStarts[curItem.id] ?: return@start
                                        origin = itemStart
                                        pointerOrigin = dragTargetCoordinates?.takeIf { it.isAttached }?.localToRoot(point)?.y
                                            ?: (viewport.bounds.top + origin - scroll.value + point.y)
                                        scrollOrigin = viewport.consumedScroll; previewOrder = latestOrder
                                        repository.selectComponent(curItem.id); moving = curItem.id; viewport.begin(Offset(0f, pointerOrigin))
                                        dragTrash?.beginCardDrag(curItem.title.ifBlank { curItem.type.label }, dragTargetCoordinates, point)
                                    }, onDrag = { change, amount ->
                                        if (moving == latestItem.id) {
                                            change.consume(); viewport.moveBy(amount)
                                            dragTrash?.trackCardMove(dragTargetCoordinates, change.position, amount)
                                        }
                                    }, onDragEnd = {
                                        val releaseY = (origin + ((viewport.pointer?.y ?: pointerOrigin) - pointerOrigin) +
                                            viewport.consumedScroll - scrollOrigin).coerceAtLeast(0f)
                                        motionController.seedDragOffset(Offset(padding, releaseY))
                                        if (dragTrash?.consumeDropOnTrash() == true) {
                                            dragTrash.requestDeleteConfirmation(page.id, latestItem)
                                        } else {
                                            reorderSession?.let { session ->
                                                reportLinearReorderOutcome(
                                                    context, repository.commitLinearReorderDetailed(session, previewOrder)
                                                )
                                            }
                                        }
                                        moving = null; previewOrder = null; reorderSession = null; viewport.end()
                                    }, onDragCancel = {
                                        val releaseY = (origin + ((viewport.pointer?.y ?: pointerOrigin) - pointerOrigin) +
                                            viewport.consumedScroll - scrollOrigin).coerceAtLeast(0f)
                                        motionController.seedDragOffset(Offset(padding, releaseY))
                                        if (moving != null && previewOrder != null && previewOrder != latestOrder) {
                                            android.widget.Toast.makeText(
                                                context, "已取消拖拽排序", android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                        moving = null; previewOrder = null; reorderSession = null; viewport.end(); dragTrash?.cancelDrag()
                                    }, positionInStableSpace = { point ->
                                        dragTargetCoordinates?.takeIf { it.isAttached }?.localToRoot(point)
                                    })
                                }) { ContainerDragHint(item) }
                            if (selected?.id == item.id && !dragging) {
                                val safeSy = sanitizePositiveFinite(sy, 1f)
                                val displayRows = kotlin.math.ceil(h / safeSy).toInt().coerceIn(1, 120)
                                LinearCardResizeGrip(
                                    item = item,
                                    renderedRows = displayRows,
                                    sx = sx,
                                    sy = safeSy,
                                    columns = columns,
                                    modifier = Modifier.align(Alignment.BottomEnd),
                                    onPreview = { sizePreview = it },
                                    onCommit = { size, heightChanged -> saveSize(size.first, size.second, heightChanged) }
                                )
                            }
                        }
                    } }
                }
            }
        }
    }
}

internal fun resolveLinearResizeCommit(
    persistedH: Int,
    initialW: Int,
    initialRenderedRows: Int,
    deltaX: Float,
    deltaY: Float,
    sx: Float,
    sy: Float,
    columns: Int
): Triple<Int, Int, Boolean> {
    val resized = resizedCardSize(initialW, initialRenderedRows, deltaX, deltaY, sx, sy, columns)
    val heightChanged = kotlin.math.abs(deltaY) >= sy * 0.5f && resized.second != initialRenderedRows
    val finalH = if (heightChanged) resized.second else persistedH
    return Triple(resized.first, finalH, heightChanged)
}

@Composable
private fun LinearCardResizeGrip(
    item: ComponentItem,
    renderedRows: Int,
    sx: Float,
    sy: Float,
    columns: Int,
    modifier: Modifier,
    onPreview: (Pair<Int, Int>?) -> Unit,
    onCommit: (Pair<Int, Int>, Boolean) -> Unit
) {
    val current by rememberUpdatedState(item)
    val currentRenderedRows by rememberUpdatedState(renderedRows)
    val preview by rememberUpdatedState(onPreview)
    val commit by rememberUpdatedState(onCommit)
    val palette = LocalPanelPalette.current
    val density = LocalDensity.current
    val cardWidthDp = with(density) { (item.w.coerceIn(1, columns) * sx).toDp().value }
    val cardHeightDp = with(density) { (renderedRows.coerceAtLeast(1) * sy).toDp().value }
    val handleSpec = resolveCardResizeHandleSpec(cardWidthDp, cardHeightDp)
    Box(modifier
        .offset(x = handleSpec.cornerOutwardOffsetDp.dp, y = handleSpec.cornerOutwardOffsetDp.dp)
        .size(handleSpec.cornerSizeDp.dp)
        .semantics { contentDescription = "拖动调整卡片宽高" }
        .ownPanelScrollGestures(true, lockFromDown = true).pointerInput(item.id, sx, sy, columns) {
            var initialW = 1
            var initialRenderedH = 1
            var persistedH = 1
            var delta = Offset.Zero
            var finalSize = 1 to 1
            var heightChanged = false
            detectDragGestures(
                onDragStart = {
                    initialW = current.w
                    initialRenderedH = currentRenderedRows
                    persistedH = current.h
                    finalSize = initialW to persistedH
                    heightChanged = false
                    delta = Offset.Zero
                },
                onDragEnd = { commit(finalSize, heightChanged); preview(null) },
                onDragCancel = { preview(null) }
            ) { change, amount ->
                change.consume()
                delta += amount
                val (w, h, hChanged) = resolveLinearResizeCommit(
                    persistedH = persistedH,
                    initialW = initialW,
                    initialRenderedRows = initialRenderedH,
                    deltaX = delta.x,
                    deltaY = delta.y,
                    sx = sx,
                    sy = sy,
                    columns = columns
                )
                finalSize = w to h
                heightChanged = hChanged
                preview(if (hChanged) w to h else w to initialRenderedH)
            }
        }, contentAlignment = Alignment.BottomEnd) {
        CardResizeGripMark(palette.accent, Modifier.padding(8.dp))
    }
}

private fun reportLinearReorderOutcome(context: android.content.Context, outcome: LinearReorderOutcome) {
    val msg = when (outcome) {
        LinearReorderOutcome.APPLIED, LinearReorderOutcome.NO_CHANGE -> null
        LinearReorderOutcome.LOCKED_OR_INACTIVE -> "布局已锁定或编辑已结束，排序未保存"
        LinearReorderOutcome.TARGET_CHANGED -> "页面卡片已变动，已取消本次排序"
        LinearReorderOutcome.WRITE_REJECTED -> "保存排序失败，已恢复原顺序"
    }
    msg?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show() }
}
