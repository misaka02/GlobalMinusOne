package com.example.globalminusone.ui.panel.layout

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.zIndex
import com.example.globalminusone.data.resolvedCardReorderMs
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import com.example.globalminusone.ui.panel.container.FolderItemInteraction
import com.example.globalminusone.ui.panel.container.LocalFolderItemInteraction
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.state.PanelPageLayoutState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.policy.componentDisplayRows
import com.example.globalminusone.service.WidgetHostManager
import com.example.globalminusone.system.SystemController
import com.example.globalminusone.ui.motion.MotionTokens
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import com.example.globalminusone.ui.panel.editor.CardDropPlaceholder
import com.example.globalminusone.ui.panel.editor.CardResizeGripMark
import com.example.globalminusone.ui.panel.editor.CardSlotBodyLayer
import com.example.globalminusone.ui.panel.editor.ContainerDragHint
import com.example.globalminusone.ui.panel.editor.FreeCardResizeHandle
import com.example.globalminusone.ui.panel.editor.LocalCardDragTrashState
import com.example.globalminusone.ui.panel.editor.LocalEditDragViewport
import com.example.globalminusone.ui.panel.editor.removeDraggedCardWithToast
import com.example.globalminusone.ui.panel.LocalFolderReturnState
import com.example.globalminusone.ui.panel.cards.LocalLayoutLocked
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.gesture.LocalPanelScrollTarget
import com.example.globalminusone.ui.panel.cards.RenderComponentItem
import com.example.globalminusone.ui.panel.gesture.canCommitLayout
import com.example.globalminusone.ui.panel.editor.cardEditDragTarget
import com.example.globalminusone.ui.panel.editor.cardLongPressToEdit
import com.example.globalminusone.ui.panel.gesture.commitCardGeometry
import com.example.globalminusone.ui.panel.container.compactCurtainFractions
import com.example.globalminusone.ui.panel.editor.CardSlotDragCallbacks
import com.example.globalminusone.ui.panel.editor.cardSlotDragGesture
import com.example.globalminusone.ui.panel.editor.rememberEditDragViewport
import com.example.globalminusone.ui.panel.editor.resolveCardResizeHandleSpec
import com.example.globalminusone.ui.panel.gesture.rememberPanelFlingBehavior
import com.example.globalminusone.ui.panel.gesture.rememberPanelScrollTarget
import com.example.globalminusone.ui.panel.gesture.resolveFreeCanvasBaseHeightPx
import com.example.globalminusone.ui.panel.LocalPageViewportActive
import com.example.globalminusone.ui.panel.shell.LocalEditStudioInsets

