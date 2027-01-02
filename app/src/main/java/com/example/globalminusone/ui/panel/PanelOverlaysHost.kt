package com.example.globalminusone.ui.panel

import android.content.Context
import android.widget.Toast
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.findComponent
import com.example.globalminusone.data.policy.ActivePanelSession
import com.example.globalminusone.data.policy.PanelBounds
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.policy.ScenarioSystemCondition
import com.example.globalminusone.data.state.PanelCommandSheetSlice
import com.example.globalminusone.data.state.PanelThemeModalSlice
import com.example.globalminusone.data.state.toPanelCommandSheetSlice
import com.example.globalminusone.data.state.toPanelThemeModalSlice
import com.example.globalminusone.data.state.toPanelTriggerZoneSlice
import com.example.globalminusone.data.updateTriggerSpot
import com.example.globalminusone.data.updateTriggerSpotsBatch
import com.example.globalminusone.system.SystemController
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.system.customcard.CustomCardHostDataProviders
import com.example.globalminusone.ui.collectDistinctStateSlice
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.motion.AnimatedOverlayPresence
import com.example.globalminusone.ui.motion.AnimatedOverlayTarget
import com.example.globalminusone.ui.panel.editor.AddComponentModal
import com.example.globalminusone.ui.panel.editor.CardDragTrashBinOverlay
import com.example.globalminusone.ui.panel.editor.ComponentEditModal
import com.example.globalminusone.ui.panel.editor.PanelGeometryControls
import com.example.globalminusone.ui.panel.editor.PanelGeometryOverlay
import com.example.globalminusone.ui.panel.editor.PanelPageAndImportModals
import com.example.globalminusone.ui.panel.editor.ThemeAppearanceModal
import com.example.globalminusone.ui.panel.editor.TriggerZoneDragOverlay
import com.example.globalminusone.ui.panel.editor.buildTrashDeleteConfirmMessage
import com.example.globalminusone.ui.panel.editor.removeDraggedCardWithToast
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.panel.layout.ResidentLoopPagerState
import com.example.globalminusone.ui.panel.shell.CommandSheetSubmenu
import com.example.globalminusone.ui.panel.shell.EditStudioActions
import com.example.globalminusone.ui.panel.shell.EditStudioState
import com.example.globalminusone.ui.panel.shell.PanelCommandSheet
import com.example.globalminusone.ui.panel.shell.PanelCommandSheetActions
import com.example.globalminusone.ui.panel.shell.PanelEditGridStyleCard
import com.example.globalminusone.ui.panel.shell.PanelEditStudioDock
import com.example.globalminusone.ui.panel.shell.resolveBrowserWindowPalette
import com.example.globalminusone.ui.panel.shell.resolveEditScopeTitle

/**
 * Isolated host for edit-mode overlays (geometry handles, trigger-zone editor, edit studio dock,
 * and numeric geometry sheet) so reading `selectedComponentId`, `cardDragTrashState.isDragging`,
 * or `triggerConfig` never invalidates the panel root.
 */
@Composable
internal fun PanelEditOverlaysHost(
    repository: MinusOneRepository,
    session: PanelSessionUiState,
    subPanelNav: SubPanelNavigationController,
    pagerState: ResidentLoopPagerState,
    pages: List<PageConfig>,
    visiblePages: List<PageConfig>,
    visibleTrueIndices: List<Int>,
    gridColumns: Int,
    heightUnitDp: Int,
    activeScopeId: String,
    activeSubPanel: SubPanelConfig?,
    activeSession: ActivePanelSession,
    activeAnchor: PanelAnchor,
    geometryTheme: ThemeConfig,
    geometry: PanelBounds,
    screenWidthPx: Float,
    screenHeightPx: Float,
    isRightSide: Boolean,
    isLandscape: Boolean,
    isLargeScreen: Boolean,
    layoutLocked: Boolean,
    allowLayoutEdit: () -> Boolean,
    onCommitPanelGeometry: (ThemeConfig, Boolean) -> Boolean,
    onNavigatePage: (Int, Int) -> Unit,
    onOpenAddComponent: () -> Unit,
    onRequestExitSubPanel: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val panelDensity = LocalDensity.current
    val triggerZoneVisible = session.triggerZoneExpanded && !layoutLocked
    if (!triggerZoneVisible) {
        PanelEditStudioDockHost(
            context = context,
            panelDensity = panelDensity,
            repository = repository,
            session = session,
            subPanelNav = subPanelNav,
            pagerState = pagerState,
            pages = pages,
            visiblePages = visiblePages,
            visibleTrueIndices = visibleTrueIndices,
            gridColumns = gridColumns,
            heightUnitDp = heightUnitDp,
            activeScopeId = activeScopeId,
            activeSubPanel = activeSubPanel,
            activeSession = activeSession,
            geometryWidthPx = geometry.width,
            isLandscape = isLandscape,
            hiddenForCardDrag = session.cardDragTrashState.isDragging,
            allowLayoutEdit = allowLayoutEdit,
            onCommitPanelGeometry = onCommitPanelGeometry,
            onNavigatePage = onNavigatePage,
            onOpenAddComponent = onOpenAddComponent,
            onRequestExitSubPanel = onRequestExitSubPanel
        )
    }
    if (session.panelGeometryExpanded && !layoutLocked && !triggerZoneVisible) {
        PanelGeometryEditHost(
            repository = repository,
            session = session,
            geometryTheme = geometryTheme,
            geometry = geometry,
            screenWidthPx = screenWidthPx,
            screenHeightPx = screenHeightPx,
            isRightSide = isRightSide,
            activeAnchor = activeAnchor,
            isLandscape = isLandscape,
            isLargeScreen = isLargeScreen,
            allowLayoutEdit = allowLayoutEdit,
            onCommitPanelGeometry = onCommitPanelGeometry
        )
    }
    if (triggerZoneVisible) {
        androidx.compose.foundation.layout.Box(Modifier.zIndex(10f)) {
            TriggerZoneDragOverlayHost(
                repository = repository,
                screenWidthPx = screenWidthPx,
                screenHeightPx = screenHeightPx,
                activeRightSide = isRightSide,
                initialSelectedSpotId = session.triggerZoneInitialSpotId,
                selectionRequestToken = session.triggerZoneSelectionToken,
                allowLayoutEdit = allowLayoutEdit,
                onRegisterCancelRequest = { session.activeTriggerZoneCancelHandler = it },
                onDone = {
                    session.triggerZoneExpanded = false
                    session.triggerZoneInitialSpotId = null
                }
            )
        }
    }
    if (session.panelNumbersOpen && !layoutLocked && !triggerZoneVisible) {
        PanelGeometryControls(
            geometryTheme,
            { if (allowLayoutEdit()) onCommitPanelGeometry(it, isLandscape) else false }
        ) {
            session.panelNumbersOpen = false
        }
    }
}

