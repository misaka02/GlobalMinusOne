package com.example.globalminusone.ui.panel.layout

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.globalminusone.data.*
import com.example.globalminusone.service.WidgetHostManager
import com.example.globalminusone.system.SystemController
import com.example.globalminusone.ui.motion.MotionTokens
import com.example.globalminusone.data.policy.computeEmptyGridCells
import com.example.globalminusone.data.policy.computeGridRowBands
import com.example.globalminusone.data.policy.resolveGridDropCellWithHysteresis
import kotlin.math.roundToInt
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.policy.GRID_SPAN_FULL_ROW
import com.example.globalminusone.data.state.PanelPageLayoutState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.policy.PageGridMetrics
import com.example.globalminusone.data.policy.PageGridPlacement
import com.example.globalminusone.data.policy.arrangePageGridComponents
import com.example.globalminusone.data.policy.isSingleIconLauncherItem
import com.example.globalminusone.data.policy.resizedPageGridSpan
import com.example.globalminusone.data.policy.resolvePageGridDropPlacements
import com.example.globalminusone.data.policy.resolveVisibleGridRows
import com.example.globalminusone.ui.panel.editor.CardDropPlaceholder
import com.example.globalminusone.ui.panel.editor.CardResizeGripMark
import com.example.globalminusone.ui.panel.editor.CardSlotBodyLayer
import com.example.globalminusone.ui.panel.editor.ContainerDragHint
import com.example.globalminusone.ui.panel.container.FolderItemInteraction
import com.example.globalminusone.ui.panel.gesture.LocalAddAboveComponent
import com.example.globalminusone.ui.panel.cards.LocalContainerGridIconCell
import com.example.globalminusone.ui.panel.editor.LocalCardDragTrashState
import com.example.globalminusone.ui.panel.editor.LocalEditDragViewport
import com.example.globalminusone.ui.panel.editor.removeDraggedCardWithToast
import com.example.globalminusone.ui.panel.container.LocalFolderIconSizeDp
import com.example.globalminusone.ui.panel.container.LocalFolderItemInteraction
import com.example.globalminusone.ui.panel.LocalFolderReturnState
import com.example.globalminusone.ui.panel.cards.LocalLayoutLocked
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.gesture.LocalPanelScrollTarget
import com.example.globalminusone.ui.panel.cards.RenderComponentItem
import com.example.globalminusone.ui.panel.cards.resolveTargetPageIndex
import com.example.globalminusone.ui.panel.gesture.canCommitLayout
import com.example.globalminusone.ui.panel.editor.cardEditDragTarget
import com.example.globalminusone.ui.panel.editor.cardLongPressToEdit
import com.example.globalminusone.ui.panel.container.compactCurtainFractions
import com.example.globalminusone.ui.panel.editor.CardSlotDragCallbacks
import com.example.globalminusone.ui.panel.editor.cardSlotDragGesture
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.gesture.shouldEnableChildHorizontalScroll
import com.example.globalminusone.ui.panel.editor.rememberEditDragViewport
import com.example.globalminusone.ui.panel.editor.resolveCardResizeHandleSpec
import com.example.globalminusone.ui.panel.shell.LocalEditStudioInsets
import com.example.globalminusone.ui.panel.gesture.rememberPanelFlingBehavior
import com.example.globalminusone.ui.panel.gesture.rememberPanelScrollTarget
import com.example.globalminusone.ui.panel.LocalPageViewportActive