@Composable
fun FreeLayoutPage(
    page: PageConfig,
    pageIndex: Int,
    layoutState: PanelPageLayoutState,
    repository: MinusOneRepository,
    systemController: SystemController,
    widgetHostManager: WidgetHostManager,
    onBrightnessAdjusting: (Boolean) -> Unit,
    onRequestClose: () -> Unit,
    onOpenMainApp: () -> Unit,
    onOpenEditDialog: (ComponentItem) -> Unit,
    onOpenBottomNineKeyBar: () -> Unit,
    onOpenAddComponent: () -> Unit
) {
    val density = LocalDensity.current
    val pageContext = LocalContext.current
    val isEditMode = layoutState.isEditMode

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val pageWidthPx = constraints.maxWidth.toFloat()
        LaunchedEffect(pageWidthPx, density.density, density.fontScale) {
            if (pageWidthPx > 0f && density.density.isFinite() && density.density > 0f) {
                repository.updatePanelLayoutMetrics(with(density) { pageWidthPx.toDp().value }, density.fontScale)
            }
        }
        val gridCols = layoutState.gridColumns.coerceIn(8, 64)
        val (stepX, stepY) = safeGridStepPx(pageWidthPx, gridCols, layoutState.heightUnitDp, density.density)
        val expansion = compactCurtainFractions(page.components)
        val displayLayout = remember(
            page.components, pageWidthPx, gridCols, layoutState.heightUnitDp, density.density, density.fontScale, expansion
        ) {
            computeFreePageDisplayLayout(
                components = page.components,
                pageWidthPx = pageWidthPx,
                gridColumns = gridCols,
                heightUnitDp = layoutState.heightUnitDp,
                density = density.density,
                fontScale = density.fontScale,
                compactExpansion = expansion
            )
        }
        val displayItems = displayLayout.items
        val displayBoundsList = displayLayout.bounds
        var activeInteractingIds by remember(page.id) { mutableStateOf(emptySet<String>()) }
        val scrollFloorLatch = remember(page.id) { InteractionScrollFloorLatch() }
        val componentIds = remember(page.components) { page.components.mapTo(HashSet()) { it.id } }
        LaunchedEffect(layoutState.layoutLocked, componentIds, activeInteractingIds) {
            val nextIds = if (layoutState.layoutLocked) {
                emptySet()
            } else {
                val retained = activeInteractingIds.filterTo(LinkedHashSet()) { it in componentIds }
                if (retained.size != activeInteractingIds.size) retained else activeInteractingIds
            }
            if (nextIds != activeInteractingIds) activeInteractingIds = nextIds
            if (nextIds.isEmpty()) scrollFloorLatch.reset()
        }
        val maxContentPx = displayLayout.maxContentPx
        val pageDragTrash = LocalCardDragTrashState.current
        val viewportMemory = LocalPageViewport.current ?: remember(page.id) { PageViewportMemory() }
        val viewportRevision = viewportMemory.restoreRevision
        val scrollState = remember(page.id) { initialFreeViewport(viewportMemory) }
        val scrollTarget = rememberPanelScrollTarget(scrollState)
        FreePageViewportObserver(page.id, viewportMemory, viewportRevision, scrollState)
        val dragViewport = rememberEditDragViewport(scrollBy = { scrollState.scrollBy(it) }, growDown = { delta ->
            if (scrollState.value >= scrollState.maxValue - 2) {
                val nextEnd = scrollState.value + constraints.maxHeight + delta + stepY * 3
                scrollFloorLatch.growDragEnd(nextEnd)
            }
        })
        // Never subscribe canvas height to scrollState.value continuously: doing so causes
        // 120Hz full-page recomposition, endless downward stretching, and abrupt snap-back
        // on release. Capture a one-shot floor only while a card drag/resize is active.
        val dockBottomClearance = if (isEditMode) LocalEditStudioInsets.current.bottomDp else 0.dp
        val bottomSafePx = with(density) { (dockBottomClearance + 28.dp).coerceAtLeast(44.dp).toPx() }
        val isInteracting = activeInteractingIds.isNotEmpty()
        val baseCanvasHeightPx = resolveFreeCanvasBaseHeightPx(
            maxContentPx = maxContentPx,
            stepY = stepY,
            isEditMode = isEditMode,
            isInteracting = isInteracting,
            editBottomBufferPx = bottomSafePx
        )
        val viewportMaxHeightPx = constraints.maxHeight.toFloat()
        val overflowClearancePx = with(density) { 16.dp.toPx() }
        val canvasHeightPx = maxOf(
            scrollFloorLatch.effectiveDragEnd(isInteracting),
            scrollFloorLatch.effectiveFloor(isInteracting),
            resolveFreeCanvasViewportExtentPx(
                baseCanvasHeightPx, 0, viewportMaxHeightPx, isEditMode, overflowClearancePx
            )
        )
        val maxRow = kotlin.math.ceil(canvasHeightPx / stepY.coerceAtLeast(1f)).toInt().coerceAtLeast(1)
        val canvasHeightDp = with(density) { canvasHeightPx.toDp() }
        // Keep verticalScroll permanently enabled so ScrollableNode never tears down or drops
        // the first swipe; card drags consume pointers directly so parent scroll yields cleanly.
        val scrollModifier = Modifier.verticalScroll(
            scrollState,
            flingBehavior = rememberPanelFlingBehavior(),
            enabled = true
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { dragViewport.bounds = it.boundsInRoot() }
                .then(scrollModifier)
                .then(
                    if (!layoutState.layoutLocked) {
                        Modifier.cardLongPressToEdit("free-background", !isEditMode, ignoreOwnedGesture = true) {
                            repository.setEditMode(true)
                        }
                    } else Modifier
                )
        ) {
            // Single non-zero-measured content child ensures outer verticalScroll reliably sees full extent.
            Box(modifier = Modifier.fillMaxWidth().height(canvasHeightDp)) {
                if (isEditMode) {
                    val gridColor = LocalPanelPalette.current.textSecondary.copy(alpha = .18f)
                    val gridDots = remember(gridCols, maxRow, stepX, stepY) {
                        buildFreeGridDotPoints(gridCols, maxRow, stepX, stepY)
                    }
                    Canvas(modifier = Modifier.fillMaxWidth().height(canvasHeightDp)) {
                        if (gridDots.isNotEmpty()) {
                            drawPoints(
                                points = gridDots,
                                pointMode = androidx.compose.ui.graphics.PointMode.Points,
                                color = gridColor,
                                strokeWidth = 2.6.dp.toPx(),
                                cap = androidx.compose.ui.graphics.StrokeCap.Round
                            )
                        }
                    }
                }
                val activeSelId = if (isEditMode) layoutState.selectedComponentId else null
                val folderReturn = LocalFolderReturnState.current
                CompositionLocalProvider(LocalEditDragViewport provides dragViewport,
                    LocalPanelScrollTarget provides scrollTarget) {
                    page.components.forEachIndexed { itemIndex, item -> key(item.id) {
                        val displayItem = displayItems[itemIndex]
                        val displayBounds = displayBoundsList[itemIndex]
                        val isSelected = isEditMode && activeSelId == item.id
                        val canDirectDrag = !isEditMode && !layoutState.layoutLocked &&
                            item.type != ComponentType.APP_WIDGET &&
                            !com.example.globalminusone.data.policy.isSliderBarType(item.type)
                        val interaction = remember(item.id) { FolderItemInteraction() }
                        FreeLayoutComponentSlot(
                            item = item, itemIndex = itemIndex, pageIndex = pageIndex,
                            gridCols = gridCols, stepX = stepX, stepY = stepY,
                            pageWidthPx = pageWidthPx, canvasHeightPx = canvasHeightPx, maxResizeRows = 120,
                            isEditMode = isEditMode, isSelected = isSelected, displayBoundsPx = displayBounds,
                            dragOutsideEdit = canDirectDrag,
                            onStationaryLongPress = if (canDirectDrag) ({
                                interaction.finishHoldMenu?.invoke() ?: run {
                                    repository.setEditMode(true); repository.selectComponent(item.id)
                                }
                            }) else null,
                            onSelect = {
                                if (isSelected && item.type == ComponentType.FOLDER) folderReturn?.openNow(item.id)
                                else repository.selectComponent(item.id)
                            },
                            onInteracting = { interacting ->
                                val nextIds = resolveNextActiveInteractingIds(activeInteractingIds, item.id, interacting)
                                activeInteractingIds = nextIds
                                scrollFloorLatch.onInteractionChanged(nextIds.isNotEmpty()) {
                                    scrollState.value + viewportMaxHeightPx
                                }
                            },
                            onCommitLayout = { newX, newY, newW, newH, resizeWidth, resizeHeight ->
                                val latest = repository.state.value
                                val targetPage = latest.pages.indexOfFirst { it.id == page.id }
                                val allowDirect = !latest.editMode && !resizeWidth && !resizeHeight && item.type != ComponentType.APP_WIDGET
                                if (targetPage >= 0 && canCommitLayout(latest.editMode || allowDirect, latest.advancedConfig.layoutLocked)) {
                                    repository.updateComponent(targetPage, item.id) {
                                        commitCardGeometry(it, newX, (newY - (displayItem.y - item.y)).coerceAtLeast(0), newW, newH, resizeWidth, resizeHeight)
                                    }
                                }
                            },
                            onOpenEditDialog = { onOpenEditDialog(item) },
                            onEnterEditMode = { repository.setEditMode(true); repository.selectComponent(item.id) },
                            onRemoveByTrash = {
                                val direct = !repository.state.value.editMode && item.type != ComponentType.APP_WIDGET
                                val trash = pageDragTrash
                                if (trash != null) trash.requestDeleteConfirmation(page.id, item, direct)
                                else removeDraggedCardWithToast(pageContext, repository, page.id, item, direct)
                            },
                            content = {
                                CompositionLocalProvider(LocalFolderItemInteraction provides if (canDirectDrag) interaction else null) {
                                    RenderComponentItem(
                                        item = item, pageIndex = pageIndex, repository = repository,
                                        systemController = systemController, widgetHostManager = widgetHostManager,
                                        isEditMode = isEditMode, isSelected = isSelected, onBrightnessAdjusting = onBrightnessAdjusting,
                                        onRequestClose = onRequestClose, onOpenMainApp = onOpenMainApp,
                                        onOpenEditDialog = onOpenEditDialog, onOpenBottomNineKeyBar = onOpenBottomNineKeyBar,
                                        onOpenAddComponent = onOpenAddComponent
                                    )
                                }
                            }
                        )
                    } }
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------------------
// 单个自由网格组件挂载槽位 (含吸附、拖拽、缩放手柄、十字参考线、绿色 HUD)
// -----------------------------------------------------------------------------------------

@Composable
fun FreeLayoutComponentSlot(
    item: ComponentItem,
    itemIndex: Int,
    pageIndex: Int,
    gridCols: Int,
    stepX: Float,
    stepY: Float,
    pageWidthPx: Float,
    canvasHeightPx: Float,
    maxResizeRows: Int = 120,
    isEditMode: Boolean,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onInteracting: (Boolean) -> Unit,
    onCommitLayout: (newX: Int, newY: Int, newW: Int, newH: Int, resizeWidth: Boolean, resizeHeight: Boolean) -> Unit,
    onOpenEditDialog: () -> Unit,
    onEnterEditMode: (() -> Unit)? = null,
    dragReorders: Boolean = false,
    allowResize: Boolean = true,
    animatePlacement: Boolean = false,
    onStationaryLongPress: (() -> Unit)? = null,
    onLongPressPreview: (() -> Unit)? = null,
    onLongPressCancel: (() -> Unit)? = null,
    dragOutsideEdit: Boolean = false,
    onDragPreview: ((Int, Int) -> Unit)? = null,
    displayBoundsPx: androidx.compose.ui.geometry.Rect? = null,
    onDragPreviewPx: ((Float, Float) -> Unit)? = null,
    onRemoveByTrash: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val layoutLocked = LocalLayoutLocked.current
    val effectiveEditMode = isEditMode && !layoutLocked
    val dragEnabled = effectiveEditMode || (dragOutsideEdit && !layoutLocked)
    val selectionColor = LocalPanelPalette.current.accent
    val density = LocalDensity.current

    val currentItem by rememberUpdatedState(item)
    val currentStepX by rememberUpdatedState(stepX)
    val currentStepY by rememberUpdatedState(stepY)
    val currentGridCols by rememberUpdatedState(gridCols)
    val currentPageWidthPx by rememberUpdatedState(pageWidthPx)
    val currentDragReorders by rememberUpdatedState(dragReorders)
    val currentOnCommitLayout by rememberUpdatedState(onCommitLayout)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentOnInteracting by rememberUpdatedState(onInteracting)
    val currentOnOpenEditDialog by rememberUpdatedState(onOpenEditDialog)
    val currentOnEnterEditMode by rememberUpdatedState(onEnterEditMode)
    val currentOnStationaryLongPress by rememberUpdatedState(onStationaryLongPress)
    val currentOnLongPressPreview by rememberUpdatedState(onLongPressPreview)
    val currentOnLongPressCancel by rememberUpdatedState(onLongPressCancel)
    val currentEditMode by rememberUpdatedState(effectiveEditMode)
    val currentOnDragPreview by rememberUpdatedState(onDragPreview)
    val currentOnDragPreviewPx by rememberUpdatedState(onDragPreviewPx)
    val currentOnRemoveByTrash by rememberUpdatedState(onRemoveByTrash)
    val dragTrash = LocalCardDragTrashState.current
    val currentDisplayBounds by rememberUpdatedState(displayBoundsPx)
    val dragViewport = LocalEditDragViewport.current
    val currentViewport by rememberUpdatedState(dragViewport)
    val dragTargetCoordinates = remember(item.id) { arrayOfNulls<LayoutCoordinates>(1) }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var dragScrollStart by remember(item.id) { mutableFloatStateOf(0f) }
    var dragOrigin by remember(item.id) { mutableStateOf(Offset.Zero) }

    var dragDx by remember(item.id) { mutableFloatStateOf(0f) }
    var dragDy by remember(item.id) { mutableFloatStateOf(0f) }
    var isDragging by remember(item.id) { mutableStateOf(false) }
    var isHoldArmed by remember(item.id) { mutableStateOf(false) }

    var resizeDw by remember(item.id) { mutableFloatStateOf(0f) }
    var resizeDh by remember(item.id) { mutableFloatStateOf(0f) }
    var resizeDx by remember(item.id) { mutableFloatStateOf(0f) }
    var resizeDy by remember(item.id) { mutableFloatStateOf(0f) }
    var isResizing by remember(item.id) { mutableStateOf(false) }

    val pageActive = if (isDragging || isResizing || isHoldArmed) LocalPageViewportActive.current else true
    LaunchedEffect(effectiveEditMode, dragOutsideEdit, isSelected, pageActive, layoutLocked) {
        val cleanup = resolveFreeSlotInteractionCleanup(
            isDragging = isDragging,
            isResizing = isResizing,
            effectiveEditMode = effectiveEditMode,
            dragOutsideEdit = dragOutsideEdit,
            isSelected = isSelected,
            pageActive = pageActive,
            layoutLocked = layoutLocked
        )
        if (cleanup.cancelDrag) {
            if (isDragging) {
                currentViewport?.end()
                dragTrash?.cancelDrag()
            }
            isHoldArmed = false; isDragging = false; dragDx = 0f; dragDy = 0f
        }
        if (cleanup.cancelResize) {
            isResizing = false; resizeDx = 0f; resizeDy = 0f; resizeDw = 0f; resizeDh = 0f
        }
        cleanup.nextInteracting?.let { currentOnInteracting(it) }
    }
    DisposableEffect(item.id) {
        onDispose {
            val wasInteracting = isDragging || isResizing
            isHoldArmed = false
            if (isDragging) { currentViewport?.end(); dragTrash?.cancelDrag() }
            isDragging = false; isResizing = false
            if (wasInteracting) currentOnInteracting(false)
        }
    }

    fun computeDraggedCell(
        dx: Float = dragDx,
        dy: Float = dragDy + ((currentViewport?.consumedScroll ?: 0f) - dragScrollStart)
    ): Pair<Int, Int> = computeFreeDraggedCell(
        itemX = currentItem.x,
        itemY = currentItem.y,
        itemW = currentItem.w,
        isDragging = isDragging,
        dragOriginPx = dragOrigin,
        dxPx = dx,
        dyPx = dy,
        stepX = currentStepX,
        stepY = currentStepY,
        gridCols = currentGridCols
    )

    fun computeResizedBounds(
        dx: Float = resizeDx,
        dy: Float = resizeDy,
        dw: Float = resizeDw,
        dh: Float = resizeDh
    ): FreeGridCellBounds = computeFreeResizedBounds(
        itemX = currentItem.x,
        itemY = currentItem.y,
        itemW = currentItem.w,
        itemH = currentItem.h,
        dxPx = dx,
        dyPx = dy,
        dwPx = dw,
        dhPx = dh,
        stepX = currentStepX,
        stepY = currentStepY,
        gridCols = currentGridCols,
        maxResizeRows = maxResizeRows
    )

    val currentBounds by remember {
        derivedStateOf {
            when {
                isDragging -> {
                    val (dragX, dragY) = computeDraggedCell()
                    FreeGridCellBounds(dragX, dragY, currentItem.w, currentItem.h)
                }
                isResizing -> computeResizedBounds()
                else -> FreeGridCellBounds(currentItem.x, currentItem.y, currentItem.w, currentItem.h)
            }
        }
    }

    val liveX = currentBounds.x
    val liveY = currentBounds.y
    val liveW = currentBounds.w
    val liveH = currentBounds.h

    val displayOffset = displayBoundsPx?.let { Offset(it.left - item.x * stepX, it.top - item.y * stepY) } ?: Offset.Zero
    val displayWidthDelta = displayBoundsPx?.let { it.width - item.w * stepX } ?: 0f
    val displayHeightDelta = displayBoundsPx?.let { it.height - item.h * stepY } ?: 0f
    val themeCfg = LocalPanelPalette.current.themeConfig
    val animMs = themeCfg.resolvedCardReorderMs()
    val reorderStyle = themeCfg.moduleAnimations.cardReorderStyle
    val rawTargetWidthPx = liveW * stepX + displayWidthDelta
    val rawTargetHeightPx = liveH * stepY + displayHeightDelta
    val targetWidthPx = (rawTargetWidthPx.takeIf { it.isFinite() } ?: 1f).coerceAtLeast(1f)
    val targetHeightPx = (rawTargetHeightPx.takeIf { it.isFinite() } ?: 1f).coerceAtLeast(1f)
    val animateSize = (effectiveEditMode || animatePlacement) && animMs > 0
    val sizeAnimSpecFloat = if (isResizing || !animateSize) snap<Float>() else MotionTokens.cardSettleSpring(animMs, reorderStyle)
    val animatedWidthState = if (animateSize) animateFloatAsState(targetWidthPx, sizeAnimSpecFloat, label = "card-width") else null
    val animatedHeightState = if (animateSize) animateFloatAsState(targetHeightPx, sizeAnimSpecFloat, label = "card-height") else null
    fun draggedPixels(): Offset {
        val cardWidthPx = currentDisplayBounds?.width ?: (currentItem.w * currentStepX)
        return clampDraggedPixelOffset(
            originPx = dragOrigin,
            deltaPx = Offset(dragDx, dragDy),
            scrollDeltaPx = (currentViewport?.consumedScroll ?: 0f) - dragScrollStart,
            maxCanvasXPx = (currentPageWidthPx - cardWidthPx).coerceAtLeast(0f)
        )
    }
    val positionTarget = Offset(liveX * stepX, liveY * stepY) + displayOffset
    val motionController = rememberCardSlotMotionController(
        key = item.id,
        initialOffsetPx = positionTarget,
        targetOffsetPx = positionTarget,
        isDragging = isDragging,
        isResizing = isResizing,
        animateMoves = dragEnabled && animMs > 0,
        animMs = animMs,
        style = reorderStyle,
        holdArmed = isHoldArmed
    )
    val snapPosition = (if (dragReorders) Offset(item.x * stepX, item.y * stepY) else positionTarget) + (if (dragReorders) displayOffset else Offset.Zero)
    LaunchedEffect(isDragging, liveX, liveY) {
        if (isDragging) {
            if (dragTrash?.isHoveringTrash != true) currentOnDragPreview?.invoke(liveX, liveY)
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    LaunchedEffect(isDragging) {
        if (!isDragging) return@LaunchedEffect
        snapshotFlow { draggedPixels() }.collect { currentOnDragPreviewPx?.invoke(it.x, it.y) }
    }
    if (isDragging) CardDropPlaceholder(
        offsetProvider = { IntOffset(snapPosition.x.roundToInt(), snapPosition.y.roundToInt()) },
        widthPx = { (animatedWidthState?.value ?: targetWidthPx).roundToInt() },
        heightPx = { (animatedHeightState?.value ?: targetHeightPx).roundToInt() },
        accentColor = selectionColor,
        fillAlpha = 0.12f
    )

    val dragGestureModifier = Modifier.cardSlotDragGesture(
        itemId = item.id,
        enabled = dragEnabled,
        isEditMode = effectiveEditMode,
        hasHoldMenu = onStationaryLongPress != null,
        coordinatesHolder = dragTargetCoordinates,
        callbacks = CardSlotDragCallbacks(
            onHoldArmedChange = { isHoldArmed = it },
            onPointerDown = { motionController.snapToCurrent() },
            onTap = { currentOnSelect() },
            onStationaryLongPress = { currentOnStationaryLongPress?.invoke() },
            onLongPressPreview = { currentOnLongPressPreview?.invoke() },
            onLongPressCancel = { currentOnLongPressCancel?.invoke() },
            onDragStart = { point ->
                if (currentEditMode) currentOnSelect()
                dragScrollStart = currentViewport?.consumedScroll ?: 0f
                dragOrigin = currentDisplayBounds?.let { Offset(it.left, it.top) }
                    ?: Offset(currentItem.x * currentStepX, currentItem.y * currentStepY)
                dragTargetCoordinates[0]?.takeIf { it.isAttached }?.localToRoot(point)?.let { currentViewport?.begin(it) }
                if (currentOnRemoveByTrash != null) {
                    val dragLabel = currentItem.title.ifBlank { currentItem.type.label }
                    dragTrash?.beginCardDrag(dragLabel, dragTargetCoordinates[0], point)
                }
                isDragging = true; currentOnInteracting(true)
            },
            onDrag = { change, dragAmount ->
                change.consume(); dragDx += dragAmount.x; dragDy += dragAmount.y; currentViewport?.moveBy(dragAmount)
                dragTrash?.takeIf { currentOnRemoveByTrash != null }
                    ?.trackCardMove(dragTargetCoordinates[0], change.position, dragAmount)
            },
            onDragEnd = {
                val removeCallback = currentOnRemoveByTrash
                if (removeCallback != null && dragTrash?.consumeDropOnTrash() == true) {
                    currentViewport?.end(); isDragging = false; dragDx = 0f; dragDy = 0f
                    currentOnInteracting(isResizing); removeCallback(); return@CardSlotDragCallbacks
                }
                // UP may carry the final movement before a composition/frame can publish its preview.
                val (draggedX, draggedY) = computeDraggedCell()
                currentOnDragPreview?.invoke(draggedX, draggedY)
                draggedPixels().let { currentOnDragPreviewPx?.invoke(it.x, it.y) }
                val finalX = if (currentDragReorders) currentItem.x else draggedX
                val finalY = if (currentDragReorders) currentItem.y else draggedY
                motionController.seedDragOffset(draggedPixels())
                currentOnCommitLayout(finalX, finalY, currentItem.w, currentItem.h, false, false)
                currentViewport?.end(); isDragging = false; dragDx = 0f; dragDy = 0f; currentOnInteracting(isResizing)
            },
            onDragCancel = {
                motionController.seedDragOffset(draggedPixels())
                currentViewport?.end(); dragTrash?.cancelDrag()
                isDragging = false; dragDx = 0f; dragDy = 0f; currentOnInteracting(isResizing)
            }
        )
    )

    Box(
        modifier = Modifier
            .offset {
                val drawn = if (isDragging) draggedPixels() else motionController.currentOffsetPx
                IntOffset(drawn.x.roundToInt(), drawn.y.roundToInt())
            }
            .layout { measurable, _ ->
                // Read animated bounds in layout phase to avoid recomposing the card while settling.
                val w = (animatedWidthState?.value ?: targetWidthPx).roundToInt().coerceAtLeast(1)
                val h = (animatedHeightState?.value ?: targetHeightPx).roundToInt().coerceAtLeast(1)
                val placeable = measurable.measure(Constraints.fixed(w, h))
                layout(w, h) { placeable.placeRelative(0, 0) }
            }
            .zIndex(if (isDragging || isResizing || isHoldArmed) 2f else if (isSelected) 1f else 0f)
            // The edit detector claims scrolling only after a stationary hold; an ordinary swipe still scrolls or turns pages.
            .cardPickupVisuals(
                motionController, item.rotationDeg.toFloat(),
                isDragging = isDragging || isHoldArmed, alwaysAttachLayer = effectiveEditMode
            )
            .then(if (dragEnabled && !effectiveEditMode) dragGestureModifier else Modifier)
    ) {
        CardSlotBodyLayer(
            item = item, widthDp = with(density) { targetWidthPx.toDp().value },
            heightDp = with(density) { targetHeightPx.toDp().value },
            isEditMode = effectiveEditMode, content = content
        )
        if (effectiveEditMode) {
            Box(
                modifier = Modifier
                    .then(cardEditDragTarget(item))
                    .then(dragGestureModifier)
            ) { ContainerDragHint(item) }
        }

        // 4. 选中卡片视觉：红色高亮边框、四边缩放拉伸手柄与右下角缩放控制圆点、绿色 HUD 实时坐标显示
        if (effectiveEditMode && isSelected) {
            // 红色高亮边框
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .border(width = 2.dp, color = selectionColor, shape = RoundedCornerShape(8.dp))
            )

            if (allowResize) {
                val cardWdp = with(density) { targetWidthPx.toDp().value }
                val cardHdp = with(density) { targetHeightPx.toDp().value }
                val savedWdp = with(density) { (item.w * stepX + displayWidthDelta).toDp().value }
                val savedHdp = with(density) { (item.h * stepY + displayHeightDelta).toDp().value }
                val handleSpec = resolveCardResizeHandleSpec(
                    if (isResizing) maxOf(cardWdp, savedWdp) else cardWdp,
                    if (isResizing) maxOf(cardHdp, savedHdp) else cardHdp
                )
                val startResize = {
                    isResizing = true
                    currentOnInteracting(true)
                }
                val finishResize = {
                    val b = computeResizedBounds()
                    currentOnCommitLayout(b.x, b.y, b.w, b.h, b.w != currentItem.w, b.h != currentItem.h)
                    isResizing = false
                    resizeDx = 0f; resizeDy = 0f; resizeDw = 0f; resizeDh = 0f
                    currentOnInteracting(isDragging)
                }
                val cancelResize = {
                    isResizing = false
                    resizeDx = 0f; resizeDy = 0f; resizeDw = 0f; resizeDh = 0f
                    currentOnInteracting(isDragging)
                }
                if (handleSpec.showEdgeHandles) {
                    FreeCardResizeHandle(Alignment.TopCenter, offsetY = (-2).dp, widthDp = handleSpec.edgeLengthDp.dp,
                        heightDp = handleSpec.edgeThicknessDp.dp, description = "拖动调整卡片上下边缘", selectionColor = selectionColor,
                        pillHorizontal = true, itemId = item.id, onStart = startResize, onDrag = { resizeDy += it.y },
                        onEnd = finishResize, onCancel = cancelResize)
                    FreeCardResizeHandle(Alignment.BottomCenter, offsetY = 2.dp, widthDp = handleSpec.edgeLengthDp.dp,
                        heightDp = handleSpec.edgeThicknessDp.dp, description = "拖动调整卡片上下边缘", selectionColor = selectionColor,
                        pillHorizontal = true, itemId = item.id, onStart = startResize, onDrag = { resizeDh += it.y },
                        onEnd = finishResize, onCancel = cancelResize)
                    FreeCardResizeHandle(Alignment.CenterStart, offsetX = (-2).dp, widthDp = handleSpec.edgeThicknessDp.dp,
                        heightDp = handleSpec.edgeLengthDp.dp, description = "拖动调整卡片左右边缘", selectionColor = selectionColor,
                        pillHorizontal = false, itemId = item.id, onStart = startResize, onDrag = { resizeDx += it.x },
                        onEnd = finishResize, onCancel = cancelResize)
                    FreeCardResizeHandle(Alignment.CenterEnd, offsetX = 2.dp, widthDp = handleSpec.edgeThicknessDp.dp,
                        heightDp = handleSpec.edgeLengthDp.dp, description = "拖动调整卡片左右边缘", selectionColor = selectionColor,
                        pillHorizontal = false, itemId = item.id, onStart = startResize, onDrag = { resizeDw += it.x },
                        onEnd = finishResize, onCancel = cancelResize)
                }
                FreeCardResizeHandle(
                    alignment = Alignment.BottomEnd,
                    offsetX = handleSpec.cornerOutwardOffsetDp.dp,
                    offsetY = handleSpec.cornerOutwardOffsetDp.dp,
                    widthDp = handleSpec.cornerSizeDp.dp,
                    heightDp = handleSpec.cornerSizeDp.dp,
                    description = "拖动调整卡片宽高",
                    selectionColor = selectionColor,
                    pillHorizontal = null,
                    itemId = item.id,
                    onStart = startResize,
                    onDrag = { resizeDw += it.x; resizeDh += it.y },
                    onEnd = finishResize,
                    onCancel = cancelResize
                ) {
                    CardResizeGripMark(selectionColor)
                }
            }
            // Coordinates are useful during a gesture; at rest they must not cover the title.
            if (isDragging || isResizing) {
            val hudOffsetY = if (liveY == 0) 4.dp else (-24).dp

            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = 2.dp, y = hudOffsetY),
                shape = RoundedCornerShape(4.dp),
                color = LocalPanelPalette.current.cardBackground
            ) {
                Text(
                    text = "位置 $liveX, $liveY · 尺寸 $liveW × $liveH",
                    color = LocalPanelPalette.current.textPrimary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                )
            }
            }
        }
    }
}

// -----------------------------------------------------------------------------------------
// 线性布局页面 (LinearLayoutPage)
// -----------------------------------------------------------------------------------------
