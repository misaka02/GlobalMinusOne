package com.example.globalminusone.ui.panel

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.backup.PanelBackupPageImportResult
import com.example.globalminusone.data.customcard.CustomCardPanelImportBridge
import com.example.globalminusone.system.file.PanelFileBrowser
import com.example.globalminusone.ui.panel.editor.CardDragTrashState
import com.example.globalminusone.ui.panel.gesture.hasLinearCardTools
import com.example.globalminusone.ui.panel.keyboard.KeyboardCandidateOverlayHost
import com.example.globalminusone.ui.panel.layout.PageViewportStore
import com.example.globalminusone.ui.panel.shell.CommandSheetReturnState
import com.example.globalminusone.ui.panel.shell.CommandSheetSubmenu

/**
 * Owns transient overlay, modal, floating-workspace, and edit-tool flags for [MinusOneOverlayContainer]
 * so individual child hosts subscribe only to the flags they actually render.
 */
@Stable
internal class PanelSessionUiState(
    val overlayPortal: PanelOverlayPortalState,
    val modalHost: PanelModalHostState,
    val keyboardCandidateHost: KeyboardCandidateOverlayHost,
    val folderReturnState: FolderReturnState,
    val commandSheetReturn: CommandSheetReturnState,
    val cardDragTrashState: CardDragTrashState,
    val pageViewports: PageViewportStore
) {
    var previewPanelTheme by mutableStateOf<ThemeConfig?>(null)
    var panelGeometryExpanded by mutableStateOf(false)
    var triggerZoneExpanded by mutableStateOf(false)
    var panelNumbersOpen by mutableStateOf(false)
    var showQuickToolsPopup by mutableStateOf(false)
    var isDraggingPanelGeometry by mutableStateOf(false)
    var isAdjustingBrightness by mutableStateOf(false)

    var showFileBrowser by mutableStateOf(false)
    var fileBrowserOpenToken by mutableIntStateOf(0)
    var showBrowser by mutableStateOf(false)
    var fileWindowContentVisible by mutableStateOf(true)
    var previewFileShortcut by mutableStateOf<ComponentItem?>(null)

    var showNineKeyMenu by mutableStateOf(false)
    var showAddComponent by mutableStateOf(false)
    var pendingBackupPageImport by mutableStateOf<PanelBackupPageImportResult?>(null)
    var addTargetPageId by mutableStateOf<String?>(null)
    var addTargetContainerId by mutableStateOf<String?>(null)
    var addBeforeComponentId by mutableStateOf<String?>(null)
    var addTargetGridCell by mutableStateOf<Pair<Int, Int>?>(null)
    var showThemeAppearance by mutableStateOf(false)
    var themeInitialSection by mutableStateOf("")
    var themeTargetPageId by mutableStateOf<String?>(null)
    var showDeletePageConfirm by mutableStateOf(false)
    var deleteTargetPageId by mutableStateOf<String?>(null)
    var showNewPageTypeDialog by mutableStateOf(false)
    var editingComponent by mutableStateOf<ComponentItem?>(null)
    var editingComponentPageId by mutableStateOf<String?>(null)
    var showEditExitConfirmation by mutableStateOf(false)
    var afterEditExit by mutableStateOf<(() -> Unit)?>(null)

    fun hasOpenBlockingOverlay(editingSubPanelId: String?): Boolean =
        showNineKeyMenu || showQuickToolsPopup || showAddComponent || showThemeAppearance ||
            showDeletePageConfirm || showNewPageTypeDialog ||
            pendingBackupPageImport != null || showEditExitConfirmation || panelNumbersOpen ||
            editingComponent != null || editingSubPanelId != null

    fun hasLockedEditOverlay(editingSubPanelId: String?): Boolean =
        editingSubPanelId != null || editingComponent != null ||
            showAddComponent || showDeletePageConfirm || showNewPageTypeDialog ||
            pendingBackupPageImport != null || showEditExitConfirmation ||
            panelGeometryExpanded || triggerZoneExpanded || panelNumbersOpen ||
            previewPanelTheme != null || isDraggingPanelGeometry

    fun openNewPageDialog(allowLayoutEdit: () -> Boolean): Boolean {
        if (!allowLayoutEdit()) return false
        commandSheetReturn.clear()
        showNewPageTypeDialog = true
        return true
    }

    fun openAddComponentModal(
        targetPageId: String?,
        targetContainerId: String? = null,
        beforeComponentId: String? = null,
        targetGridCell: Pair<Int, Int>? = null,
        clearCommandSheetReturn: Boolean = true,
        allowLayoutEdit: () -> Boolean = { true }
    ): Boolean {
        showQuickToolsPopup = false
        if (!allowLayoutEdit()) return false
        if (clearCommandSheetReturn) commandSheetReturn.clear()
        addTargetPageId = targetPageId?.takeIf { it.isNotBlank() }
        addTargetContainerId = targetContainerId
        addBeforeComponentId = beforeComponentId
        addTargetGridCell = targetGridCell
        showAddComponent = true
        return true
    }

    fun openAddToContainer(
        containerId: String,
        targetPageId: String? = null,
        allowLayoutEdit: () -> Boolean
    ): Boolean = openAddComponentModal(
        targetPageId = targetPageId,
        targetContainerId = containerId,
        beforeComponentId = null,
        targetGridCell = null,
        clearCommandSheetReturn = true,
        allowLayoutEdit = allowLayoutEdit
    )

    fun dismissComponentEditor() {
        editingComponent = null
        editingComponentPageId = null
    }

    fun openPanelNumbers(allowLayoutEdit: () -> Boolean): Boolean {
        if (!allowLayoutEdit()) return false
        panelNumbersOpen = true
        return true
    }

    fun openComponentEditor(
        component: ComponentItem,
        pageId: String? = null,
        allowLayoutEdit: () -> Boolean
    ): Boolean {
        if (!allowLayoutEdit()) return false
        editingComponent = component
        editingComponentPageId = pageId?.takeIf { it.isNotBlank() }
        return true
    }

    fun togglePanelGeometryOverlay(allowLayoutEdit: () -> Boolean = { true }) {
        togglePanelGeometryOverlayWithCommit(allowLayoutEdit = allowLayoutEdit, onCommitPreview = null)
    }

    fun togglePanelGeometryOverlayWithCommit(
        allowLayoutEdit: () -> Boolean = { true },
        onCommitPreview: ((ThemeConfig) -> Unit)? = null
    ) {
        if (!panelGeometryExpanded && !allowLayoutEdit()) return
        if (panelGeometryExpanded) {
            val pendingPreview = previewPanelTheme
            panelGeometryExpanded = false
            previewPanelTheme = null
            if (pendingPreview != null && onCommitPreview != null && allowLayoutEdit()) {
                onCommitPreview(pendingPreview)
            }
        } else {
            panelGeometryExpanded = true
            triggerZoneExpanded = false
        }
    }

    fun toggleTriggerZoneOverlay(allowLayoutEdit: () -> Boolean = { true }) {
        if (!triggerZoneExpanded && !allowLayoutEdit()) return
        triggerZoneExpanded = !triggerZoneExpanded
        if (triggerZoneExpanded) {
            panelGeometryExpanded = false
            previewPanelTheme = null
        }
    }

    fun openGlobalAppearanceModal(pageId: String? = null) {
        commandSheetReturn.clear()
        themeInitialSection = ""
        themeTargetPageId = pageId?.takeIf { it.isNotBlank() }
        showThemeAppearance = true
    }

    fun clearEditToolOverlays() {
        previewPanelTheme = null
        panelGeometryExpanded = false
        triggerZoneExpanded = false
        panelNumbersOpen = false
        isDraggingPanelGeometry = false
    }

    fun onLayoutLocked(subPanelNav: SubPanelNavigationController) {
        commandSheetReturn.clear()
        clearEditToolOverlays()
        showAddComponent = false
        clearAddComponentTarget()
        showDeletePageConfirm = false
        deleteTargetPageId = null
        showNewPageTypeDialog = false
        pendingBackupPageImport = null
        showEditExitConfirmation = false
        afterEditExit = null
        dismissComponentEditor()
        subPanelNav.onLayoutLocked()
        cardDragTrashState.cancelDrag()
        cardDragTrashState.dismissPendingDelete()
    }

    fun clearLockedEditOverlaysIfNeeded(
        layoutLocked: Boolean,
        subPanelNav: SubPanelNavigationController
    ): Boolean {
        if (!layoutLocked || !hasLockedEditOverlay(subPanelNav.editingSubPanelId)) return false
        onLayoutLocked(subPanelNav)
        return true
    }

    fun onPanelClosed() {
        // Deliberately preserve `showBrowser` and `showFileBrowser` across panel hide/show so
        // floating workspaces survive temporary switches to other apps (host input focus stays
        // gated by `isPanelOpen` in MinusOnePanel).
        overlayPortal.clear()
        modalHost.dismissAllOnClose()
        keyboardCandidateHost.dismiss()
        keyboardCandidateHost.clearAutoOpenPod()
        folderReturnState.clear()
        commandSheetReturn.clear()
        cardDragTrashState.cancelDrag()
        cardDragTrashState.dismissPendingDelete()
        PanelFileBrowser.consumeReturnToBrowser()
        clearEditToolOverlays()
        isAdjustingBrightness = false
        showQuickToolsPopup = false
        showNineKeyMenu = false
        showAddComponent = false
        clearAddComponentTarget()
        dismissComponentEditor()
        showThemeAppearance = false
        themeInitialSection = ""
        themeTargetPageId = null
        showDeletePageConfirm = false
        deleteTargetPageId = null
        showNewPageTypeDialog = false
        pendingBackupPageImport = null
        showEditExitConfirmation = false
        afterEditExit = null
    }

    fun clearAddComponentTarget() {
        addTargetPageId = null
        addTargetContainerId = null
        addBeforeComponentId = null
        addTargetGridCell = null
    }

    fun openFileBrowser(shortcut: ComponentItem? = null) {
        showQuickToolsPopup = false
        showNineKeyMenu = false
        previewFileShortcut = shortcut
        showBrowser = false
        fileWindowContentVisible = true
        fileBrowserOpenToken += 1
        showFileBrowser = true
    }

    fun closeFileBrowser() {
        showFileBrowser = false
        previewFileShortcut = null
        fileWindowContentVisible = true
    }

    fun openBrowser() {
        showQuickToolsPopup = false
        showNineKeyMenu = false
        closeFileBrowser()
        showBrowser = true
    }

    fun dismissAddComponent(reopenCommandSheet: Boolean = true) {
        showAddComponent = false
        CustomCardPanelImportBridge.clear()
        clearAddComponentTarget()
        folderReturnState.triggerPendingReopen()
        if (commandSheetReturn.finishSubmenu(CommandSheetSubmenu.ADD_COMPONENT, reopenCommandSheet)) {
            showNineKeyMenu = true
        }
    }

    fun dismissThemeAppearance() {
        showThemeAppearance = false
        themeInitialSection = ""
        themeTargetPageId = null
        if (commandSheetReturn.consumeReturn(CommandSheetSubmenu.THEME_APPEARANCE)) {
            showNineKeyMenu = true
        }
    }

    fun dismissNewPage(reopenCommandSheet: Boolean = true) {
        showNewPageTypeDialog = false
        if (commandSheetReturn.finishSubmenu(CommandSheetSubmenu.NEW_PAGE, reopenCommandSheet)) {
            showNineKeyMenu = true
        }
    }

    fun dismissDeletePage() {
        showDeletePageConfirm = false
        deleteTargetPageId = null
        if (commandSheetReturn.consumeReturn(CommandSheetSubmenu.DELETE_PAGE)) {
            showNineKeyMenu = true
        }
    }

    fun finishEditing(repository: MinusOneRepository, save: Boolean): Boolean {
        val followUp = afterEditExit
        afterEditExit = null
        if (!repository.finishPanelEdit(save)) return false
        pageViewports.finishEditing(save)
        followUp?.invoke()
        return true
    }

    fun requestFinishEditing(repository: MinusOneRepository) {
        if (repository.hasPanelEditChanges()) showEditExitConfirmation = true
        else finishEditing(repository, save = true)
    }

    /** Explicit "Continue editing" choice from exit confirmation: dismisses modal and drops pending post-exit action. */
    fun cancelEditExitConfirmation() {
        showEditExitConfirmation = false
        afterEditExit = null
    }

    /**
     * Handles the Edit Studio Dock primary "Done" button: commits any pending inline geometry
     * preview and closes active spatial overlays before finishing edit mode.
     */
    fun handleEditStudioDone(
        repository: MinusOneRepository,
        allowLayoutEdit: () -> Boolean = { true },
        onCommitPreview: ((ThemeConfig) -> Unit)? = null
    ) {
        when {
            triggerZoneExpanded -> triggerZoneExpanded = false
            panelGeometryExpanded -> togglePanelGeometryOverlayWithCommit(allowLayoutEdit, onCommitPreview)
            else -> requestFinishEditing(repository)
        }
    }

    /**
     * Toggles layout lock from the Command Sheet: always dismisses the Command Sheet first so
     * either the resulting lock state or an edit-exit confirmation dialog is immediately visible.
     */
    fun toggleLayoutLockFromCommandSheet(
        repository: MinusOneRepository,
        onLockApplied: (locked: Boolean) -> Unit
    ) {
        showNineKeyMenu = false
        val locked = !repository.state.value.advancedConfig.layoutLocked
        val applyLock = {
            if (repository.setLayoutLocked(locked)) {
                onLockApplied(locked)
            }
        }
        if (locked && repository.state.value.editMode) {
            afterEditExit = applyLock
            requestFinishEditing(repository)
        } else {
            applyLock()
        }
    }

    fun handleEditorBack(
        repository: MinusOneRepository,
        subPanelNav: SubPanelNavigationController,
        activeScopeId: String
    ): Boolean {
        if (modalHost.dismiss()) return true
        if (dismissTopModal(subPanelNav)) return true
        if (dismissEditInspectorOverlay()) return true
        val latest = repository.state.value
        return when {
            latest.hasLinearCardTools() -> {
                repository.selectComponent(null)
                true
            }
            latest.editMode -> {
                requestFinishEditing(repository)
                true
            }
            subPanelNav.pop(activeScopeId) -> true
            else -> false
        }
    }

    fun handleBackgroundTap(
        repository: MinusOneRepository,
        subPanelNav: SubPanelNavigationController,
        floatingWindowOpen: Boolean,
        layoutLocked: Boolean,
        isEditMode: Boolean,
        onRequestClose: () -> Unit
    ) {
        // A floating workspace closes via its own controls/Back, including dirty-editor checks.
        if (floatingWindowOpen) return
        if (dismissTapClosableOverlay(subPanelNav, layoutLocked)) return
        if (isEditMode) {
            if (repository.state.value.selectedComponentId != null) {
                repository.selectComponent(null)
            } else {
                requestFinishEditing(repository)
            }
        } else {
            onRequestClose()
        }
    }

    private fun dismissTopModal(subPanelNav: SubPanelNavigationController): Boolean {
        return when {
            showDeletePageConfirm -> { dismissDeletePage(); true }
            showNewPageTypeDialog -> { dismissNewPage(); true }
            pendingBackupPageImport != null -> { pendingBackupPageImport = null; true }
            showEditExitConfirmation -> true // Honors dismissOnBackPress = false; consume Back without closing
            editingComponent != null -> { dismissComponentEditor(); true }
            subPanelNav.editingSubPanelId != null -> { subPanelNav.dismissSubPanelEditor(); true }
            showAddComponent -> { dismissAddComponent(); true }
            showThemeAppearance -> { dismissThemeAppearance(); true }
            showNineKeyMenu -> { showNineKeyMenu = false; true }
            showQuickToolsPopup -> { showQuickToolsPopup = false; true }
            else -> false
        }
    }

    private fun dismissEditInspectorOverlay(): Boolean {
        return when {
            panelNumbersOpen -> { panelNumbersOpen = false; true }
            triggerZoneExpanded -> { triggerZoneExpanded = false; true }
            panelGeometryExpanded -> { panelGeometryExpanded = false; previewPanelTheme = null; true }
            else -> false
        }
    }

    private fun dismissTapClosableOverlay(
        subPanelNav: SubPanelNavigationController,
        layoutLocked: Boolean
    ): Boolean = when {
        editingComponent != null -> { dismissComponentEditor(); true }
        subPanelNav.editingSubPanelId != null -> { subPanelNav.dismissSubPanelEditor(); true }
        showNineKeyMenu -> { showNineKeyMenu = false; true }
        showQuickToolsPopup -> { showQuickToolsPopup = false; true }
        showThemeAppearance -> { dismissThemeAppearance(); true }
        showEditExitConfirmation -> true
        !layoutLocked && dismissTapClosableEditModal() -> true
        else -> dismissEditInspectorOverlay()
    }

    private fun dismissTapClosableEditModal(): Boolean = when {
        showAddComponent -> { dismissAddComponent(); true }
        showDeletePageConfirm -> { dismissDeletePage(); true }
        showNewPageTypeDialog -> { dismissNewPage(); true }
        pendingBackupPageImport != null -> { pendingBackupPageImport = null; true }
        else -> false
    }
}

internal fun checkLayoutEditAllowed(context: Context, repository: MinusOneRepository): Boolean {
    if (!repository.state.value.advancedConfig.layoutLocked) return true
    Toast.makeText(context, "布局已锁定，请先在底部工具栏解锁", Toast.LENGTH_SHORT).show()
    return false
}
