package com.example.globalminusone.ui.panel

import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import com.example.globalminusone.browser.IndependentBrowserSession
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.core.back.OverlayBackRegistry
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelKind
import com.example.globalminusone.data.operations.collectComponentTreeIcons
import com.example.globalminusone.data.operations.findComponent
import com.example.globalminusone.data.operations.parentContainerId
import com.example.globalminusone.data.operations.resolveSubPanelTheme
import com.example.globalminusone.data.policy.ActivePanelSession
import com.example.globalminusone.data.policy.ContainerPopupBounds
import com.example.globalminusone.data.policy.resolveEffectiveThemeConfig
import com.example.globalminusone.data.policy.resolveScenarioAutoOpenPodId
import com.example.globalminusone.data.resolvedContainerPopupMs
import com.example.globalminusone.data.resolvedModalMenuMs
import com.example.globalminusone.data.resolvedPageSwitchMs
import com.example.globalminusone.data.resolvedSubPanelMs
import com.example.globalminusone.data.state.PanelStructureSlice
import com.example.globalminusone.data.state.toPanelPageLayoutState
import com.example.globalminusone.data.state.toPanelStructureSlice
import com.example.globalminusone.data.style.ThemeStyleResolver
import com.example.globalminusone.service.WidgetHostManager
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.SystemController
import com.example.globalminusone.system.SystemMonitor
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.system.file.PanelFileBrowser
import com.example.globalminusone.theme.GlobalMinusOneTheme
import com.example.globalminusone.ui.RepositoryPersistenceFeedback
import com.example.globalminusone.ui.collectDistinctStateSlice
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.motion.MotionTokens
import com.example.globalminusone.ui.panel.cards.LocalAppAppearanceOverrides
import com.example.globalminusone.ui.panel.cards.LocalCardRuntimeCapabilities
import com.example.globalminusone.ui.panel.cards.LocalHardwareStatusFlow
import com.example.globalminusone.ui.panel.cards.LocalLayoutLocked
import com.example.globalminusone.ui.panel.cards.LocalPanelOpen
import com.example.globalminusone.ui.panel.cards.UserIconCache
import com.example.globalminusone.ui.panel.cards.rememberCardRuntimeCapabilities
import com.example.globalminusone.ui.panel.container.ContainerPresentation
import com.example.globalminusone.ui.panel.container.LocalContainerPresentation
import com.example.globalminusone.ui.panel.editor.CardDragTrashState
import com.example.globalminusone.ui.panel.editor.LocalCardDragTrashState
import com.example.globalminusone.ui.panel.editor.PanelImportBridgeEffects
import com.example.globalminusone.ui.panel.editor.cardLongPressToEdit
import com.example.globalminusone.ui.panel.gesture.LocalAddAboveComponent
import com.example.globalminusone.ui.panel.gesture.LocalPanelGestureOwnership
import com.example.globalminusone.ui.panel.gesture.PanelGestureOwnership
import com.example.globalminusone.ui.panel.gesture.strictPanelBackgroundTap
import com.example.globalminusone.ui.panel.keyboard.KeyboardCandidateOverlayHost
import com.example.globalminusone.ui.panel.keyboard.KeyboardCandidateOverlayLayer
import com.example.globalminusone.ui.panel.keyboard.LocalKeyboardCandidateOverlayHost
import com.example.globalminusone.ui.panel.keyboard.LocalPanelActiveSide
import com.example.globalminusone.ui.panel.layout.BindResidentLoopPagerReconciler
import com.example.globalminusone.ui.panel.layout.FreeLayoutPage
import com.example.globalminusone.ui.panel.layout.GridLayoutPage
import com.example.globalminusone.ui.panel.layout.LinearLayoutPage
import com.example.globalminusone.ui.panel.layout.LoopPagerNavigation
import com.example.globalminusone.ui.panel.layout.LocalPageViewport
import com.example.globalminusone.ui.panel.layout.PageViewportStore
import com.example.globalminusone.ui.panel.layout.ResidentLoopPager
import com.example.globalminusone.ui.panel.layout.ResidentLoopPagerState
import com.example.globalminusone.ui.panel.layout.rememberResidentLoopPagerState
import com.example.globalminusone.ui.panel.shell.BottomDrawerDragHandle
import com.example.globalminusone.ui.panel.shell.CommandSheetReturnState
import com.example.globalminusone.ui.panel.shell.EditStudioInsetsState
import com.example.globalminusone.ui.panel.shell.LocalEditStudioInsets
import com.example.globalminusone.ui.panel.shell.PanelFloatingWorkspacesHost
import com.example.globalminusone.ui.panel.shell.PanelThumbDock
import com.example.globalminusone.ui.panel.shell.commitPanelGeometryUpdate
import com.example.globalminusone.ui.panel.shell.resolveBottomSlideDistancePx
import com.example.globalminusone.ui.panel.shell.resolvePanelCornerShape
import com.example.globalminusone.ui.panel.shell.resolvePanelLayout
import com.example.globalminusone.ui.panel.shell.resolvePanelSlideTranslation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
internal fun MinusOneOverlayContainer(
    repository: MinusOneRepository,
    systemController: SystemController,
    widgetHostManager: WidgetHostManager,
    openProgress: Float,
    activeSide: TriggerSide,
    onRequestClose: () -> Unit,
    onOpenMainApp: () -> Unit,
    onRequestBindWidget: (pageId: String, containerId: String?, beforeId: String?, targetGridCell: Pair<Int, Int>?) -> Unit,
    onOpenEmbeddedApplication: (EmbeddedApplicationTarget) -> Unit,
    onBrowserHostInputAllowed: (Boolean) -> Unit = {},
    onFloatingWorkspaceInputMode: (Boolean) -> Unit = {}
) {
    MinusOneOverlayContainer(
        repository, systemController, widgetHostManager, { openProgress }, activeSide,
        onRequestClose, onOpenMainApp, onRequestBindWidget, onOpenEmbeddedApplication,
        onBrowserHostInputAllowed, onFloatingWorkspaceInputMode
    )
}

