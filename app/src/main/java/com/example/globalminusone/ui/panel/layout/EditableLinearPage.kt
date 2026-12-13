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
import kotlin.math.roundToInt
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.LinearReorderOutcome
import com.example.globalminusone.data.LinearReorderSession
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
import com.example.globalminusone.ui.panel.editor.removeDraggedCardWithToast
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

/** Editing mounts every card once. A drag cannot disappear when a lazy row leaves the viewport. */
@Composable
internal fun EditableLinearPage(page: PageConfig, pageIndex: Int, state: GlobalMinusOneState,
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
    val recordingRevision = remember(page.id) { memory.restoreRevision }
    val pageActive = LocalPageViewportActive.current
    val scroll = remember(page.id) { androidx.compose.foundation.ScrollState(memory.editScrollPx) }
    val scrollTarget = rememberPanelScrollTarget(scroll)
    val entryAnchor = remember(page.id) { viewportAnchor }
    var viewportHeightPx by remember(page.id) { mutableIntStateOf(0) }
    var restoredAnchor by remember(page.id) { mutableStateOf(false) }
    val viewport = rememberEditDragViewport(scrollBy = { scroll.scrollBy(it) })
    var moving by remember(page.id) { mutableStateOf<String?>(null) }
    var previewOrder by remember(page.id) { mutableStateOf<List<String>?>(null) }
    var reorderSession by remember(page.id) { mutableStateOf<LinearReorderSession?>(null) }
    var origin by remember { mutableFloatStateOf(0f) }
    var pointerOrigin by remember { mutableFloatStateOf(0f) }
    var scrollOrigin by remember { mutableFloatStateOf(0f) }
    val selected = page.components.firstOrNull { it.id == state.selectedComponentId }
    var sizePreview by remember(selected?.id) { mutableStateOf<Pair<Int, Int>?>(null) }
    fun saveSize(w: Int, h: Int, heightChanged: Boolean = true) {
        selected?.let { item -> repository.updateComponent(pageIndex, item.id) {
            commitCardGeometry(it, it.x, it.y, w, h, resizeWidth = true, resizeHeight = heightChanged)
        } }
        sizePreview = null
    }
    val columns = state.advancedConfig.gridColumns.coerceIn(8, 64)
    DisposableEffect(page.id) { onDispose { viewport.end(); dragTrash?.cancelDrag() } }
    LaunchedEffect(pageActive) {
        if (!pageActive) {
            moving = null; previewOrder = null; reorderSession = null; viewport.end(); dragTrash?.cancelDrag()
        }
    }
    val dockBottomClearance = LocalEditStudioInsets.current.bottomDp
    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val padding = with(density) { 12.dp.toPx() }
            val gap = with(density) {
                state.themeConfig.cardSpacingDp.coerceIn(
                    com.example.globalminusone.data.MIN_CARD_SPACING_DP,
                    com.example.globalminusone.data.MAX_CARD_SPACING_DP
                ).dp.toPx()
            }
            val inset = gap.coerceAtLeast(0f)
            val availableWidth = (constraints.maxWidth - padding * 2).coerceAtLeast(1f)
            val sx = availableWidth / columns
            val sy = if (state.advancedConfig.heightUnitDp > 0) with(density) { state.advancedConfig.heightUnitDp.dp.toPx() } else sx
            val order = previewOrder?.takeIf { it.toSet() == page.components.map { c -> c.id }.toSet() } ?: page.components.map { it.id }
            val heights = page.components.associate { item ->
                val resized = if (selected?.id == item.id) sizePreview?.let { item.copy(w = it.first, h = it.second, autoHeight = false) } ?: item else item
                item.id to with(density) { componentDisplayHeightDp(resized, (resized.w * sx).toDp().value, columns,
                    state.advancedConfig.heightUnitDp, density.fontScale, compactExpansion = expansion).dp.toPx() }
            }
            val starts = mutableMapOf<String, Float>()
            var end = inset
            order.forEach { id -> starts[id] = end; end += ((heights[id] ?: sy) + gap).coerceAtLeast(16f) }
            val anchorSpans = order.mapNotNull { id ->
                // Normalize away the leading content inset: LazyList offsets are measured from
                // after contentPadding, while this canvas starts its first card after `inset`.
                starts[id]?.let { start -> LinearCardSpan(id, (start - inset).roundToInt(), (heights[id] ?: sy).roundToInt().coerceAtLeast(1)) }
            }
            SideEffect {
                if (!restoredAnchor) {
                    entryAnchor?.let { linearScrollForAnchor(it, anchorSpans)?.let { target -> scroll.dispatchRawDelta((target - scroll.value).toFloat()) } }
                    restoredAnchor = true
                }
            }
            LaunchedEffect(page.id, anchorSpans, pageActive, restoredAnchor) {
                if (!pageActive || !restoredAnchor) return@LaunchedEffect
                snapshotFlow { scroll.value }.collect { scrollPx ->
                    val anchor = anchorAtLinearScroll(anchorSpans, scrollPx)
                    if (memory.recordEditingViewport(scrollPx, anchor, recordingRevision)) anchor?.let(onViewportAnchorChanged)
                }
            }
            val latestStarts by rememberUpdatedState(starts.toMap())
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
            val baseExtent = maxOf(end + toolsInset, if (moving != null) dragY + (heights[moving] ?: sy) + gap + toolsInset else 0f)
            val viewportMaxHeightPx = constraints.maxHeight.toFloat()
            val extent by remember(scroll, baseExtent, viewportMaxHeightPx) {
                derivedStateOf { maxOf(baseExtent, scroll.value + viewportMaxHeightPx) }
            }
            Box(Modifier.fillMaxSize().onGloballyPositioned {
                viewport.bounds = it.boundsInRoot()
                viewportHeightPx = it.size.height
            }
                .verticalScroll(scroll, enabled = !ownership.exclusiveVerticalActive, flingBehavior = rememberPanelFlingBehavior())) {
                Box(Modifier.fillMaxWidth().height(with(density) { extent.toDp() })) {
                    page.components.forEach { item -> key(item.id) {
                        var dragTargetCoordinates by remember(item.id) { mutableStateOf<LayoutCoordinates?>(null) }
                        val dragging = moving == item.id
                        val targetY = if (dragging) dragY.coerceAtLeast(0f) else starts.getValue(item.id)
                        val animMs = state.themeConfig.resolvedCardReorderMs()
                        val reorderStyle = state.themeConfig.moduleAnimations.cardReorderStyle
                        val slotOffset = Offset(padding, starts.getValue(item.id))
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
                        val h = heights.getValue(item.id)
                        if (dragging) Box(Modifier.offset { IntOffset(padding.roundToInt(), starts.getValue(item.id).roundToInt()) }
                            .size(with(density) { (w * sx).toDp() }, with(density) { h.toDp() })
                            .border(1.dp, palette.accent.copy(alpha = .6f), RoundedCornerShape(10.dp)))
                        Box(Modifier.offset {
                                val drawnY = if (dragging) targetY else motionController.currentOffsetPx.y
                                IntOffset(padding.roundToInt(), drawnY.roundToInt())
                            }
                            .size(with(density) { (w * sx).toDp() }, with(density) { h.toDp() })
                            .zIndex(if (dragging) 2f else 0f)
                            .cardPickupVisuals(motionController, rotationDeg = 0f, isDragging = dragging, maxLiftScale = 0.025f, maxShadowDp = 10f)
                            .then(if (state.selectedComponentId == item.id) Modifier.border(2.dp, palette.accent, RoundedCornerShape(10.dp)) else Modifier)) {
                            CompositionLocalProvider(LocalPanelScrollTarget provides scrollTarget) { content(item) }
                            Box(cardEditDragTarget(item)
                                .onGloballyPositioned { dragTargetCoordinates = it }
                                .pointerInput(page.id, item.id) {
                                    detectStationaryDragGestures(ownership, onTap = { repository.selectComponent(item.id) }, onDragStart = start@{ point ->
                                        motionController.snapToCurrent()
                                        reorderSession = repository.beginLinearReorder(page.id)
                                        if (reorderSession == null) {
                                            if (state.advancedConfig.layoutLocked) {
                                                android.widget.Toast.makeText(
                                                    context, "布局已锁定，请先解锁后再拖拽排序", android.widget.Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                            return@start
                                        }
                                        origin = latestStarts.getValue(item.id)
                                        pointerOrigin = dragTargetCoordinates?.takeIf { it.isAttached }?.localToRoot(point)?.y
                                            ?: (viewport.bounds.top + origin - scroll.value + point.y)
                                        scrollOrigin = viewport.consumedScroll; previewOrder = latestOrder
                                        repository.selectComponent(item.id); moving = item.id; viewport.begin(Offset(0f, pointerOrigin))
                                        dragTrash?.beginCardDrag(item.title.ifBlank { item.type.label }, dragTargetCoordinates, point)
                                    }, onDrag = { change, amount ->
                                        if (moving == item.id) {
                                            change.consume(); viewport.moveBy(amount)
                                            dragTrash?.trackCardMove(dragTargetCoordinates, change.position, amount)
                                        }
                                    }, onDragEnd = {
                                        val releaseY = (origin + ((viewport.pointer?.y ?: pointerOrigin) - pointerOrigin) +
                                            viewport.consumedScroll - scrollOrigin).coerceAtLeast(0f)
                                        motionController.seedDragOffset(Offset(padding, releaseY))
                                        if (dragTrash?.consumeDropOnTrash() == true) {
                                            removeDraggedCardWithToast(context, repository, page.id, item)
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
                                        dragTargetCoordinates?.takeIf { it.isAttached }?.localToRoot(point) ?: point
                                    })
                                }) { ContainerDragHint(item) }
                            if (selected?.id == item.id && !dragging) LinearCardResizeGrip(item.copy(h = kotlin.math.ceil(h / sy).toInt().coerceIn(1, 120)), sx, sy, columns,
                                Modifier.align(Alignment.BottomEnd), onPreview = { sizePreview = it },
                                onCommit = { size, heightChanged -> saveSize(size.first, size.second, heightChanged) })
                        }
                    } }
                }
            }
        }
    }
}

@Composable
private fun LinearCardResizeGrip(item: ComponentItem, sx: Float, sy: Float, columns: Int, modifier: Modifier,
    onPreview: (Pair<Int, Int>?) -> Unit, onCommit: (Pair<Int, Int>, Boolean) -> Unit) {
    val current by rememberUpdatedState(item)
    val preview by rememberUpdatedState(onPreview)
    val commit by rememberUpdatedState(onCommit)
    val palette = LocalPanelPalette.current
    val density = LocalDensity.current
    val cardWidthDp = with(density) { (item.w.coerceIn(1, columns) * sx).toDp().value }
    val cardHeightDp = with(density) { (item.h.coerceAtLeast(1) * sy).toDp().value }
    val handleSpec = resolveCardResizeHandleSpec(cardWidthDp, cardHeightDp)
    Box(modifier
        .offset(x = handleSpec.cornerOutwardOffsetDp.dp, y = handleSpec.cornerOutwardOffsetDp.dp)
        .size(handleSpec.cornerSizeDp.dp)
        .semantics { contentDescription = "拖动调整卡片宽高" }
        .ownPanelScrollGestures(true, lockFromDown = true).pointerInput(item.id, sx, sy, columns) {
            var initial = 1 to 1; var delta = Offset.Zero; var final = initial
            detectDragGestures(onDragStart = { initial = current.w to current.h; final = initial; delta = Offset.Zero },
                onDragEnd = { commit(final, final.second != initial.second); preview(null) }, onDragCancel = { preview(null) }) { change, amount ->
                change.consume(); delta += amount
                final = resizedCardSize(initial.first, initial.second, delta.x, delta.y, sx, sy, columns)
                preview(final)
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