@Composable
private fun PanelGeometryEditHost(
    repository: MinusOneRepository,
    session: PanelSessionUiState,
    geometryTheme: ThemeConfig,
    geometry: PanelBounds,
    screenWidthPx: Float,
    screenHeightPx: Float,
    isRightSide: Boolean,
    activeAnchor: PanelAnchor,
    isLandscape: Boolean,
    isLargeScreen: Boolean,
    allowLayoutEdit: () -> Boolean,
    onCommitPanelGeometry: (ThemeConfig, Boolean) -> Boolean
) {
    PanelGeometryOverlay(
        geometryTheme, geometry, screenWidthPx, screenHeightPx, isRightSide,
        onPreview = { edited ->
            val latest = repository.state.value
            if (latest.editMode && !latest.advancedConfig.layoutLocked) session.previewPanelTheme = edited
        },
        onCommit = { edited ->
            commitDraggedPanelGeometry(
                session = session,
                edited = edited,
                isLandscape = isLandscape,
                allowLayoutEdit = allowLayoutEdit,
                onCommitPanelGeometry = onCommitPanelGeometry
            )
        },
        onCancel = { session.previewPanelTheme = null },
        onDragActiveChange = { session.isDraggingPanelGeometry = it },
        anchor = activeAnchor, isLandscape = isLandscape, isLargeScreen = isLargeScreen
    )
}

internal fun commitDraggedPanelGeometry(
    session: PanelSessionUiState,
    edited: ThemeConfig,
    isLandscape: Boolean,
    allowLayoutEdit: () -> Boolean,
    onCommitPanelGeometry: (ThemeConfig, Boolean) -> Boolean
): Boolean {
    if (!allowLayoutEdit()) {
        session.previewPanelTheme = null
        return false
    }
    val committed = onCommitPanelGeometry(edited, isLandscape)
    if (!committed) {
        session.previewPanelTheme = null
    }
    return committed
}