@Composable
internal fun MinusOneOverlayContainer(
    repository: MinusOneRepository,
    systemController: SystemController,
    widgetHostManager: WidgetHostManager,
    openProgressProvider: () -> Float,
    activeSide: TriggerSide,
    onRequestClose: () -> Unit,
    onOpenMainApp: () -> Unit,
    onRequestBindWidget: (pageId: String, containerId: String?, beforeId: String?, targetGridCell: Pair<Int, Int>?) -> Unit,
    onOpenEmbeddedApplication: (EmbeddedApplicationTarget) -> Unit,
    onBrowserHostInputAllowed: (Boolean) -> Unit = {},
    onFloatingWorkspaceInputMode: (Boolean) -> Unit = {},
    openSessionToken: Int = 0,
    triggerZoneRequestToken: Int = 0,
    triggerZoneTargetSpotId: String? = null,
    onConsumeTriggerZoneRequest: (Int) -> Unit = {},
    activeAnchor: PanelAnchor = PanelAnchor.fromTriggerSide(activeSide),
    activeSession: ActivePanelSession = ActivePanelSession(anchor = activeAnchor),
    onDragCloseProgress: (Float) -> Unit = {},
    onSettleDragClose: (shouldClose: Boolean, velocityProgressPerSec: Float) -> Unit = { close, _ -> if (close) onRequestClose() }
) {
    val context = LocalContext.current
    val structure by repository.collectDistinctStateSlice(
        key = "panel_structure",
        areEquivalent = PanelStructureSlice::hasSameInputs
    ) { it.toPanelStructureSlice() }
    val editModeRaw by repository.collectStateSlice("panel_edit_mode") { it.editMode }
    val layoutLocked = structure.layoutLocked
    val isEditMode = editModeRaw && !layoutLocked

    val session = remember {
        PanelSessionUiState(
            overlayPortal = PanelOverlayPortalState(),
            modalHost = PanelModalHostState(),
            keyboardCandidateHost = KeyboardCandidateOverlayHost(),
            folderReturnState = FolderReturnState(),
            commandSheetReturn = CommandSheetReturnState(),
            cardDragTrashState = CardDragTrashState(),
            pageViewports = PageViewportStore()
        )
    }
    val subPanelNav = rememberSubPanelNavigationController(repository, session.overlayPortal) {
        session.keyboardCandidateHost.dismiss()
    }
    val validSubPanelIds = remember(structure.subPanels) { structure.subPanels.mapTo(HashSet()) { it.id } }
    LaunchedEffect(validSubPanelIds) { subPanelNav.pruneMissing(validSubPanelIds) }
    val activeSubPanel = remember(subPanelNav.stack, structure.subPanels) {
        subPanelNav.activeSubPanel(structure.subPanels)
    }
    val standaloneToolClose = remember { StandaloneToolCloseCoordinator() }
    standaloneToolClose.activeKind = activeSubPanel?.kind?.takeIf { it != SubPanelKind.CARDS }
    val activeScopeId = activeSubPanel?.id ?: ""
    val requestGuardedExitSubPanel: () -> Unit = {
        if (subPanelNav.canPop()) {
            standaloneToolClose.requestCloseActive { subPanelNav.pop(activeScopeId) }
        }
    }
    val visibleTrueIndices = remember(structure.pages, activeScopeId) {
        structure.pages.indices.filter { structure.pages[it].subPanelId == activeScopeId }
    }
    val visiblePages = remember(structure.pages, visibleTrueIndices) {
        visibleTrueIndices.map { structure.pages[it] }
    }
    val visiblePageIds = remember(visiblePages) { visiblePages.map { it.id } }

    val latestOpenProgress by rememberUpdatedState(openProgressProvider)
    val isPanelOpen by remember { derivedStateOf { latestOpenProgress() > 0f } }
    PanelKeepAwakeEffect(systemController, isPanelOpen)

    val themeConfig = remember(structure.themeConfig, activeSubPanel) {
        activeSubPanel?.let { resolveSubPanelTheme(structure.themeConfig, it) } ?: structure.themeConfig
    }
    val systemDark = isSystemInDarkTheme()
    val effectiveThemeConfig = remember(themeConfig, systemDark) {
        resolveEffectiveThemeConfig(themeConfig, systemDark)
    }
    val resolvedPanelStyle = remember(effectiveThemeConfig) {
        ThemeStyleResolver.resolvePanelStyle(effectiveThemeConfig)
    }
    val palette = remember(resolvedPanelStyle) { resolvedPanelStyle.toPanelPalette() }
    val subPanelPortalProgress = rememberSubPanelPortalProgress(subPanelNav, themeConfig.resolvedSubPanelMs())

    RepositoryPersistenceFeedback(repository, enabled = isPanelOpen)
    PanelCorruptSchemaNoticeEffect(repository, isPanelOpen)

    val gestureOwnership = remember { PanelGestureOwnership() }
    // Non-observable, idempotent bookkeeping must precede child composition: an
    // editing child can immediately replace the deleted first-card anchor.
    if (isEditMode) session.pageViewports.beginEditing()
    SideEffect { if (!isEditMode) session.pageViewports.finishEditing(save = true) }
    val allPageIds = remember(structure.pages) { structure.pages.map { it.id } }
    LaunchedEffect(allPageIds) { session.pageViewports.retain(allPageIds.toSet()) }

    val aiWindowState by ScreenCaptureAiBridge.panelAiWindow.collectAsState()
    val showAiAgent = aiWindowState.open
    val browserSession = remember(context) { IndependentBrowserSession(context.applicationContext) }
    val hardwareStatuses = remember(context) { SystemMonitor.observe(context) }

    PanelSessionSyncEffects(
        repository = repository,
        systemController = systemController,
        browserSession = browserSession,
        session = session,
        subPanelNav = subPanelNav,
        isPanelOpen = isPanelOpen,
        openSessionToken = openSessionToken,
        activeSession = activeSession,
        activeSubPanel = activeSubPanel,
        showAiAgent = showAiAgent,
        onFloatingWorkspaceInputMode = onFloatingWorkspaceInputMode
    )
    val configurationRestoreGeneration by repository.configurationRestoreGeneration.collectAsState()
    // Synchronously invalidate stale viewport memories before pager/child pages compose on restore.
    session.pageViewports.syncRestoreGeneration(configurationRestoreGeneration)
    val pageCount = visiblePages.size.coerceAtLeast(1)
    val initialLocalPage = remember(activeScopeId, configurationRestoreGeneration) {
        visibleTrueIndices.indexOf(repository.state.value.currentPageIndex).let { if (it >= 0) it else 0 }
    }
    val pagerState = key(activeScopeId, configurationRestoreGeneration) {
        rememberResidentLoopPagerState(initialRealPage = initialLocalPage, pageCount = pageCount)
    }
    val latestCurrentTruePage by rememberUpdatedState {
        visibleTrueIndices.getOrElse(pagerState.currentRealPage) { visibleTrueIndices.firstOrNull() ?: 0 }
    }
    PanelVisibilityAndImportEffects(
        repository = repository,
        session = session,
        subPanelNav = subPanelNav,
        gestureOwnership = gestureOwnership,
        isPanelOpen = isPanelOpen,
        isEditMode = isEditMode,
        layoutLocked = layoutLocked,
        readCurrentTruePage = { latestCurrentTruePage() }
    )
    var pagerNavigation by remember(pagerState) { mutableStateOf<LoopPagerNavigation?>(null) }
    val observedPageIndexState = repository.collectStateSlice("panel_page_index") { it.currentPageIndex }
    val latestVisiblePageIds by rememberUpdatedState(visiblePageIds)

    fun navigatePage(targetLocal: Int, direction: Int = 0) {
        val latest = repository.state.value
        val currentVisibleIndices = latest.pages.indices.filter { latest.pages[it].subPanelId == activeScopeId }
        val clampedLocal = targetLocal.coerceIn(0, (currentVisibleIndices.size - 1).coerceAtLeast(0))
        val targetTrue = currentVisibleIndices.getOrElse(clampedLocal) { return }
        if (currentVisibleIndices.map { latest.pages[it].id } == visiblePageIds && pageCount > 1) {
            pagerNavigation = LoopPagerNavigation((pagerNavigation?.sequence ?: 0L) + 1, clampedLocal, direction)
        }
        if (latest.currentPageIndex != targetTrue) repository.setCurrentPageIndex(targetTrue)
    }

    BindResidentLoopPagerReconciler(
        pagerState = pagerState,
        initialLocalPage = initialLocalPage,
        visibleTrueIndices = visibleTrueIndices,
        readRepositoryIndex = {
            val observedIndex = observedPageIndexState.value
            val latest = repository.state.value
            val latestVisibleIds = latest.pages.filter { it.subPanelId == activeScopeId }.map { it.id }
            if (latestVisiblePageIds != visiblePageIds || latestVisibleIds != visiblePageIds) null else {
                val activeId = latest.pages.getOrNull(observedIndex)?.id
                latestVisibleIds.indexOf(activeId).let { if (it >= 0) it else 0 }
            }
        },
        readNavigation = { pagerNavigation },
        readAnimMs = {
            if (!isPanelOpen || subPanelNav.shouldSnapPageTransition()) 0
            else repository.state.value.themeConfig.resolvedPageSwitchMs()
        },
        onPersistTruePage = { targetTrue -> repository.setCurrentPageIndex(targetTrue) },
        restoreGeneration = configurationRestoreGeneration,
        readRestoreGeneration = { repository.configurationRestoreGeneration.value }
    )

    PanelIconPrewarmEffect(repository, structure.pages, structure.appAppearanceOverrides)

    val allowLayoutEdit = remember(context, repository) { { checkLayoutEditAllowed(context, repository) } }
    val commitPanelGeometry = remember(context, repository, session, activeSubPanel, activeSession) {
        { edited: ThemeConfig, isPhoneLandscape: Boolean ->
            val ok = commitPanelGeometryUpdate(repository, activeSubPanel?.id, edited, isPhoneLandscape, activeSession)
            if (ok) {
                session.previewPanelTheme = null
            } else {
                Toast.makeText(context, "保存面板尺寸与位置失败，请检查布局锁定后重试", Toast.LENGTH_SHORT).show()
            }
            ok
        }
    }
    val configurationForBack = LocalConfiguration.current
    val isPhoneLandscapeNow = configurationForBack.screenWidthDp > configurationForBack.screenHeightDp &&
        configurationForBack.smallestScreenWidthDp < 600
    val latestTriggerZoneTargetSpotId by rememberUpdatedState(triggerZoneTargetSpotId)
    val latestConsumeTriggerZoneRequest by rememberUpdatedState(onConsumeTriggerZoneRequest)
    LaunchedEffect(isPanelOpen, isEditMode, layoutLocked, triggerZoneRequestToken) {
        if (triggerZoneRequestToken <= 0) return@LaunchedEffect
        if (layoutLocked) {
            latestConsumeTriggerZoneRequest(triggerZoneRequestToken)
            return@LaunchedEffect
        }
        if (!isPanelOpen || !isEditMode) return@LaunchedEffect
        val targetSpot = latestTriggerZoneTargetSpotId
        latestConsumeTriggerZoneRequest(triggerZoneRequestToken)
        session.openTriggerZoneOverlay(
            targetSpotId = targetSpot,
            allowLayoutEdit = allowLayoutEdit,
            onCommitPreview = { preview -> commitPanelGeometry(preview, isPhoneLandscapeNow) }
        )
    }
    val editorBack by rememberUpdatedState<() -> Boolean>({
        session.handleEditorBack(
            repository = repository,
            subPanelNav = subPanelNav,
            activeScopeId = activeScopeId,
            allowLayoutEdit = allowLayoutEdit,
            onCommitPreview = { preview -> commitPanelGeometry(preview, isPhoneLandscapeNow) },
            onRequestExitSubPanel = {
                if (subPanelNav.canPop()) {
                    standaloneToolClose.requestCloseActive { subPanelNav.pop(activeScopeId) }
                    true
                } else {
                    false
                }
            }
        )
    })
    PanelBackEffect(
        priority = OverlayBackRegistry.PRIORITY_EDITOR,
        ownerKeyPrefix = "panel.editor",
        enabled = isPanelOpen
    ) { editorBack() }

    val latestOpenEmbeddedApp by rememberUpdatedState(onOpenEmbeddedApplication)
    val latestRequestClose by rememberUpdatedState(onRequestClose)
    val latestOpenMainApp by rememberUpdatedState(onOpenMainApp)
    val latestOpenSubPanel by rememberUpdatedState<(String, Rect?) -> Unit> { targetSubId, anchorBounds ->
        subPanelNav.open(activeScopeId, targetSubId, anchorBounds)
    }

    val closePanelForExternalApp = remember { { latestRequestClose() } }
    val openMainAppStable = remember { { latestOpenMainApp() } }
    val addAboveComponent = remember(repository, session) {
        { componentId: String ->
            if (allowLayoutEdit()) {
                val page = repository.state.value.pages.getOrNull(latestCurrentTruePage())
                if (page?.components?.findComponent(componentId) != null) {
                    session.openAddComponentModal(
                        targetPageId = page.id,
                        targetContainerId = page.components.parentContainerId(componentId),
                        beforeComponentId = componentId,
                        targetGridCell = null,
                        clearCommandSheetReturn = true
                    )
                }
            }
        }
    }
    val panelActions = remember(context, repository, browserSession, session) {
        createPanelActions(
            context = context,
            repository = repository,
            browserSession = browserSession,
            session = session,
            allowLayoutEdit = allowLayoutEdit,
            closePanelForExternalApp = closePanelForExternalApp,
            openEmbeddedApplication = { target -> latestOpenEmbeddedApp(target) },
            openSubPanel = { targetSubId, anchorBounds -> latestOpenSubPanel(targetSubId, anchorBounds) }
        )
    }
    val onBrightnessAdjusting = remember(session) { { adjusting: Boolean -> session.isAdjustingBrightness = adjusting } }
    val onOpenEditDialog = remember(repository, session) {
        { comp: ComponentItem ->
            if (allowLayoutEdit()) {
                val pages = repository.state.value.pages
                val ownerPageId = com.example.globalminusone.ui.panel.cards.resolveSourcePageId(
                    pages, latestCurrentTruePage(), comp.id
                )
                repository.selectComponent(comp.id)
                session.openComponentEditor(comp, ownerPageId, allowLayoutEdit)
            }
        }
    }
    val onOpenBottomNineKeyBar = remember(session) {
        { session.showQuickToolsPopup = false; session.commandSheetReturn.clear(); session.showNineKeyMenu = true }
    }
    val openAddComponentCore = remember(repository, session) {
        {
            val targetPage = repository.state.value.pages.getOrNull(latestCurrentTruePage())
            session.openAddComponentModal(
                targetPageId = targetPage?.id,
                beforeComponentId = targetPage?.components
                    ?.lastOrNull { it.type == ComponentType.OPERATION_BAR }?.id,
                clearCommandSheetReturn = false,
                allowLayoutEdit = allowLayoutEdit
            )
            Unit
        }
    }
    val onOpenAddComponent = remember(openAddComponentCore, allowLayoutEdit, session) {
        {
            if (allowLayoutEdit()) {
                session.commandSheetReturn.clear()
                openAddComponentCore()
            }
        }
    }
    val onOpenAddAtGridCell = remember(repository, session) {
        { col: Int, row: Int ->
            session.openAddComponentModal(
                targetPageId = repository.state.value.pages.getOrNull(latestCurrentTruePage())?.id,
                targetGridCell = col to row,
                allowLayoutEdit = allowLayoutEdit
            )
            Unit
        }
    }
    val onAddAboveComponentTop = remember(repository, session) {
        { targetId: String ->
            session.openAddComponentModal(
                targetPageId = repository.state.value.pages.getOrNull(latestCurrentTruePage())?.id,
                beforeComponentId = targetId,
                allowLayoutEdit = allowLayoutEdit
            )
            Unit
        }
    }

    val panelDensity = LocalDensity.current
    val floatingWindowOpen = session.showFileBrowser || session.showBrowser || showAiAgent

    val cardCapabilities = rememberCardRuntimeCapabilities(repository, systemController, widgetHostManager, context)

    GlobalMinusOneTheme(darkTheme = palette.isDark) {
    CompositionLocalProvider(
        LocalContainerPresentation provides remember { ContainerPresentation() },
        LocalFolderReturnState provides session.folderReturnState,
        LocalPanelPalette provides palette,
        LocalCardRuntimeCapabilities provides cardCapabilities,
        LocalPanelActiveSide provides activeSide,
        LocalKeyboardCandidateOverlayHost provides session.keyboardCandidateHost,
        LocalAppAppearanceOverrides provides structure.appAppearanceOverrides,
        LocalPanelOpen provides isPanelOpen,
        LocalHardwareStatusFlow provides hardwareStatuses,
        LocalLayoutLocked provides layoutLocked,
        LocalPanelModalHost provides session.modalHost,
        LocalPanelModalHostOrNull provides session.modalHost,
        LocalPanelOverlayPortal provides session.overlayPortal,
        LocalPanelGestureOwnership provides gestureOwnership,
        LocalAddAboveComponent provides addAboveComponent,
        LocalPanelActions provides panelActions,
        LocalCardDragTrashState provides session.cardDragTrashState,
        LocalEditStudioInsets provides remember { EditStudioInsetsState() }
    ) {
        PendingPanelPodDispatchEffect(
            isPanelOpen = isPanelOpen,
            repository = repository,
            onClosePanel = closePanelForExternalApp
        )
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val maskBaseColor = remember(themeConfig.maskColorHex) {
                Color((themeConfig.maskColorHex and 0x00FFFFFFL) or 0xFF000000L)
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .cardLongPressToEdit("panel-background", !layoutLocked, ignoreOwnedGesture = true) {
                        if (isEditMode) {
                            session.openGlobalAppearanceModal(
                                repository.state.value.pages.getOrNull(latestCurrentTruePage())?.id
                            )
                        } else if (allowLayoutEdit() && !repository.setEditMode(true)) {
                            Toast.makeText(context, "进入编辑模式失败，请检查布局锁定后重试", Toast.LENGTH_SHORT).show()
                        }
                    }
                    .drawBehind {
                        val p = latestOpenProgress().coerceIn(0f, 1f)
                        val maskAlpha = (p * (themeConfig.maskAlphaPercent / 100f)).coerceIn(0f, 0.95f)
                        if (maskAlpha > 0f) drawRect(maskBaseColor.copy(alpha = maskAlpha))
                    }
                    .strictPanelBackgroundTap {
                        session.handleBackgroundTap(
                            repository = repository,
                            subPanelNav = subPanelNav,
                            floatingWindowOpen = floatingWindowOpen,
                            layoutLocked = layoutLocked,
                            isEditMode = isEditMode,
                            allowLayoutEdit = allowLayoutEdit,
                            onRequestClose = { standaloneToolClose.requestCloseActive(onRequestClose) },
                            onCommitPreview = { preview -> commitPanelGeometry(preview, isPhoneLandscapeNow) }
                        )
                    }
            )

            val isRightSide = activeAnchor == PanelAnchor.RIGHT
            val screenWidthPx = constraints.maxWidth.toFloat()
            val screenHeightPx = constraints.maxHeight.toFloat()
            val swDp = LocalConfiguration.current.smallestScreenWidthDp.toFloat()
            val layoutRes = remember(
                screenWidthPx, screenHeightPx, themeConfig, session.previewPanelTheme,
                activeAnchor, panelDensity.density, swDp, activeSession, activeSubPanel
            ) {
                resolvePanelLayout(
                    screenWidthPx, screenHeightPx, themeConfig, session.previewPanelTheme,
                    activeSubPanel != null, activeAnchor, panelDensity.density, swDp, activeSession, activeSubPanel
                )
            }
            val geometry = layoutRes.bounds
            val geometryTheme = layoutRes.geometryTheme
            val isLandscape = layoutRes.isLandscape
            val isLargeScreen = layoutRes.isLargeScreen
            val containerPresentation = LocalContainerPresentation.current
            val cornerRadius = themeConfig.cardCornerRadiusDp.dp
            val panelShape = remember(activeAnchor, cornerRadius) {
                resolvePanelCornerShape(activeAnchor, cornerRadius)
            }
            val panelWindowRect = remember(geometry) {
                Rect(geometry.x, geometry.y, geometry.x + geometry.width, geometry.y + geometry.height)
            }
            SideEffect {
                containerPresentation?.settledPanelBoundsInRoot = panelWindowRect
            }

            Box(
                modifier = Modifier
                    .offset { IntOffset(geometry.x.roundToInt(), geometry.y.roundToInt()) }
                    .size(with(panelDensity) { geometry.width.toDp() }, with(panelDensity) { geometry.height.toDp() })
                    .graphicsLayer {
                        val p = latestOpenProgress().coerceIn(0f, 1f)
                        val (slideX, slideY) = resolvePanelSlideTranslation(
                            activeAnchor, p, geometry, screenWidthPx, screenHeightPx
                        )
                        val resolvedAlpha = resolvePanelContainerAlpha(
                            openProgress = p,
                            isAdjustingBrightness = session.isAdjustingBrightness,
                            triggerZoneExpanded = session.triggerZoneExpanded
                        )
                        applyPanelWithSubPanelPortal(
                            baseTranslationX = slideX,
                            baseTranslationY = slideY,
                            baseAlpha = resolvedAlpha,
                            portalProgress = subPanelPortalProgress(),
                            direction = subPanelNav.transitionDirection,
                            anchorBounds = subPanelNav.transitionAnchorBounds,
                            panelBounds = panelWindowRect,
                            style = themeConfig.moduleAnimations.subPanelTransitionStyle
                        )
                        shape = panelShape
                        clip = true
                    }
                    .onGloballyPositioned { coordinates ->
                        val rect = coordinates.boundsInWindow()
                        containerPresentation?.panelBounds = ContainerPopupBounds(
                            rect.left.roundToInt(), rect.top.roundToInt(),
                            rect.right.roundToInt(), rect.bottom.roundToInt()
                        )
                    }
                    .background(palette.panelBackgroundBrush)
                    .subPanelPortalRim(
                        subPanelPortalProgress, subPanelNav.transitionDirection, palette.accent,
                        cornerRadius, themeConfig.moduleAnimations.subPanelTransitionStyle
                    )
            ) {
                val animMs = themeConfig.resolvedModalMenuMs()
                val applyTopStatusPad = !themeConfig.coverStatusBar && (activeAnchor != PanelAnchor.BOTTOM || geometry.y <= 1f)
                val panelBottomGapPx = (screenHeightPx - (geometry.y + geometry.height)).coerceAtLeast(0f)
                val imeInsets = WindowInsets.ime
                val navBarInsets = WindowInsets.navigationBars
                val chromeAlphaState = animateFloatAsState(
                    targetValue = if (isEditMode) 0f else 1f,
                    animationSpec = MotionTokens.chromeFadeSpec(animMs),
                    label = "panel-chrome-alpha"
                )
                Column(
                    modifier = Modifier.fillMaxSize()
                        .then(if (applyTopStatusPad) Modifier.statusBarsPadding() else Modifier)
                        .navigationBarsPadding()
                        .panelExtraImeBottomPadding(panelBottomGapPx, imeInsets, navBarInsets)
                ) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            if (activeAnchor == PanelAnchor.BOTTOM) {
                                val bottomSlideDistancePx = resolveBottomSlideDistancePx(geometry, screenHeightPx)
                                BottomDrawerDragHandle(
                                    palette, !isEditMode && !floatingWindowOpen, bottomSlideDistancePx,
                                    onDragCloseProgress, onSettleDragClose
                                )
                            }
                            val headerSubPanel = activeSubPanel.takeUnless { subPanelNav.isAtSessionRoot() }
                            if (headerSubPanel != null && !isEditMode) {
                                val headerTokens = currentPanelOverlayTokens(palette)
                                val headerBorder = if (headerTokens.isDark) null else BorderStroke(0.5.dp, headerTokens.cardBorder)
                                Row(
                                    modifier = Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 10.dp)
                                        .graphicsLayer { alpha = chromeAlphaState.value },
                                    horizontalArrangement = if (isRightSide) Arrangement.Start else Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = headerTokens.elevatedSurface.copy(alpha = 0.92f),
                                        border = headerBorder
                                    ) {
                                        SubPanelHeaderPill(
                                            subPanel = headerSubPanel,
                                            isEditMode = false,
                                            pillDivider = headerTokens.divider,
                                            palette = palette,
                                            onExitSubPanel = requestGuardedExitSubPanel,
                                            onOpenSettings = {
                                                if (allowLayoutEdit()) subPanelNav.openSubPanelEditor(headerSubPanel.id)
                                            }
                                        )
                                    }
                                }
                            } else {
                                Spacer(Modifier.height(6.dp))
                            }

                            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                                if (activeSubPanel != null && activeSubPanel.kind != SubPanelKind.CARDS) {
                                    StandaloneToolSubPanel(
                                        kind = activeSubPanel.kind,
                                        repository = repository,
                                        browserSession = browserSession,
                                        isPanelOpen = isPanelOpen,
                                        onHostInputAllow = onBrowserHostInputAllowed,
                                        onPopOutFloating = {
                                            val targetKind = activeSubPanel.kind
                                            subPanelNav.pop(activeScopeId)
                                            when (targetKind) {
                                                SubPanelKind.BROWSER -> session.openBrowser()
                                                SubPanelKind.FILE_MANAGER -> session.openFileBrowser()
                                                else -> Unit
                                            }
                                        },
                                        onExitSubPanel = { subPanelNav.pop(activeScopeId) },
                                        onRequestClose = closePanelForExternalApp,
                                        closeCoordinator = standaloneToolClose
                                    )
                                } else {
                                    PanelPagerHost(
                                        repository = repository,
                                        systemController = systemController,
                                        widgetHostManager = widgetHostManager,
                                        pagerState = pagerState,
                                        pages = structure.pages,
                                        visibleTrueIndices = visibleTrueIndices,
                                        visiblePageIds = visiblePageIds,
                                        restoreGeneration = configurationRestoreGeneration,
                                        themeConfig = themeConfig,
                                        session = session,
                                        floatingWindowOpen = floatingWindowOpen,
                                        editingSubPanelId = subPanelNav.editingSubPanelId,
                                        gestureOwnership = gestureOwnership,
                                        onBrightnessAdjusting = onBrightnessAdjusting,
                                        onRequestClose = closePanelForExternalApp,
                                        onOpenMainApp = openMainAppStable,
                                        onOpenEditDialog = onOpenEditDialog,
                                        onOpenBottomNineKeyBar = onOpenBottomNineKeyBar,
                                        onOpenAddComponent = onOpenAddComponent,
                                        onAddAboveComponentTop = onAddAboveComponentTop,
                                        onOpenAddAtGridCell = onOpenAddAtGridCell
                                    )
                                }
                            }
                        }
                        if (session.showQuickToolsPopup && !isEditMode) {
                            Box(
                                modifier = Modifier.fillMaxSize().clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { session.showQuickToolsPopup = false }
                            )
                        }
                    }

                    if (!isEditMode) {
                        PanelThumbDock(
                            currentPageProvider = { pagerState.currentRealPage },
                            pages = visiblePages,
                            activeSide = activeSide,
                            layoutLocked = layoutLocked,
                            quickToolsExpanded = session.showQuickToolsPopup,
                            onQuickToolsToggle = { session.showQuickToolsPopup = it },
                            palette = palette,
                            chromeAlphaProvider = { chromeAlphaState.value },
                            onOpenCommandSheet = onOpenBottomNineKeyBar,
                            onOpenBrowser = { session.openBrowser() },
                            onOpenFiles = { session.openFileBrowser() },
                            onOpenAddComponent = onOpenAddComponent,
                            onEnterEditMode = {
                                session.showQuickToolsPopup = false
                                if (allowLayoutEdit()) {
                                    if (repository.setEditMode(true)) {
                                        Toast.makeText(context, "已进入编辑模式，长按卡片拖动", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, "进入编辑模式失败，请检查布局锁定后重试", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            onOpenAiAgent = {
                                session.showQuickToolsPopup = false
                                ScreenCaptureAiBridge.openPanelAiWindow(diagnostics = false)
                            }
                        )
                    } else {
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }

            if (!isEditMode && !floatingWindowOpen && !session.hasOpenBlockingOverlay(subPanelNav.editingSubPanelId)) {
                KeyboardCandidateOverlayLayer(
                    host = session.keyboardCandidateHost,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        alpha = latestOpenProgress().coerceIn(0f, 1f)
                    }
                )
            }

            val overlayAnimMs = themeConfig.resolvedModalMenuMs()
            val containerAnimMs = themeConfig.resolvedContainerPopupMs()
            PanelFloatingWorkspacesHost(
                repository = repository,
                pages = structure.pages,
                palette = palette,
                browserSession = browserSession,
                showBrowser = session.showBrowser,
                showFileBrowser = session.showFileBrowser,
                fileBrowserOpenToken = session.fileBrowserOpenToken,
                showAiAgent = showAiAgent,
                aiOpenToken = aiWindowState.requestToken.toInt(),
                aiInitialDiagnostics = aiWindowState.initialDiagnostics,
                previewFileShortcut = session.previewFileShortcut,
                isPanelOpen = isPanelOpen,
                containerAnimMs = containerAnimMs,
                latestOpenProgress = { latestOpenProgress() },
                onBrowserHostInputAllow = onBrowserHostInputAllowed,
                onFileContentVisibilityChange = { visible ->
                    if (session.showFileBrowser) session.fileWindowContentVisible = visible
                },
                onCloseBrowser = { session.showBrowser = false },
                onCloseFileBrowser = session::closeFileBrowser,
                onClosePanel = onRequestClose
            )

            if (isEditMode && isPanelOpen) {
                PanelEditOverlaysHost(
                    repository = repository,
                    session = session,
                    subPanelNav = subPanelNav,
                    pagerState = pagerState,
                    pages = structure.pages,
                    visiblePages = visiblePages,
                    visibleTrueIndices = visibleTrueIndices,
                    gridColumns = structure.gridColumns,
                    heightUnitDp = structure.heightUnitDp,
                    activeScopeId = activeScopeId,
                    activeSubPanel = activeSubPanel,
                    activeSession = activeSession,
                    activeAnchor = activeAnchor,
                    geometryTheme = geometryTheme,
                    geometry = geometry,
                    screenWidthPx = screenWidthPx,
                    screenHeightPx = screenHeightPx,
                    isRightSide = isRightSide,
                    isLandscape = isLandscape,
                    isLargeScreen = isLargeScreen,
                    layoutLocked = layoutLocked,
                    allowLayoutEdit = allowLayoutEdit,
                    onCommitPanelGeometry = commitPanelGeometry,
                    onNavigatePage = ::navigatePage,
                    onOpenAddComponent = onOpenAddComponent,
                    onRequestExitSubPanel = requestGuardedExitSubPanel
                )
            }

            PanelModalsHost(
                repository = repository,
                systemController = systemController,
                session = session,
                subPanelNav = subPanelNav,
                pagerState = pagerState,
                pages = structure.pages,
                subPanels = structure.subPanels,
                visibleTrueIndices = visibleTrueIndices,
                activeScopeId = activeScopeId,
                activeSubPanelId = activeSubPanel?.id,
                layoutLocked = layoutLocked,
                isEditMode = isEditMode,
                isPanelOpen = isPanelOpen,
                overlayAnimMs = overlayAnimMs,
                palette = palette,
                browserNightMode = browserSession.nightMode,
                panelWindowRect = panelWindowRect,
                screenHeightPx = screenHeightPx,
                allowLayoutEdit = allowLayoutEdit,
                onNavigatePage = ::navigatePage,
                onOpenAddComponentCore = openAddComponentCore,
                onRequestBindWidget = onRequestBindWidget,
                onRequestClose = onRequestClose,
                onOpenMainApp = onOpenMainApp
            )
        }
    }
    }
}

