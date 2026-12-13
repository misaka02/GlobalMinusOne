package com.example.globalminusone.ui.panel.container

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import android.widget.Toast
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.data.*
import kotlin.math.ceil
import kotlin.math.roundToInt
import com.example.globalminusone.data.policy.CONTAINER_VIEWPORT_MAX_DP
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.policy.ContainerGridChildBounds
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MAX_GRID_GAP_DP
import com.example.globalminusone.data.MIN_GRID_GAP_DP
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.policy.containerEditingMode
import com.example.globalminusone.data.policy.containerGridChildBounds
import com.example.globalminusone.data.policy.containerGridContentWidthDp
import com.example.globalminusone.data.policy.containerIconSizeDp
import com.example.globalminusone.data.policy.containerIconVerticalSpacing
import com.example.globalminusone.data.policy.containerPopupAdaptiveReferenceInnerWidthDp
import com.example.globalminusone.data.policy.containerPopupColumns
import com.example.globalminusone.data.policy.containerRowGapDp
import com.example.globalminusone.data.policy.isContainerGridIconItem
import com.example.globalminusone.data.isContainerType
import com.example.globalminusone.data.policy.isSingleIconLauncherItem
import com.example.globalminusone.data.policy.measureFreeContainerChildren
import com.example.globalminusone.data.policy.resolveContainerGridDropPlacements
import com.example.globalminusone.data.policy.resolveContainerViewportHeightPx
import com.example.globalminusone.ui.panel.editor.CardDestructiveAction
import com.example.globalminusone.ui.panel.editor.CardDestructiveRequest
import com.example.globalminusone.ui.panel.editor.ConfirmationWriteResult
import com.example.globalminusone.ui.panel.editor.confirmCardDestructiveAction
import com.example.globalminusone.ui.panel.cards.AppContextActionSheetHost
import com.example.globalminusone.ui.panel.cards.AppContextSheetAction
import com.example.globalminusone.ui.panel.cards.AppContextSheetModel
import com.example.globalminusone.ui.panel.cards.CardInlineSubViewRequest
import com.example.globalminusone.ui.panel.cards.CardLayoutActions
import com.example.globalminusone.ui.panel.cards.CardLayoutSnapshot
import com.example.globalminusone.ui.panel.cards.buildCardInlineSubViewModel
import com.example.globalminusone.ui.panel.layout.FreeLayoutComponentSlot
import com.example.globalminusone.ui.panel.cards.LocalCardColors
import com.example.globalminusone.ui.panel.cards.LocalContainerGridIconCell
import com.example.globalminusone.ui.panel.editor.LocalEditDragViewport
import com.example.globalminusone.ui.panel.gesture.LocalPanelGestureOwnership
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.gesture.LocalPanelScrollTarget
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.canCommitLayout
import com.example.globalminusone.ui.panel.cards.cardLayoutSnapshot
import com.example.globalminusone.ui.panel.editor.cardLongPressToEdit
import com.example.globalminusone.ui.panel.gesture.commitCardGeometry
import com.example.globalminusone.ui.panel.gesture.commitContainerGridChildResize
import com.example.globalminusone.ui.panel.gesture.containerPanelScroll
import com.example.globalminusone.ui.panel.cards.isAppContextMenuCardType
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.cards.rememberCardLayoutActions
import com.example.globalminusone.ui.panel.gesture.rememberContainerScrollRoute
import com.example.globalminusone.ui.panel.editor.rememberEditDragViewport
import com.example.globalminusone.ui.panel.gesture.shouldEnableChildHorizontalScroll
import com.example.globalminusone.ui.panel.gesture.stableContentExtent

@Composable
internal fun NestedContainerComponents(
    container: ComponentItem,
    pageIndex: Int,
    state: GlobalMinusOneState,
    repository: MinusOneRepository,
    onOpenEditDialog: (ComponentItem) -> Unit,
    content: @Composable (ComponentItem) -> Unit
) {
    NestedContainerContent(container, pageIndex, state.cardLayoutSnapshot(), rememberCardLayoutActions(repository),
        onOpenEditDialog, content)
}

