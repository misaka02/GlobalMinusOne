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
import com.example.globalminusone.data.MAX_GRID_GAP_DP
import com.example.globalminusone.data.MIN_GRID_GAP_DP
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
import com.example.globalminusone.ui.panel.cards.ActionSheetAnchorTracker
import com.example.globalminusone.ui.panel.cards.AppContextActionSheetHost
import com.example.globalminusone.ui.panel.cards.AppContextSheetAction
import com.example.globalminusone.ui.panel.cards.AppContextSheetModel
import com.example.globalminusone.ui.panel.cards.CardInlineSubViewRequest
import com.example.globalminusone.ui.panel.cards.CardLayoutActions
import com.example.globalminusone.ui.panel.cards.CardLayoutSnapshot
import com.example.globalminusone.ui.panel.cards.buildCardInlineSubViewModel
import com.example.globalminusone.ui.panel.cards.isLiveContainerAccessible
import com.example.globalminusone.ui.panel.cards.resolveLiveEffectivePageIndex
import com.example.globalminusone.ui.panel.cards.resolveSourcePageId
import com.example.globalminusone.ui.panel.cards.resolveTargetPageIndex
import com.example.globalminusone.ui.panel.cards.updateComponentByPageId
import com.example.globalminusone.ui.panel.layout.FreeLayoutComponentSlot
import com.example.globalminusone.ui.panel.layout.InteractionScrollFloorLatch
import com.example.globalminusone.ui.panel.cards.LocalCardColors
import com.example.globalminusone.ui.panel.cards.LocalContainerGridIconCell
import com.example.globalminusone.ui.panel.editor.LocalEditDragViewport
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.gesture.LocalPanelScrollTarget
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.canCommitLayout
import com.example.globalminusone.ui.panel.editor.cardLongPressToEdit
import com.example.globalminusone.ui.panel.gesture.commitCardGeometry
import com.example.globalminusone.ui.panel.gesture.commitContainerGridChildResize
import com.example.globalminusone.ui.panel.gesture.containerPanelScroll
import com.example.globalminusone.ui.panel.cards.isAppContextMenuCardType
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.gesture.rememberContainerScrollRoute
import com.example.globalminusone.ui.panel.editor.rememberEditDragViewport
import com.example.globalminusone.ui.panel.gesture.shouldEnableChildHorizontalScroll
import com.example.globalminusone.ui.panel.gesture.stableContentExtent
import com.example.globalminusone.ui.panel.LocalFolderReturnState
import com.example.globalminusone.ui.panel.LocalContainerPopupChain
import com.example.globalminusone.ui.panel.LocalContainerPopupId

