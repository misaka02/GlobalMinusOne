package com.example.globalminusone.ui.panel

import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.backup.PanelBackupPageImportResult
import com.example.globalminusone.testsupport.MemoryPreferences
import com.example.globalminusone.ui.panel.editor.CardDragTrashState
import com.example.globalminusone.ui.panel.keyboard.KeyboardCandidateOverlayHost
import com.example.globalminusone.ui.panel.layout.LinearViewportAnchor
import com.example.globalminusone.ui.panel.layout.PageViewportStore
import com.example.globalminusone.ui.panel.shell.CommandSheetReturnState
import com.example.globalminusone.ui.panel.shell.CommandSheetSubmenu
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelSessionUiStateTest {

    private data class Harness(
        val repository: MinusOneRepository,
        val subPanelNav: SubPanelNavigationController,
        val session: PanelSessionUiState
    )

    private fun createHarness(): Harness {
        val repo = MinusOneRepository(MemoryPreferences())
        val portal = PanelOverlayPortalState()
        val nav = SubPanelNavigationController(repo, portal)
        val session = PanelSessionUiState(
            overlayPortal = portal,
            modalHost = PanelModalHostState(),
            keyboardCandidateHost = KeyboardCandidateOverlayHost(),
            folderReturnState = FolderReturnState(),
            commandSheetReturn = CommandSheetReturnState(),
            cardDragTrashState = CardDragTrashState(),
            pageViewports = PageViewportStore()
        )
        return Harness(repo, nav, session)
    }

    @Test
    fun blockingOverlayChecklistCoversAllModalAndPopupStates() {
        val (_, _, session) = createHarness()
        assertFalse(session.hasOpenBlockingOverlay(editingSubPanelId = null))

        val toggles: List<Pair<() -> Unit, () -> Unit>> = listOf(
            { session.showNineKeyMenu = true } to { session.showNineKeyMenu = false },
            { session.showQuickToolsPopup = true } to { session.showQuickToolsPopup = false },
            { session.showAddComponent = true } to { session.showAddComponent = false },
            { session.showThemeAppearance = true } to { session.showThemeAppearance = false },
            { session.showDeletePageConfirm = true } to { session.showDeletePageConfirm = false },
            { session.showNewPageTypeDialog = true } to { session.showNewPageTypeDialog = false },
            { session.pendingBackupPageImport = PanelBackupPageImportResult(sequence = 1L) } to { session.pendingBackupPageImport = null },
            { session.showEditExitConfirmation = true } to { session.showEditExitConfirmation = false },
            { session.panelNumbersOpen = true } to { session.panelNumbersOpen = false },
            { session.editingComponent = ComponentItem(id = "c1", type = ComponentType.NOTE_CARD) } to { session.editingComponent = null }
        )
        toggles.forEach { (open, close) ->
            open()
            assertTrue(session.hasOpenBlockingOverlay(editingSubPanelId = null))
            close()
            assertFalse(session.hasOpenBlockingOverlay(editingSubPanelId = null))
        }
        assertTrue(session.hasOpenBlockingOverlay(editingSubPanelId = "sp-1"))
    }

    @Test
    fun layoutLockAndPanelCloseClearAllEditModalsTargetsAndToolOverlays() {
        val (repo, nav, session) = createHarness()
        val createdSub = repo.createSubPanel("子面板1")
        assertNotNull(createdSub)
        session.commandSheetReturn.enterFromCommandSheet(CommandSheetSubmenu.ADD_COMPONENT)
        session.previewPanelTheme = ThemeConfig(cardCornerRadiusDp = 20)
        session.panelGeometryExpanded = true
        session.triggerZoneExpanded = true
        session.panelNumbersOpen = true
        session.isDraggingPanelGeometry = true
        session.showAddComponent = true
        session.addTargetContainerId = "box-1"
        session.addBeforeComponentId = "before-1"
        session.addTargetGridCell = 2 to 3
        session.showDeletePageConfirm = true
        session.showNewPageTypeDialog = true
        session.pendingBackupPageImport = PanelBackupPageImportResult(sequence = 2L)
        session.showEditExitConfirmation = true
        session.afterEditExit = { error("must not run after layout lock") }
        session.editingComponent = ComponentItem(id = "card-1", type = ComponentType.NOTE_CARD)
        assertTrue(nav.openSubPanelEditor(createdSub!!.id))

        session.onLayoutLocked(nav)

        assertNull(session.previewPanelTheme)
        assertFalse(session.panelGeometryExpanded)
        assertFalse(session.triggerZoneExpanded)
        assertFalse(session.panelNumbersOpen)
        assertFalse(session.isDraggingPanelGeometry)
        assertFalse(session.showAddComponent)
        assertNull(session.addTargetContainerId)
        assertNull(session.addBeforeComponentId)
        assertNull(session.addTargetGridCell)
        assertFalse(session.showDeletePageConfirm)
        assertFalse(session.showNewPageTypeDialog)
        assertNull(session.pendingBackupPageImport)
        assertFalse(session.showEditExitConfirmation)
        assertNull(session.afterEditExit)
        assertNull(session.editingComponent)
        assertNull(nav.editingSubPanelId)
        assertFalse(session.commandSheetReturn.consumeReturn(CommandSheetSubmenu.ADD_COMPONENT))

        // Panel close also clears non-edit modals and quick tools.
        session.showNineKeyMenu = true
        session.showQuickToolsPopup = true
        session.showThemeAppearance = true
        session.themeInitialSection = "卡片"
        session.onPanelClosed()
        assertFalse(session.showNineKeyMenu)
        assertFalse(session.showQuickToolsPopup)
        assertFalse(session.showThemeAppearance)
        assertEquals("", session.themeInitialSection)
    }

    @Test
    fun onPanelClosedIndependentlyClearsEditModeModalsAndOverlayDrafts() {
        val (_, _, session) = createHarness()
        session.previewPanelTheme = ThemeConfig(cardCornerRadiusDp = 20)
        session.panelGeometryExpanded = true
        session.triggerZoneExpanded = true
        session.isAdjustingBrightness = true
        session.showAddComponent = true
        session.addTargetContainerId = "c-box"
        session.showDeletePageConfirm = true
        session.showNewPageTypeDialog = true
        session.editingComponent = ComponentItem(id = "card-edit", type = ComponentType.NOTE_CARD)

        session.onPanelClosed()

        assertNull(session.previewPanelTheme)
        assertFalse(session.panelGeometryExpanded)
        assertFalse(session.triggerZoneExpanded)
        assertFalse("Closing panel mid-brightness drag must reset isAdjustingBrightness", session.isAdjustingBrightness)
        assertFalse(session.showAddComponent)
        assertNull(session.addTargetContainerId)
        assertFalse(session.showDeletePageConfirm)
        assertFalse(session.showNewPageTypeDialog)
        assertNull(session.editingComponent)
    }

    @Test
    fun guardedEditModalOpenersRespectLayoutLockAndLockedClearResetsAllStaleOverlays() {
        val (repo, nav, session) = createHarness()
        val createdSub = repo.createSubPanel("测试子面板")!!
        val sampleCard = ComponentItem(id = "c-edit", type = ComponentType.NOTE_CARD)

        // 1. All edit-mutating entry points reject opening when allowLayoutEdit returns false.
        session.commandSheetReturn.enterFromCommandSheet(CommandSheetSubmenu.THEME_APPEARANCE)
        assertFalse(session.openNewPageDialog { false })
        assertFalse(session.showNewPageTypeDialog)
        assertFalse(session.openAddToContainer("box-1") { false })
        assertFalse(session.showAddComponent)
        assertNull(session.addTargetContainerId)
        assertFalse(session.openPanelNumbers { false })
        assertFalse(session.panelNumbersOpen)
        assertFalse(session.openComponentEditor(sampleCard) { false })
        assertNull(session.editingComponent)
        session.togglePanelGeometryOverlay { false }
        assertFalse(session.panelGeometryExpanded)
        session.toggleTriggerZoneOverlay { false }
        assertFalse(session.triggerZoneExpanded)
        // Rejected open must not disturb unrelated non-edit command sheet return state.
        assertTrue(session.commandSheetReturn.consumeReturn(CommandSheetSubmenu.THEME_APPEARANCE))

        // 2. When allowed, entry points open cleanly and clear stale command-sheet / grid-cell targets.
        session.commandSheetReturn.enterFromCommandSheet(CommandSheetSubmenu.NEW_PAGE)
        assertTrue(session.openNewPageDialog { true })
        assertTrue(session.showNewPageTypeDialog)
        assertFalse(session.commandSheetReturn.consumeReturn(CommandSheetSubmenu.NEW_PAGE))

        session.addTargetGridCell = 1 to 2
        assertTrue(session.openAddToContainer("box-2") { true })
        assertTrue(session.showAddComponent)
        assertEquals("box-2", session.addTargetContainerId)
        assertNull(session.addTargetGridCell)

        assertTrue(session.openPanelNumbers { true })
        assertTrue(session.panelNumbersOpen)
        assertTrue(session.openComponentEditor(sampleCard) { true })
        assertEquals(sampleCard, session.editingComponent)
        session.togglePanelGeometryOverlay { true }
        assertTrue(session.panelGeometryExpanded)
        // Closing an already-open geometry overlay remains allowed even if lock engages mid-action.
        session.togglePanelGeometryOverlay { false }
        assertFalse(session.panelGeometryExpanded)

        // Symmetric check for trigger-zone overlay: opening requires unlocked, closing stays allowed when locked.
        assertFalse(session.triggerZoneExpanded)
        session.toggleTriggerZoneOverlay { false }
        assertFalse(session.triggerZoneExpanded)
        session.toggleTriggerZoneOverlay { true }
        assertTrue(session.triggerZoneExpanded)
        session.toggleTriggerZoneOverlay { false }
        assertFalse(session.triggerZoneExpanded)

        // 3. PanelLayoutLockModalClearEffect logic: non-edit overlays do not trigger lock clear,
        // while EACH residual edit overlay flag independently triggers hasLockedEditOverlay + clear.
        session.onPanelClosed()
        session.showThemeAppearance = true
        session.showNineKeyMenu = true
        assertFalse(session.hasLockedEditOverlay(nav.editingSubPanelId))
        assertFalse(session.clearLockedEditOverlaysIfNeeded(layoutLocked = true, subPanelNav = nav))
        assertTrue(session.showThemeAppearance)
        assertTrue(session.showNineKeyMenu)

        val singleFlagProbes: List<Pair<String, () -> Unit>> = listOf(
            "showAddComponent" to { session.showAddComponent = true; session.addTargetContainerId = "stale-box" },
            "showNewPageTypeDialog" to { session.showNewPageTypeDialog = true },
            "panelNumbersOpen" to { session.panelNumbersOpen = true },
            "editingComponent" to { session.editingComponent = sampleCard },
            "editingSubPanelId" to { assertTrue(nav.openSubPanelEditor(createdSub.id)) }
        )
        for ((name, arm) in singleFlagProbes) {
            session.onPanelClosed()
            nav.dismissSubPanelEditor()
            arm()
            assertFalse("$name must not clear while unlocked", session.clearLockedEditOverlaysIfNeeded(layoutLocked = false, subPanelNav = nav))
            assertTrue("$name must be detected independently by hasLockedEditOverlay", session.hasLockedEditOverlay(nav.editingSubPanelId))
            assertTrue("$name must be cleared when locked", session.clearLockedEditOverlaysIfNeeded(layoutLocked = true, subPanelNav = nav))
            assertFalse("$name must be false after lock clear", session.hasLockedEditOverlay(nav.editingSubPanelId))
            assertNull("$name must clear addTargetContainerId", session.addTargetContainerId)
            assertNull("$name must clear editingSubPanelId", nav.editingSubPanelId)
        }
    }

    @Test
    fun editToolTogglesAndCommandSheetSubmenuReturnsMaintainConsistentState() {
        val (_, _, session) = createHarness()
        session.previewPanelTheme = ThemeConfig(cardCornerRadiusDp = 18)
        session.togglePanelGeometryOverlay()
        assertTrue(session.panelGeometryExpanded)
        assertFalse(session.triggerZoneExpanded)
        assertNotNull(session.previewPanelTheme)

        // Enabling trigger zone closes geometry overlay and drops unsaved geometry preview.
        session.toggleTriggerZoneOverlay()
        assertTrue(session.triggerZoneExpanded)
        assertFalse(session.panelGeometryExpanded)
        assertNull(session.previewPanelTheme)

        // Submenu return round-trip reopens command sheet when requested.
        session.commandSheetReturn.enterFromCommandSheet(CommandSheetSubmenu.THEME_APPEARANCE)
        session.showThemeAppearance = true
        session.themeInitialSection = "背景"
        session.dismissThemeAppearance()
        assertFalse(session.showThemeAppearance)
        assertEquals("", session.themeInitialSection)
        assertTrue(session.showNineKeyMenu)

        session.showNineKeyMenu = false
        session.commandSheetReturn.enterFromCommandSheet(CommandSheetSubmenu.ADD_COMPONENT)
        session.showAddComponent = true
        session.addTargetContainerId = "container-1"
        session.dismissAddComponent(reopenCommandSheet = true)
        assertFalse(session.showAddComponent)
        assertNull(session.addTargetContainerId)
        assertTrue(session.showNineKeyMenu)
    }

    @Test
    fun finishEditingCoordinatesRepositoryAndViewportRollbackAndCommit() {
        val (repo, _, session) = createHarness()
        val pageId = repo.state.value.pages.first().id
        val memory = session.pageViewports.page(pageId)
        val initialAnchor = LinearViewportAnchor(cardId = "c1", offsetPx = 12, fallbackIndex = 0)
        memory.recordFreeScroll(200, memory.restoreRevision)
        memory.recordLinearAnchor(initialAnchor, memory.restoreRevision)

        // Clean edit session exits immediately without confirmation dialog.
        repo.setEditMode(true)
        session.pageViewports.beginEditing()
        var followUpCount = 0
        session.afterEditExit = { followUpCount++ }
        session.requestFinishEditing(repo)
        assertFalse(session.showEditExitConfirmation)
        assertFalse(repo.state.value.editMode)
        assertEquals(1, followUpCount)

        // Dirty edit session prompts confirmation; discard rolls back both repo and viewports.
        repo.setEditMode(true)
        session.pageViewports.beginEditing()
        val beforeCount = repo.state.value.pages.first().components.size
        repo.addComponentToPage(0, ComponentItem(id = "draft-card", type = ComponentType.NOTE_CARD))
        memory.recordFreeScroll(840, memory.restoreRevision)
        memory.recordLinearAnchor(LinearViewportAnchor(cardId = "draft-card", offsetPx = 99, fallbackIndex = 1), memory.restoreRevision)

        session.requestFinishEditing(repo)
        assertTrue(session.showEditExitConfirmation)
        assertTrue(repo.state.value.editMode)

        session.afterEditExit = { followUpCount++ }
        assertTrue(session.finishEditing(repo, save = false))
        assertFalse(repo.state.value.editMode)
        assertEquals(beforeCount, repo.state.value.pages.first().components.size)
        assertEquals(200, memory.freeScrollPx)
        assertEquals(initialAnchor, memory.linearAnchor)
        assertEquals(2, followUpCount)

        // Saving keeps both new component and updated viewport position.
        repo.setEditMode(true)
        session.pageViewports.beginEditing()
        repo.addComponentToPage(0, ComponentItem(id = "saved-card", type = ComponentType.NOTE_CARD))
        memory.recordFreeScroll(520, memory.restoreRevision)
        assertTrue(session.finishEditing(repo, save = true))
        assertFalse(repo.state.value.editMode)
        assertEquals(beforeCount + 1, repo.state.value.pages.first().components.size)
        assertEquals(520, memory.freeScrollPx)
    }

    @Test
    fun handleEditorBackAndBackgroundTapFollowStrictDismissalPriority() {
        val (repo, nav, session) = createHarness()
        val pageId = repo.state.value.pages.first().id
        repo.trySetPageLayoutType(pageId, PageLayoutType.LINEAR)
        val firstCardId = repo.state.value.pages.first().components.firstOrNull()?.id
            ?: "linear-card".also { repo.addComponentToPage(0, ComponentItem(id = it, type = ComponentType.NOTE_CARD)) }
        repo.setEditMode(true)
        repo.selectComponent(firstCardId)
        session.showDeletePageConfirm = true
        session.panelNumbersOpen = true

        // Back dismisses top modal first, then inspector overlay, then linear selection, then exits edit mode.
        assertTrue(session.handleEditorBack(repo, nav, activeScopeId = ""))
        assertFalse(session.showDeletePageConfirm)
        assertTrue(session.panelNumbersOpen)

        assertTrue(session.handleEditorBack(repo, nav, activeScopeId = ""))
        assertFalse(session.panelNumbersOpen)
        assertEquals(firstCardId, repo.state.value.selectedComponentId)

        assertTrue(session.handleEditorBack(repo, nav, activeScopeId = ""))
        assertNull(repo.state.value.selectedComponentId)
        assertTrue(repo.state.value.editMode)

        assertTrue(session.handleEditorBack(repo, nav, activeScopeId = ""))
        assertFalse(repo.state.value.editMode)
        assertFalse(session.handleEditorBack(repo, nav, activeScopeId = ""))

        // Background tap: ignored when floating window open; dismisses overlays before closing panel.
        var closeCount = 0
        session.handleBackgroundTap(repo, nav, floatingWindowOpen = true, layoutLocked = false, isEditMode = false) { closeCount++ }
        assertEquals(0, closeCount)

        session.pendingBackupPageImport = PanelBackupPageImportResult(sequence = 3L)
        session.handleBackgroundTap(repo, nav, floatingWindowOpen = false, layoutLocked = false, isEditMode = false) { closeCount++ }
        assertNull(session.pendingBackupPageImport)
        assertEquals(0, closeCount)

        session.handleBackgroundTap(repo, nav, floatingWindowOpen = false, layoutLocked = false, isEditMode = false) { closeCount++ }
        assertEquals(1, closeCount)
    }
}