@Composable
internal fun NestedContainerContent(
    container: ComponentItem, pageIndex: Int, state: CardLayoutSnapshot, layoutActions: CardLayoutActions,
    onOpenEditDialog: (ComponentItem) -> Unit,
    content: @Composable (ComponentItem) -> Unit
) {
    val density = LocalDensity.current
    val folderEditing = LocalFolderEditing.current
    val folderEditAction = LocalFolderEditAction.current
    val openFolderProperties = LocalFolderOpenProperties.current
    val folderReturn = LocalFolderReturnState.current
    val openProperties: (ComponentItem) -> Unit = openFolderProperties ?: onOpenEditDialog
    val editing = containerEditingMode(state.editMode, if (folderEditAction != null) folderEditing else null,
        state.layoutLocked)
    val expansion = compactCurtainFractions(container.containerComponents)
    val scroll = rememberScrollState()
    val horizontalScroll = rememberScrollState()
    val scrollRoute = rememberContainerScrollRoute(scroll)
    val context = LocalContext.current
    var activeId by remember(container.id) { mutableStateOf<String?>(null) }
    var previewDropCell by remember(container.id) { mutableStateOf<Pair<Int, Int>?>(null) }
    val dropCellRef = remember(container.id) { arrayOfNulls<Pair<Int, Int>>(1) }
    var quickMenuChildId by remember(container.id) { mutableStateOf<String?>(null) }
    var quickMenuSubView by remember(container.id) { mutableStateOf("") }
    val childAnchorBounds = remember(container.id) { mutableMapOf<String, Rect>() }
    val currentPageId = state.pages.getOrNull(pageIndex)?.id.orEmpty()
    LaunchedEffect(state.layoutLocked, quickMenuChildId) {
        if (state.layoutLocked) {
            activeId = null
            previewDropCell = null
            dropCellRef[0] = null
            quickMenuChildId = null
            quickMenuSubView = ""
        } else if (quickMenuChildId == null) {
            quickMenuSubView = ""
        }
    }
    val grid = container.containerLayout == ContainerLayoutType.GRID
    val iconColumns = if (LocalContainerPopupId.current == container.id && !editing && activeId == null) {
        containerPopupColumns(container, gridColumns = state.gridColumns)
    } else {
        container.containerColumns.coerceIn(1, 8)
    }
    // The viewport stays finite; child geometry is independent of that viewport.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = state.gridColumns.coerceIn(8, 64)
        val viewportWidthPx = (if (constraints.hasBoundedWidth) constraints.maxWidth.toFloat() else with(density) { 320.dp.toPx() }).coerceAtLeast(columns.toFloat())
        val pageWidthDp = if (grid) containerGridContentWidthDp(container, with(density) { viewportWidthPx.toDp().value }, iconColumns)
            else with(density) { viewportWidthPx.toDp().value }
        val pageWidthPx = with(density) { pageWidthDp.dp.toPx() }
        val stepX = pageWidthPx / columns
        val stepY = if (state.heightUnitDp > 0) with(density) { state.heightUnitDp.dp.toPx() } else stepX
        val stepYDpValue = with(density) { stepY.toDp().value }
        val insideOwnPopup = LocalContainerPopupId.current == container.id
        val adaptiveRefWidthDp = if (grid && insideOwnPopup && !editing && activeId == null) {
            containerPopupAdaptiveReferenceInnerWidthDp(
                item = container,
                availableWidthDp = 1200f,
                gridColumns = columns
            )
        } else 0f
        val fallbackViewportPx = with(density) { CONTAINER_VIEWPORT_MAX_DP.dp.toPx() }
        val screenHeightPx = with(density) { LocalConfiguration.current.screenHeightDp.coerceIn(480, 2000).dp.toPx() }
        val viewportHeightPx = resolveContainerViewportHeightPx(
            hasBoundedHeight = constraints.hasBoundedHeight,
            maxConstraintHeightPx = constraints.maxHeight.toFloat(),
            insideOwnPopup = insideOwnPopup,
            screenHeightPx = screenHeightPx,
            maxFallbackPx = fallbackViewportPx
        )
        val resolvedRowGap = containerRowGapDp(container)
        val ordered = remember(
            container.containerComponents,
            grid,
            activeId,
            previewDropCell,
            columns,
            pageWidthDp,
            stepYDpValue,
            state.heightUnitDp,
            density.fontScale,
            iconColumns,
            expansion,
            container.containerItemGapDp,
            container.containerItemSizeDp,
            container.containerIconSizeDp,
            resolvedRowGap,
            container.containerItemPaddingVerticalDp,
            container.containerIconLabelGapDp
        ) {
            val dragId = activeId
            val cell = previewDropCell
            if (grid && dragId != null && cell != null) {
                resolveContainerGridDropPlacements(
                    children = container.containerComponents,
                    columns = columns,
                    widthDp = pageWidthDp,
                    stepYDp = stepYDpValue,
                    configuredHeightUnitDp = state.heightUnitDp,
                    fontScale = density.fontScale,
                    iconColumns = iconColumns,
                    compactExpansion = expansion,
                    itemGapDp = container.containerItemGapDp,
                    itemSizeDp = container.containerItemSizeDp,
                    iconSizeDp = container.containerIconSizeDp,
                    rowGapDp = resolvedRowGap,
                    itemPaddingVerticalDp = container.containerItemPaddingVerticalDp,
                    iconLabelGapDp = container.containerIconLabelGapDp,
                    movedId = dragId,
                    targetCol = cell.first,
                    targetRow = cell.second
                )
            } else {
                container.containerComponents
            }
        }
        val baseGridBounds = remember(
            container.containerComponents,
            grid,
            columns,
            pageWidthDp,
            stepYDpValue,
            state.heightUnitDp,
            density.fontScale,
            iconColumns,
            expansion,
            container.containerItemGapDp,
            container.containerItemSizeDp,
            container.containerIconSizeDp,
            resolvedRowGap,
            container.containerItemPaddingVerticalDp,
            container.containerIconLabelGapDp,
            adaptiveRefWidthDp
        ) {
            if (grid) {
                containerGridChildBounds(
                    container.containerComponents, columns, pageWidthDp, stepYDpValue, state.heightUnitDp,
                    density.fontScale, iconColumns, expansion, container.containerItemGapDp,
                    container.containerItemSizeDp, container.containerIconSizeDp, resolvedRowGap,
                    container.containerItemPaddingVerticalDp, container.containerIconLabelGapDp,
                    wReferenceWidthDp = adaptiveRefWidthDp
                ).associateBy { it.item.id }
            } else emptyMap()
        }
        val gridBounds = remember(
            ordered,
            grid,
            columns,
            pageWidthDp,
            stepYDpValue,
            state.heightUnitDp,
            density.fontScale,
            iconColumns,
            expansion,
            container.containerItemGapDp,
            container.containerItemSizeDp,
            container.containerIconSizeDp,
            resolvedRowGap,
            container.containerItemPaddingVerticalDp,
            container.containerIconLabelGapDp,
            adaptiveRefWidthDp
        ) {
            if (grid) {
                containerGridChildBounds(
                    ordered, columns, pageWidthDp, stepYDpValue, state.heightUnitDp,
                    density.fontScale, iconColumns, expansion, container.containerItemGapDp,
                    container.containerItemSizeDp, container.containerIconSizeDp, resolvedRowGap,
                    container.containerItemPaddingVerticalDp, container.containerIconLabelGapDp,
                    wReferenceWidthDp = adaptiveRefWidthDp
                ).associateBy { it.item.id }
            } else emptyMap()
        }
        val arranged = remember(gridBounds, columns, stepX, stepY, density.density) {
            gridBounds.mapValues { (_, bounds) ->
                bounds.item.copy(
                    x = (bounds.x * density.density / stepX).roundToInt(),
                    y = (bounds.y * density.density / stepY).roundToInt(),
                    w = ceil(bounds.width * density.density / stepX).toInt().coerceIn(1, columns),
                    h = ceil(bounds.height * density.density / stepY).toInt().coerceAtLeast(1)
                )
            }
        }
        val positionedChildren = remember(
            grid,
            arranged,
            container.containerComponents,
            columns,
            pageWidthPx,
            stepYDpValue,
            state.heightUnitDp,
            density.fontScale,
            expansion
        ) {
            if (grid) arranged else measureFreeContainerChildren(
                container.containerComponents,
                columns,
                with(density) { pageWidthPx.toDp().value },
                stepYDpValue,
                state.heightUnitDp,
                density.fontScale,
                expansion
            ).associateBy { it.id }
        }
        val childRows = remember(positionedChildren) { positionedChildren.mapValues { it.value.h } }
        val rows = (positionedChildren.values.maxOfOrNull { it.y + it.h } ?: 1).coerceAtLeast(1)
        var dragCanvasEnd by remember(container.id) { mutableFloatStateOf(0f) }
        val dragViewport = rememberEditDragViewport(scrollBy = { scroll.scrollBy(it) }, growDown = { delta ->
            if (scroll.value >= scroll.maxValue - 2) dragCanvasEnd = maxOf(dragCanvasEnd, scroll.value + viewportHeightPx + delta + stepY * 3)
        })
        LaunchedEffect(dragViewport.pointer == null) { if (dragViewport.pointer == null) dragCanvasEnd = 0f }
        // Preserve a scrolled drag canvas without inflating every short folder to the 480dp limit.
        val extraEditGridPx = if (grid && (editing || activeId != null)) with(density) { 84.dp.toPx() } else 0f
        val contentHeightPx = if (grid) ((gridBounds.values.maxOfOrNull { it.y + it.height } ?: 1f) * density.density + extraEditGridPx) else rows * stepY
        val effectiveViewportPx = minOf(contentHeightPx, viewportHeightPx)
        val canvasHeightPx by remember(scroll, dragCanvasEnd, contentHeightPx, effectiveViewportPx) {
            derivedStateOf {
                maxOf(dragCanvasEnd, stableContentExtent(contentHeightPx, scroll.value, effectiveViewportPx))
            }
        }
        val canvasHeightDp = with(density) { canvasHeightPx.toDp() }
        val viewportMaxHeight = with(density) { viewportHeightPx.toDp() }
        // Hold confirmation changes ownership before the release/menu or drag callback.
        // Keep the scroll/pointer nodes mounted across that transition; the confirmed
        // child detector consumes movement, so native scrolling yields without a restart.
        val viewport = Modifier.heightIn(max = viewportMaxHeight).containerPanelScroll(scrollRoute, enabled = true)
        Box(Modifier.fillMaxWidth().onGloballyPositioned { dragViewport.bounds = it.boundsInRoot() }.then(viewport).ownPanelScrollGestures(true, canScrollVertically = { dy -> if (dy < 0f) scroll.canScrollForward else scroll.canScrollBackward })) {
            val canScrollHorizontally = shouldEnableChildHorizontalScroll(grid, horizontalScroll.maxValue)
            val horizontalScrollEnabled = shouldEnableChildHorizontalScroll(
                allowed = grid,
                maxValue = horizontalScroll.maxValue,
                exclusiveBlocked = LocalPanelGestureOwnership.current.exclusiveHorizontalActive
            )
            Box(Modifier.fillMaxWidth().ownPanelScrollGestures(canScrollHorizontally,
                axis = PanelGestureAxis.Horizontal).horizontalScroll(horizontalScroll, enabled = horizontalScrollEnabled)) {
            Box(Modifier.width(pageWidthDp.dp).height(canvasHeightDp)) {
                if (grid && (editing || activeId != null)) {
                    val cellColor = LocalPanelPalette.current.textSecondary.copy(alpha = 0.16f)
                    val dropHighlight = LocalPanelPalette.current.accent
                    Canvas(Modifier.fillMaxSize()) {
                        val slots = iconColumns.coerceIn(1, 8)
                        val gapPx = container.containerItemGapDp.coerceIn(MIN_GRID_GAP_DP, MAX_GRID_GAP_DP).dp.toPx()
                        val rowGapPx = resolvedRowGap.dp.toPx()
                        val cellWidthPx = ((pageWidthPx - gapPx * (slots - 1)) / slots).coerceAtLeast(16f)
                        val defaultCellHeightPx = (baseGridBounds.values.firstOrNull()?.height ?: 74f) * density.density
                        val pitchXPx = (cellWidthPx + gapPx).coerceAtLeast(8.dp.toPx())
                        val pitchYPx = (defaultCellHeightPx + rowGapPx).coerceAtLeast(12.dp.toPx())
                        val totalGridRows = maxOf(
                            (baseGridBounds.values.maxOfOrNull { it.row + it.spanRows } ?: 0) + 1,
                            (previewDropCell?.second ?: 0) + 2,
                            2
                        )
                        val strokeW = 1.dp.toPx()
                        val radius = 8.dp.toPx()
                        for (r in 0 until totalGridRows) {
                            val rowEntries = baseGridBounds.values.filter { it.row == r }
                            val top = rowEntries.minOfOrNull { it.y * density.density } ?: (r * pitchYPx)
                            val cellH = rowEntries.maxOfOrNull { it.height * density.density } ?: defaultCellHeightPx
                            for (c in 0 until slots) {
                                val left = c * pitchXPx
                                drawRoundRect(
                                    color = cellColor,
                                    topLeft = Offset(left, top),
                                    size = Size(cellWidthPx, cellH),
                                    cornerRadius = CornerRadius(radius, radius),
                                    style = Stroke(width = strokeW)
                                )
                            }
                        }
                    }
                }
                CompositionLocalProvider(LocalEditDragViewport provides dragViewport,
                    LocalPanelScrollTarget provides scrollRoute.target) {
                container.containerComponents.forEachIndexed { index, child -> key(child.id) {
                    val appTarget = isAppContextMenuCardType(child.type) ||
                        com.example.globalminusone.data.policy.isSingleIconLauncherItem(child)
                    val canDirectDragChild = !editing && !state.layoutLocked &&
                        (appTarget || child.type == ComponentType.FOLDER)
                    val interaction = remember(child.id) { FolderItemInteraction() }
                    val shownRows = childRows[child.id] ?: child.h
                    val positioned = positionedChildren[child.id] ?: child
                    val displayed = positioned.copy(h = shownRows)
                    val currentSlotBounds = gridBounds[child.id]
                    CompositionLocalProvider(LocalContainerGridIconCell provides (grid && isContainerGridIconItem(child))) {
                    FreeLayoutComponentSlot(
                        item = displayed, itemIndex = index, pageIndex = pageIndex, gridCols = columns,
                        stepX = stepX, stepY = stepY, pageWidthPx = pageWidthPx,
                        displayBoundsPx = currentSlotBounds?.let { Rect(it.x * density.density, it.y * density.density,
                            (it.x + it.width) * density.density, (it.y + it.height) * density.density) },
                        canvasHeightPx = canvasHeightPx + 12 * stepY, maxResizeRows = 120, isEditMode = editing,
                        isSelected = editing && state.selectedComponentId == child.id,
                        onSelect = {
                            if (editing && state.selectedComponentId == child.id && child.type == ComponentType.FOLDER) {
                                folderReturn?.openNow(child.id)
                            } else {
                                layoutActions.selectComponent(child.id)
                            }
                        },
                        onInteracting = { interacting ->
                            if (interacting) {
                                activeId = child.id
                                if (grid) {
                                    val initCell = (currentSlotBounds?.col ?: 0) to (currentSlotBounds?.row ?: 0)
                                    dropCellRef[0] = initCell
                                    previewDropCell = initCell
                                }
                            } else if (activeId == child.id) {
                                activeId = null
                                previewDropCell = null
                                dropCellRef[0] = null
                            }
                        },
                        onCommitLayout = { x, y, w, h, resizeWidth, resizeHeight ->
                            val latest = layoutActions.current
                            val targetPage = latest.pages.indexOfFirst { it.id == state.pages.getOrNull(pageIndex)?.id }
                            val allowDirectChild = !latest.editMode && !resizeWidth && !resizeHeight &&
                                (appTarget || child.type == ComponentType.FOLDER)
                            if (targetPage >= 0 && canCommitLayout(latest.editMode || allowDirectChild, latest.layoutLocked)) {
                                if (grid && !resizeWidth && !resizeHeight) {
                                    val cellToCommit = dropCellRef[0] ?: previewDropCell
                                    dropCellRef[0] = null
                                    if (cellToCommit != null) {
                                        layoutActions.placeChildInContainerGrid(
                                            pageIndex = targetPage,
                                            containerId = container.id,
                                            movedId = child.id,
                                            targetCol = cellToCommit.first,
                                            targetRow = cellToCommit.second,
                                            widthDp = pageWidthDp,
                                            stepYDp = stepYDpValue,
                                            iconColumns = iconColumns,
                                            fontScale = density.fontScale
                                        )
                                    }
                                } else if (grid && (resizeWidth || resizeHeight)) {
                                    layoutActions.updateComponent(targetPage, child.id) { actual ->
                                        commitContainerGridChildResize(actual, w = w, h = h, resizeWidth = resizeWidth, resizeHeight = resizeHeight)
                                    }
                                } else layoutActions.updateComponent(targetPage, child.id) { actual ->
                                    commitCardGeometry(actual, if (grid) actual.x else x, if (grid) actual.y else (y - (positioned.y - child.y)).coerceAtLeast(0), w, h, resizeWidth, resizeHeight)
                                }
                            }
                        },
                        onOpenEditDialog = { openProperties(child) },
                        onEnterEditMode = { if (folderEditAction != null) folderEditAction() else layoutActions.setEditMode(true); layoutActions.selectComponent(child.id) },
                        dragOutsideEdit = canDirectDragChild,
                        onStationaryLongPress = when {
                            editing -> ({
                                layoutActions.selectComponent(child.id)
                                quickMenuChildId = child.id
                            })
                            canDirectDragChild -> ({
                                if (appTarget) interaction.finishHoldMenu?.invoke()
                                else {
                                    layoutActions.selectComponent(child.id)
                                    quickMenuChildId = child.id
                                }
                            })
                            else -> null
                        },
                        dragReorders = grid, allowResize = !grid || !isContainerGridIconItem(child), animatePlacement = grid,
                        onDragPreviewPx = if (!grid) null else ({ xPx, yPx ->
                            val slots = iconColumns.coerceIn(1, 8)
                            val gapPx = with(density) { container.containerItemGapDp.coerceIn(MIN_GRID_GAP_DP, MAX_GRID_GAP_DP).dp.toPx() }
                            val rowGapPx = with(density) { resolvedRowGap.dp.toPx() }
                            val cellWidthPx = ((pageWidthPx - gapPx * (slots - 1)) / slots).coerceAtLeast(1f)
                            val pitchXPx = (cellWidthPx + gapPx).coerceAtLeast(8f)
                            val spanCols = currentSlotBounds?.spanCols ?: 1
                            val targetCol = (xPx / pitchXPx).roundToInt().coerceIn(0, (slots - spanCols).coerceAtLeast(0))
                            val targetRow = snapContainerGridRow(yPx, baseGridBounds, density.density, rowGapPx)
                            val nextCell = targetCol to targetRow
                            dropCellRef[0] = nextCell
                            if (previewDropCell != nextCell) previewDropCell = nextCell
                        })
                    ) {
                        Box(
                            Modifier.fillMaxSize()
                                .onGloballyPositioned { childAnchorBounds[child.id] = it.boundsInRoot() }
                                .cardLongPressToEdit(
                                key = Triple(container.id, child.id, editing),
                                enabled = !state.layoutLocked && !editing && !appTarget && !child.type.isContainerType(),
                                ignoreOwnedGesture = false,
                                requireIdleOwnership = false
                            ) {
                                layoutActions.selectComponent(child.id)
                                quickMenuChildId = child.id
                            }
                        ) {
                            CompositionLocalProvider(
                                LocalInContainerChild provides true,
                                LocalFolderItemInteraction provides if (canDirectDragChild) interaction else null,
                                LocalFolderGridSpacing provides if (grid && isContainerGridIconItem(child)) containerIconVerticalSpacing(container) else null,
                                LocalFolderIconSizeDp provides if (grid) gridBounds[child.id]?.iconRenderSizeDp
                                    ?: containerIconSizeDp(container) else null
                            ) {
                                content(child)
                            }
                            if (editing && !(grid && isContainerGridIconItem(child))) IconButton(
                                onClick = {
                                    layoutActions.selectComponent(child.id)
                                    quickMenuChildId = child.id
                                },
                                modifier = Modifier.align(Alignment.TopEnd).size(48.dp)
                            ) {
                                Icon(Icons.Rounded.MoreVert, "编辑子卡片：${child.title}", Modifier.size(20.dp)
                                    .background(LocalCardColors.current.iconBackground.copy(alpha = 1f), CircleShape).padding(2.dp),
                                    tint = LocalCardColors.current.textSecondary)
                            }
                        }
                    }
                    }
                } }
                }
            }
            }
        }
        val menuChild = container.containerComponents.firstOrNull { it.id == quickMenuChildId }
        val inlineChildSubModel = menuChild?.let { target ->
            fun runChildDestructive(action: CardDestructiveAction) {
                val req = CardDestructiveRequest(currentPageId, target.id, target.title.ifBlank { "卡片" }, action)
                when (confirmCardDestructiveAction(layoutActions, req)) {
                    ConfirmationWriteResult.APPLIED -> { quickMenuSubView = ""; quickMenuChildId = null }
                    ConfirmationWriteResult.TARGET_CHANGED -> Toast.makeText(context, "目标已变化或布局已锁定，请重新操作", Toast.LENGTH_SHORT).show()
                    ConfirmationWriteResult.WRITE_REJECTED -> Toast.makeText(context, "更改未应用，请重试", Toast.LENGTH_SHORT).show()
                }
            }
            buildCardInlineSubViewModel(
                CardInlineSubViewRequest(
                    subView = quickMenuSubView,
                    item = target,
                    pages = state.pages,
                    layoutLocked = state.layoutLocked,
                    onSaveRename = { nextName ->
                        layoutActions.updateComponent(pageIndex, target.id) { it.copy(title = nextName) }
                        quickMenuSubView = ""; quickMenuChildId = null
                    },
                    onConfirmTransfer = { targetPageId, targetContainerId ->
                        val saved = layoutActions.transferComponent(
                            currentPageId, target.id, targetPageId, targetContainerId, copy = quickMenuSubView != "move"
                        )
                        Toast.makeText(context, if (saved) "已保存到所选位置" else "布局已锁定或目标已失效", Toast.LENGTH_SHORT).show()
                        quickMenuSubView = ""; quickMenuChildId = null
                    },
                    onConfirmDelete = { runChildDestructive(CardDestructiveAction.DELETE) },
                    onConfirmClearChildren = { runChildDestructive(CardDestructiveAction.CLEAR_CHILDREN) },
                    onBack = { quickMenuSubView = "" }
                )
            )
        }
        AppContextActionSheetHost(
            visible = menuChild != null && !state.layoutLocked,
            model = inlineChildSubModel ?: buildNestedChildSheetModel(
                child = menuChild ?: container,
                insideFolder = folderEditAction != null,
                editing = editing,
                canOpenFolder = menuChild?.type == ComponentType.FOLDER && folderReturn != null && !editing,
                onDismiss = { quickMenuChildId = null; quickMenuSubView = "" },
                onAction = { key ->
                    val target = menuChild ?: return@buildNestedChildSheetModel
                    when (key) {
                        "open" -> { quickMenuChildId = null; folderReturn?.openNow(target.id) }
                        "props" -> { quickMenuChildId = null; openProperties(target) }
                        "edit" -> {
                            quickMenuChildId = null
                            val nextEditing = !editing
                            when {
                                folderEditAction == null -> layoutActions.setEditMode(nextEditing)
                                nextEditing -> folderEditAction()
                                else -> folderReturn?.setFolderEditing(container.id, false)
                            }
                            layoutActions.selectComponent(if (nextEditing) target.id else null)
                        }
                        "rename", "copy", "move", "clear", "delete" -> quickMenuSubView = key
                    }
                }
            ),
            onDismiss = { quickMenuChildId = null; quickMenuSubView = "" },
            anchorBoundsInRoot = menuChild?.let { childAnchorBounds[it.id] }
        )
    }
}