internal fun resolvePanelContainerAlpha(
    openProgress: Float,
    isAdjustingBrightness: Boolean,
    triggerZoneExpanded: Boolean
): Float {
    val p = if (openProgress.isFinite()) openProgress.coerceIn(0f, 1f) else 0f
    val modeScale = when {
        isAdjustingBrightness -> 0.25f
        triggerZoneExpanded -> 0.42f
        else -> 1f
    }
    return (p * modeScale).coerceIn(0f, 1f)
}

internal fun resolvePanelExtraImeBottomPx(
    imeBottomPx: Int,
    navBarBottomPx: Int,
    panelBottomGapPx: Float
): Float {
    val safeGap = if (panelBottomGapPx.isFinite()) panelBottomGapPx.coerceAtLeast(0f) else 0f
    return (imeBottomPx.coerceAtLeast(0).toFloat() - safeGap - navBarBottomPx.coerceAtLeast(0).toFloat())
        .coerceAtLeast(0f)
}

internal fun computePanelExtraImeBottomPx(
    imeBottomPx: Int,
    navBarBottomPx: Int,
    panelBottomGapPx: Float,
    maxAvailableHeightPx: Int? = null
): Int {
    val raw = resolvePanelExtraImeBottomPx(
        imeBottomPx = imeBottomPx,
        navBarBottomPx = navBarBottomPx,
        panelBottomGapPx = panelBottomGapPx
    ).roundToInt().coerceAtLeast(0)
    return if (maxAvailableHeightPx != null) raw.coerceAtMost(maxAvailableHeightPx.coerceAtLeast(0)) else raw
}