@Composable
fun GridLayoutPage(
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
    onOpenAddComponent: () -> Unit,
    onAddAboveComponent: ((String) -> Unit)? = null,
    onAddAtGridCell: ((col: Int, row: Int) -> Unit)? = null
) {
    val isEditMode = layoutState.isEditMode
    val density = LocalDensity.current
    val commandContext = androidx.compose.ui.platform.LocalContext.current
    val palette = LocalPanelPalette.current
    val haptics = LocalHapticFeedback.current
    val folderReturn = LocalFolderReturnState.current
    val pageDragTrash = LocalCardDragTrashState.current
    val viewportMemory = LocalPageViewport.current ?: remember(page.id) { PageViewportMemory() }
    val viewportRevision = viewportMemory.restoreRevision
    val scrollState = remember(page.id) { initialGridViewport(viewportMemory) }
    val scrollTarget = rememberPanelScrollTarget(scrollState)
    GridPageViewportObserver(page.id, viewportMemory, viewportRevision, scrollState)
    val dockBottomClearance = if (isEditMode) LocalEditStudioInsets.current.bottomDp else 0.dp
    val expansion = compactCurtainFractions(page.components)

    var interactionState by remember(page.id) { mutableStateOf(PageCardInteractionState()) }
    val scrollFloorLatch = remember(page.id) { InteractionScrollFloorLatch() }
    val draggingId = interactionState.draggingId
    val activeInteractingId = interactionState.activeInteractingId
    var animateGridSettle by remember(page.id) { mutableStateOf(false) }
    var previewDropCell by remember(page.id) { mutableStateOf<Pair<Int, Int>?>(null) }
    val dropCellRef = remember(page.id) { arrayOfNulls<Pair<Int, Int>>(1) }
    var liveSpanOverride by remember(page.id) { mutableStateOf<Pair<String, Pair<Int, Int>>?>(null) }
    var resizeStartSpanY by remember(page.id) { mutableStateOf<Pair<String, Int>?>(null) }
    val componentIds = remember(page.components) { page.components.mapTo(HashSet()) { it.id } }

    LaunchedEffect(activeInteractingId, isEditMode) {
        if (activeInteractingId != null) {
            animateGridSettle = true
        } else if (animateGridSettle) {
            val settleMs = layoutState.cardReorderMs.toLong()
            kotlinx.coroutines.delay(maxOf(settleMs * 3L, 900L))
            animateGridSettle = false
        }
    }
    LaunchedEffect(isEditMode, layoutState.layoutLocked, componentIds, interactionState, liveSpanOverride) {
        val nextInteraction = if (layoutState.layoutLocked) {
            PageCardInteractionState()
        } else {
            interactionState.retainValid(componentIds, allowResize = isEditMode)
        }
        if (nextInteraction != interactionState) interactionState = nextInteraction
        if (!nextInteraction.isInteracting) scrollFloorLatch.reset()
        if (nextInteraction.draggingId == null) {
            previewDropCell = null
            dropCellRef[0] = null
        }
        val staleSpanTarget = liveSpanOverride?.let { it.first !in componentIds } == true
        if (layoutState.layoutLocked || !isEditMode || staleSpanTarget) {
            liveSpanOverride = null
            resizeStartSpanY = null
        }
    }

    val dragViewport = rememberEditDragViewport(
        scrollBy = { delta -> scrollState.scrollBy(delta) }
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged {
                if (it.width > 0 && density.density.isFinite() && density.density > 0f) {
                    repository.updatePanelLayoutMetrics(with(density) { it.width.toDp().value }, density.fontScale)
                }
            }
    ) {
        val horizontalPaddingDp = 10f
        val availableWidthDp = (maxWidth.value - horizontalPaddingDp * 2f).coerceAtLeast(64f)
        val viewportFloorDp = (maxHeight.value - 8f).coerceAtLeast(0f)
        fun applyInteractionState(next: PageCardInteractionState) {
            interactionState = next
            scrollFloorLatch.onInteractionChanged(next.isInteracting) {
                with(density) { scrollState.value.toDp().value } + viewportFloorDp
            }
        }
        val orderedComponents = remember(
            page.components,
            draggingId,
            previewDropCell,
            availableWidthDp,
            page.gridItemSizeDp,
            page.gridItemGapDp,
            page.gridRowGapDp,
            page.gridColumnCount,
            page.gridIconSizeDp,
            page.gridFillGaps,
            layoutState.gridColumns,
            layoutState.heightUnitDp,
            density.fontScale,
            expansion
        ) {
            val dragId = draggingId
            val dropCell = previewDropCell
            if (dragId != null && dropCell != null) {
                resolvePageGridDropPlacements(
                    components = page.components,
                    availableWidthDp = availableWidthDp,
                    itemSizeDp = page.gridItemSizeDp,
                    itemGapDp = page.gridItemGapDp,
                    gridColumns = layoutState.gridColumns,
                    configuredHeightUnitDp = layoutState.heightUnitDp,
                    fontScale = density.fontScale,
                    compactExpansion = expansion,
                    columnCount = page.gridColumnCount,
                    iconSizeDp = page.gridIconSizeDp,
                    fillGaps = page.gridFillGaps,
                    rowGapDp = page.gridRowGapDp,
                    movedId = dragId,
                    targetCol = dropCell.first,
                    targetRow = dropCell.second
                )
            } else {
                page.components
            }
        }

        val spanOverrides = remember(liveSpanOverride) {
            liveSpanOverride?.let { mapOf(it.first to it.second) } ?: emptyMap()
        }

        val layoutResult = remember(
            orderedComponents,
            availableWidthDp,
            page.gridItemSizeDp,
            page.gridItemGapDp, page.gridRowGapDp, page.gridColumnCount, page.gridIconSizeDp, page.gridFillGaps,
            layoutState.gridColumns,
            layoutState.heightUnitDp,
            density.fontScale,
            expansion,
            spanOverrides
        ) {
            arrangePageGridComponents(
                components = orderedComponents,
                availableWidthDp = availableWidthDp,
                itemSizeDp = page.gridItemSizeDp,
                itemGapDp = page.gridItemGapDp,
                rowGapDp = page.gridRowGapDp,
                gridColumns = layoutState.gridColumns,
                configuredHeightUnitDp = layoutState.heightUnitDp,
                fontScale = density.fontScale,
                compactExpansion = expansion,
                spanOverrides = spanOverrides,
                columnCount = page.gridColumnCount, iconSizeDp = page.gridIconSizeDp, fillGaps = page.gridFillGaps
            )
        }

        val metrics = layoutResult.metrics
        val placementsById = remember(layoutResult.placements) {
            layoutResult.placements.associateBy { it.id }
        }
        val selectedId = if (isEditMode) layoutState.selectedComponentId else null

        Box(modifier = Modifier.fillMaxSize()) {
            // Keep verticalScroll continuously enabled so ScrollableNode is never torn down or
            // recreated mid-gesture on layout/maxValue transitions or card drag start/end.
            val scrollModifier = Modifier.verticalScroll(
                state = scrollState,
                flingBehavior = rememberPanelFlingBehavior(),
                enabled = true
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { dragViewport.bounds = it.boundsInRoot() }
                    .then(scrollModifier)
                    .then(
                        if (!layoutState.layoutLocked) {
                            Modifier.cardLongPressToEdit(
                                key = "grid-page-background",
                                enabled = !isEditMode,
                                ignoreOwnedGesture = true
                            ) {
                                repository.setEditMode(true)
                            }
                        } else {
                            Modifier
                        }
                    )
                    .padding(horizontal = horizontalPaddingDp.dp)
            ) {
                Spacer(Modifier.height(8.dp))

                val showGridGuides = isEditMode || activeInteractingId != null
                val visualRows = resolveVisibleGridRows(
                    occupiedRows = layoutResult.totalRows,
                    configuredRowCount = page.gridRowCount,
                    autoRows = page.gridAutoRows,
                    isDragging = activeInteractingId != null,
                    previewDropRow = previewDropCell?.second
                )
                val manualGridHeightDp = computeGridManualHeightDp(metrics, visualRows)
                val baseCanvasHeightDp = computeGridCanvasHeightDp(
                    contentHeightDp = layoutResult.contentHeightDp,
                    metrics = metrics,
                    visualRows = visualRows,
                    showGridGuides = showGridGuides,
                    autoRows = page.gridAutoRows
                )
                val canvasHeightDp = maxOf(
                    baseCanvasHeightDp,
                    scrollFloorLatch.effectiveFloor(interactionState.isInteracting),
                    if (page.components.isNotEmpty()) viewportFloorDp else 0f
                ).dp

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(canvasHeightDp)
                ) {
                    if (showGridGuides) {
                        val gridStrokeColor = palette.textSecondary.copy(alpha = 0.16f)
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(manualGridHeightDp.dp)
                        ) {
                            val cellW = metrics.cellWidthDp.dp.toPx()
                            val cellH = metrics.cellHeightDp.dp.toPx()
                            val gapPx = metrics.itemGapDp.dp.toPx()
                            val rowGapPx = metrics.rowGapDp.dp.toPx()
                            val pitchXPx = (cellW + gapPx).coerceAtLeast(16.dp.toPx())
                            val pitchYPx = (cellH + rowGapPx).coerceAtLeast(16.dp.toPx())
                            val strokeW = 1.dp.toPx()
                            val radius = 8.dp.toPx()
                            for (r in 0 until visualRows) {
                                val top = r * pitchYPx
                                for (c in 0 until metrics.columns) {
                                    val left = c * pitchXPx
                                    drawRoundRect(
                                        color = gridStrokeColor,
                                        topLeft = Offset(left, top),
                                        size = Size(cellW, cellH),
                                        cornerRadius = CornerRadius(radius, radius),
                                        style = Stroke(width = strokeW)
                                    )
                                }
                            }
                        }
                    }

                    val rowBands = remember(layoutResult, visualRows) { computeGridRowBands(layoutResult, visualRows) }
                    if (isEditMode && activeInteractingId == null && onAddAtGridCell != null) {
                        val emptyCells = remember(layoutResult, visualRows) { computeEmptyGridCells(layoutResult, visualRows) }
                        GridEmptyCellAddLayer(emptyCells = emptyCells, palette = palette, onAddAtCell = onAddAtGridCell)
                    }

                    CompositionLocalProvider(
                        LocalEditDragViewport provides dragViewport,
                        LocalPanelScrollTarget provides scrollTarget,
                        LocalAddAboveComponent provides onAddAboveComponent
                    ) {
                        page.components.forEach { savedItem ->
                            val placement = placementsById[savedItem.id]
                            if (placement != null) key(savedItem.id) {
                                val canDirectDrag = !isEditMode && !layoutState.layoutLocked &&
                                    savedItem.type != ComponentType.APP_WIDGET &&
                                    !com.example.globalminusone.data.policy.isSliderBarType(savedItem.type)
                                val interaction = remember(savedItem.id) { FolderItemInteraction() }
                                val isBareSingleCellIcon = isBareSingleCellGridIcon(
                                    savedItem, placement.spanX, placement.spanY
                                )
                                CompositionLocalProvider(
                                    LocalContainerGridIconCell provides isBareSingleCellIcon,
                                    LocalFolderIconSizeDp provides metrics.iconRenderSizeDp
                                ) {
                                    PageGridComponentSlot(
                                        placement = placement,
                                        metrics = metrics,
                                        canvasWidthDp = availableWidthDp,
                                        isEditMode = isEditMode,
                                        animateTransitions = isEditMode || animateGridSettle,
                                        isSelected = selectedId == savedItem.id,
                                        onSelect = {
                                            if (isEditMode && selectedId == savedItem.id && savedItem.type == ComponentType.FOLDER) {
                                                folderReturn?.openNow(savedItem.id)
                                            } else {
                                                repository.selectComponent(savedItem.id)
                                            }
                                        },
                                        onEnterEditMode = {
                                            repository.setEditMode(true)
                                            repository.selectComponent(savedItem.id)
                                        },
                                        onOpenEditDialog = { onOpenEditDialog(savedItem) },
                                        dragOutsideEdit = canDirectDrag,
                                        onStationaryLongPress = if (canDirectDrag) ({
                                            interaction.finishHoldMenu?.invoke() ?: run {
                                                repository.setEditMode(true)
                                                repository.selectComponent(savedItem.id)
                                            }
                                        }) else null,
                                        onStartReorder = {
                                            applyInteractionState(interactionState.startDrag(savedItem.id))
                                            val initCell = placement.col to placement.row
                                            dropCellRef[0] = initCell
                                            previewDropCell = initCell
                                        },
                                        onDragPreviewDp = { xDp, yDp ->
                                            val nextCell = resolveGridDropCellWithHysteresis(
                                                xDp = xDp,
                                                yDp = yDp,
                                                spanX = placement.spanX,
                                                metrics = metrics,
                                                rowBands = rowBands,
                                                previousCell = dropCellRef[0]
                                            )
                                            if (dropCellRef[0] != nextCell) {
                                                dropCellRef[0] = nextCell
                                                previewDropCell = nextCell
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        },
                                        onFinishReorder = { commit ->
                                            val cellToCommit = dropCellRef[0] ?: previewDropCell
                                            if (interactionState.draggingId == savedItem.id) {
                                                applyInteractionState(interactionState.endDrag(savedItem.id))
                                                previewDropCell = null
                                                dropCellRef[0] = null
                                            }
                                            if (commit && cellToCommit != null) {
                                                val latest = repository.state.value
                                                val targetPage = resolveTargetPageIndex(latest.pages, page.id)
                                                val allowDirect = !latest.editMode && savedItem.type != ComponentType.APP_WIDGET
                                                if (targetPage >= 0 && canCommitLayout(latest.editMode || allowDirect, latest.advancedConfig.layoutLocked)) {
                                                    repository.placeComponentInPageGrid(
                                                        pageIndex = targetPage,
                                                        movedId = savedItem.id,
                                                        targetCol = cellToCommit.first,
                                                        targetRow = cellToCommit.second,
                                                        availableWidthDp = availableWidthDp,
                                                        fontScale = density.fontScale
                                                    )
                                                }
                                            }
                                        },
                                        onStartResize = {
                                            resizeStartSpanY = savedItem.id to placement.spanY
                                            applyInteractionState(interactionState.startResize(savedItem.id))
                                        },
                                        onPreviewSpan = { newSpanX, newSpanY ->
                                            if (resizeStartSpanY?.first != savedItem.id) {
                                                resizeStartSpanY = savedItem.id to placement.spanY
                                            }
                                            if (interactionState.resizingId != savedItem.id) {
                                                applyInteractionState(interactionState.startResize(savedItem.id))
                                            }
                                            liveSpanOverride = savedItem.id to (newSpanX to newSpanY)
                                        },
                                        onCommitSpan = { newSpanX, newSpanY ->
                                            val baseSpanY = resizeStartSpanY?.takeIf { it.first == savedItem.id }?.second
                                                ?: placement.spanY
                                            applyInteractionState(interactionState.endResize(savedItem.id))
                                            if (liveSpanOverride?.first == savedItem.id) liveSpanOverride = null
                                            if (resizeStartSpanY?.first == savedItem.id) resizeStartSpanY = null
                                            val latest = repository.state.value
                                            val targetPage = resolveTargetPageIndex(latest.pages, page.id)
                                            if (targetPage >= 0 && canCommitLayout(latest.editMode, latest.advancedConfig.layoutLocked)) {
                                                repository.updateComponent(targetPage, savedItem.id) { comp ->
                                                    commitGridResizeSpan(
                                                        comp = comp,
                                                        baseSpanY = baseSpanY,
                                                        newSpanX = newSpanX,
                                                        newSpanY = newSpanY,
                                                        gridColumns = metrics.columns
                                                    )
                                                }
                                            }
                                        },
                                        onCancelSpan = {
                                            applyInteractionState(interactionState.endResize(savedItem.id))
                                            if (liveSpanOverride?.first == savedItem.id) liveSpanOverride = null
                                            if (resizeStartSpanY?.first == savedItem.id) resizeStartSpanY = null
                                        },
                                        onRemoveByTrash = {
                                            if (interactionState.draggingId == savedItem.id) {
                                                applyInteractionState(interactionState.endDrag(savedItem.id))
                                                previewDropCell = null
                                                dropCellRef[0] = null
                                            }
                                            val direct = !repository.state.value.editMode && savedItem.type != ComponentType.APP_WIDGET
                                            val trash = pageDragTrash
                                            if (trash != null) trash.requestDeleteConfirmation(page.id, savedItem, direct)
                                            else removeDraggedCardWithToast(commandContext, repository, page.id, savedItem, direct)
                                        }
                                    ) {
                                        CompositionLocalProvider(
                                            LocalFolderItemInteraction provides if (canDirectDrag) interaction else null
                                        ) {
                                            RenderComponentItem(
                                                item = savedItem,
                                                pageIndex = pageIndex,
                                                repository = repository,
                                                systemController = systemController,
                                                widgetHostManager = widgetHostManager,
                                                isEditMode = isEditMode,
                                                isSelected = selectedId == savedItem.id,
                                                onBrightnessAdjusting = onBrightnessAdjusting,
                                                onRequestClose = onRequestClose,
                                                onOpenMainApp = onOpenMainApp,
                                                onOpenEditDialog = onOpenEditDialog,
                                                onOpenBottomNineKeyBar = onOpenBottomNineKeyBar,
                                                onOpenAddComponent = onOpenAddComponent
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (isEditMode) {
                    Spacer(Modifier.height(dockBottomClearance + 28.dp))
                }
            }
        }
    }
}

@Composable
private fun PageGridComponentSlot(
    placement: PageGridPlacement,
    metrics: PageGridMetrics,
    canvasWidthDp: Float,
    isEditMode: Boolean,
    animateTransitions: Boolean,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onEnterEditMode: () -> Unit,
    onOpenEditDialog: () -> Unit,
    dragOutsideEdit: Boolean = false,
    onStationaryLongPress: (() -> Unit)? = null,
    onStartReorder: () -> Unit,
    onDragPreviewDp: (Float, Float) -> Unit,
    onFinishReorder: (commit: Boolean) -> Unit,
    onStartResize: () -> Unit,
    onPreviewSpan: (Int, Int) -> Unit,
    onCommitSpan: (Int, Int) -> Unit,
    onCancelSpan: () -> Unit,
    onRemoveByTrash: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val palette = LocalPanelPalette.current
    val layoutLocked = LocalLayoutLocked.current
    val effectiveEditMode = isEditMode && !layoutLocked
    val dragEnabled = effectiveEditMode || (dragOutsideEdit && !layoutLocked)
    val dragViewport = LocalEditDragViewport.current
    val dragTrash = LocalCardDragTrashState.current

    val currentPlacement by rememberUpdatedState(placement)
    val currentMetrics by rememberUpdatedState(metrics)
    val currentEditMode by rememberUpdatedState(effectiveEditMode)
    val currentDragOutsideEdit by rememberUpdatedState(dragOutsideEdit && !layoutLocked)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentOnEnterEditMode by rememberUpdatedState(onEnterEditMode)
    val currentOnStationaryLongPress by rememberUpdatedState(onStationaryLongPress)
    val currentOnStartReorder by rememberUpdatedState(onStartReorder)
    val currentOnDragPreviewDp by rememberUpdatedState(onDragPreviewDp)
    val currentOnFinishReorder by rememberUpdatedState(onFinishReorder)
    val currentOnStartResize by rememberUpdatedState(onStartResize)
    val currentOnPreviewSpan by rememberUpdatedState(onPreviewSpan)
    val currentOnCommitSpan by rememberUpdatedState(onCommitSpan)
    val currentOnCancelSpan by rememberUpdatedState(onCancelSpan)
    val currentOnRemoveByTrash by rememberUpdatedState(onRemoveByTrash)
    val currentViewport by rememberUpdatedState(dragViewport)

    var isDragging by remember(placement.id) { mutableStateOf(false) }
    var isHoldArmed by remember(placement.id) { mutableStateOf(false) }
    var dragOriginPx by remember(placement.id) { mutableStateOf(Offset.Zero) }
    var dragDeltaPx by remember(placement.id) { mutableStateOf(Offset.Zero) }
    var dragScrollStart by remember(placement.id) { mutableFloatStateOf(0f) }

    var isResizing by remember(placement.id) { mutableStateOf(false) }
    var resizeStartSpan by remember(placement.id) { mutableStateOf(placement.spanX to placement.spanY) }
    var resizeAccumPx by remember(placement.id) { mutableStateOf(Offset.Zero) }

    val pageActive = if (isDragging || isResizing || isHoldArmed) LocalPageViewportActive.current else true
    LaunchedEffect(pageActive, isEditMode, dragOutsideEdit, layoutLocked) {
        if (!pageActive || layoutLocked || (!isEditMode && !dragOutsideEdit)) {
            if (isDragging) { currentOnFinishReorder(false); dragTrash?.cancelDrag() }
            currentViewport?.end()
            isHoldArmed = false
            isDragging = false
            dragDeltaPx = Offset.Zero
        }
    }
    LaunchedEffect(pageActive, isEditMode, isSelected, layoutLocked) {
        if (!pageActive || layoutLocked || !isEditMode || !isSelected) {
            if (isResizing) currentOnCancelSpan()
            isResizing = false; resizeAccumPx = Offset.Zero
        }
    }
    DisposableEffect(placement.id) {
        onDispose {
            isHoldArmed = false
            if (isDragging) {
                currentViewport?.end()
                dragTrash?.cancelDrag()
                currentOnFinishReorder(false)
            }
            if (isResizing) {
                currentOnCancelSpan()
            }
        }
    }
    val dragTargetCoords = remember(placement.id) { arrayOfNulls<LayoutCoordinates>(1) }

    val reorderAnimMs = palette.themeConfig.resolvedCardReorderMs()
    val reorderStyle = palette.themeConfig.moduleAnimations.cardReorderStyle
    val animateSlot = animateTransitions && reorderAnimMs > 0
    val targetOffsetPx = Offset(with(density) { placement.xDp.dp.toPx() }, with(density) { placement.yDp.dp.toPx() })
    val targetWidthPx = with(density) { placement.widthDp.dp.toPx() }
    val targetHeightPx = with(density) { placement.heightDp.dp.toPx() }
    val motionController = rememberCardSlotMotionController(
        key = placement.id,
        initialOffsetPx = targetOffsetPx,
        targetOffsetPx = targetOffsetPx,
        isDragging = isDragging,
        isResizing = isResizing,
        animateMoves = animateSlot,
        animMs = reorderAnimMs,
        style = reorderStyle,
        holdArmed = isHoldArmed
    )
    val animatedWidthState = if (animateSlot) animateFloatAsState(
        targetValue = targetWidthPx,
        animationSpec = if (isResizing) snap() else MotionTokens.cardSettleSpring(reorderAnimMs, reorderStyle),
        label = "grid-slot-width"
    ) else null
    val animatedHeightState = if (animateSlot) animateFloatAsState(
        targetValue = targetHeightPx,
        animationSpec = if (isResizing) snap() else MotionTokens.cardSettleSpring(reorderAnimMs, reorderStyle),
        label = "grid-slot-height"
    ) else null

    val maxCanvasXPx = with(density) { (canvasWidthDp - placement.widthDp).coerceAtLeast(0f).dp.toPx() }
    val currentMaxCanvasXPx by rememberUpdatedState(maxCanvasXPx)

    if (isDragging) {
        val animatedTargetPx by animateOffsetAsState(
            targetValue = targetOffsetPx,
            animationSpec = if (!animateSlot) snap() else MotionTokens.cardOffsetSpring(reorderAnimMs, reorderStyle),
            label = "grid-drop-placeholder"
        )
        CardDropPlaceholder(
            offsetProvider = { IntOffset(animatedTargetPx.x.roundToInt(), animatedTargetPx.y.roundToInt()) },
            widthPx = { targetWidthPx.roundToInt() },
            heightPx = { targetHeightPx.roundToInt() },
            accentColor = palette.accent,
            fillAlpha = 0.14f
        )
    }

    val dragGestureModifier = Modifier.cardSlotDragGesture(
        itemId = placement.id,
        enabled = dragEnabled,
        isEditMode = effectiveEditMode,
        hasHoldMenu = !effectiveEditMode && onStationaryLongPress != null,
        coordinatesHolder = dragTargetCoords,
        callbacks = CardSlotDragCallbacks(
            onHoldArmedChange = { isHoldArmed = it },
            onPointerDown = { motionController.snapToCurrent() },
            onTap = { currentOnSelect() },
            onStationaryLongPress = { currentOnStationaryLongPress?.invoke() },
            onDragStart = { point ->
                if (!currentEditMode && !currentDragOutsideEdit) return@CardSlotDragCallbacks
                if (currentEditMode) currentOnSelect()
                isDragging = true
                dragOriginPx = Offset(
                    with(density) { currentPlacement.xDp.dp.toPx() },
                    with(density) { currentPlacement.yDp.dp.toPx() }
                )
                dragDeltaPx = Offset.Zero
                dragScrollStart = currentViewport?.consumedScroll ?: 0f
                dragTargetCoords[0]?.takeIf { it.isAttached }?.localToRoot(point)?.let {
                    currentViewport?.begin(it)
                }
                if (currentOnRemoveByTrash != null) {
                    val label = currentPlacement.item.title.ifBlank { currentPlacement.item.type.label }
                    dragTrash?.beginCardDrag(label, dragTargetCoords[0], point)
                }
                currentOnStartReorder()
            },
            onDrag = { change, dragAmount ->
                if (!isDragging) return@CardSlotDragCallbacks
                change.consume()
                currentViewport?.moveBy(dragAmount)
                dragTrash?.takeIf { currentOnRemoveByTrash != null }
                    ?.trackCardMove(dragTargetCoords[0], change.position, dragAmount)
                dragDeltaPx += dragAmount
                val scrollDelta = (currentViewport?.consumedScroll ?: 0f) - dragScrollStart
                val clamped = clampDraggedPixelOffset(dragOriginPx, dragDeltaPx, scrollDelta, currentMaxCanvasXPx)
                if (dragTrash?.isHoveringTrash != true) currentOnDragPreviewDp(
                    with(density) { clamped.x.toDp().value }, with(density) { clamped.y.toDp().value }
                )
            },
            onDragEnd = {
                val removeCb = currentOnRemoveByTrash
                if (removeCb != null && dragTrash?.consumeDropOnTrash() == true) {
                    currentViewport?.end(); isDragging = false; dragDeltaPx = Offset.Zero
                    removeCb(); return@CardSlotDragCallbacks
                }
                val scrollDelta = (currentViewport?.consumedScroll ?: 0f) - dragScrollStart
                val fingerOffset = clampDraggedPixelOffset(dragOriginPx, dragDeltaPx, scrollDelta, currentMaxCanvasXPx)
                if (isDragging) {
                    currentOnDragPreviewDp(
                        with(density) { fingerOffset.x.toDp().value },
                        with(density) { fingerOffset.y.toDp().value }
                    )
                }
                motionController.seedDragOffset(fingerOffset)
                currentViewport?.end()
                isDragging = false
                dragDeltaPx = Offset.Zero
                currentOnFinishReorder(true)
            },
            onDragCancel = {
                val scrollDelta = (currentViewport?.consumedScroll ?: 0f) - dragScrollStart
                val fingerOffset = clampDraggedPixelOffset(dragOriginPx, dragDeltaPx, scrollDelta, currentMaxCanvasXPx)
                motionController.seedDragOffset(fingerOffset)
                currentViewport?.end(); dragTrash?.cancelDrag()
                isDragging = false
                dragDeltaPx = Offset.Zero
                currentOnFinishReorder(false)
            }
        )
    )

    Box(
        modifier = Modifier
            .offset {
                val offset = if (isDragging) {
                    clampDraggedPixelOffset(
                        dragOriginPx, dragDeltaPx, (currentViewport?.consumedScroll ?: 0f) - dragScrollStart, maxCanvasXPx
                    )
                } else {
                    motionController.currentOffsetPx
                }
                IntOffset(offset.x.roundToInt(), offset.y.roundToInt())
            }
            .layout { measurable, _ ->
                // Read animated bounds in layout phase so size animations never recompose children.
                val w = (animatedWidthState?.value ?: targetWidthPx).roundToInt().coerceAtLeast(1)
                val h = (animatedHeightState?.value ?: targetHeightPx).roundToInt().coerceAtLeast(1)
                val placeable = measurable.measure(Constraints.fixed(w, h))
                layout(w, h) { placeable.placeRelative(0, 0) }
            }
            .zIndex(if (isDragging || isResizing || isHoldArmed) 3f else if (isSelected) 1.5f else 0f)
            .cardPickupVisuals(
                motionController, placement.item.rotationDeg.toFloat(),
                isDragging = isDragging || isHoldArmed, alwaysAttachLayer = effectiveEditMode
            )
            .then(if (dragEnabled && !effectiveEditMode) dragGestureModifier else Modifier)
    ) {
        CardSlotBodyLayer(
            item = placement.item,
            widthDp = placement.widthDp,
            heightDp = placement.heightDp,
            isEditMode = effectiveEditMode,
            content = content
        )

        if (effectiveEditMode) {
            Box(
                modifier = Modifier
                    .then(cardEditDragTarget(placement.item))
                    .then(dragGestureModifier)
            ) {
                ContainerDragHint(placement.item)
            }

            if (isSelected) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .border(2.dp, palette.accent, RoundedCornerShape(10.dp))
                )

                // 右下角拖拽缩放手柄：可直接拖拽调整卡片占用 N列 × M行 多格跨度
                val handleSpec = resolveCardResizeHandleSpec(placement.widthDp, placement.heightDp)
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = handleSpec.cornerOutwardOffsetDp.dp, y = handleSpec.cornerOutwardOffsetDp.dp)
                        .size(handleSpec.cornerSizeDp.dp)
                        .semantics { contentDescription = "拖动调整网格卡片跨度" }
                        .ownPanelScrollGestures(true, lockFromDown = true)
                        .pointerInput(placement.id) {
                            detectDragGestures(
                                onDragStart = {
                                    isResizing = true
                                    resizeStartSpan = currentPlacement.spanX to currentPlacement.spanY
                                    resizeAccumPx = Offset.Zero
                                    currentOnStartResize()
                                },
                                onDragEnd = {
                                    val pitchXPx = with(density) {
                                        (currentMetrics.cellWidthDp + currentMetrics.itemGapDp).coerceAtLeast(16f).dp.toPx()
                                    }
                                    val pitchYPx = with(density) {
                                        (currentMetrics.cellHeightDp + currentMetrics.rowGapDp).coerceAtLeast(16f).dp.toPx()
                                    }
                                    val (endX, endY) = resizedPageGridSpan(
                                        startSpanX = resizeStartSpan.first,
                                        startSpanY = resizeStartSpan.second,
                                        dxPx = resizeAccumPx.x,
                                        dyPx = resizeAccumPx.y,
                                        pitchXPx = pitchXPx,
                                        pitchYPx = pitchYPx,
                                        maxColumns = currentMetrics.columns
                                    )
                                    isResizing = false
                                    resizeAccumPx = Offset.Zero
                                    currentOnCommitSpan(endX, endY)
                                },
                                onDragCancel = {
                                    isResizing = false
                                    resizeAccumPx = Offset.Zero
                                    currentOnCancelSpan()
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    resizeAccumPx += dragAmount
                                    val pitchXPx = with(density) {
                                        (currentMetrics.cellWidthDp + currentMetrics.itemGapDp).coerceAtLeast(16f).dp.toPx()
                                    }
                                    val pitchYPx = with(density) {
                                        (currentMetrics.cellHeightDp + currentMetrics.rowGapDp).coerceAtLeast(16f).dp.toPx()
                                    }
                                    val (liveX, liveY) = resizedPageGridSpan(
                                        startSpanX = resizeStartSpan.first,
                                        startSpanY = resizeStartSpan.second,
                                        dxPx = resizeAccumPx.x,
                                        dyPx = resizeAccumPx.y,
                                        pitchXPx = pitchXPx,
                                        pitchYPx = pitchYPx,
                                        maxColumns = currentMetrics.columns
                                    )
                                    currentOnPreviewSpan(liveX, liveY)
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    CardResizeGripMark(palette.accent)
                }

                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = 3.dp, y = 3.dp),
                    shape = RoundedCornerShape(5.dp),
                    color = palette.accent.copy(alpha = 0.90f)
                ) {
                    Text(
                        text = "${placement.spanX}×${placement.spanY}",
                        color = palette.onAccent,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }
        }
    }
}