@Composable
private fun PanelEditStudioDockHost(
    context: Context,
    panelDensity: androidx.compose.ui.unit.Density,
    repository: MinusOneRepository,
    session: PanelSessionUiState,
    subPanelNav: SubPanelNavigationController,
    pagerState: ResidentLoopPagerState,
    pages: List<PageConfig>,
    visiblePages: List<PageConfig>,
    visibleTrueIndices: List<Int>,
    gridColumns: Int,
    heightUnitDp: Int,
    activeScopeId: String,
    activeSubPanel: SubPanelConfig?,
    activeSession: ActivePanelSession,
    geometryWidthPx: Float,
    isLandscape: Boolean,
    hiddenForCardDrag: Boolean,
    allowLayoutEdit: () -> Boolean,
    onCommitPanelGeometry: (ThemeConfig, Boolean) -> Boolean,
    onNavigatePage: (Int, Int) -> Unit,
    onOpenAddComponent: () -> Unit,
    onRequestExitSubPanel: (() -> Unit)? = null
) {
    val editSlice by repository.editSession.editSlice.collectAsState()
    val selectedComponentId = editSlice.selectedComponentId
    val pageCount = visiblePages.size.coerceAtLeast(1)
    val editLocalPage = pagerState.currentRealPage
    val editTruePage = visibleTrueIndices.getOrNull(editLocalPage) ?: 0
    val curPage = pages.getOrNull(editTruePage)
    val selectedCard = selectedComponentId?.let { selectedId -> curPage?.components?.findComponent(selectedId) }
    val studioState = EditStudioState(
        currentPage = editLocalPage, totalPages = pageCount,
        pageName = curPage?.name.orEmpty(), layoutType = curPage?.layoutType ?: PageLayoutType.FREE,
        selectedCardTitle = selectedCard?.title?.takeIf { it.isNotBlank() } ?: selectedCard?.type?.label,
        subPanelTitle = resolveEditScopeTitle(activeSession, activeSubPanel, isLandscape),
        panelGeometryActive = session.panelGeometryExpanded,
        triggerZoneActive = session.triggerZoneExpanded,
        isDraggingGeometry = session.isDraggingPanelGeometry,
        selectedCardId = selectedCard?.id,
        canUndo = editSlice.canUndo,
        canRedo = editSlice.canRedo
    )
    val actions = buildEditStudioActions(
        context = context,
        repository = repository,
        session = session,
        subPanelNav = subPanelNav,
        activeScopeId = activeScopeId,
        activeSubPanel = activeSubPanel,
        curPage = curPage,
        selectedCard = selectedCard,
        editLocalPage = editLocalPage,
        editTruePage = editTruePage,
        pageCount = pageCount,
        isLandscape = isLandscape,
        allowLayoutEdit = allowLayoutEdit,
        onCommitPanelGeometry = onCommitPanelGeometry,
        onNavigatePage = onNavigatePage,
        onOpenAddComponent = onOpenAddComponent,
        onRequestExitSubPanel = onRequestExitSubPanel
    )
    PanelEditStudioDock(
        studioState = studioState,
        actions = actions,
        hiddenForCardDrag = hiddenForCardDrag,
        gridBar = if (curPage?.layoutType == PageLayoutType.GRID) ({ sColor, tks ->
            val w = (with(panelDensity) { geometryWidthPx.toDp().value } - 20f).coerceAtLeast(64f)
            PanelEditGridStyleCard(curPage, w, gridColumns, heightUnitDp, repository, sColor, tks)
        }) else null
    )
}

private fun buildEditStudioActions(
    context: Context,
    repository: MinusOneRepository,
    session: PanelSessionUiState,
    subPanelNav: SubPanelNavigationController,
    activeScopeId: String,
    activeSubPanel: SubPanelConfig?,
    curPage: PageConfig?,
    selectedCard: com.example.globalminusone.data.ComponentItem?,
    editLocalPage: Int,
    editTruePage: Int,
    pageCount: Int,
    isLandscape: Boolean,
    allowLayoutEdit: () -> Boolean,
    onCommitPanelGeometry: (ThemeConfig, Boolean) -> Boolean,
    onNavigatePage: (Int, Int) -> Unit,
    onOpenAddComponent: () -> Unit,
    onRequestExitSubPanel: (() -> Unit)? = null
): EditStudioActions {
    val commitPreview: (ThemeConfig) -> Boolean = { preview -> onCommitPanelGeometry(preview, isLandscape) }
    return EditStudioActions(
        onPrevPage = { if (pageCount > 1) onNavigatePage(Math.floorMod(editLocalPage - 1, pageCount), -1) },
        onNextPage = { if (pageCount > 1) onNavigatePage((editLocalPage + 1) % pageCount, 1) },
        onAdd = onOpenAddComponent,
        onDone = { session.handleEditStudioDone(repository, allowLayoutEdit, commitPreview) },
        onSelectLayoutType = { chosen ->
            if (allowLayoutEdit()) {
                val res = repository.trySetPageLayoutType(curPage?.id.orEmpty(), chosen)
                reportLayoutMutation(context, res, "已切换为${chosen.label}")
            }
        },
        onNewPage = { session.openNewPageDialog(allowLayoutEdit) },
        onPanelGeometry = { session.togglePanelGeometryOverlayWithCommit(allowLayoutEdit, commitPreview) },
        onPanelNumbers = { session.openPanelNumbers(allowLayoutEdit) },
        onTriggerZone = { session.toggleTriggerZoneOverlayWithCommit(allowLayoutEdit, commitPreview) },
        onGlobalProperties = { session.openGlobalAppearanceModal(curPage?.id) },
        onCardProperties = selectedCard?.let { sel -> ({ session.openComponentEditor(sel, curPage?.id, allowLayoutEdit) }) },
        onClearSelection = { repository.selectComponent(null) },
        onExitSubPanel = if (subPanelNav.canPop()) (onRequestExitSubPanel ?: { subPanelNav.pop(activeScopeId); Unit }) else null,
        onSubPanelSettings = activeSubPanel?.let { sp -> ({ if (allowLayoutEdit()) subPanelNav.openSubPanelEditor(sp.id) }) },
        onOpenPageMenu = { session.showNineKeyMenu = true },
        onOpenSelectedFolder = selectedCard?.takeIf { it.type == com.example.globalminusone.data.ComponentType.FOLDER }
            ?.let { s -> ({ session.folderReturnState.openNow(s.id) }) },
        onDeleteSelectedCard = selectedCard?.let { s -> ({ deleteCardInEditDock(context, repository, editTruePage, s.id, allowLayoutEdit) }) },
        onUndo = {
            if (allowLayoutEdit() && !repository.undoPanelEdit()) {
                Toast.makeText(context, "暂无可撤销的编辑操作", Toast.LENGTH_SHORT).show()
            }
        },
        onRedo = {
            if (allowLayoutEdit() && !repository.redoPanelEdit()) {
                Toast.makeText(context, "暂无可重做的编辑操作", Toast.LENGTH_SHORT).show()
            }
        }
    )
}