private fun Modifier.panelExtraImeBottomPadding(
    panelBottomGapPx: Float,
    imeInsets: WindowInsets,
    navBarInsets: WindowInsets
): Modifier = layout { measurable, constraints ->
    val extraBottomPx = computePanelExtraImeBottomPx(
        imeBottomPx = imeInsets.getBottom(this),
        navBarBottomPx = navBarInsets.getBottom(this),
        panelBottomGapPx = panelBottomGapPx,
        maxAvailableHeightPx = if (constraints.hasBoundedHeight) constraints.maxHeight else null
    )
    val placeable = measurable.measure(constraints.offset(vertical = -extraBottomPx))
    val width = constraints.constrainWidth(placeable.width)
    val height = constraints.constrainHeight(placeable.height + extraBottomPx)
    layout(width, height) {
        placeable.placeRelative(0, 0)
    }
}

internal fun resolvePanelPagerUserScrollEnabled(
    pageCount: Int,
    floatingWindowOpen: Boolean,
    editingSubPanelId: String?,
    session: PanelSessionUiState
): Boolean = pageCount > 1 &&
    !floatingWindowOpen &&
    !session.panelGeometryExpanded &&
    !session.triggerZoneExpanded &&
    !session.hasOpenBlockingOverlay(editingSubPanelId) &&
    session.modalHost.entry == null &&
    !session.overlayPortal.hasEntries