private fun buildNestedChildSheetModel(
    child: ComponentItem,
    insideFolder: Boolean,
    editing: Boolean,
    canOpenFolder: Boolean,
    onDismiss: () -> Unit,
    onAction: (String) -> Unit
): AppContextSheetModel {
    val editLabel = when {
        insideFolder && editing -> "完成整理"
        insideFolder -> "整理文件夹"
        editing -> "退出编辑"
        else -> "编辑布局"
    }
    val primary = buildList {
        if (canOpenFolder) add(AppContextSheetAction("打开", Icons.Rounded.Folder) { onDismiss(); onAction("open") })
        add(AppContextSheetAction(editLabel, Icons.Rounded.Edit) { onAction("edit") })
        add(AppContextSheetAction("属性", Icons.Rounded.Tune) { onAction("props") })
    }
    val secondary = listOf(
        AppContextSheetAction("重命名", Icons.Rounded.EditNote) { onAction("rename") },
        AppContextSheetAction("复制到", Icons.Rounded.ContentCopy) { onAction("copy") },
        AppContextSheetAction("移动到", Icons.Rounded.SwapHoriz) { onAction("move") }
    )
    val hasChildren = child.type.isContainerType() && (child.containerComponents.isNotEmpty() || child.containerActions.isNotEmpty())
    val destructive = buildList {
        if (hasChildren) {
            add(AppContextSheetAction("清空子项", Icons.Rounded.DeleteOutline, destructive = true) { onAction("clear") })
        }
        add(AppContextSheetAction("删除卡片", Icons.Rounded.DeleteOutline, destructive = true) { onAction("delete") })
    }
    return AppContextSheetModel(
        title = child.title.ifBlank { child.type.label },
        subtitle = child.type.label,
        primaryTiles = primary,
        secondaryActions = secondary,
        destructiveActions = destructive
    )
}