@Composable
internal fun NestedContainerContent(
    container: ComponentItem, pageIndex: Int, state: CardLayoutSnapshot, layoutActions: CardLayoutActions,
    onOpenEditDialog: (ComponentItem) -> Unit,
    content: @Composable (ComponentItem) -> Unit
) {
    val density = LocalDensity.current
    val folderEditing = LocalFolderEditing.current
    val latestFolderEditing by rememberUpdatedState(folderEditing)
    val folderEditAction = LocalFolderEditAction.current
    val openFolderProperties = LocalFolderOpenProperties.current
    val folderReturn = LocalFolderReturnState.current
    val popupFolderId = LocalContainerPopupId.current
    val popupFolderChain = LocalContainerPopupChain.current
    val openProperties: (ComponentItem) -> Unit = openFolderProperties ?: onOpenEditDialog
    val editing = containerEditingMode(state.editMode, if (folderEditAction != null) folderEditing else null,
        state.layoutLocked)
    val uniqueChildren = remember(container.containerComponents) {
        container.containerComponents.distinctBy { it.id }
    }
    val expansion = compactCurtainFractions(uniqueChildren)
    val scroll = rememberScrollState()
    val horizontalScroll = rememberScrollState()
    val scrollRoute = rememberContainerScrollRoute(scroll)
    val context = LocalContext.current
    var activeId by remember(container.id) { mutableStateOf<String?>(null) }
    val scrollFloorLatch = remember(container.id) { InteractionScrollFloorLatch() }
    var previewDropCell by remember(container.id) { mutableStateOf<Pair<Int, Int>?>(null) }
    val dropCellRef = remember(container.id) { arrayOfNulls<Pair<Int, Int>>(1) }
    var quickMenuChildId by remember(container.id) { mutableStateOf<String?>(null) }
    var quickMenuSubView by remember(container.id) { mutableStateOf("") }
    var quickMenuAnchorBounds by remember(container.id) { mutableStateOf<Rect?>(null) }
    val childAnchorTrackers = remember(container.id) { mutableMapOf<String, ActionSheetAnchorTracker>() }
    val openChildQuickMenu: (String) -> Unit = { childId ->
        quickMenuAnchorBounds = childAnchorTrackers[childId]?.snapshotBoundsInRoot()
        quickMenuChildId = childId
    }
    val closeChildQuickMenu: () -> Unit = {
        quickMenuChildId = null
        quickMenuSubView = ""
        quickMenuAnchorBounds = null
    }
    val liveSourcePageId = resolveSourcePageId(state.pages, pageIndex, container.id)
    val livePageIndex = resolveLiveEffectivePageIndex(state.pages, liveSourcePageId, pageIndex, container.id)
    val containerAccessible = isLiveContainerAccessible(hasLayoutActions = true, effectivePageIndex = livePageIndex)
    val currentPageId = liveSourcePageId.orEmpty()
    val latestPageId by rememberUpdatedState(currentPageId)
    val childIds = remember(uniqueChildren) {
        uniqueChildren.mapTo(HashSet()) { it.id }
    }
    LaunchedEffect(state.layoutLocked, containerAccessible, quickMenuChildId, activeId, childIds) {
        childAnchorTrackers.keys.retainAll(childIds)
        val staleActive = activeId != null && activeId !in childIds
        val staleMenu = quickMenuChildId != null && quickMenuChildId !in childIds
        if (state.layoutLocked || !containerAccessible || staleActive) {
            activeId = null
            scrollFloorLatch.reset()
            previewDropCell = null
            dropCellRef[0] = null
        }
        if (state.layoutLocked || !containerAccessible || staleMenu) {
            closeChildQuickMenu()
        } else if (quickMenuChildId == null) {
            quickMenuSubView = ""
            quickMenuAnchorBounds = null
        }
    }
    if (!containerAccessible) return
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
            uniqueChildren,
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
                    children = uniqueChildren,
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
                uniqueChildren
            }
        }
        val baseGridBounds = remember(
            uniqueChildren,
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
                    uniqueChildren, columns, pageWidthDp, stepYDpValue, state.heightUnitDp,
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
            uniqueChildren,
            columns,
            pageWidthPx,
            stepYDpValue,
            state.heightUnitDp,
            density.fontScale,
            expansion
        ) {
            if (grid) arranged else measureFreeContainerChildren(
                uniqueChildren,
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
        val dragViewport = rememberEditDragViewport(scrollBy = { scroll.scrollBy(it) }, growDown = { delta ->
            if (scroll.value >= scroll.maxValue - 2) {
                scrollFloorLatch.growDragEnd(scroll.value + viewportHeightPx + delta + stepY * 3)
            }
        })
        // Never subscribe canvas height to scroll.value continuously (prevents 120Hz full-container
        // recomposition and canvas stretch/snap-back); capture a one-shot floor only during active drag/resize.
        val isInteracting = activeId != null
        val extraEditGridPx = if (grid && (editing || isInteracting)) with(density) { 84.dp.toPx() } else 0f
        val contentHeightPx = if (grid) ((gridBounds.values.maxOfOrNull { it.y + it.height } ?: 1f) * density.density + extraEditGridPx) else rows * stepY
        val effectiveViewportPx = minOf(contentHeightPx, viewportHeightPx)
        val canvasHeightPx = maxOf(
            scrollFloorLatch.effectiveDragEnd(isInteracting),
            scrollFloorLatch.effectiveFloor(isInteracting),
            stableContentExtent(contentHeightPx, 0, effectiveViewportPx)
        )
        val canvasHeightDp = with(density) { canvasHeightPx.toDp() }
        val viewportMaxHeight = with(density) { viewportHeightPx.toDp() }
        // Hold confirmation changes ownership before the release/menu or drag callback.
        // Keep the scroll/pointer nodes mounted across that transition; the confirmed
        // child detector consumes movement, so native scrolling yields without a restart.
        val viewport = Modifier
            .heightIn(max = viewportMaxHeight)
            .ownPanelScrollGestures(true, canScrollVertically = { dy -> if (dy < 0f) scroll.canScrollForward else scroll.canScrollBackward })
            .containerPanelScroll(scrollRoute, enabled = true)
        Box(Modifier.fillMaxWidth().onGloballyPositioned { if (it.isAttached) dragViewport.bounds = it.boundsInRoot() }.then(viewport)) {
            val canScrollHorizontally = shouldEnableChildHorizontalScroll(grid, horizontalScroll.maxValue)
            Box(Modifier.fillMaxWidth().ownPanelScrollGestures(canScrollHorizontally,
                axis = PanelGestureAxis.Horizontal).horizontalScroll(horizontalScroll, enabled = canScrollHorizontally)) {
            Box(Modifier.width(pageWidthDp.dp).height(canvasHeightDp)) {
                if (grid && (editing || activeId != null)) {
                    val cellColor = LocalPanelPalette.current.textSecondary.copy(alpha = 0.16f)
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
                uniqueChildren.forEachIndexed { index, child -> key(child.id) {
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
                        item = displayed, itemIndex = index, pageIndex = livePageIndex, gridCols = columns,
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
                                scrollFloorLatch.onInteractionChanged(true) {
                                    stableContentExtent(contentHeightPx, scroll.value, effectiveViewportPx)
                                }
                                if (grid) {
                                    val initCell = (currentSlotBounds?.col ?: 0) to (currentSlotBounds?.row ?: 0)
                                    dropCellRef[0] = initCell
                                    previewDropCell = initCell
                                }
                            } else if (activeId == child.id) {
                                activeId = null
                                scrollFloorLatch.onInteractionChanged(false)
                                previewDropCell = null
                                dropCellRef[0] = null
                            }
                        },
                        onCommitLayout = { x, y, w, h, resizeWidth, resizeHeight ->
                            val latest = layoutActions.current
                            val sourcePageId = latestPageId.takeIf { it.isNotBlank() }
                            val targetPage = resolveTargetPageIndex(latest.pages, sourcePageId)
                            val targetValid = targetPage >= 0 && canCommitContainerChildMutation(
                                pages = latest.pages,
                                pageId = sourcePageId,
                                containerId = container.id,
                                childId = child.id,
                                layoutLocked = latest.layoutLocked
                            )
                            val canCommit = canCommitContainerChildLayout(
                                globalEditMode = latest.editMode,
                                folderEditing = if (folderEditAction != null) latestFolderEditing else null,
                                layoutLocked = latest.layoutLocked,
                                isDirectDragEligible = appTarget || child.type == ComponentType.FOLDER,
                                resizeWidth = resizeWidth,
                                resizeHeight = resizeHeight
                            )
                            if (targetValid && canCommit) {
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
                                openChildQuickMenu(child.id)
                            })
                            canDirectDragChild -> ({
                                if (appTarget) interaction.finishHoldMenu?.invoke()
                                else {
                                    layoutActions.selectComponent(child.id)
                                    openChildQuickMenu(child.id)
                                }
                            })
                            else -> null
                        },
                        dragReorders = grid, allowResize = !grid || !isContainerGridIconItem(child), animatePlacement = grid,
                        onDragPreviewPx = if (!grid) null else ({ xPx, yPx ->
                            val gapPx = with(density) { container.containerItemGapDp.coerceIn(MIN_GRID_GAP_DP, MAX_GRID_GAP_DP).dp.toPx() }
                            val rowGapPx = with(density) { resolvedRowGap.dp.toPx() }
                            val nextCell = computeContainerGridDropCell(
                                xPx = xPx,
                                yPx = yPx,
                                iconColumns = iconColumns,
                                spanCols = currentSlotBounds?.spanCols ?: 1,
                                pageWidthPx = pageWidthPx,
                                gapPx = gapPx,
                                rowGapPx = rowGapPx,
                                density = density.density,
                                gridBounds = baseGridBounds
                            )
                            dropCellRef[0] = nextCell
                            if (previewDropCell != nextCell) previewDropCell = nextCell
                        })
                    ) {
                        Box(
                            Modifier.fillMaxSize()
                                .onGloballyPositioned { coords ->
                                    childAnchorTrackers.getOrPut(child.id) { ActionSheetAnchorTracker() }.onPositioned(coords)
                                }
                                .cardLongPressToEdit(
                                key = Triple(container.id, child.id, editing),
                                enabled = !state.layoutLocked && !editing && !appTarget && !child.type.isContainerType(),
                                ignoreOwnedGesture = false,
                                requireIdleOwnership = false
                            ) {
                                layoutActions.selectComponent(child.id)
                                openChildQuickMenu(child.id)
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
                                    openChildQuickMenu(child.id)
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
        val menuChild = uniqueChildren.firstOrNull { it.id == quickMenuChildId }
        val inlineChildSubModel = menuChild?.let { target ->
            fun runChildDestructive(action: CardDestructiveAction) {
                val req = CardDestructiveRequest(latestPageId, target.id, target.title.ifBlank { "卡片" }, action)
                when (confirmCardDestructiveAction(layoutActions, req)) {
                    ConfirmationWriteResult.APPLIED -> closeChildQuickMenu()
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
                        val saved = layoutActions.updateComponentByPageId(
                            sourcePageId = latestPageId.takeIf { it.isNotBlank() },
                            fallbackPageIndex = livePageIndex,
                            componentId = target.id
                        ) { it.copy(title = nextName) }
                        if (saved) {
                            closeChildQuickMenu()
                        } else {
                            Toast.makeText(context, "重命名未保存，布局可能已锁定或目标已变化", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onConfirmTransfer = { targetPageId, targetContainerId ->
                        val saved = layoutActions.transferComponent(
                            latestPageId, target.id, targetPageId, targetContainerId, copy = quickMenuSubView != "move"
                        )
                        Toast.makeText(context, if (saved) "已保存到所选位置" else "布局已锁定或目标已失效", Toast.LENGTH_SHORT).show()
                        if (saved) {
                            closeChildQuickMenu()
                        }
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
                onDismiss = closeChildQuickMenu,
                onAction = { key ->
                    val target = menuChild ?: return@buildNestedChildSheetModel
                    when (key) {
                        "open" -> { closeChildQuickMenu(); folderReturn?.openNow(target.id) }
                        "props" -> { closeChildQuickMenu(); openProperties(target) }
                        "edit" -> {
                            closeChildQuickMenu()
                            val nextEditing = !editing
                            val exited = when {
                                folderEditAction == null -> {
                                    layoutActions.setEditMode(nextEditing)
                                    true
                                }
                                nextEditing -> {
                                    folderEditAction()
                                    true
                                }
                                else -> {
                                    val updated = folderReturn?.setFoldersEditing(
                                        resolveEnclosingFolderIdsForEditToggle(
                                            popupFolderChain = popupFolderChain,
                                            popupFolderId = popupFolderId,
                                            containerId = container.id
                                        ),
                                        false
                                    ) ?: 0
                                    if (updated == 0) layoutActions.setEditMode(false)
                                    updated > 0 || folderReturn == null
                                }
                            }
                            if (nextEditing || exited) {
                                layoutActions.selectComponent(if (nextEditing) target.id else null)
                            }
                        }
                        "rename", "copy", "move", "clear", "delete" -> quickMenuSubView = key
                    }
                }
            ),
            onDismiss = closeChildQuickMenu,
            anchorBoundsInRoot = quickMenuAnchorBounds ?: menuChild?.let { childAnchorTrackers[it.id]?.snapshotBoundsInRoot() }
        )
    }
}

internal fun appendContainerPopupChain(
    parentChain: List<String>,
    folderId: String
): List<String> {
    val clean = folderId.trim()
    if (clean.isEmpty()) return parentChain
    return if (clean in parentChain) parentChain else parentChain + clean
}

internal fun resolveEnclosingFolderIdsForEditToggle(
    popupFolderChain: List<String>,
    popupFolderId: String?,
    containerId: String
): List<String> {
    val ordered = LinkedHashSet<String>()
    popupFolderId?.takeIf { it.isNotBlank() }?.let { ordered += it }
    for (i in popupFolderChain.lastIndex downTo 0) {
        val id = popupFolderChain[i]
        if (id.isNotBlank()) ordered += id
    }
    if (ordered.isEmpty() && containerId.isNotBlank()) {
        ordered += containerId
    }
    return ordered.toList()
}

internal fun resolveEnclosingFolderIdForEditToggle(
    popupFolderId: String?,
    containerId: String
): String = resolveEnclosingFolderIdsForEditToggle(emptyList(), popupFolderId, containerId).firstOrNull() ?: containerId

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