/**
 * Isolated pager host so reading [PanelGestureOwnership.exclusiveHorizontalActive],
 * `cardDragTrashState.isDragging`, modal/portal flags, and [PanelPageLayoutState]
 * never invalidates [MinusOneOverlayContainer].
 */
@Composable
private fun PanelPagerHost(
    repository: MinusOneRepository,
    systemController: SystemController,
    widgetHostManager: WidgetHostManager,
    pagerState: ResidentLoopPagerState,
    pages: List<PageConfig>,
    visibleTrueIndices: List<Int>,
    visiblePageIds: List<String>,
    restoreGeneration: Long,
    themeConfig: ThemeConfig,
    session: PanelSessionUiState,
    floatingWindowOpen: Boolean,
    editingSubPanelId: String?,
    gestureOwnership: PanelGestureOwnership,
    onBrightnessAdjusting: (Boolean) -> Unit,
    onRequestClose: () -> Unit,
    onOpenMainApp: () -> Unit,
    onOpenEditDialog: (ComponentItem) -> Unit,
    onOpenBottomNineKeyBar: () -> Unit,
    onOpenAddComponent: () -> Unit,
    onAddAboveComponentTop: (String) -> Unit,
    onOpenAddAtGridCell: (Int, Int) -> Unit
) {
    val layoutState by repository.collectStateSlice("panel_page_layout") { it.toPanelPageLayoutState() }
    val pageCount = visiblePageIds.size.coerceAtLeast(1)
    // Keep Modifier.scrollable mounted across transient child gesture ownership/trash states
    // so touching a slider or horizontal card never tears down and restarts the pager pointer node.
    val pagerUserScrollEnabled = resolvePanelPagerUserScrollEnabled(
        pageCount = pageCount,
        floatingWindowOpen = floatingWindowOpen,
        editingSubPanelId = editingSubPanelId,
        session = session
    )
    fun canPagerScrollNow(): Boolean =
        pagerUserScrollEnabled &&
            !session.cardDragTrashState.isDragging &&
            !gestureOwnership.exclusiveHorizontalActive

    ResidentLoopPager(
        state = pagerState,
        pageKey = { "$restoreGeneration:${visiblePageIds.getOrElse(it) { "empty_$it" }}" },
        transition = themeConfig.pageTransition,
        pageSwitchMs = themeConfig.resolvedPageSwitchMs(),
        userScrollEnabled = pagerUserScrollEnabled,
        pageCount = visibleTrueIndices.size.coerceAtLeast(1),
        canScrollNow = ::canPagerScrollNow,
        modifier = Modifier.fillMaxSize()
    ) { localPageIndex ->
        val pageIndex = visibleTrueIndices.getOrNull(localPageIndex) ?: return@ResidentLoopPager
        val targetPage = pages.getOrNull(pageIndex) ?: return@ResidentLoopPager
        val isViewportActive by remember(pagerState, localPageIndex) {
            derivedStateOf {
                !pagerState.isScrollInProgress && pagerState.settledRealPage == localPageIndex
            }
        }
        val panelStyle = LocalPanelPalette.current.resolvedStyle
        val pageStyle = remember(panelStyle, targetPage.bgColorHex) {
            ThemeStyleResolver.resolvePageStyle(panelStyle, targetPage)
        }
        CompositionLocalProvider(
            LocalResolvedPageStyle provides pageStyle,
            LocalPageViewport provides session.pageViewports.page(targetPage.id),
            LocalPageViewportActive provides isViewportActive
        ) {
            when (targetPage.layoutType) {
                PageLayoutType.FREE -> FreeLayoutPage(
                    page = targetPage,
                    pageIndex = pageIndex,
                    layoutState = layoutState,
                    repository = repository,
                    systemController = systemController,
                    widgetHostManager = widgetHostManager,
                    onBrightnessAdjusting = onBrightnessAdjusting,
                    onRequestClose = onRequestClose,
                    onOpenMainApp = onOpenMainApp,
                    onOpenEditDialog = onOpenEditDialog,
                    onOpenBottomNineKeyBar = onOpenBottomNineKeyBar,
                    onOpenAddComponent = onOpenAddComponent
                )
                PageLayoutType.GRID -> GridLayoutPage(
                    page = targetPage,
                    pageIndex = pageIndex,
                    layoutState = layoutState,
                    repository = repository,
                    systemController = systemController,
                    widgetHostManager = widgetHostManager,
                    onBrightnessAdjusting = onBrightnessAdjusting,
                    onRequestClose = onRequestClose,
                    onOpenMainApp = onOpenMainApp,
                    onOpenEditDialog = onOpenEditDialog,
                    onOpenBottomNineKeyBar = onOpenBottomNineKeyBar,
                    onOpenAddComponent = onOpenAddComponent,
                    onAddAboveComponent = onAddAboveComponentTop,
                    onAddAtGridCell = onOpenAddAtGridCell
                )
                PageLayoutType.LINEAR -> LinearLayoutPage(
                    page = targetPage,
                    pageIndex = pageIndex,
                    layoutState = layoutState,
                    repository = repository,
                    systemController = systemController,
                    widgetHostManager = widgetHostManager,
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

@Composable
private fun PendingPanelPodDispatchEffect(
    isPanelOpen: Boolean,
    repository: MinusOneRepository,
    onClosePanel: () -> Unit
) {
    val pendingPod by ScreenCaptureAiBridge.pendingPanelPod.collectAsState()
    val launchPod = com.example.globalminusone.ui.panel.agent.rememberAgentPanelPodLauncher(
        repository = repository,
        onClosePanel = onClosePanel
    )
    val latestLaunchPod by rememberUpdatedState(launchPod)
    LaunchedEffect(isPanelOpen, pendingPod?.token) {
        val req = pendingPod ?: return@LaunchedEffect
        if (!isPanelOpen) return@LaunchedEffect
        val consumed = ScreenCaptureAiBridge.consumePendingPanelPod(expectedToken = req.token) ?: return@LaunchedEffect
        latestLaunchPod(consumed.target)
    }
}

@Composable
private fun PanelKeepAwakeEffect(systemController: SystemController, isPanelOpen: Boolean) {
    val keepAwake by systemController.keepAwake.collectAsState()
    val panelView = LocalView.current
    SideEffect { panelView.keepScreenOn = keepAwake && isPanelOpen }
    DisposableEffect(panelView) { onDispose { panelView.keepScreenOn = false } }
}

@Composable
private fun PanelCorruptSchemaNoticeEffect(repository: MinusOneRepository, isPanelOpen: Boolean) {
    val context = LocalContext.current
    val corruptStateNotice by repository.corruptStateRecoveredNotice.collectAsState()
    val futureSchemaVersion by repository.futureSchemaNoticeVersion.collectAsState()
    LaunchedEffect(isPanelOpen, corruptStateNotice, futureSchemaVersion) {
        val futureVer = futureSchemaVersion
        if (isPanelOpen && futureVer != null) {
            val preserved = withContext(Dispatchers.IO) {
                runCatchingCancellable { repository.ensureCorruptStateBackup() }.isSuccess
            }
            if (preserved) repository.acknowledgeFutureSchemaNotice()
            Toast.makeText(
                context,
                "配置由更高版本（v$futureVer）生成，已只读保护原文件并禁止覆盖；请升级应用",
                Toast.LENGTH_LONG
            ).show()
        } else if (isPanelOpen && corruptStateNotice) {
            val preserved = withContext(Dispatchers.IO) {
                runCatchingCancellable { repository.ensureCorruptStateBackup() }.isSuccess
            }
            if (preserved) repository.acknowledgeCorruptStateNotice()
            Toast.makeText(
                context,
                if (preserved) "原配置损坏，原文已校验备份；当前显示临时默认面板"
                else "原配置损坏且原文备份未完成；原文仍保留，导出和恢复将停止以防覆盖",
                Toast.LENGTH_LONG
            ).show()
        }
    }
}

@Composable
private fun PanelSessionSyncEffects(
    repository: MinusOneRepository,
    systemController: SystemController,
    browserSession: IndependentBrowserSession,
    session: PanelSessionUiState,
    subPanelNav: SubPanelNavigationController,
    isPanelOpen: Boolean,
    openSessionToken: Int,
    activeSession: ActivePanelSession,
    activeSubPanel: SubPanelConfig?,
    showAiAgent: Boolean,
    onFloatingWorkspaceInputMode: (Boolean) -> Unit
) {
    LaunchedEffect(isPanelOpen, openSessionToken, activeSession) {
        val preserveOnReturn = isPanelOpen && ScreenCaptureAiBridge.consumePreservePanelContext()
        if ((isPanelOpen || openSessionToken > 0) && !preserveOnReturn) {
            subPanelNav.applySession(activeSession)
        }
        if (isPanelOpen) {
            systemController.refreshBrightness()
            val latest = repository.state.value
            if (!latest.editMode) {
                resolveScenarioAutoOpenPodId(latest, repository.currentForegroundPackage.value)
                    ?.let(session.keyboardCandidateHost::requestAutoOpenPod)
            }
        }
    }

    val configurationRestoreGeneration by repository.configurationRestoreGeneration.collectAsState()
    LaunchedEffect(configurationRestoreGeneration) {
        if (configurationRestoreGeneration > 0L) {
            browserSession.reloadSavedPreferences()
            subPanelNav.onConfigurationRestored(applyLocked = isPanelOpen)
        }
    }

    val activeSubPanelIsTool = activeSubPanel?.kind != null && activeSubPanel.kind != SubPanelKind.CARDS
    val floatingWindowInputActive = session.showBrowser || showAiAgent ||
        (session.showFileBrowser && session.fileWindowContentVisible) || activeSubPanelIsTool
    val updateWorkspaceInputMode by rememberUpdatedState(onFloatingWorkspaceInputMode)
    DisposableEffect(floatingWindowInputActive && isPanelOpen) {
        updateWorkspaceInputMode(floatingWindowInputActive && isPanelOpen)
        onDispose { updateWorkspaceInputMode(false) }
    }
}

@Composable
private fun PanelVisibilityAndImportEffects(
    repository: MinusOneRepository,
    session: PanelSessionUiState,
    subPanelNav: SubPanelNavigationController,
    gestureOwnership: PanelGestureOwnership,
    isPanelOpen: Boolean,
    isEditMode: Boolean,
    layoutLocked: Boolean,
    readCurrentTruePage: () -> Int
) {
    LaunchedEffect(!isPanelOpen) {
        if (!isPanelOpen) {
            gestureOwnership.resetTransientClaims()
            session.onPanelClosed()
            val preserveContext = ScreenCaptureAiBridge.shouldPreservePanelContext() ||
                ScreenCaptureAiBridge.peekPendingRequest() != null
            if (!preserveContext) {
                ScreenCaptureAiBridge.closePanelAiWindow()
                subPanelNav.onPanelClosed()
            }
        }
    }

    val returnToBrowser by PanelFileBrowser.returnToBrowser.collectAsState()
    LaunchedEffect(returnToBrowser) {
        if (returnToBrowser) {
            session.openFileBrowser()
            PanelFileBrowser.consumeReturnToBrowser()
        }
    }

    PanelImportBridgeEffects(
        isPanelOpen = isPanelOpen,
        layoutLocked = layoutLocked,
        onCustomCardImportReady = { target ->
            val livePages = repository.state.value.pages
            val resolvedPageId = target.pageId?.takeIf { it.isNotBlank() }
                ?: target.containerId?.let { cid -> livePages.firstOrNull { it.components.findComponent(cid) != null }?.id }
                ?: livePages.getOrNull(readCurrentTruePage())?.id
            session.openAddComponentModal(
                targetPageId = resolvedPageId,
                targetContainerId = target.containerId,
                beforeComponentId = target.beforeComponentId,
                targetGridCell = target.targetGridCell,
                clearCommandSheetReturn = true
            )
        },
        onBackupPageImportReady = { incoming -> session.pendingBackupPageImport = incoming }
    )

    LaunchedEffect(isEditMode, !isPanelOpen) {
        if (isEditMode) {
            session.showQuickToolsPopup = false
            PanelFileBrowser.consumeReturnToBrowser()
        }
        if (!isEditMode || !isPanelOpen) {
            session.clearEditToolOverlays()
        }
    }

    LaunchedEffect(layoutLocked) {
        if (layoutLocked) session.onLayoutLocked(subPanelNav)
    }
}

@Composable
private fun PanelIconPrewarmEffect(
    repository: MinusOneRepository,
    pages: List<PageConfig>,
    appAppearanceOverrides: Map<String, com.example.globalminusone.data.AppAppearanceOverride>
) {
    val context = LocalContext.current
    val latestImageRevisions by repository.imageAccessRevisions.collectAsState()
    LaunchedEffect(context, pages, appAppearanceOverrides) {
        val packages = linkedSetOf<String>()
        val uris = linkedSetOf<String>()
        pages.forEach { page -> collectComponentTreeIcons(page.components, packages, uris) }
        appAppearanceOverrides.values.forEach { override ->
            override.iconUri.trim().takeIf { it.isNotEmpty() }?.let { uris.add(it) }
        }
        AppAndIntentLauncher.syncPinnedPackages(packages)
        coroutineScope {
            if (uris.isNotEmpty()) launch { UserIconCache.prewarm(context, uris, latestImageRevisions) }
            if (packages.isNotEmpty()) launch { AppAndIntentLauncher.prewarmPackages(context, packages) }
        }
    }
}

private fun createPanelActions(
    context: android.content.Context,
    repository: MinusOneRepository,
    browserSession: IndependentBrowserSession,
    session: PanelSessionUiState,
    allowLayoutEdit: () -> Boolean,
    closePanelForExternalApp: () -> Unit,
    openEmbeddedApplication: (EmbeddedApplicationTarget) -> Unit,
    openSubPanel: (String, Rect?) -> Unit
): PanelActions = PanelActions(
    openBrowser = { session.openBrowser(); true },
    openBrowserUrl = { url ->
        val target = browserDestination(url)
        if (target != null && browserSession.openTab(target)) {
            session.closeFileBrowser()
            session.showBrowser = true
            true
        } else {
            Toast.makeText(
                context,
                if (target == null) "网址无效" else "标签已满，请先关闭一个标签",
                Toast.LENGTH_SHORT
            ).show()
            false
        }
    },
    closePanelForExternalApp = closePanelForExternalApp,
    openEmbeddedApplication = { target ->
        session.closeFileBrowser()
        session.showBrowser = false
        openEmbeddedApplication(target)
    },
    exitPanelEdit = { session.requestFinishEditing(repository) },
    openNewPageModal = { session.openNewPageDialog(allowLayoutEdit) },
    addToContainer = { containerId ->
        val ownerPageId = repository.state.value.pages.firstOrNull { p ->
            p.components.findComponent(containerId) != null
        }?.id
        if (ownerPageId != null) {
            session.openAddToContainer(containerId, targetPageId = ownerPageId, allowLayoutEdit = allowLayoutEdit)
        }
    },
    openFileBrowser = { session.openFileBrowser(); true },
    openFileShortcut = { item -> session.openFileBrowser(shortcut = item) },
    openSubPanel = openSubPanel,
    selectImage = { item ->
        if (allowLayoutEdit()) {
            val page = repository.state.value.pages.firstOrNull { p -> p.components.findComponent(item.id) != null }
            if (page != null) PanelFileBrowser.requestImage(context, page.id, item.id)
        }
    }
)
