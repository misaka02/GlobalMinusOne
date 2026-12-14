package com.example.globalminusone.ui.panel

import androidx.compose.animation.core.animateFloatAsState
import com.example.globalminusone.ui.motion.AnimatedOverlayPresence
import com.example.globalminusone.ui.motion.AnimatedOverlayTarget
import com.example.globalminusone.ui.motion.MotionTokens
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.BorderStroke
import android.widget.Toast
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import com.example.globalminusone.ui.AppIcons as Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import com.example.globalminusone.data.state.toPanelRenderSnapshot
import com.example.globalminusone.ui.collectStateSlice
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.PanelAnchor
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.backup.PanelBackupPageImportResult
import com.example.globalminusone.data.customcard.CustomCardPanelImportBridge
import com.example.globalminusone.data.resolvedContainerPopupMs
import com.example.globalminusone.data.resolvedModalMenuMs
import com.example.globalminusone.data.resolvedPageSwitchMs
import com.example.globalminusone.data.resolvedSubPanelMs
import com.example.globalminusone.data.operations.SubPanelKind
import com.example.globalminusone.data.operations.findComponent
import com.example.globalminusone.data.operations.parentContainerId
import com.example.globalminusone.data.operations.flattenComponents
import com.example.globalminusone.service.WidgetHostManager
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.SystemController
import com.example.globalminusone.system.file.PanelFileBrowser
import com.example.globalminusone.system.SystemMonitor
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import com.example.globalminusone.ui.panel.editor.AddComponentModal
import com.example.globalminusone.ui.panel.editor.CardDragTrashBinOverlay
import com.example.globalminusone.ui.panel.editor.CardDragTrashState
import com.example.globalminusone.ui.panel.editor.ComponentEditModal
import com.example.globalminusone.ui.panel.editor.LocalCardDragTrashState
import com.example.globalminusone.ui.panel.container.ContainerPresentation
import com.example.globalminusone.ui.panel.file.FloatingFileBrowser
import com.example.globalminusone.ui.panel.shell.BottomDrawerDragHandle
import com.example.globalminusone.ui.panel.shell.CommandSheetReturnState
import com.example.globalminusone.ui.panel.shell.CommandSheetSubmenu
import com.example.globalminusone.ui.panel.shell.EditStudioActions
import com.example.globalminusone.ui.panel.shell.EditStudioState
import com.example.globalminusone.ui.panel.shell.PanelCommandSheet
import com.example.globalminusone.ui.panel.shell.PanelCommandSheetActions
import com.example.globalminusone.ui.panel.shell.PanelEditGridStyleCard
import com.example.globalminusone.data.policy.ActivePanelSession
import com.example.globalminusone.data.updateTriggerSpot
import com.example.globalminusone.ui.panel.shell.resolveEditScopeTitle
import com.example.globalminusone.ui.panel.shell.PanelEditStudioDock
import com.example.globalminusone.ui.panel.shell.PanelThumbDock
import com.example.globalminusone.ui.panel.shell.commitPanelGeometryUpdate
import com.example.globalminusone.ui.panel.shell.resolvePanelCornerShape
import com.example.globalminusone.ui.panel.shell.resolvePanelLayout
import com.example.globalminusone.ui.panel.shell.resolvePanelSlideTranslation
import com.example.globalminusone.ui.panel.container.FolderReturnState
import com.example.globalminusone.ui.panel.layout.FreeLayoutPage
import com.example.globalminusone.ui.panel.layout.GridLayoutPage
import com.example.globalminusone.ui.panel.keyboard.KeyboardCandidateOverlayHost
import com.example.globalminusone.ui.panel.keyboard.KeyboardCandidateOverlayLayer
import com.example.globalminusone.ui.panel.layout.LinearLayoutPage
import com.example.globalminusone.ui.panel.gesture.LocalAddAboveComponent
import com.example.globalminusone.ui.panel.cards.LocalAppAppearanceOverrides
import com.example.globalminusone.ui.panel.container.LocalContainerPresentation
import com.example.globalminusone.ui.panel.container.LocalFolderReturnState
import com.example.globalminusone.ui.panel.cards.LocalHardwareStatusFlow
import com.example.globalminusone.ui.panel.keyboard.LocalKeyboardCandidateOverlayHost
import com.example.globalminusone.ui.panel.cards.LocalLayoutLocked
import com.example.globalminusone.ui.panel.cards.LocalPanelOpen
import com.example.globalminusone.ui.panel.layout.LocalPageViewport
import com.example.globalminusone.ui.panel.layout.LocalPageViewportActive
import com.example.globalminusone.ui.panel.keyboard.LocalPanelActiveSide
import com.example.globalminusone.ui.panel.gesture.LocalPanelFlingCalibration
import com.example.globalminusone.ui.panel.gesture.LocalPanelGestureOwnership
import com.example.globalminusone.ui.panel.layout.BindResidentLoopPagerReconciler
import com.example.globalminusone.ui.panel.layout.LoopPagerNavigation
import com.example.globalminusone.ui.panel.layout.ResidentLoopPager
import com.example.globalminusone.ui.panel.layout.rememberResidentLoopPagerState
import com.example.globalminusone.ui.panel.editor.PanelImportBridgeEffects
import com.example.globalminusone.ui.panel.editor.PanelPageAndImportModals
import com.example.globalminusone.ui.panel.layout.PageViewportStore
import com.example.globalminusone.ui.panel.gesture.PanelEditorBackHandler
import com.example.globalminusone.ui.panel.editor.PanelGeometryControls
import com.example.globalminusone.ui.panel.editor.PanelGeometryOverlay
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.PanelGestureOwnership
import com.example.globalminusone.ui.panel.editor.ThemeAppearanceModal
import com.example.globalminusone.ui.panel.editor.TriggerZoneDragOverlay
import com.example.globalminusone.ui.panel.cards.UserIconCache
import com.example.globalminusone.ui.panel.editor.cardLongPressToEdit
import com.example.globalminusone.ui.panel.container.collectComponentTreeIcons
import com.example.globalminusone.ui.panel.gesture.hasLinearCardTools
import com.example.globalminusone.ui.panel.gesture.observePanelReleaseVelocity
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.gesture.rememberPanelFlingCalibration
import com.example.globalminusone.ui.panel.layout.resolveTransitionCompositingStrategy
import com.example.globalminusone.ui.panel.gesture.strictPanelBackgroundTap