private fun snapContainerGridRow(
    yPx: Float,
    gridBounds: Map<String, ContainerGridChildBounds>,
    density: Float,
    rowGapPx: Float
): Int {
    val defaultPitchPx = (74f * density + rowGapPx).coerceAtLeast(24f)
    if (gridBounds.isEmpty()) {
        return (yPx / defaultPitchPx).roundToInt().coerceIn(0, 64)
    }
    data class RowSpan(val row: Int, val topPx: Float, val heightPx: Float)
    val rows = gridBounds.values
        .groupBy { it.row }
        .map { (row, entries) ->
            RowSpan(
                row = row,
                topPx = entries.minOf { it.y * density },
                heightPx = entries.maxOf { it.height * density }
            )
        }
        .sortedBy { it.row }
    val last = rows.last()
    val lastBottomThreshold = last.topPx + last.heightPx * 0.65f
    if (yPx > lastBottomThreshold) {
        val pitchPx = (last.heightPx + rowGapPx).coerceAtLeast(defaultPitchPx)
        val extraRows = ((yPx - last.topPx) / pitchPx).roundToInt().coerceAtLeast(1)
        return (last.row + extraRows).coerceIn(0, 64)
    }
    for (i in 0 until rows.size - 1) {
        val prev = rows[i]
        val next = rows[i + 1]
        if (next.row > prev.row + 1 &&
            yPx > prev.topPx + prev.heightPx * 0.65f &&
            yPx < next.topPx - defaultPitchPx * 0.35f
        ) {
            val step = ((yPx - prev.topPx) / defaultPitchPx).roundToInt()
            return (prev.row + step).coerceIn(prev.row + 1, next.row - 1)
        }
    }
    return rows.minByOrNull { kotlin.math.abs(yPx - it.topPx) }?.row?.coerceIn(0, 64) ?: 0
}