private fun deleteCardInEditDock(
    context: Context,
    repository: MinusOneRepository,
    pageIndex: Int,
    componentId: String,
    allowLayoutEdit: () -> Boolean
) {
    if (!allowLayoutEdit()) return
    if (repository.removeComponent(pageIndex, componentId)) {
        repository.selectComponent(null)
    } else {
        Toast.makeText(context, "移除组件失败，目标已变化或布局已锁定", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun TriggerZoneDragOverlayHost(
    repository: MinusOneRepository,
    screenWidthPx: Float,
    screenHeightPx: Float,
    activeRightSide: Boolean,
    initialSelectedSpotId: String?,
    selectionRequestToken: Int,
    allowLayoutEdit: () -> Boolean,
    onRegisterCancelRequest: (((() -> Unit)?) -> Unit)? = null,
    onDone: () -> Unit
) {
    val triggerSlice by repository.collectStateSlice("panel_trigger_zone") { it.toPanelTriggerZoneSlice() }
    TriggerZoneDragOverlay(
        triggerConfig = triggerSlice.triggerConfig,
        suspensionBallConfig = triggerSlice.suspensionBallConfig,
        screenWidthPx = screenWidthPx,
        screenHeightPx = screenHeightPx,
        activeRightSide = activeRightSide,
        initialSelectedSpotId = initialSelectedSpotId,
        selectionRequestToken = selectionRequestToken,
        onUpdateTrigger = { transform ->
            allowLayoutEdit() && repository.updateTriggerConfig(transform)
        },
        onUpdateSuspensionBall = { transform ->
            allowLayoutEdit() && repository.updateSuspensionBallConfig(transform)
        },
        triggerSpots = triggerSlice.triggerSpots,
        onUpdateTriggerSpot = { id, fn ->
            allowLayoutEdit() && repository.updateTriggerSpot(id) { fn(it) }
        },
        onUpdateTriggerSpotsBatch = { updates ->
            allowLayoutEdit() && repository.updateTriggerSpotsBatch(updates)
        },
        onRegisterCancelRequest = onRegisterCancelRequest,
        onDone = onDone
    )
}

/**
 * Isolated host for panel portals, command sheet, add/theme/component/sub-panel modals,
 * drag trash bin, and dialog host.
 */
@Composable
internal fun PanelModalsHost(
    repository: MinusOneRepository,
    systemController: SystemController,
    session: PanelSessionUiState,
    subPanelNav: SubPanelNavigationController,
    pagerState: ResidentLoopPagerState,
    pages: List<PageConfig>,
    subPanels: List<SubPanelConfig>,
    visibleTrueIndices: List<Int>,
    activeScopeId: String,
    activeSubPanelId: String?,
    layoutLocked: Boolean,
    isEditMode: Boolean,
    isPanelOpen: Boolean,
    overlayAnimMs: Int,
    palette: PanelPalette,
    browserNightMode: Boolean,
    panelWindowRect: Rect,
    screenHeightPx: Float,
    allowLayoutEdit: () -> Boolean,
    onNavigatePage: (Int, Int) -> Unit,
    onOpenAddComponentCore: () -> Unit,
    onRequestBindWidget: (pageId: String, containerId: String?, beforeId: String?, targetGridCell: Pair<Int, Int>?) -> Unit,
    onRequestClose: () -> Unit,
    onOpenMainApp: () -> Unit
) {
    PanelOverlayPortalHost(session.overlayPortal, tier = PortalLayerTier.CONTAINER_POPUP)
    PanelLayoutLockModalClearEffect(layoutLocked, subPanelNav, session)
    if (session.showEditExitConfirmation) {
        PanelEditExitConfirmationDialog(repository, session)
    }

    AnimatedOverlayPresence(visible = session.showNineKeyMenu, animMs = overlayAnimMs) {
        PanelCommandSheetHost(
            repository = repository,
            session = session,
            pagerState = pagerState,
            visibleTrueIndices = visibleTrueIndices,
            activeScopeId = activeScopeId,
            isEditMode = isEditMode,
            allowLayoutEdit = allowLayoutEdit,
            onNavigatePage = onNavigatePage,
            onOpenAddComponentCore = onOpenAddComponentCore,
            onRequestClose = onRequestClose,
            onOpenMainApp = onOpenMainApp
        )
    }

    AnimatedOverlayPresence(visible = session.showAddComponent && !layoutLocked, animMs = overlayAnimMs) {
        val modalRealPage = visibleTrueIndices.getOrNull(pagerState.currentRealPage) ?: 0
        AddComponentModal(
            currentPageIndex = modalRealPage,
            repository = repository,
            lockedTargetPageId = session.addTargetPageId,
            targetContainerId = session.addTargetContainerId,
            beforeComponentId = session.addBeforeComponentId,
            targetGridCell = session.addTargetGridCell,
            onRequestBindWidget = { pageId ->
                session.showAddComponent = false
                com.example.globalminusone.data.customcard.CustomCardPanelImportBridge.clear()
                session.folderReturnState.clear()
                session.commandSheetReturn.clear()
                if (allowLayoutEdit()) {
                    onRequestBindWidget(
                        pageId, session.addTargetContainerId, session.addBeforeComponentId, session.addTargetGridCell
                    )
                }
                session.clearAddComponentTarget()
            },
            onDismiss = { session.dismissAddComponent(reopenCommandSheet = true) },
            onComplete = { session.dismissAddComponent(reopenCommandSheet = false) }
        )
    }

    AnimatedOverlayPresence(visible = session.showThemeAppearance, animMs = overlayAnimMs) {
        val modalRealPage = visibleTrueIndices.getOrNull(pagerState.currentRealPage) ?: 0
        ThemeAppearanceModalHost(
            currentPageIndex = modalRealPage,
            lockedTargetPageId = session.themeTargetPageId,
            repository = repository,
            initialSection = session.themeInitialSection,
            activeSubPanelId = activeSubPanelId,
            onDismiss = session::dismissThemeAppearance
        )
    }

    PanelPageAndImportModals(
        layoutLocked = layoutLocked,
        showDeletePageConfirm = session.showDeletePageConfirm,
        showNewPageTypeDialog = session.showNewPageTypeDialog,
        pendingBackupPageImport = session.pendingBackupPageImport,
        deleteTargetPageId = session.deleteTargetPageId,
        modalRealPage = visibleTrueIndices.getOrNull(pagerState.currentRealPage) ?: 0,
        activeScopeId = activeScopeId,
        overlayAnimMs = overlayAnimMs,
        repository = repository,
        allowLayoutEdit = allowLayoutEdit,
        onDismissDeletePage = session::dismissDeletePage,
        onDismissNewPage = session::dismissNewPage,
        onScheduleAfterEditExit = { session.afterEditExit = it },
        onRequestFinishEditing = { session.requestFinishEditing(repository) },
        onDismissBackupImport = { session.pendingBackupPageImport = null }
    )

    AnimatedOverlayTarget(
        targetState = session.editingComponent?.takeUnless { layoutLocked },
        animMs = overlayAnimMs,
        keyOf = { it.id }
    ) { comp ->
        val modalRealPage = visibleTrueIndices.getOrNull(pagerState.currentRealPage) ?: 0
        ComponentEditModal(
            item = comp,
            pageIndex = modalRealPage,
            lockedPageId = session.editingComponentPageId,
            repository = repository,
            systemController = systemController,
            onRegisterDismissHandler = { session.activeComponentEditorDismissHandler = it },
            onDismiss = session::dismissComponentEditor
        )
    }

    if (!layoutLocked && isPanelOpen) {
        SubPanelEditorOverlayHost(
            controller = subPanelNav,
            pages = pages,
            subPanels = subPanels,
            currentScopeId = activeScopeId,
            currentTruePageIndex = visibleTrueIndices.getOrNull(pagerState.currentRealPage) ?: 0,
            animMs = overlayAnimMs,
            repository = repository,
            onRegisterDismissHandler = { session.activeSubPanelEditorDismissHandler = it }
        )
    }

    PanelOverlayPortalHost(session.overlayPortal, tier = PortalLayerTier.FLOATING_OVERLAY)

    CardDragTrashBinOverlay(
        state = session.cardDragTrashState,
        palette = palette,
        panelBoundsInRoot = panelWindowRect,
        screenHeightPx = screenHeightPx,
        modifier = Modifier.zIndex(25f)
    )
    session.cardDragTrashState.pendingDelete?.let { pending ->
        val modalContext = LocalContext.current
        PanelConfirmDialog(
            spec = GmoConfirmSpec(
                title = "确认移除组件？",
                message = buildTrashDeleteConfirmMessage(pending.item, isEditMode),
                confirmLabel = "确认移除",
                destructive = true,
                onConfirm = {
                    removeDraggedCardWithToast(
                        context = modalContext,
                        repository = repository,
                        pageId = pending.pageId,
                        item = pending.item,
                        allowWhenNotEditing = pending.allowWhenNotEditing
                    )
                }
            ),
            onDismiss = session.cardDragTrashState::dismissPendingDelete
        )
    }

    val accentPreset by com.example.globalminusone.data.storage.UiAppearanceStore.accentPreset.collectAsState()
    val modalPalette = if (session.showBrowser) {
        resolveBrowserWindowPalette(palette, browserNightMode, accentPreset)
    } else {
        palette
    }
    CompositionLocalProvider(LocalPanelPalette provides modalPalette) {
        com.example.globalminusone.theme.SettingsTheme(darkTheme = modalPalette.isDark) {
            CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides
                    androidx.compose.material3.MaterialTheme.colorScheme.onSurface
            ) {
                PanelModalHost(session.modalHost)
            }
        }
    }
}

@Composable
private fun PanelLayoutLockModalClearEffect(
    layoutLocked: Boolean,
    subPanelNav: SubPanelNavigationController,
    session: PanelSessionUiState
) {
    val hasStaleLockedOverlay = layoutLocked && session.hasLockedEditOverlay(subPanelNav.editingSubPanelId)
    LaunchedEffect(hasStaleLockedOverlay) {
        session.clearLockedEditOverlaysIfNeeded(layoutLocked, subPanelNav)
    }
}

@Composable
private fun PanelEditExitConfirmationDialog(
    repository: MinusOneRepository,
    session: PanelSessionUiState
) {
    val context = LocalContext.current
    PanelAlertDialog(
        onDismissRequest = {},
        dismissOnClickOutside = false,
        dismissOnBackPress = false,
        title = { Text("保存编辑更改？") },
        text = { Text("已调整的卡片、布局和面板外观尚未保存。") },
        confirmButton = {
            TextButton(onClick = {
                if (session.finishEditing(repository, save = true)) {
                    session.showEditExitConfirmation = false
                } else {
                    Toast.makeText(context, "保存编辑更改失败，请重试或选择放弃更改", Toast.LENGTH_SHORT).show()
                }
            }) { Text("保存并退出") }
        },
        dismissButton = {
            TextButton(onClick = {
                if (session.finishEditing(repository, save = false)) {
                    session.showEditExitConfirmation = false
                } else {
                    Toast.makeText(context, "放弃更改失败，请重试", Toast.LENGTH_SHORT).show()
                }
            }) { Text("放弃更改") }
            TextButton(onClick = session::cancelEditExitConfirmation) { Text("继续编辑") }
        }
    )
}

@Composable
private fun ThemeAppearanceModalHost(
    currentPageIndex: Int,
    lockedTargetPageId: String?,
    repository: MinusOneRepository,
    initialSection: String,
    activeSubPanelId: String?,
    onDismiss: () -> Unit
) {
    val slice by repository.collectDistinctStateSlice(
        key = "panel_theme_modal",
        areEquivalent = PanelThemeModalSlice::hasSameInputs
    ) { it.toPanelThemeModalSlice() }
    ThemeAppearanceModal(
        currentPageIndex = currentPageIndex,
        lockedTargetPageId = lockedTargetPageId,
        slice = slice,
        repository = repository,
        initialSection = initialSection,
        activeSubPanelId = activeSubPanelId,
        onDismiss = onDismiss
    )
}

@Composable
private fun PanelCommandSheetHost(
    repository: MinusOneRepository,
    session: PanelSessionUiState,
    pagerState: ResidentLoopPagerState,
    visibleTrueIndices: List<Int>,
    activeScopeId: String,
    isEditMode: Boolean,
    allowLayoutEdit: () -> Boolean,
    onNavigatePage: (Int, Int) -> Unit,
    onOpenAddComponentCore: () -> Unit,
    onRequestClose: () -> Unit,
    onOpenMainApp: () -> Unit
) {
    val context = LocalContext.current
    val sheetSlice by repository.collectDistinctStateSlice(
        key = "panel_command_sheet",
        areEquivalent = PanelCommandSheetSlice::hasSameInputs
    ) { it.toPanelCommandSheetSlice() }
    val visiblePages = remember(sheetSlice.pages, activeScopeId) {
        sheetSlice.pages.filter { it.subPanelId == activeScopeId }
    }
    val pageCount = visiblePages.size.coerceAtLeast(1)
    val modalLocalPage = pagerState.currentRealPage.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
    val modalRealPage = visibleTrueIndices.getOrNull(modalLocalPage) ?: 0
    val activePageId = sheetSlice.pages.getOrNull(modalRealPage)?.id.orEmpty()
    val fgPkg = repository.currentForegroundPackage.collectAsState().value
        .takeIf { it.isNotBlank() && it != context.packageName }
    val fgLabel = remember(fgPkg) {
        fgPkg?.let { CustomCardHostDataProviders.resolveAppLabel(context, it) }
    }
    val fgBoundHere = fgPkg != null && activePageId.isNotBlank() && sheetSlice.scenarioModes.any {
        it.enabled && it.packageName == fgPkg &&
            it.systemCondition == ScenarioSystemCondition.ANY && it.targetPageId == activePageId
    }

    PanelCommandSheet(
        pages = visiblePages,
        currentPageIndex = modalLocalPage,
        layoutLocked = sheetSlice.layoutLocked,
        panelOpenPageMode = sheetSlice.panelOpenPageMode,
        lockedOpenPageId = sheetSlice.lockedOpenPageId,
        actions = buildCommandSheetActions(
            context = context,
            repository = repository,
            session = session,
            modalLocalPage = modalLocalPage,
            modalRealPage = modalRealPage,
            pageCount = pageCount,
            activePageId = activePageId,
            fgPkg = fgPkg,
            fgLabel = fgLabel,
            fgBoundHere = fgBoundHere,
            isEditMode = isEditMode,
            allowLayoutEdit = allowLayoutEdit,
            onNavigatePage = onNavigatePage,
            onOpenAddComponentCore = onOpenAddComponentCore,
            onRequestClose = onRequestClose,
            onOpenMainApp = onOpenMainApp
        )
    )
}

private fun buildCommandSheetActions(
    context: Context,
    repository: MinusOneRepository,
    session: PanelSessionUiState,
    modalLocalPage: Int,
    modalRealPage: Int,
    pageCount: Int,
    activePageId: String,
    fgPkg: String?,
    fgLabel: String?,
    fgBoundHere: Boolean,
    isEditMode: Boolean,
    allowLayoutEdit: () -> Boolean,
    onNavigatePage: (Int, Int) -> Unit,
    onOpenAddComponentCore: () -> Unit,
    onRequestClose: () -> Unit,
    onOpenMainApp: () -> Unit
): PanelCommandSheetActions = PanelCommandSheetActions(
    onDismiss = { session.showNineKeyMenu = false },
    onNavigatePage = { target ->
        onNavigatePage(Math.floorMod(target, pageCount), if (target > modalLocalPage) 1 else -1)
    },
    onSelectLayoutType = { chosen ->
        if (allowLayoutEdit()) {
            reportLayoutMutation(context, repository.trySetPageLayoutType(activePageId, chosen), "已切换为${chosen.label}")
        }
    },
    onToggleLockOpenPage = { toggleLockOpenPage(context, repository, activePageId) },
    onSwapPageLeft = {
        if (allowLayoutEdit() && !repository.swapPageLeft(modalRealPage)) {
            Toast.makeText(context, "已在最左侧或调整页序失败", Toast.LENGTH_SHORT).show()
        }
    },
    onSwapPageRight = {
        if (allowLayoutEdit() && !repository.swapPageRight(modalRealPage)) {
            Toast.makeText(context, "已在最右侧或调整页序失败", Toast.LENGTH_SHORT).show()
        }
    },
    onNewPage = { openCommandSheetSubmenu(session, CommandSheetSubmenu.NEW_PAGE, allowLayoutEdit) { session.showNewPageTypeDialog = true } },
    onDeleteCurrentPage = { openDeletePageFromCommandSheet(context, session, activePageId, allowLayoutEdit) },
    onToggleEditMode = { toggleCommandSheetEditMode(context, repository, session, isEditMode, allowLayoutEdit) },
    onOpenAddComponent = { openCommandSheetSubmenu(session, CommandSheetSubmenu.ADD_COMPONENT, allowLayoutEdit, onOpenAddComponentCore) },
    onOpenThemeAppearance = { openThemeAppearanceSubmenu(session, "", activePageId) },
    onOpenPanelSize = { openThemeAppearanceSubmenu(session, "面板尺寸与布局", activePageId) },
    onToggleLayoutLock = { toggleLayoutLock(context, repository, session) },
    onTempDisable = { triggerTempDisableFromCommandSheet(context, repository, session, onRequestClose) },
    onOpenFileBrowser = { session.openFileBrowser() },
    onOpenBrowser = { session.openBrowser() },
    onOpenSettings = { session.showNineKeyMenu = false; onOpenMainApp() },
    foregroundBindLabel = fgLabel,
    foregroundBoundHere = fgBoundHere,
    onToggleBindForegroundApp = {
        handleToggleBindForegroundApp(context, repository, fgPkg, fgLabel, activePageId, fgBoundHere)
    },
    onOpenAiAgent = {
        session.showNineKeyMenu = false
        session.showBrowser = false
        session.closeFileBrowser()
        ScreenCaptureAiBridge.openPanelAiWindow()
    }
)

private fun openDeletePageFromCommandSheet(
    context: Context,
    session: PanelSessionUiState,
    activePageId: String,
    allowLayoutEdit: () -> Boolean
) {
    if (activePageId.isBlank()) {
        Toast.makeText(context, "当前页面已失效，无法删除", Toast.LENGTH_SHORT).show()
        return
    }
    openCommandSheetSubmenu(session, CommandSheetSubmenu.DELETE_PAGE, allowLayoutEdit) {
        session.deleteTargetPageId = activePageId
        session.showDeletePageConfirm = true
    }
}

private fun triggerTempDisableFromCommandSheet(
    context: Context,
    repository: MinusOneRepository,
    session: PanelSessionUiState,
    onRequestClose: () -> Unit
) {
    if (repository.tempDisableTrigger(60_000L)) {
        session.showNineKeyMenu = false
        Toast.makeText(context, "已临时关闭手势条 60 秒", Toast.LENGTH_SHORT).show()
        onRequestClose()
    } else {
        Toast.makeText(context, "临时关闭手势条失败，请重试", Toast.LENGTH_SHORT).show()
    }
}

private fun handleToggleBindForegroundApp(
    context: Context,
    repository: MinusOneRepository,
    fgPkg: String?,
    fgLabel: String?,
    activePageId: String,
    fgBoundHere: Boolean
) {
    if (fgPkg == null) return
    if (!fgBoundHere && activePageId.isBlank()) {
        Toast.makeText(context, "当前页面已失效，无法绑定前台应用", Toast.LENGTH_SHORT).show()
        return
    }
    toggleBindForegroundApp(context, repository, fgPkg, fgLabel ?: fgPkg, activePageId, fgBoundHere)
}

private fun openCommandSheetSubmenu(
    session: PanelSessionUiState,
    submenu: CommandSheetSubmenu,
    allowLayoutEdit: () -> Boolean,
    openTarget: () -> Unit
) {
    if (!allowLayoutEdit()) return
    session.commandSheetReturn.enterFromCommandSheet(submenu)
    session.showNineKeyMenu = false
    openTarget()
}

private fun openThemeAppearanceSubmenu(session: PanelSessionUiState, initialSection: String, pageId: String? = null) {
    session.commandSheetReturn.enterFromCommandSheet(CommandSheetSubmenu.THEME_APPEARANCE)
    session.showNineKeyMenu = false
    session.themeInitialSection = initialSection
    session.themeTargetPageId = pageId?.takeIf { it.isNotBlank() }
    session.showThemeAppearance = true
}

internal enum class CommandSheetEditToggleOutcome {
    BLOCKED_BY_GUARD,
    ENTERED_EDIT,
    ENTER_FAILED,
    EXIT_REQUESTED
}

internal fun executeCommandSheetEditToggle(
    repository: MinusOneRepository,
    session: PanelSessionUiState,
    isEditMode: Boolean,
    allowLayoutEdit: () -> Boolean
): CommandSheetEditToggleOutcome {
    if (!allowLayoutEdit()) return CommandSheetEditToggleOutcome.BLOCKED_BY_GUARD
    if (!isEditMode) {
        if (!repository.setEditMode(true)) return CommandSheetEditToggleOutcome.ENTER_FAILED
        session.showNineKeyMenu = false
        return CommandSheetEditToggleOutcome.ENTERED_EDIT
    }
    session.requestFinishEditing(repository)
    session.showNineKeyMenu = false
    return CommandSheetEditToggleOutcome.EXIT_REQUESTED
}

private fun toggleCommandSheetEditMode(
    context: Context,
    repository: MinusOneRepository,
    session: PanelSessionUiState,
    isEditMode: Boolean,
    allowLayoutEdit: () -> Boolean
) {
    when (executeCommandSheetEditToggle(repository, session, isEditMode, allowLayoutEdit)) {
        CommandSheetEditToggleOutcome.ENTERED_EDIT ->
            Toast.makeText(context, "已进入编辑模式，长按卡片拖动", Toast.LENGTH_SHORT).show()
        CommandSheetEditToggleOutcome.ENTER_FAILED ->
            Toast.makeText(context, "进入编辑模式失败，请检查布局锁定后重试", Toast.LENGTH_SHORT).show()
        CommandSheetEditToggleOutcome.BLOCKED_BY_GUARD,
        CommandSheetEditToggleOutcome.EXIT_REQUESTED -> Unit
    }
}

private fun toggleLockOpenPage(context: Context, repository: MinusOneRepository, targetId: String) {
    val adv = repository.state.value.advancedConfig
    val isCurrentlyLockedHere = targetId.isNotBlank() &&
        adv.panelOpenPageMode == PanelOpenPageMode.LOCKED_PAGE &&
        adv.lockedOpenPageId == targetId
    if (!isCurrentlyLockedHere && targetId.isBlank()) {
        Toast.makeText(context, "当前页面已失效，无法锁定默认唤出页", Toast.LENGTH_SHORT).show()
        return
    }
    val saved = repository.updateAdvancedConfig {
        if (isCurrentlyLockedHere) it.copy(panelOpenPageMode = PanelOpenPageMode.LAST_VISITED)
        else it.copy(panelOpenPageMode = PanelOpenPageMode.LOCKED_PAGE, lockedOpenPageId = targetId)
    }
    val msg = when {
        !saved -> "保存唤出页面设置失败，请重试"
        isCurrentlyLockedHere -> "已恢复打开上次离开的面板"
        else -> "已设为唤出时默认打开此页"
    }
    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
}

private fun toggleLayoutLock(context: Context, repository: MinusOneRepository, session: PanelSessionUiState) {
    session.toggleLayoutLockFromCommandSheet(repository) { locked ->
        Toast.makeText(context, if (locked) "布局已锁定" else "布局已解锁", Toast.LENGTH_SHORT).show()
    }
}

private fun toggleBindForegroundApp(
    context: Context,
    repository: MinusOneRepository,
    pkg: String,
    label: String,
    activePageId: String,
    currentlyBound: Boolean
) {
    if (!currentlyBound && activePageId.isBlank()) {
        Toast.makeText(context, "当前页面已失效，无法绑定前台应用", Toast.LENGTH_SHORT).show()
        return
    }
    val saved = repository.updateAdvancedConfig { adv ->
        adv.copy(
            scenarioModes = updateScenarioForegroundBinding(
                modes = adv.scenarioModes,
                pkg = pkg,
                label = label,
                activePageId = activePageId,
                currentlyBound = currentlyBound
            )
        )
    }
    val msg = when {
        !saved -> "保存前台应用绑定失败，请重试"
        currentlyBound -> "已解除「$label」页面绑定"
        else -> "已绑定「$label」默认打开本页"
    }
    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
}

private fun updateScenarioForegroundBinding(
    modes: List<ScenarioModeItem>,
    pkg: String,
    label: String,
    activePageId: String,
    currentlyBound: Boolean
): List<ScenarioModeItem> {
    val list = modes.toMutableList()
    val idx = list.indexOfFirst { it.packageName == pkg && it.systemCondition == ScenarioSystemCondition.ANY }
    if (currentlyBound && idx >= 0) {
        val old = list[idx]
        val emptyExtras = old.volumePercent < 0 && old.brightnessPercent < 0 && old.targetPodComponentId.isBlank()
        if (emptyExtras) list.removeAt(idx) else list[idx] = old.copy(targetPageId = "")
        return list
    }
    val item = if (idx >= 0) {
        list[idx].copy(enabled = true, appLabel = label, targetPageId = activePageId)
    } else {
        ScenarioModeItem(pkg, label, enabled = true, targetPageId = activePageId)
    }
    if (idx >= 0) list[idx] = item else list += item
    return list
}