// -----------------------------------------------------------------------------------------
// 主题调色板定义
// -----------------------------------------------------------------------------------------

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
    MinusOneOverlayContainer(repository, systemController, widgetHostManager, { openProgress }, activeSide,
        onRequestClose, onOpenMainApp, onRequestBindWidget, onOpenEmbeddedApplication, onBrowserHostInputAllowed, onFloatingWorkspaceInputMode)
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
    activeAnchor: PanelAnchor = PanelAnchor.fromTriggerSide(activeSide),
    activeSession: ActivePanelSession = ActivePanelSession(anchor = activeAnchor),
    onDragCloseProgress: (Float) -> Unit = {},
    onSettleDragClose: (shouldClose: Boolean, velocityProgressPerSec: Float) -> Unit = { close, _ -> if (close) onRequestClose() }
) {
    val context = LocalContext.current
    val state by repository.collectStateSlice { it.toPanelRenderSnapshot() }
    val pageRenderState = state
    val overlayPortal = remember { PanelOverlayPortalState() }
    val keyboardCandidateHost = remember { KeyboardCandidateOverlayHost() }
    val subPanelNav = rememberSubPanelNavigationController(repository, overlayPortal) {
        keyboardCandidateHost.dismiss()
    }
    val validSubPanelIds = remember(pageRenderState.subPanels) { pageRenderState.subPanels.mapTo(HashSet()) { it.id } }
    LaunchedEffect(validSubPanelIds) { subPanelNav.pruneMissing(validSubPanelIds) }
    val activeSubPanel = remember(subPanelNav.stack, pageRenderState.subPanels) {
        subPanelNav.activeSubPanel(pageRenderState)
    }
    val activeScopeId = activeSubPanel?.id ?: ""
    val visibleTrueIndices = remember(pageRenderState.pages, activeScopeId) {
        pageRenderState.pages.indices.filter { pageRenderState.pages[it].subPanelId == activeScopeId }
    }
    val visiblePages = remember(pageRenderState.pages, visibleTrueIndices) {
        visibleTrueIndices.map { pageRenderState.pages[it] }
    }
    val visiblePageIds = remember(visiblePages) { visiblePages.map { it.id } }
    val keepAwake by systemController.keepAwake.collectAsState()
    val panelView = LocalView.current
    val latestOpenProgress by rememberUpdatedState(openProgressProvider)
    val isPanelOpen by remember { derivedStateOf { latestOpenProgress() > 0f } }
    SideEffect { panelView.keepScreenOn = keepAwake && isPanelOpen }
    DisposableEffect(panelView) { onDispose { panelView.keepScreenOn = false } }
    val themeConfig = remember(state.themeConfig, activeSubPanel) {
        activeSubPanel?.let { com.example.globalminusone.data.operations.resolveSubPanelTheme(state.themeConfig, it) } ?: state.themeConfig
    }
    val layoutLocked = state.advancedConfig.layoutLocked
    val isEditMode = state.editMode && !layoutLocked
    val appearance = state.appearanceConfig
    val scope = rememberCoroutineScope()
    val panelDensity = LocalDensity.current
    var previewPanelTheme by remember { mutableStateOf<ThemeConfig?>(null) }
    var panelGeometryExpanded by remember(isEditMode) { mutableStateOf(false) }
    var triggerZoneExpanded by remember(isEditMode) { mutableStateOf(false) }
    var panelNumbersOpen by remember(isEditMode) { mutableStateOf(false) }
    var showQuickToolsPopup by remember { mutableStateOf(false) }
    var isDraggingPanelGeometry by remember(isEditMode) { mutableStateOf(false) }
    val modalHost = remember { PanelModalHostState() }
    val folderReturnState = remember { FolderReturnState() }
    val commandSheetReturn = remember { CommandSheetReturnState() }
    val cardDragTrashState = remember { CardDragTrashState() }
    val subPanelPortalProgress = rememberSubPanelPortalProgress(subPanelNav, themeConfig.resolvedSubPanelMs())
    val corruptStateNotice by repository.corruptStateRecoveredNotice.collectAsState()
    val futureSchemaVersion by repository.futureSchemaNoticeVersion.collectAsState()
    com.example.globalminusone.ui.RepositoryPersistenceFeedback(repository, enabled = isPanelOpen)
    val gestureOwnership = remember { PanelGestureOwnership() }
    val flingCalibration = rememberPanelFlingCalibration()
    val pageViewports = remember { PageViewportStore() }
    // Non-observable, idempotent bookkeeping must precede child composition: an
    // editing child can immediately replace the deleted first-card anchor.
    if (isEditMode) pageViewports.beginEditing()
    SideEffect { if (!isEditMode) pageViewports.finishEditing(save = true) }
    val allPageIds = remember(pageRenderState.pages) { pageRenderState.pages.map { it.id } }
    LaunchedEffect(allPageIds) { pageViewports.retain(allPageIds.toSet()) }
    LaunchedEffect(isPanelOpen, corruptStateNotice, futureSchemaVersion) {
        val futureVer = futureSchemaVersion
        if (isPanelOpen && futureVer != null) {
            val preserved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { repository.ensureCorruptStateBackup() }.isSuccess
            }
            if (preserved) repository.acknowledgeFutureSchemaNotice()
            Toast.makeText(context, "配置由更高版本（v$futureVer）生成，已只读保护原文件并禁止覆盖；请升级应用", Toast.LENGTH_LONG).show()
        } else if (isPanelOpen && corruptStateNotice) {
            val preserved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { repository.ensureCorruptStateBackup() }.isSuccess
            }
            if (preserved) repository.acknowledgeCorruptStateNotice()
            Toast.makeText(context, if (preserved) "原配置损坏，原文已校验备份；当前显示临时默认面板"
                else "原配置损坏且原文备份未完成；原文仍保留，导出和恢复将停止以防覆盖", Toast.LENGTH_LONG).show()
        }
    }
    LaunchedEffect(isPanelOpen, openSessionToken, activeSession) {
        val preserveOnReturn = isPanelOpen &&
            com.example.globalminusone.system.ai.ScreenCaptureAiBridge.consumePreservePanelContext()
        if ((isPanelOpen || openSessionToken > 0) && !preserveOnReturn) {
            subPanelNav.applySession(activeSession)
        }
        if (isPanelOpen) {
            systemController.refreshBrightness()
            val latest = repository.state.value
            if (!latest.editMode) {
                com.example.globalminusone.data.policy.resolveScenarioAutoOpenPodId(
                    latest,
                    repository.currentForegroundPackage.value
                )?.let(keyboardCandidateHost::requestAutoOpenPod)
            }
        }
    }

    var showFileBrowser by remember { mutableStateOf(false) }
    var showBrowser by remember { mutableStateOf(false) }
    val aiWindowState by com.example.globalminusone.system.ai.ScreenCaptureAiBridge.panelAiWindow.collectAsState()
    val showAiAgent = aiWindowState.open
    val browserSession = remember(context) { IndependentBrowserSession(context.applicationContext) }
    val configurationRestoreGeneration by repository.configurationRestoreGeneration.collectAsState()
    LaunchedEffect(configurationRestoreGeneration) {
        browserSession.reloadSavedPreferences()
        subPanelNav.reconcileActiveScope(applyLocked = isPanelOpen)
    }
    val floatingWindowOpen = showFileBrowser || showBrowser || showAiAgent
    var fileWindowContentVisible by remember { mutableStateOf(true) }
    val activeSubPanelIsTool = activeSubPanel?.kind != null && activeSubPanel.kind != SubPanelKind.CARDS
    val floatingWindowInputActive = showBrowser || showAiAgent || (showFileBrowser && fileWindowContentVisible) || activeSubPanelIsTool
    // The full-screen overlay stays fixed while FloatingPanelWindow applies IME
    // avoidance. Restore the ordinary card editor's resize policy on exit/hide.
    val updateWorkspaceInputMode by rememberUpdatedState(onFloatingWorkspaceInputMode)
    DisposableEffect(floatingWindowInputActive && isPanelOpen) {
        updateWorkspaceInputMode(floatingWindowInputActive && isPanelOpen)
        onDispose { updateWorkspaceInputMode(false) }
    }
    var previewFileShortcut by remember { mutableStateOf<ComponentItem?>(null) }
    val hardwareStatuses = remember(context) { SystemMonitor.observe(context) }

    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val effectiveThemeConfig = remember(themeConfig, systemDark) {
        if (themeConfig.followSystemDark) {
            themeConfig.copy(
                isDarkMode = systemDark,
                defaultCardBgColorHex = if (systemDark) 0xFF1E222BL else 0xFFFFFFFFL,
                defaultTextColorHex = if (systemDark) 0xFFF5F7FAL else 0xFF1F2329L,
                titleColorHex = if (systemDark) 0xFFFFFFFFL else 0xFF1F2329L
            )
        } else themeConfig
    }
    val palette = remember(effectiveThemeConfig, appearance) {
        calculatePanelPalette(effectiveThemeConfig, appearance)
    }

    // 拖动亮度滑块时临时半透明预览屏幕亮度
    var isAdjustingBrightness by remember { mutableStateOf(false) }

    // 内部弹窗状态管理
    var showNineKeyMenu by remember { mutableStateOf(false) }
    var showAddComponent by remember { mutableStateOf(false) }
    var pendingBackupPageImport by remember { mutableStateOf<PanelBackupPageImportResult?>(null) }
    var addTargetContainerId by remember { mutableStateOf<String?>(null) }
    var addBeforeComponentId by remember { mutableStateOf<String?>(null) }
    var addTargetGridCell by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var showThemeAppearance by remember { mutableStateOf(false) }
    var themeInitialSection by remember { mutableStateOf("") }
    var showDeletePageConfirm by remember { mutableStateOf(false) }
    var showNewPageTypeDialog by remember { mutableStateOf(false) }
    var editingComponent by remember { mutableStateOf<ComponentItem?>(null) }
    var showEditExitConfirmation by remember { mutableStateOf(false) }
    var afterEditExit by remember { mutableStateOf<(() -> Unit)?>(null) }
    LaunchedEffect(!isPanelOpen) {
        if (!isPanelOpen) {
            overlayPortal.clear(); modalHost.dismiss()
            keyboardCandidateHost.dismiss(); keyboardCandidateHost.clearAutoOpenPod()
            folderReturnState.clear(); commandSheetReturn.clear(); cardDragTrashState.cancelDrag()
            PanelFileBrowser.consumeReturnToBrowser(); showQuickToolsPopup = false
            showNineKeyMenu = false; showAddComponent = false
            addTargetContainerId = null; addBeforeComponentId = null; addTargetGridCell = null
            editingComponent = null
            showThemeAppearance = false; themeInitialSection = ""
            showDeletePageConfirm = false; showNewPageTypeDialog = false
            pendingBackupPageImport = null; showEditExitConfirmation = false; afterEditExit = null
            val preserveContext = com.example.globalminusone.system.ai.ScreenCaptureAiBridge.shouldPreservePanelContext() ||
                com.example.globalminusone.system.ai.ScreenCaptureAiBridge.peekPendingRequest() != null
            if (!preserveContext) {
                com.example.globalminusone.system.ai.ScreenCaptureAiBridge.closePanelAiWindow()
                subPanelNav.onPanelClosed()
            }
        }
    }
    fun finishEditing(save: Boolean): Boolean {
        if (!repository.finishPanelEdit(save)) return false
        pageViewports.finishEditing(save)
        val followUp = afterEditExit
        afterEditExit = null
        followUp?.invoke()
        return true
    }
    fun requestFinishEditing() {
        if (repository.hasPanelEditChanges()) showEditExitConfirmation = true
        else finishEditing(save = true)
    }
    fun dismissAddComponent(reopenCommandSheet: Boolean = true) {
        showAddComponent = false; CustomCardPanelImportBridge.clear()
        addTargetContainerId = null; addBeforeComponentId = null; addTargetGridCell = null
        folderReturnState.triggerPendingReopen()
        if (commandSheetReturn.finishSubmenu(CommandSheetSubmenu.ADD_COMPONENT, reopenCommandSheet)) showNineKeyMenu = true
    }
    fun dismissThemeAppearance() {
        showThemeAppearance = false; themeInitialSection = ""
        if (commandSheetReturn.consumeReturn(CommandSheetSubmenu.THEME_APPEARANCE)) showNineKeyMenu = true
    }
    fun dismissNewPage(reopenCommandSheet: Boolean = true) {
        showNewPageTypeDialog = false
        if (commandSheetReturn.finishSubmenu(CommandSheetSubmenu.NEW_PAGE, reopenCommandSheet)) showNineKeyMenu = true
    }
    fun dismissDeletePage() {
        showDeletePageConfirm = false
        if (commandSheetReturn.consumeReturn(CommandSheetSubmenu.DELETE_PAGE)) showNineKeyMenu = true
    }
    val editorBack by rememberUpdatedState<() -> Boolean>({
        when {
            showDeletePageConfirm -> { dismissDeletePage(); true }
            showNewPageTypeDialog -> { dismissNewPage(); true }
            pendingBackupPageImport != null -> { pendingBackupPageImport = null; true }
            showEditExitConfirmation -> { showEditExitConfirmation = false; afterEditExit = null; true }
            editingComponent != null -> { editingComponent = null; true }
            subPanelNav.editingSubPanelId != null -> { subPanelNav.editingSubPanelId = null; true }
            showAddComponent -> { dismissAddComponent(); true }
            showThemeAppearance -> { dismissThemeAppearance(); true }
            showNineKeyMenu -> { showNineKeyMenu = false; true }
            showQuickToolsPopup -> { showQuickToolsPopup = false; true }
            panelNumbersOpen -> { panelNumbersOpen = false; true }
            triggerZoneExpanded -> { triggerZoneExpanded = false; true }
            panelGeometryExpanded -> { panelGeometryExpanded = false; previewPanelTheme = null; true }
            repository.state.value.hasLinearCardTools() -> {
                repository.selectComponent(null); true
            }
            repository.state.value.editMode -> { requestFinishEditing(); true }
            subPanelNav.pop(activeScopeId) -> true
            else -> false
        }
    })
    DisposableEffect(isPanelOpen) {
        val handler: () -> Boolean = { editorBack() }
        if (isPanelOpen) PanelEditorBackHandler.handler = handler
        onDispose { if (PanelEditorBackHandler.handler === handler) PanelEditorBackHandler.handler = null }
    }
    val returnToBrowser by PanelFileBrowser.returnToBrowser.collectAsState()

    fun allowLayoutEdit(): Boolean {
        if (!repository.state.value.advancedConfig.layoutLocked) return true
        Toast.makeText(context, "布局已锁定，请先在底部工具栏解锁", Toast.LENGTH_SHORT).show()
        return false
    }

    fun commitPanelGeometry(edited: ThemeConfig, isPhoneLandscape: Boolean = false) {
        commitPanelGeometryUpdate(repository, activeSubPanel?.id, edited, isPhoneLandscape, activeSession)
        previewPanelTheme = null
    }

    LaunchedEffect(returnToBrowser) {
        if (returnToBrowser) {
            showBrowser = false; showFileBrowser = true
            PanelFileBrowser.consumeReturnToBrowser()
        }
    }
    PanelImportBridgeEffects(
        isPanelOpen = isPanelOpen,
        layoutLocked = layoutLocked,
        onCustomCardImportReady = { target ->
            commandSheetReturn.clear()
            addTargetContainerId = target.containerId; addBeforeComponentId = target.beforeComponentId
            addTargetGridCell = target.targetGridCell; showAddComponent = true
        },
        onBackupPageImportReady = { incoming -> pendingBackupPageImport = incoming }
    )
    LaunchedEffect(isEditMode, !isPanelOpen) {
        if (isEditMode) {
            showQuickToolsPopup = false
            PanelFileBrowser.consumeReturnToBrowser()
        }
        if (!isEditMode || !isPanelOpen) {
            previewPanelTheme = null; panelGeometryExpanded = false; triggerZoneExpanded = false
            panelNumbersOpen = false; isDraggingPanelGeometry = false
        }
    }
    LaunchedEffect(layoutLocked) {
        if (layoutLocked) {
            commandSheetReturn.clear(); showAddComponent = false; showDeletePageConfirm = false; showNewPageTypeDialog = false
            editingComponent = null; subPanelNav.editingSubPanelId = null; cardDragTrashState.cancelDrag()
        }
    }

    // Resident real-page circular pager avoids creating/disposing pages mid-swipe.
    val pageCount = visiblePages.size.coerceAtLeast(1)
    val initialLocalPage = remember(visiblePageIds, visibleTrueIndices) {
        visibleTrueIndices.indexOf(repository.state.value.currentPageIndex).let { if (it >= 0) it else 0 }
    }
    val pagerState = key(visiblePageIds) {
        rememberResidentLoopPagerState(initialRealPage = initialLocalPage, pageCount = pageCount)
    }
    // Deferred read avoids subscribing MinusOneOverlayContainer to currentRealPage flips mid-swipe.
    val latestCurrentLocalPage by rememberUpdatedState { pagerState.currentRealPage }
    val latestCurrentTruePage by rememberUpdatedState {
        visibleTrueIndices.getOrElse(pagerState.currentRealPage) { visibleTrueIndices.firstOrNull() ?: 0 }
    }
    var pagerNavigation by remember(pagerState) { mutableStateOf<LoopPagerNavigation?>(null) }
    val observedPageIndexState = repository.collectStateSlice { it.currentPageIndex }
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
        onPersistTruePage = { targetTrue -> repository.setCurrentPageIndex(targetTrue) }
    )

    val latestImageRevisions by repository.imageAccessRevisions.collectAsState()
    LaunchedEffect(context, pageRenderState.pages, pageRenderState.appAppearanceOverrides) {
        val packages = linkedSetOf<String>()
        val uris = linkedSetOf<String>()
        pageRenderState.pages.forEach { page ->
            collectComponentTreeIcons(page.components, packages, uris)
        }
        pageRenderState.appAppearanceOverrides.values.forEach { override ->
            override.iconUri.trim().takeIf { it.isNotEmpty() }?.let { uris.add(it) }
        }
        AppAndIntentLauncher.syncPinnedPackages(packages)
        coroutineScope {
            if (uris.isNotEmpty()) launch { UserIconCache.prewarm(context, uris, latestImageRevisions) }
            if (packages.isNotEmpty()) launch { AppAndIntentLauncher.prewarmPackages(context, packages) }
        }
    }

    val latestAllowLayoutEdit by rememberUpdatedState(::allowLayoutEdit)
    val latestRequestFinishEditing by rememberUpdatedState(::requestFinishEditing)
    val latestOpenEmbeddedApp by rememberUpdatedState(onOpenEmbeddedApplication)
    val latestRequestClose by rememberUpdatedState(onRequestClose)
    val latestOpenMainApp by rememberUpdatedState(onOpenMainApp)

    val latestOpenSubPanel by rememberUpdatedState<(String, Rect?) -> Unit> { targetSubId, anchorBounds ->
        subPanelNav.open(activeScopeId, targetSubId, anchorBounds)
    }

    val closePanelForExternalApp = remember { { latestRequestClose() } }
    val openMainAppStable = remember { { latestOpenMainApp() } }
    val addAboveComponent = remember(repository) {
        { componentId: String ->
            if (latestAllowLayoutEdit()) {
                val page = repository.state.value.pages.getOrNull(latestCurrentTruePage())
                if (page?.components?.findComponent(componentId) != null) {
                    addTargetContainerId = page.components.parentContainerId(componentId)
                    addBeforeComponentId = componentId
                    showAddComponent = true
                }
            }
        }
    }
    val panelActions = remember(context, repository, browserSession) {
        PanelActions(
            openBrowser = {
                previewFileShortcut = null
                showFileBrowser = false
                showBrowser = true
                true
            },
            openBrowserUrl = { url ->
                val target = browserDestination(url)
                if (target != null && browserSession.openTab(target)) {
                    showFileBrowser = false
                    showBrowser = true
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
                showFileBrowser = false; showBrowser = false; previewFileShortcut = null
                latestOpenEmbeddedApp(target)
            },
            exitPanelEdit = { latestRequestFinishEditing() },
            openNewPageModal = { showNewPageTypeDialog = true },
            addToContainer = { containerId ->
                if (latestAllowLayoutEdit()) {
                    addTargetContainerId = containerId
                    addBeforeComponentId = null
                    showAddComponent = true
                }
            },
            openFileBrowser = { previewFileShortcut = null; showBrowser = false; showFileBrowser = true; true },
            openFileShortcut = { item -> previewFileShortcut = item; showBrowser = false; showFileBrowser = true },
            openSubPanel = { targetSubId, anchorBounds -> latestOpenSubPanel(targetSubId, anchorBounds) },
            selectImage = { item ->
                val latest = repository.state.value
                val page = latest.pages.firstOrNull { page -> page.components.findComponent(item.id) != null }
                if (latest.advancedConfig.layoutLocked) Toast.makeText(context, "布局已锁定，请先解锁", Toast.LENGTH_SHORT).show()
                else if (page != null) PanelFileBrowser.requestImage(context, page.id, item.id)
            }
        )
    }
    val onBrightnessAdjusting = remember { { adjusting: Boolean -> isAdjustingBrightness = adjusting } }
    val onOpenEditDialog = remember(repository) {
        { comp: ComponentItem ->
            if (latestAllowLayoutEdit()) {
                repository.selectComponent(comp.id)
                editingComponent = comp
            }
        }
    }
    val onOpenBottomNineKeyBar = remember { { showQuickToolsPopup = false; commandSheetReturn.clear(); showNineKeyMenu = true } }
    val openAddComponentCore = remember(repository) {
        {
            showQuickToolsPopup = false
            if (latestAllowLayoutEdit()) {
                addTargetContainerId = null; addTargetGridCell = null
                addBeforeComponentId = repository.state.value.pages
                    .getOrNull(latestCurrentTruePage())?.components
                    ?.lastOrNull { it.type == ComponentType.OPERATION_BAR }?.id
                showAddComponent = true
            }
        }
    }
    val onOpenAddComponent = remember(openAddComponentCore) { { commandSheetReturn.clear(); openAddComponentCore() } }
    val onOpenAddAtGridCell = remember(repository) {
        { col: Int, row: Int ->
            if (latestAllowLayoutEdit()) {
                addTargetContainerId = null
                addBeforeComponentId = null
                addTargetGridCell = col to row
                showAddComponent = true
            }
        }
    }
    val onAddAboveComponentTop = remember {
        { targetId: String ->
            if (latestAllowLayoutEdit()) {
                addTargetContainerId = null; addTargetGridCell = null; addBeforeComponentId = targetId; showAddComponent = true
            }
        }
    }

    CompositionLocalProvider(
        LocalContainerPresentation provides remember { ContainerPresentation() },
        LocalFolderReturnState provides folderReturnState,
        LocalPanelPalette provides palette,
        LocalPanelActiveSide provides activeSide,
        LocalKeyboardCandidateOverlayHost provides keyboardCandidateHost,
        LocalAppAppearanceOverrides provides pageRenderState.appAppearanceOverrides,
        LocalPanelOpen provides isPanelOpen,
        LocalHardwareStatusFlow provides hardwareStatuses,
        LocalLayoutLocked provides layoutLocked,
        LocalPanelModalHost provides modalHost,
        LocalPanelModalHostOrNull provides modalHost,
        LocalPanelOverlayPortal provides overlayPortal,
        LocalPanelGestureOwnership provides gestureOwnership,
        LocalPanelFlingCalibration provides flingCalibration,
        LocalAddAboveComponent provides addAboveComponent,
        LocalPanelActions provides panelActions,
        LocalCardDragTrashState provides cardDragTrashState,
        com.example.globalminusone.ui.panel.shell.LocalEditStudioInsets provides remember {
            com.example.globalminusone.ui.panel.shell.EditStudioInsetsState()
        }
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize().observePanelReleaseVelocity(flingCalibration)) {
            // 1. 背景遮罩：支持暗色遮罩与亮色雾化遮罩 + 透明度调节（抽离到 Draw 阶段，避免动画逐帧重组）
            val maskBaseColor = Color((themeConfig.maskColorHex and 0x00FFFFFFL) or 0xFF000000L)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .cardLongPressToEdit("panel-background", !layoutLocked, ignoreOwnedGesture = true) {
                        if (isEditMode) showThemeAppearance = true else repository.setEditMode(true)
                    }
                    .drawBehind {
                        val p = latestOpenProgress().coerceIn(0f, 1f)
                        val maskAlpha = (p * (themeConfig.maskAlphaPercent / 100f)).coerceIn(0f, 0.95f)
                        if (maskAlpha > 0f) drawRect(maskBaseColor.copy(alpha = maskAlpha))
                    }
                    .strictPanelBackgroundTap {
                        if (floatingWindowOpen) {
                            // A floating workspace closes via its own controls/Back, including dirty-editor checks.
                        } else if (editingComponent != null) {
                            editingComponent = null
                        } else if (subPanelNav.editingSubPanelId != null) {
                            subPanelNav.editingSubPanelId = null
                        } else if (showNineKeyMenu) { showNineKeyMenu = false
                        } else if (showQuickToolsPopup) { showQuickToolsPopup = false
                        } else if (showAddComponent && !layoutLocked) { dismissAddComponent()
                        } else if (showThemeAppearance) { dismissThemeAppearance()
                        } else if (showDeletePageConfirm && !layoutLocked) { dismissDeletePage()
                        } else if (showNewPageTypeDialog && !layoutLocked) { dismissNewPage()
                        } else if (panelGeometryExpanded) { panelGeometryExpanded = false; previewPanelTheme = null
                        } else if (triggerZoneExpanded) { triggerZoneExpanded = false
                        } else if (isEditMode) {
                            if (state.selectedComponentId != null) repository.selectComponent(null) else requestFinishEditing()
                        } else { onRequestClose() }
                    }
            )

            // 2. 负一屏面板主体（统一按 activeAnchor 靠左/靠右/底部上滑，支持亮度拖动临时半透明与横屏独立尺寸）
            val isRightSide = activeAnchor == PanelAnchor.RIGHT
            val screenWidthPx = constraints.maxWidth.toFloat()
            val screenHeightPx = constraints.maxHeight.toFloat()
            val swDp = androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp.toFloat()
            val layoutRes = resolvePanelLayout(
                screenWidthPx, screenHeightPx, themeConfig, previewPanelTheme,
                activeSubPanel != null, activeAnchor, panelDensity.density, swDp, activeSession, activeSubPanel
            )
            val geometry = layoutRes.bounds; val geometryTheme = layoutRes.geometryTheme
            val isLandscape = layoutRes.isLandscape; val isLargeScreen = layoutRes.isLargeScreen
            val containerPresentation = LocalContainerPresentation.current
            val cornerRadius = themeConfig.cardCornerRadiusDp.dp
            val panelShape = resolvePanelCornerShape(activeAnchor, cornerRadius)

            val panelWindowRect = Rect(geometry.x, geometry.y, geometry.x + geometry.width, geometry.y + geometry.height)
            Box(
                    modifier = Modifier
                        .offset { IntOffset(geometry.x.roundToInt(), geometry.y.roundToInt()) }
                        .size(with(panelDensity) { geometry.width.toDp() }, with(panelDensity) { geometry.height.toDp() })
                        .graphicsLayer {
                            val p = latestOpenProgress().coerceIn(0f, 1f)
                            val (slideX, slideY) = resolvePanelSlideTranslation(
                                activeAnchor, p, geometry, screenWidthPx, screenHeightPx
                            )
                            val resolvedAlpha = when {
                                isAdjustingBrightness -> 0.25f
                                triggerZoneExpanded -> 0.42f
                                else -> p
                            }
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
                            containerPresentation?.panelBounds = com.example.globalminusone.data.policy.ContainerPopupBounds(
                                rect.left.roundToInt(), rect.top.roundToInt(), rect.right.roundToInt(), rect.bottom.roundToInt())
                        }
                        .background(palette.panelBackgroundBrush)
                        .subPanelPortalRim(subPanelPortalProgress, subPanelNav.transitionDirection, palette.accent, cornerRadius, themeConfig.moduleAnimations.subPanelTransitionStyle)
                ) {
                    val animMs = themeConfig.resolvedModalMenuMs()
                    val applyTopStatusPad = !themeConfig.coverStatusBar && (activeAnchor != PanelAnchor.BOTTOM || geometry.y <= 1f)
                    Column(
                        modifier = Modifier.fillMaxSize()
                            .then(if (applyTopStatusPad) Modifier.statusBarsPadding() else Modifier)
                            .navigationBarsPadding()
                    ) {
                            if (activeAnchor == PanelAnchor.BOTTOM) {
                                BottomDrawerDragHandle(
                                    palette, !isEditMode && !floatingWindowOpen, geometry.height,
                                    onDragCloseProgress, onSettleDragClose
                                )
                            }
                            val chromeAlpha by animateFloatAsState(
                                targetValue = if (isEditMode) 0f else 1f,
                                animationSpec = MotionTokens.chromeFadeSpec(animMs),
                                label = "panel-chrome-alpha"
                            )
                            val headerSubPanel = activeSubPanel.takeUnless { subPanelNav.isAtSessionRoot() }
                            if (headerSubPanel != null && !isEditMode) {
                                val headerTokens = panelOverlayTokens(palette)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(44.dp)
                                        .padding(horizontal = 10.dp)
                                        .graphicsLayer { alpha = chromeAlpha },
                                    horizontalArrangement = if (isRightSide) Arrangement.Start else Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = headerTokens.elevatedSurface.copy(alpha = 0.92f),
                                        border = BorderStroke(0.75.dp, headerTokens.border)
                                    ) {
                                        SubPanelHeaderPill(
                                            subPanel = headerSubPanel,
                                            isEditMode = false,
                                            pillDivider = headerTokens.divider,
                                            palette = palette,
                                            onExitSubPanel = { subPanelNav.pop(activeScopeId) },
                                            onOpenSettings = {
                                                if (allowLayoutEdit()) subPanelNav.editingSubPanelId = headerSubPanel.id
                                            }
                                        )
                                    }
                                }
                            } else {
                                Spacer(Modifier.height(6.dp))
                            }
                            // 多页常驻循环滑动容器或独立工具子面板（编辑模式支持左右滑动首尾循环翻页，长按拖动卡片或调整边框/触发区时自动锁定）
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
                                            SubPanelKind.BROWSER -> {
                                                showFileBrowser = false; showBrowser = true
                                            }
                                            SubPanelKind.FILE_MANAGER -> {
                                                showBrowser = false; showFileBrowser = true
                                            }
                                            else -> Unit
                                        }
                                    },
                                    onExitSubPanel = { subPanelNav.pop(activeScopeId) },
                                    onRequestClose = closePanelForExternalApp
                                )
                            } else {
                            ResidentLoopPager(
                                state = pagerState,
                                pageKey = { visiblePageIds.getOrElse(it) { "empty" } },
                                transition = themeConfig.pageTransition,
                                pageSwitchMs = themeConfig.resolvedPageSwitchMs(),
                                userScrollEnabled = pageCount > 1 && !showQuickToolsPopup &&
                                    !panelGeometryExpanded && !triggerZoneExpanded && !cardDragTrashState.isDragging &&
                                    modalHost.entry == null && !overlayPortal.hasEntries && !gestureOwnership.exclusiveHorizontalActive,
                                canScrollNow = {
                                    pageCount > 1 && !showQuickToolsPopup &&
                                        !panelGeometryExpanded && !triggerZoneExpanded && !cardDragTrashState.isDragging &&
                                        modalHost.entry == null && !overlayPortal.hasEntries && !gestureOwnership.exclusiveHorizontalActive
                                },
                                modifier = Modifier.fillMaxSize()
                            ) { localPageIndex ->
                                val pageIndex = visibleTrueIndices.getOrNull(localPageIndex) ?: return@ResidentLoopPager
                                val targetPage = pageRenderState.pages.getOrNull(pageIndex) ?: return@ResidentLoopPager
                                val isViewportActive by remember(pagerState, localPageIndex) {
                                    derivedStateOf {
                                        !pagerState.isScrollInProgress && pagerState.settledRealPage == localPageIndex
                                    }
                                }
                                CompositionLocalProvider(
                                    LocalPageViewport provides pageViewports.page(targetPage.id),
                                    LocalPageViewportActive provides isViewportActive
                                ) {
                                    when (targetPage.layoutType) {
                                        PageLayoutType.FREE -> {
                                            FreeLayoutPage(
                                                page = targetPage,
                                                pageIndex = pageIndex,
                                                state = pageRenderState,
                                                repository = repository,
                                                systemController = systemController,
                                                widgetHostManager = widgetHostManager,
                                                onBrightnessAdjusting = onBrightnessAdjusting,
                                                onRequestClose = closePanelForExternalApp,
                                                onOpenMainApp = openMainAppStable,
                                                onOpenEditDialog = onOpenEditDialog,
                                                onOpenBottomNineKeyBar = onOpenBottomNineKeyBar,
                                                onOpenAddComponent = onOpenAddComponent
                                            )
                                        }
                                        PageLayoutType.GRID -> {
                                            GridLayoutPage(
                                                page = targetPage,
                                                pageIndex = pageIndex,
                                                state = pageRenderState,
                                                repository = repository,
                                                systemController = systemController,
                                                widgetHostManager = widgetHostManager,
                                                onBrightnessAdjusting = onBrightnessAdjusting,
                                                onRequestClose = closePanelForExternalApp,
                                                onOpenMainApp = openMainAppStable,
                                                onOpenEditDialog = onOpenEditDialog,
                                                onOpenBottomNineKeyBar = onOpenBottomNineKeyBar,
                                                onOpenAddComponent = onOpenAddComponent,
                                                onAddAboveComponent = onAddAboveComponentTop,
                                                onAddAtGridCell = onOpenAddAtGridCell
                                            )
                                        }
                                        PageLayoutType.LINEAR -> {
                                            LinearLayoutPage(
                                                page = targetPage,
                                                pageIndex = pageIndex,
                                                state = pageRenderState,
                                                repository = repository,
                                                systemController = systemController,
                                                widgetHostManager = widgetHostManager,
                                                onBrightnessAdjusting = onBrightnessAdjusting,
                                                onRequestClose = closePanelForExternalApp,
                                                onOpenMainApp = openMainAppStable,
                                                onOpenEditDialog = onOpenEditDialog,
                                                onOpenBottomNineKeyBar = onOpenBottomNineKeyBar,
                                                onOpenAddComponent = onOpenAddComponent
                                            )
                                        }
                                    }
                                }
                            }
                            }
                            if (showQuickToolsPopup && !isEditMode) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) { showQuickToolsPopup = false }
                                )
                            }
                            }

                            if (!isEditMode) {
                                PanelThumbDock(
                                    currentPageProvider = { pagerState.currentRealPage },
                                    pages = visiblePages,
                                    activeSide = activeSide,
                                    layoutLocked = layoutLocked,
                                    quickToolsExpanded = showQuickToolsPopup,
                                    onQuickToolsToggle = { showQuickToolsPopup = it },
                                    palette = palette,
                                    chromeAlpha = chromeAlpha,
                                    onOpenCommandSheet = onOpenBottomNineKeyBar,
                                    onOpenBrowser = {
                                        showQuickToolsPopup = false
                                        showFileBrowser = false
                                        previewFileShortcut = null
                                        showBrowser = true
                                    },
                                    onOpenFiles = {
                                        showQuickToolsPopup = false
                                        previewFileShortcut = null
                                        showBrowser = false
                                        showFileBrowser = true
                                    },
                                    onOpenAddComponent = onOpenAddComponent,
                                    onEnterEditMode = {
                                        showQuickToolsPopup = false
                                        if (allowLayoutEdit()) {
                                            repository.setEditMode(true)
                                            Toast.makeText(context, "已进入编辑模式，长按卡片拖动", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    onOpenAiAgent = {
                                        showQuickToolsPopup = false
                                        com.example.globalminusone.system.ai.ScreenCaptureAiBridge.openPanelAiWindow(
                                            diagnostics = false
                                        )
                                    }
                                )
                            } else {
                                Spacer(Modifier.height(4.dp))
                            }
                    }

                    // A floating window intercepts only its own bounds. Exposed cards and the
                    // pager remain usable; actual confirmations keep the modal host's scrim.
                }
                if (!isEditMode && !floatingWindowOpen && !showNineKeyMenu && !showAddComponent &&
                    !showThemeAppearance && !showDeletePageConfirm && !showNewPageTypeDialog &&
                    editingComponent == null && subPanelNav.editingSubPanelId == null
                ) {
                    KeyboardCandidateOverlayLayer(
                        host = keyboardCandidateHost,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = latestOpenProgress().coerceIn(0f, 1f)
                            }
                    )
                }
                val overlayAnimMs = themeConfig.resolvedModalMenuMs()
                val containerAnimMs = themeConfig.resolvedContainerPopupMs()
                // Floating workspaces use the full overlay, independent of panel width, offset and clipping.
                com.example.globalminusone.ui.panel.shell.PanelFloatingWorkspacesHost(
                    repository = repository,
                    state = state,
                    palette = palette,
                    browserSession = browserSession,
                    showBrowser = showBrowser,
                    showFileBrowser = showFileBrowser,
                    showAiAgent = showAiAgent,
                    aiInitialDiagnostics = aiWindowState.initialDiagnostics,
                    previewFileShortcut = previewFileShortcut,
                    isPanelOpen = isPanelOpen,
                    containerAnimMs = containerAnimMs,
                    latestOpenProgress = { latestOpenProgress() },
                    onBrowserHostInputAllow = onBrowserHostInputAllowed,
                    onFileContentVisibilityChange = { fileWindowContentVisible = it },
                    onCloseBrowser = { showBrowser = false },
                    onCloseFileBrowser = { showFileBrowser = false; previewFileShortcut = null },
                    onClosePanel = onRequestClose
                )

                // Editing tools and panel handles share root coordinates, never the content Column.
                if (isEditMode && isPanelOpen) {
                    if (panelGeometryExpanded) PanelGeometryOverlay(
                        geometryTheme, geometry, screenWidthPx, screenHeightPx, isRightSide,
                        onPreview = { edited ->
                            val latest = repository.state.value
                            if (latest.editMode && !latest.advancedConfig.layoutLocked) previewPanelTheme = edited
                        },
                        onCommit = { commitPanelGeometry(it, isLandscape) },
                        onCancel = { previewPanelTheme = null }, onDragActiveChange = { isDraggingPanelGeometry = it },
                        anchor = activeAnchor, isLandscape = isLandscape, isLargeScreen = isLargeScreen
                    )
                    if (triggerZoneExpanded) TriggerZoneDragOverlay(
                        triggerConfig = state.triggerConfig,
                        suspensionBallConfig = state.suspensionBallConfig,
                        screenWidthPx = screenWidthPx,
                        screenHeightPx = screenHeightPx,
                        activeRightSide = isRightSide,
                        onUpdateTrigger = { transform -> if (allowLayoutEdit()) repository.updateTriggerConfig(transform) },
                        onUpdateSuspensionBall = { transform -> if (allowLayoutEdit()) repository.updateSuspensionBallConfig(transform) },
                        triggerSpots = state.triggerSpots,
                        onUpdateTriggerSpot = { id, fn -> if (allowLayoutEdit()) repository.updateTriggerSpot(id) { fn(it) } },
                        onDone = { triggerZoneExpanded = false }
                    )
                if (isEditMode && !cardDragTrashState.isDragging) {
                    val editLocalPage = pagerState.currentRealPage; val editTruePage = visibleTrueIndices.getOrNull(editLocalPage) ?: 0
                    val curPage = pageRenderState.pages.getOrNull(editTruePage)
                    val selectedCard = state.selectedComponentId?.let { selectedId -> curPage?.components?.findComponent(selectedId) }
                    PanelEditStudioDock(
                        studioState = EditStudioState(
                            currentPage = editLocalPage, totalPages = visiblePages.size.coerceAtLeast(1),
                            pageName = curPage?.name.orEmpty(), layoutType = curPage?.layoutType ?: PageLayoutType.FREE,
                            selectedCardTitle = selectedCard?.title?.takeIf { it.isNotBlank() } ?: selectedCard?.type?.label,
                            subPanelTitle = resolveEditScopeTitle(activeSession, activeSubPanel, isLandscape),
                            panelGeometryActive = panelGeometryExpanded,
                            triggerZoneActive = triggerZoneExpanded, isDraggingGeometry = isDraggingPanelGeometry
                        ),
                        actions = EditStudioActions(
                            onPrevPage = { if (pageCount > 1) navigatePage(Math.floorMod(editLocalPage - 1, pageCount), direction = -1) },
                            onNextPage = { if (pageCount > 1) navigatePage((editLocalPage + 1) % pageCount, direction = 1) },
                            onAdd = onOpenAddComponent,
                            onDone = { if (triggerZoneExpanded) triggerZoneExpanded = false else requestFinishEditing() },
                            onSelectLayoutType = { chosen ->
                                if (allowLayoutEdit()) {
                                    val res = repository.trySetPageLayoutType(curPage?.id.orEmpty(), chosen)
                                    reportLayoutMutation(context, res, "已切换为${chosen.label}")
                                }
                            },
                            onNewPage = { commandSheetReturn.clear(); if (allowLayoutEdit()) showNewPageTypeDialog = true },
                            onPanelGeometry = {
                                panelGeometryExpanded = !panelGeometryExpanded
                                if (panelGeometryExpanded) triggerZoneExpanded = false else previewPanelTheme = null
                            },
                            onPanelNumbers = { panelNumbersOpen = true },
                            onTriggerZone = {
                                triggerZoneExpanded = !triggerZoneExpanded
                                if (triggerZoneExpanded) { panelGeometryExpanded = false; previewPanelTheme = null }
                            },
                            onGlobalProperties = { commandSheetReturn.clear(); themeInitialSection = ""; showThemeAppearance = true },
                            onCardProperties = selectedCard?.let { sel -> ({ editingComponent = sel }) },
                            onClearSelection = { repository.selectComponent(null) },
                            onExitSubPanel = if (subPanelNav.canPop()) ({ subPanelNav.pop(activeScopeId) }) else null,
                            onSubPanelSettings = activeSubPanel?.let { sp -> ({ subPanelNav.editingSubPanelId = sp.id }) },
                            onOpenPageMenu = { showNineKeyMenu = true },
                            onOpenSelectedFolder = selectedCard?.takeIf { it.type == ComponentType.FOLDER }
                                ?.let { s -> ({ folderReturnState.openNow(s.id) }) },
                            onDeleteSelectedCard = selectedCard?.let { s -> ({
                                if (allowLayoutEdit() && repository.removeComponent(editTruePage, s.id)) repository.selectComponent(null)
                            }) }
                        ),
                        gridBar = if (curPage?.layoutType == PageLayoutType.GRID) ({ sColor, tks ->
                            val w = (with(panelDensity) { geometry.width.toDp().value } - 20f).coerceAtLeast(64f)
                            PanelEditGridStyleCard(curPage, editTruePage, w, pageRenderState, repository, sColor, tks)
                        }) else null
                    )
                }
                if (panelNumbersOpen) PanelGeometryControls(geometryTheme, { commitPanelGeometry(it, isLandscape) }) {
                    panelNumbersOpen = false
                }
                }
                PanelOverlayPortalHost(overlayPortal)
                        if (showEditExitConfirmation) PanelAlertDialog(
                            onDismissRequest = { showEditExitConfirmation = false; afterEditExit = null },
                            title = { Text("保存编辑更改？") },
                            text = { Text("已调整的卡片、布局和面板外观尚未保存。") },
                            confirmButton = {
                                TextButton(onClick = { if (finishEditing(save = true)) showEditExitConfirmation = false }) { Text("保存并退出") }
                            },
                            dismissButton = { Row {
                                TextButton(onClick = { if (finishEditing(save = false)) showEditExitConfirmation = false }) { Text("放弃更改") }
                                TextButton(onClick = { showEditExitConfirmation = false; afterEditExit = null }) { Text("继续编辑") }
                            } }
                        )
                        AnimatedOverlayPresence(visible = showNineKeyMenu, animMs = overlayAnimMs) {
                            val modalLocalPage = pagerState.currentRealPage
                            val modalRealPage = visibleTrueIndices.getOrNull(modalLocalPage) ?: 0
                            val activePageId = state.pages.getOrNull(modalRealPage)?.id.orEmpty()
                            val fgPkg = repository.currentForegroundPackage.collectAsState().value
                                .takeIf { it.isNotBlank() && it != context.packageName }
                            val fgLabel = remember(fgPkg) {
                                fgPkg?.let {
                                    com.example.globalminusone.system.customcard.CustomCardHostDataProviders.resolveAppLabel(context, it)
                                }
                            }
                            val fgBoundHere = fgPkg != null && activePageId.isNotBlank() &&
                                state.advancedConfig.scenarioModes.any {
                                    it.enabled && it.packageName == fgPkg &&
                                        it.systemCondition == com.example.globalminusone.data.policy.ScenarioSystemCondition.ANY &&
                                        it.targetPageId == activePageId
                                }
                            PanelCommandSheet(
                                state = state.copy(pages = visiblePages, currentPageIndex = modalLocalPage),
                                currentPageIndex = modalLocalPage,
                                actions = PanelCommandSheetActions(
                                    onDismiss = { showNineKeyMenu = false },
                                    onNavigatePage = { target ->
                                        navigatePage(Math.floorMod(target, pageCount), direction = if (target > modalLocalPage) 1 else -1)
                                    },
                                    onSelectLayoutType = { chosen ->
                                        if (allowLayoutEdit()) {
                                            val pageId = state.pages.getOrNull(modalRealPage)?.id.orEmpty()
                                            reportLayoutMutation(context, repository.trySetPageLayoutType(pageId, chosen), "已切换为${chosen.label}")
                                        }
                                    },
                                    onToggleLockOpenPage = {
                                        val targetId = state.pages.getOrNull(modalRealPage)?.id.orEmpty()
                                        val adv = repository.state.value.advancedConfig
                                        val isCurrentlyLockedHere =
                                            adv.panelOpenPageMode == com.example.globalminusone.data.policy.PanelOpenPageMode.LOCKED_PAGE &&
                                                adv.lockedOpenPageId == targetId
                                        val saved = repository.updateAdvancedConfig {
                                            if (isCurrentlyLockedHere) {
                                                it.copy(
                                                    panelOpenPageMode =
                                                        com.example.globalminusone.data.policy.PanelOpenPageMode.LAST_VISITED
                                                )
                                            } else {
                                                it.copy(
                                                    panelOpenPageMode =
                                                        com.example.globalminusone.data.policy.PanelOpenPageMode.LOCKED_PAGE,
                                                    lockedOpenPageId = targetId
                                                )
                                            }
                                        }
                                        val msg = when {
                                            !saved -> "保存唤出页面设置失败，请重试"
                                            isCurrentlyLockedHere -> "已恢复打开上次离开的面板"
                                            else -> "已设为唤出时默认打开此页"
                                        }
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    },
                                    onSwapPageLeft = { if (allowLayoutEdit()) repository.swapPageLeft(modalRealPage) },
                                    onSwapPageRight = { if (allowLayoutEdit()) repository.swapPageRight(modalRealPage) },
                                    onNewPage = {
                                        if (allowLayoutEdit()) {
                                            commandSheetReturn.enterFromCommandSheet(CommandSheetSubmenu.NEW_PAGE)
                                            showNineKeyMenu = false; showNewPageTypeDialog = true
                                        }
                                    },
                                    onDeleteCurrentPage = {
                                        if (allowLayoutEdit()) {
                                            commandSheetReturn.enterFromCommandSheet(CommandSheetSubmenu.DELETE_PAGE)
                                            showNineKeyMenu = false; showDeletePageConfirm = true
                                        }
                                    },
                                    onToggleEditMode = {
                                        if (allowLayoutEdit()) {
                                            val newMode = !isEditMode
                                            if (newMode) repository.setEditMode(true) else requestFinishEditing()
                                            if (newMode) Toast.makeText(context, "已进入编辑模式，长按卡片拖动", Toast.LENGTH_SHORT).show()
                                            showNineKeyMenu = false
                                        }
                                    },
                                    onOpenAddComponent = {
                                        if (allowLayoutEdit()) {
                                            commandSheetReturn.enterFromCommandSheet(CommandSheetSubmenu.ADD_COMPONENT)
                                            showNineKeyMenu = false; openAddComponentCore()
                                        }
                                    },
                                    onOpenThemeAppearance = {
                                        commandSheetReturn.enterFromCommandSheet(CommandSheetSubmenu.THEME_APPEARANCE)
                                        showNineKeyMenu = false; themeInitialSection = ""; showThemeAppearance = true
                                    },
                                    onOpenPanelSize = {
                                        commandSheetReturn.enterFromCommandSheet(CommandSheetSubmenu.THEME_APPEARANCE)
                                        showNineKeyMenu = false; themeInitialSection = "面板尺寸与布局"; showThemeAppearance = true
                                    },
                                    onToggleLayoutLock = {
                                        val locked = !repository.state.value.advancedConfig.layoutLocked
                                        val applyLock = {
                                            if (repository.setLayoutLocked(locked)) {
                                                Toast.makeText(context, if (locked) "布局已锁定" else "布局已解锁", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                        if (locked && repository.state.value.editMode) {
                                            afterEditExit = applyLock
                                            requestFinishEditing()
                                        } else applyLock()
                                    },
                                    onTempDisable = {
                                        showNineKeyMenu = false
                                        repository.tempDisableTrigger(60_000L)
                                        Toast.makeText(context, "已临时关闭手势条 60 秒", Toast.LENGTH_SHORT).show()
                                        onRequestClose()
                                    },
                                    onOpenFileBrowser = {
                                        showNineKeyMenu = false
                                        previewFileShortcut = null
                                        showBrowser = false; showFileBrowser = true
                                    },
                                    onOpenBrowser = {
                                        showNineKeyMenu = false
                                        previewFileShortcut = null
                                        showFileBrowser = false; showBrowser = true
                                    },
                                    onOpenSettings = {
                                        showNineKeyMenu = false
                                        onOpenMainApp()
                                    },
                                    foregroundBindLabel = fgLabel,
                                    foregroundBoundHere = fgBoundHere,
                                    onToggleBindForegroundApp = {
                                        val pkg = fgPkg ?: return@PanelCommandSheetActions
                                        val label = fgLabel ?: pkg
                                        val condAny = com.example.globalminusone.data.policy.ScenarioSystemCondition.ANY
                                        repository.updateAdvancedConfig { adv ->
                                            val list = adv.scenarioModes.toMutableList()
                                            val idx = list.indexOfFirst { it.packageName == pkg && it.systemCondition == condAny }
                                            if (fgBoundHere && idx >= 0) {
                                                val old = list[idx]
                                                val emptyExtras = old.volumePercent < 0 && old.brightnessPercent < 0 &&
                                                    old.targetPodComponentId.isBlank()
                                                if (emptyExtras) list.removeAt(idx) else list[idx] = old.copy(targetPageId = "")
                                            } else {
                                                val item = if (idx >= 0) {
                                                    list[idx].copy(enabled = true, appLabel = label, targetPageId = activePageId)
                                                } else {
                                                    com.example.globalminusone.data.ScenarioModeItem(
                                                        pkg, label, enabled = true, targetPageId = activePageId
                                                    )
                                                }
                                                if (idx >= 0) list[idx] = item else list += item
                                            }
                                            adv.copy(scenarioModes = list)
                                        }
                                        val msg = if (fgBoundHere) "已解除「$label」页面绑定" else "已绑定「$label」默认打开本页"
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    },
                                    onOpenAiAgent = {
                                        showNineKeyMenu = false; showBrowser = false; showFileBrowser = false
                                        com.example.globalminusone.system.ai.ScreenCaptureAiBridge.openPanelAiWindow()
                                    }
                                )
                            )
                        }

                        // 添加组件分类选择弹窗
                        AnimatedOverlayPresence(visible = showAddComponent && !layoutLocked, animMs = overlayAnimMs) {
                            val modalRealPage = visibleTrueIndices.getOrNull(pagerState.currentRealPage) ?: 0
                            AddComponentModal(
                                currentPageIndex = modalRealPage,
                                repository = repository,
                                targetContainerId = addTargetContainerId,
                                beforeComponentId = addBeforeComponentId,
                                targetGridCell = addTargetGridCell,
                                onRequestBindWidget = { pageId ->
                                    showAddComponent = false; CustomCardPanelImportBridge.clear()
                                    folderReturnState.clear(); commandSheetReturn.clear()
                                    if (allowLayoutEdit()) {
                                        onRequestBindWidget(pageId, addTargetContainerId, addBeforeComponentId, addTargetGridCell)
                                    }
                                    addTargetContainerId = null; addBeforeComponentId = null; addTargetGridCell = null
                                },
                                onDismiss = { dismissAddComponent(reopenCommandSheet = true) },
                                onComplete = { dismissAddComponent(reopenCommandSheet = false) }
                            )
                        }

                        // 主题与外观微调弹窗
                        AnimatedOverlayPresence(visible = showThemeAppearance, animMs = overlayAnimMs) {
                            val modalRealPage = visibleTrueIndices.getOrNull(pagerState.currentRealPage) ?: 0
                            ThemeAppearanceModal(
                                currentPageIndex = modalRealPage,
                                state = state,
                                repository = repository,
                                initialSection = themeInitialSection,
                                activeSubPanelId = activeSubPanel?.id,
                                onDismiss = ::dismissThemeAppearance
                            )
                        }

                        // 页面删除确认 / 新建页面 / 备份导入弹窗
                        PanelPageAndImportModals(
                            layoutLocked = layoutLocked,
                            showDeletePageConfirm = showDeletePageConfirm,
                            showNewPageTypeDialog = showNewPageTypeDialog,
                            pendingBackupPageImport = pendingBackupPageImport,
                            modalRealPage = visibleTrueIndices.getOrNull(pagerState.currentRealPage) ?: 0,
                            activeScopeId = activeScopeId,
                            overlayAnimMs = overlayAnimMs,
                            repository = repository,
                            allowLayoutEdit = ::allowLayoutEdit,
                            onDismissDeletePage = ::dismissDeletePage,
                            onDismissNewPage = ::dismissNewPage,
                            onScheduleAfterEditExit = { afterEditExit = it },
                            onRequestFinishEditing = { requestFinishEditing() },
                            onDismissBackupImport = { pendingBackupPageImport = null }
                        )

                        // 组件属性微调弹窗
                        AnimatedOverlayTarget(
                            targetState = editingComponent?.takeUnless { layoutLocked },
                            animMs = overlayAnimMs,
                            keyOf = { it.id }
                        ) { comp ->
                            val modalRealPage = visibleTrueIndices.getOrNull(pagerState.currentRealPage) ?: 0
                            ComponentEditModal(
                                item = comp,
                                pageIndex = modalRealPage,
                                repository = repository,
                                systemController = systemController,
                                onDismiss = { editingComponent = null }
                            )
                        }
                        if (!layoutLocked && isPanelOpen) {
                            SubPanelEditorOverlayHost(
                                controller = subPanelNav,
                                state = state,
                                currentScopeId = activeScopeId,
                                currentTruePageIndex = visibleTrueIndices.getOrNull(pagerState.currentRealPage) ?: 0,
                                animMs = overlayAnimMs,
                                repository = repository
                            )
                        }
                    // Workspace dialogs (tabs, bookmarks, copy/move, dirty editor) use this same host.
                    // It must remain composed when a floating browser or file workspace is visible.
                    CardDragTrashBinOverlay(
                        state = cardDragTrashState,
                        palette = palette,
                        panelBoundsInRoot = panelWindowRect,
                        screenHeightPx = screenHeightPx,
                        modifier = Modifier.zIndex(25f)
                    )
                    val modalPalette = if (showBrowser) {
                        com.example.globalminusone.ui.panel.shell.resolveBrowserWindowPalette(palette, browserSession.nightMode)
                    } else palette
                    CompositionLocalProvider(LocalPanelPalette provides modalPalette) {
                        com.example.globalminusone.theme.SettingsTheme(darkTheme = modalPalette.isDark) {
                            CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides androidx.compose.material3.MaterialTheme.colorScheme.onSurface) {
                                PanelModalHost(modalHost)
                            }
                        }
                    }
        }
    }
}
