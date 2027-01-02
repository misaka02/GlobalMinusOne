package com.example.globalminusone.ui.panel

import android.content.SharedPreferences
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.QuickActionItem
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.BrowserPreview
import com.example.globalminusone.system.privilege.RootStatus
import com.example.globalminusone.testsupport.MemoryPreferences
import com.example.globalminusone.ui.panel.cards.isLiveContainerAccessible
import com.example.globalminusone.ui.panel.cards.resolveLiveContainer
import com.example.globalminusone.ui.panel.cards.resolveLiveEffectivePageIndex
import com.example.globalminusone.ui.panel.cards.resolveSourcePageId
import com.example.globalminusone.ui.panel.container.FolderPopupState
import com.example.globalminusone.ui.panel.container.buildLegacyActionGeometries
import com.example.globalminusone.ui.panel.container.deduplicateLegacyContainerActions
import com.example.globalminusone.ui.panel.editor.CardDestructiveAction
import com.example.globalminusone.ui.panel.editor.CardDestructiveRequest
import com.example.globalminusone.ui.panel.editor.CardDragTrashState
import com.example.globalminusone.ui.panel.file.FileBrowserRootRevocableState
import com.example.globalminusone.ui.panel.file.FileDeletionPlan
import com.example.globalminusone.ui.panel.file.FileWorkspaceSelection
import com.example.globalminusone.ui.panel.file.shouldResetFilePaneForRootLoss
import com.example.globalminusone.ui.panel.keyboard.KeyboardCandidateOverlayHost
import com.example.globalminusone.ui.panel.layout.PageViewportStore
import com.example.globalminusone.ui.panel.shell.CommandSheetReturnState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelOverlaysFolderAndFileFix3Test {

    private fun createSessionHarness(): Pair<MinusOneRepository, PanelSessionUiState> {
        val repo = MinusOneRepository(MemoryPreferences())
        val session = PanelSessionUiState(
            overlayPortal = PanelOverlayPortalState(),
            modalHost = PanelModalHostState(),
            keyboardCandidateHost = KeyboardCandidateOverlayHost(),
            folderReturnState = FolderReturnState(),
            commandSheetReturn = CommandSheetReturnState(),
            cardDragTrashState = CardDragTrashState(),
            pageViewports = PageViewportStore()
        )
        return repo to session
    }

    @Test
    fun resolveLiveEffectivePageIndexTracksReorderedAndDeletedPagesForOpenFolders() {
        val folder = ComponentItem(id = "folder-1", type = ComponentType.FOLDER, title = "常用文件夹")
        val pageA = PageConfig(id = "p-a", name = "首页", components = emptyList())
        val pageB = PageConfig(id = "p-b", name = "工具", components = listOf(folder))
        val pageC = PageConfig(id = "p-c", name = "扩展", components = emptyList())

        // Original order: [p-a, p-b, p-c] -> folder was opened at pageIndex = 1.
        assertEquals(1, resolveLiveEffectivePageIndex(listOf(pageA, pageB, pageC), "p-b", fallbackPageIndex = 1, componentId = folder.id))

        // After deleting preceding page p-a, p-b shifts to index 0; live index must follow p-b, not stale 1.
        assertEquals(0, resolveLiveEffectivePageIndex(listOf(pageB, pageC), "p-b", fallbackPageIndex = 1, componentId = folder.id))

        // After reordering p-b to the end, live index must follow p-b to index 2.
        assertEquals(2, resolveLiveEffectivePageIndex(listOf(pageA, pageC, pageB), "p-b", fallbackPageIndex = 1, componentId = folder.id))

        // Even if sourcePageId was unavailable, componentId lookup resolves the moved page.
        assertEquals(2, resolveLiveEffectivePageIndex(listOf(pageA, pageC, pageB), sourcePageId = null, fallbackPageIndex = 0, componentId = folder.id))

        // If the folder moved from p-b to p-c while p-b still exists, live index follows the moved component.
        val pageBEmpty = pageB.copy(components = emptyList())
        val pageCWithFolder = pageC.copy(components = listOf(folder))
        assertEquals(
            2,
            resolveLiveEffectivePageIndex(listOf(pageA, pageBEmpty, pageCWithFolder), "p-b", fallbackPageIndex = 1, componentId = folder.id)
        )

        // Fail-closed: empty page list returns -1 instead of stale fallback index.
        assertEquals(-1, resolveLiveEffectivePageIndex(emptyList(), "p-b", fallbackPageIndex = 1, componentId = folder.id))

        // Fail-closed: both source page and component deleted returns -1 even if another page survives at fallbackPageIndex.
        assertEquals(-1, resolveLiveEffectivePageIndex(listOf(pageA, pageC), "p-b", fallbackPageIndex = 1, componentId = folder.id))
        assertNull(resolveSourcePageId(listOf(pageA, pageC), pageIndex = 1, componentId = folder.id))
        assertNull(resolveSourcePageId(emptyList(), pageIndex = 0, componentId = folder.id))

        // Fail-closed: source page survives but component was deleted from it and all other pages.
        assertEquals(-1, resolveLiveEffectivePageIndex(listOf(pageA, pageBEmpty, pageC), "p-b", fallbackPageIndex = 1, componentId = folder.id))

        // Fail-closed: explicit sourcePageId deleted with no componentId, or out-of-bounds fallback index.
        assertEquals(-1, resolveLiveEffectivePageIndex(listOf(pageA, pageC), "p-b", fallbackPageIndex = 1, componentId = null))
        assertEquals(-1, resolveLiveEffectivePageIndex(listOf(pageA, pageC), sourcePageId = null, fallbackPageIndex = 5, componentId = null))
        assertEquals(1, resolveLiveEffectivePageIndex(listOf(pageA, pageC), sourcePageId = null, fallbackPageIndex = 1, componentId = null))
    }

    @Test
    fun fileBrowserReopenAndCloseResetContentVisibilityForHostInputFocus() {
        val (_, session) = createSessionHarness()
        val shortcut = ComponentItem(id = "file-1", type = ComponentType.FILE_SHORTCUT, title = "notes.md")

        session.openFileBrowser()
        assertTrue(session.showFileBrowser)
        assertFalse(session.showBrowser)
        assertTrue(session.fileWindowContentVisible)

        // Collapse content then close via closeFileBrowser(): visibility resets cleanly.
        session.fileWindowContentVisible = false
        session.closeFileBrowser()
        assertFalse(session.showFileBrowser)
        assertNull(session.previewFileShortcut)
        assertTrue(session.fileWindowContentVisible)

        // Even if a stale dispose callback left fileWindowContentVisible = false, reopening restores true.
        session.fileWindowContentVisible = false
        session.openFileBrowser(shortcut)
        assertTrue(session.showFileBrowser)
        assertEquals(shortcut, session.previewFileShortcut)
        assertTrue(session.fileWindowContentVisible)

        // Switching to browser also closes file browser and resets content visibility.
        session.fileWindowContentVisible = false
        session.openBrowser()
        assertTrue(session.showBrowser)
        assertFalse(session.showFileBrowser)
        assertNull(session.previewFileShortcut)
        assertTrue(session.fileWindowContentVisible)

        // Panel hide intentionally preserves floating workspace flags so workspaces survive brief app switches.
        session.openFileBrowser()
        session.showNineKeyMenu = true
        session.onPanelClosed()
        assertTrue(session.showFileBrowser)
        assertFalse(session.showNineKeyMenu)
    }

    @Test
    fun editStudioDoneDismissesGeometryOrTriggerZoneBeforeFinishingEditMode() {
        val (repo, session) = createSessionHarness()
        repo.setEditMode(true)
        repo.addComponentToPage(0, ComponentItem(id = "dirty-card", type = ComponentType.NOTE_CARD))

        // 1. Panel geometry expanded: Done closes geometry overlay & drops uncommitted preview without exiting edit.
        session.panelGeometryExpanded = true
        session.previewPanelTheme = ThemeConfig(panelWidthPercent = 77)
        session.handleEditStudioDone(repo)
        assertFalse(session.panelGeometryExpanded)
        assertNull(session.previewPanelTheme)
        assertTrue(repo.state.value.editMode)
        assertFalse(session.showEditExitConfirmation)

        // 2. Trigger zone expanded: Done closes trigger zone overlay without exiting edit.
        session.triggerZoneExpanded = true
        session.handleEditStudioDone(repo)
        assertFalse(session.triggerZoneExpanded)
        assertTrue(repo.state.value.editMode)
        assertFalse(session.showEditExitConfirmation)

        // 3. No inline overlay expanded: Done now requests finishing edit (shows confirmation for dirty changes).
        session.handleEditStudioDone(repo)
        assertTrue(session.showEditExitConfirmation)
    }

    @Test
    fun toggleLayoutLockFromCommandSheetAlwaysClosesMenuAndDefersLockAcrossDirtyEdit() {
        val (repo, session) = createSessionHarness()
        val appliedStates = mutableListOf<Boolean>()

        // 1. Non-edit mode lock: immediately dismisses Command Sheet and locks layout.
        session.showNineKeyMenu = true
        session.toggleLayoutLockFromCommandSheet(repo) { appliedStates += it }
        assertFalse(session.showNineKeyMenu)
        assertTrue(repo.state.value.advancedConfig.layoutLocked)
        assertEquals(listOf(true), appliedStates)

        // 2. Non-edit mode unlock: immediately dismisses Command Sheet and unlocks layout.
        session.showNineKeyMenu = true
        session.toggleLayoutLockFromCommandSheet(repo) { appliedStates += it }
        assertFalse(session.showNineKeyMenu)
        assertFalse(repo.state.value.advancedConfig.layoutLocked)
        assertEquals(listOf(true, false), appliedStates)

        // 3. Dirty edit mode lock: immediately dismisses Command Sheet, opens exit confirmation, then locks after save.
        repo.setEditMode(true)
        repo.addComponentToPage(0, ComponentItem(id = "lock-draft", type = ComponentType.NOTE_CARD))
        session.showNineKeyMenu = true
        session.toggleLayoutLockFromCommandSheet(repo) { appliedStates += it }
        assertFalse(session.showNineKeyMenu)
        assertTrue(session.showEditExitConfirmation)
        assertFalse(repo.state.value.advancedConfig.layoutLocked)

        assertTrue(session.finishEditing(repo, save = true))
        assertTrue(repo.state.value.advancedConfig.layoutLocked)
        assertEquals(listOf(true, false, true), appliedStates)

        // 4. Dirty edit mode lock + discard (save = false): rolls back draft card AND applies pending layout lock.
        assertTrue(repo.setLayoutLocked(false))
        repo.setEditMode(true)
        val countBeforeDiscard = repo.state.value.pages.first().components.size
        repo.addComponentToPage(0, ComponentItem(id = "discard-draft", type = ComponentType.NOTE_CARD))
        session.showNineKeyMenu = true
        session.toggleLayoutLockFromCommandSheet(repo) { appliedStates += it }
        assertFalse(session.showNineKeyMenu)
        assertTrue(session.showEditExitConfirmation)
        assertFalse(repo.state.value.advancedConfig.layoutLocked)

        assertTrue(session.finishEditing(repo, save = false))
        assertFalse(repo.state.value.editMode)
        assertEquals(countBeforeDiscard, repo.state.value.pages.first().components.size)
        assertTrue(repo.state.value.advancedConfig.layoutLocked)
        assertNull(session.afterEditExit)
        assertEquals(listOf(true, false, true, true), appliedStates)

        // 5. Dirty edit mode lock: Back does NOT bypass exit confirmation; explicit "Continue editing" cancels pending lock.
        assertTrue(repo.setLayoutLocked(false))
        repo.setEditMode(true)
        repo.addComponentToPage(0, ComponentItem(id = "keep-editing-draft", type = ComponentType.NOTE_CARD))
        session.toggleLayoutLockFromCommandSheet(repo) { appliedStates += it }
        assertTrue(session.showEditExitConfirmation)
        val nav = SubPanelNavigationController(repo, session.overlayPortal)
        assertTrue(session.handleEditorBack(repo, nav, ""))
        assertTrue("Back press must honor dismissOnBackPress = false", session.showEditExitConfirmation)
        session.cancelEditExitConfirmation()
        assertFalse(session.showEditExitConfirmation)
        assertNull(session.afterEditExit)
        assertTrue(repo.state.value.editMode)
        assertTrue(session.finishEditing(repo, save = false))
        assertFalse(repo.state.value.advancedConfig.layoutLocked)
        assertEquals(listOf(true, false, true, true), appliedStates)
    }

    @Test
    fun fileBrowserRootRevocationDetectsRootTargetsAndClearsAllTransientStates() {
        val sharedLoc = BrowserLocation("内部存储", path = "/storage/emulated/0", rootAccess = false)
        val rootLoc = BrowserLocation("Root", path = "/data/local/tmp", rootAccess = true)
        val sharedFile = BrowserEntry(
            BrowserLocation("notes.txt", path = "/storage/emulated/0/notes.txt", rootAccess = false),
            "notes.txt", false, "text/plain", 10L, 1L, parentLocation = sharedLoc
        )
        val rootFile = BrowserEntry(
            BrowserLocation("cfg.txt", path = "/data/local/tmp/cfg.txt", rootAccess = true),
            "cfg.txt", false, "text/plain", 10L, 1L, parentLocation = rootLoc
        )
        val rootDeletionPlan = FileDeletionPlan.create(listOf(rootFile), rootLoc)

        // Active granted root session never triggers revocation reset.
        assertFalse(shouldResetFilePaneForRootLoss(RootStatus.Granted, rootLoc, rootFile, rootDeletionPlan, rootFile))
        // Non-root workspace is unaffected by root session expiration.
        assertFalse(shouldResetFilePaneForRootLoss(RootStatus.NotRequested, sharedLoc, sharedFile, null, sharedFile))
        // Any active root location, selected entry, manager entry, or pending deletion triggers reset.
        assertTrue(shouldResetFilePaneForRootLoss(RootStatus.NotRequested, rootLoc, null, null, null))
        assertTrue(shouldResetFilePaneForRootLoss(RootStatus.Denied, sharedLoc, rootFile, null, null))
        assertTrue(shouldResetFilePaneForRootLoss(RootStatus.TimedOut, sharedLoc, null, rootDeletionPlan, null))
        assertTrue(shouldResetFilePaneForRootLoss(RootStatus.Error, sharedLoc, null, null, rootFile))

        // Arm EVERY transient/editing/overlay field and verify clearOnRootSessionLoss resets them all.
        val state = FileBrowserRootRevocableState()
        state.rootWorkspaceTargetState.value = "/data/local/GMO-Root-1"
        state.rootScopeTargetState.value = rootLoc
        state.pendingDeletionState.value = rootDeletionPlan
        state.actionSheetState.value = "context"
        state.contextEntryState.value = rootFile
        state.previewActionsOpenState.value = true
        state.searchOptionsMenuState.value = true
        state.selectingFilesState.value = true
        state.selectionState.value = FileWorkspaceSelection(mapOf(rootFile.location.key to rootFile))
        state.selectedState.value = rootFile
        state.previewState.value = BrowserPreview.Text("content", truncated = false, encoding = "UTF-8")
        state.previewErrorState.value = "err"
        state.managerPageState.value = "管理"
        state.managerEntryState.value = rootFile
        state.managerEntriesState.value = listOf(rootFile)
        state.managerActionState.value = "rename"
        state.returnToManagerPageState.value = "分析查找"
        state.managerEditingState.value = true
        state.managerBackState.value = {}
        state.managerWindowCloseState.value = { _, _ -> }
        state.editingTextState.value = true
        state.editorBackState.value = {}
        state.editorWindowCloseState.value = { _, _ -> }

        state.clearOnRootSessionLoss()

        assertNull(state.rootWorkspaceTargetState.value)
        assertNull(state.rootScopeTargetState.value)
        assertNull(state.pendingDeletionState.value)
        assertNull(state.actionSheetState.value)
        assertNull(state.contextEntryState.value)
        assertFalse(state.previewActionsOpenState.value)
        assertFalse(state.searchOptionsMenuState.value)
        assertFalse(state.selectingFilesState.value)
        assertTrue(state.selectionState.value.keys.isEmpty())
        assertNull(state.selectedState.value)
        assertNull(state.previewState.value)
        assertNull(state.previewErrorState.value)
        assertNull(state.managerPageState.value)
        assertNull(state.managerEntryState.value)
        assertTrue(state.managerEntriesState.value.isEmpty())
        assertNull(state.managerActionState.value)
        assertNull(state.returnToManagerPageState.value)
        assertFalse(state.managerEditingState.value)
        assertNull(state.managerBackState.value)
        assertNull(state.managerWindowCloseState.value)
        assertFalse(state.editingTextState.value)
        assertNull(state.editorBackState.value)
        assertNull(state.editorWindowCloseState.value)
    }

    @Test
    fun liveContainerAccessibilityBlocksDeletedNestedEmptyAndFolderTargets() {
        val nestedChild = ComponentItem(id = "nested-box", type = ComponentType.CONTAINER_BOX, title = "嵌套容器")
        val parentFolder = ComponentItem(
            id = "folder-parent",
            type = ComponentType.FOLDER,
            title = "父文件夹",
            containerComponents = listOf(nestedChild)
        )
        val emptyCompact = ComponentItem(
            id = "empty-compact",
            type = ComponentType.CONTAINER_BOX,
            title = "空气泡",
            containerCompact = true
        )
        val pageA = PageConfig(id = "p-a", name = "首页", components = listOf(parentFolder, emptyCompact))
        val pageB = PageConfig(id = "p-b", name = "工具", components = emptyList())

        // Read-only preview without layoutActions remains renderable even with -1 index.
        assertTrue(isLiveContainerAccessible(hasLayoutActions = false, effectivePageIndex = -1))

        // Nested container and empty compact container resolve cleanly while mounted.
        val nestedIdx = resolveLiveEffectivePageIndex(listOf(pageA, pageB), "p-a", 0, nestedChild.id)
        assertEquals(0, nestedIdx)
        assertTrue(isLiveContainerAccessible(hasLayoutActions = true, effectivePageIndex = nestedIdx))

        val emptyIdx = resolveLiveEffectivePageIndex(listOf(pageA, pageB), "p-a", 0, emptyCompact.id)
        assertEquals(0, emptyIdx)
        assertTrue(isLiveContainerAccessible(hasLayoutActions = true, effectivePageIndex = emptyIdx))

        // Deleting the nested child from its parent fails closed (-1 & inaccessible) even though parent page exists.
        val pageAWithoutNested = pageA.copy(
            components = listOf(parentFolder.copy(containerComponents = emptyList()), emptyCompact)
        )
        val deletedNestedIdx = resolveLiveEffectivePageIndex(listOf(pageAWithoutNested, pageB), "p-a", 0, nestedChild.id)
        assertEquals(-1, deletedNestedIdx)
        assertFalse(isLiveContainerAccessible(hasLayoutActions = true, effectivePageIndex = deletedNestedIdx))

        // Deleting an empty compact container fails closed so its expanded curtain & add button cannot stay live.
        val pageAWithoutCompact = pageA.copy(components = listOf(parentFolder))
        val deletedCompactIdx = resolveLiveEffectivePageIndex(listOf(pageAWithoutCompact, pageB), "p-a", 0, emptyCompact.id)
        assertEquals(-1, deletedCompactIdx)
        assertFalse(isLiveContainerAccessible(hasLayoutActions = true, effectivePageIndex = deletedCompactIdx))

        // Deleting the source page entirely fails closed for both folder and nested child.
        assertEquals(-1, resolveLiveEffectivePageIndex(listOf(pageB), "p-a", 0, parentFolder.id))
        assertEquals(-1, resolveLiveEffectivePageIndex(listOf(pageB), "p-a", 0, nestedChild.id))
        assertFalse(isLiveContainerAccessible(hasLayoutActions = true, effectivePageIndex = -1))
    }

    @Test
    fun floatingWindowCollapseTrackerResetsSynchronouslyOnSameFrameAndCrossFrameReopen() {
        val (_, session) = createSessionHarness()
        session.openFileBrowser()
        val initialToken = session.fileBrowserOpenToken
        assertTrue(initialToken > 0)

        val tracker = FloatingWindowCollapseGenerationTracker(
            initialVisible = session.showFileBrowser,
            initialOpenGeneration = initialToken
        )
        assertEquals(0, tracker.effectiveResetEpoch)
        // Idempotent recomposition with identical state must not reset user's collapsed choice.
        assertEquals(0, tracker.advance(visible = true, openGeneration = initialToken))

        // Same-frame close -> reopen: visible stays true at composition time, but openToken advances.
        session.closeFileBrowser()
        session.openFileBrowser()
        val reopenedToken = session.fileBrowserOpenToken
        assertTrue(reopenedToken > initialToken)
        assertEquals(1, tracker.advance(visible = true, openGeneration = reopenedToken))
        assertEquals(1, tracker.advance(visible = true, openGeneration = reopenedToken))

        // Cross-frame close during exit animation must NOT bump epoch while fading out.
        session.closeFileBrowser()
        assertEquals(1, tracker.advance(visible = false, openGeneration = reopenedToken))

        // Cross-frame reopen even with unchanged token synchronously bumps epoch on the first visible frame.
        assertEquals(2, tracker.advance(visible = true, openGeneration = reopenedToken))

        // Opening a shortcut while file browser is already open also advances token to expand collapsed window.
        val shortcut = ComponentItem(id = "file-2", type = ComponentType.FILE_SHORTCUT, title = "readme.md")
        session.openFileBrowser(shortcut)
        assertTrue(session.fileBrowserOpenToken > reopenedToken)
        assertEquals(3, tracker.advance(visible = true, openGeneration = session.fileBrowserOpenToken))
    }

    @Test
    fun finishEditingFailureClearsPendingAfterEditExitCallbackToPreventLockLeak() {
        val backing = MemoryPreferences()
        var rejectCommits = false
        val flakeyPrefs = object : SharedPreferences by backing {
            override fun edit(): SharedPreferences.Editor {
                val inner = backing.edit()
                return object : SharedPreferences.Editor by inner {
                    override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                        inner.putString(key, value)
                        return this
                    }
                    override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor {
                        inner.putBoolean(key, value)
                        return this
                    }
                    override fun remove(key: String?): SharedPreferences.Editor {
                        inner.remove(key)
                        return this
                    }
                    override fun commit(): Boolean = if (rejectCommits) false else inner.commit()
                    override fun apply() {
                        if (rejectCommits) throw IllegalStateException("simulated persistence failure")
                        inner.apply()
                    }
                }
            }
        }
        val repo = MinusOneRepository(flakeyPrefs)
        val session = PanelSessionUiState(
            overlayPortal = PanelOverlayPortalState(),
            modalHost = PanelModalHostState(),
            keyboardCandidateHost = KeyboardCandidateOverlayHost(),
            folderReturnState = FolderReturnState(),
            commandSheetReturn = CommandSheetReturnState(),
            cardDragTrashState = CardDragTrashState(),
            pageViewports = PageViewportStore()
        )
        val lockCallbacks = mutableListOf<Boolean>()

        repo.setEditMode(true)
        repo.addComponentToPage(0, ComponentItem(id = "fail-save-card", type = ComponentType.NOTE_CARD))
        session.toggleLayoutLockFromCommandSheet(repo) { lockCallbacks += it }
        assertTrue(session.showEditExitConfirmation)
        assertTrue(session.afterEditExit != null)

        // Storage failure while saving edit exit: must return false and preserve pending afterEditExit for retry.
        rejectCommits = true
        assertFalse(session.finishEditing(repo, save = true))
        assertTrue(repo.state.value.editMode)
        assertFalse(repo.state.value.advancedConfig.layoutLocked)
        assertTrue(session.afterEditExit != null)
        assertTrue(lockCallbacks.isEmpty())

        // Explicitly choosing "Continue editing" clears pending afterEditExit so a later normal edit exit does not lock.
        session.cancelEditExitConfirmation()
        assertNull(session.afterEditExit)

        // Once storage recovers, a normal edit exit must NOT unexpectedly trigger the cancelled layout lock.
        rejectCommits = false
        assertTrue(session.finishEditing(repo, save = true))
        assertFalse(repo.state.value.editMode)
        assertFalse(repo.state.value.advancedConfig.layoutLocked)
        assertTrue(lockCallbacks.isEmpty())
    }

    @Test
    fun resolveLiveContainerWrapperTracksMountedReorderedDeletedAndReadOnlyContainers() {
        val box = ComponentItem(id = "box-1", type = ComponentType.CONTAINER_BOX, title = "工具盒")
        val pageA = PageConfig(id = "p-a", name = "首页", components = emptyList())
        val pageB = PageConfig(id = "p-b", name = "工具", components = listOf(box))

        val mounted = resolveLiveContainer(listOf(pageA, pageB), pageIndex = 1, containerId = box.id, hasLayoutActions = true)
        assertEquals("p-b", mounted.sourcePageId)
        assertEquals(1, mounted.effectivePageIndex)
        assertTrue(mounted.accessible)

        // Page reordered from index 1 -> index 0 while caller still holds stale pageIndex = 1.
        val reordered = resolveLiveContainer(listOf(pageB, pageA), pageIndex = 1, containerId = box.id, hasLayoutActions = true)
        assertEquals("p-b", reordered.sourcePageId)
        assertEquals(0, reordered.effectivePageIndex)
        assertTrue(reordered.accessible)

        // Container removed -> fail-closed.
        val deleted = resolveLiveContainer(listOf(pageA), pageIndex = 0, containerId = box.id, hasLayoutActions = true)
        assertNull(deleted.sourcePageId)
        assertEquals(-1, deleted.effectivePageIndex)
        assertFalse(deleted.accessible)

        // Read-only preview without layoutActions stays accessible even on empty live pages.
        val readOnly = resolveLiveContainer(emptyList(), pageIndex = 0, containerId = box.id, hasLayoutActions = false)
        assertNull(readOnly.sourcePageId)
        assertEquals(0, readOnly.effectivePageIndex)
        assertTrue(readOnly.accessible)
    }

    @Test
    fun folderPopupStateAnimatedCloseClearsSecondaryOverlaysAndGatesOverlayRendering() {
        val popupState = FolderPopupState()
        val sampleAction = QuickActionItem(id = "act-1", title = "扫码", intentUri = "intent://scan")
        val sampleDestructive = CardDestructiveRequest(
            pageId = "p-1",
            componentId = "child-1",
            title = "待删子卡",
            action = CardDestructiveAction.DELETE
        )

        fun armAllSecondaryOverlays() {
            popupState.editingInside = true
            popupState.menuExpanded = true
            popupState.properties = true
            popupState.propertySection = "外观"
            popupState.childPropertiesId = "child-1"
            popupState.childPropertySection = "位置与尺寸"
            popupState.childTransferId = "child-1"
            popupState.childDestructiveRequest = sampleDestructive
            popupState.actionToEdit = sampleAction
        }

        fun assertSecondaryOverlaysCleared() {
            assertFalse(popupState.menuExpanded)
            assertFalse(popupState.properties)
            assertEquals("", popupState.propertySection)
            assertNull(popupState.childPropertiesId)
            assertEquals("", popupState.childPropertySection)
            assertNull(popupState.childTransferId)
            assertNull(popupState.childDestructiveRequest)
            assertNull(popupState.actionToEdit)
        }

        // Closed folder never allows secondary overlay rendering.
        assertFalse(popupState.canRenderSecondaryOverlay(containerAccessible = true, layoutLocked = false))

        popupState.openFolder()
        armAllSecondaryOverlays()
        assertTrue(popupState.canRenderSecondaryOverlay(containerAccessible = true, layoutLocked = false))
        assertFalse(popupState.canRenderSecondaryOverlay(containerAccessible = false, layoutLocked = false))
        assertFalse(popupState.canRenderSecondaryOverlay(containerAccessible = true, layoutLocked = true))

        // Animated close (animationDurationMs > 0): keeps popup mounted for exit animation,
        // clears EVERY secondary overlay immediately, and blocks overlay rendering during exit frames.
        assertFalse(popupState.closeFolder(animationDurationMs = 220))
        assertTrue(popupState.open)
        assertFalse(popupState.openRequested)
        assertSecondaryOverlaysCleared()
        assertFalse(popupState.canRenderSecondaryOverlay(containerAccessible = true, layoutLocked = false))

        // Even if a secondary request were populated while closing, overlay remains gated off.
        popupState.childDestructiveRequest = sampleDestructive
        assertFalse(popupState.canRenderSecondaryOverlay(containerAccessible = true, layoutLocked = false))

        popupState.forceClose()
        assertFalse(popupState.open)
        assertFalse(popupState.openRequested)
        assertFalse(popupState.editingInside)
        assertSecondaryOverlaysCleared()

        // Layout lock clears editing and secondary overlays without dismissing the open folder itself.
        popupState.openFolder()
        armAllSecondaryOverlays()
        popupState.onLayoutLocked()
        assertTrue(popupState.open)
        assertTrue(popupState.openRequested)
        assertFalse(popupState.editingInside)
        assertSecondaryOverlaysCleared()

        // Non-animated close (animationDurationMs == 0) force-closes synchronously.
        armAllSecondaryOverlays()
        assertTrue(popupState.closeFolder(animationDurationMs = 0))
        assertFalse(popupState.open)
        assertFalse(popupState.openRequested)
        assertFalse(popupState.editingInside)
        assertSecondaryOverlaysCleared()
    }

    @Test
    fun legacyContainerActionsDeduplicateIdsAndPreventGeometryOverwrites() {
        val firstAction = QuickActionItem(
            id = "dup-1",
            title = "首项",
            intentUri = "intent://first",
            xDp = 12,
            yDp = 16,
            wDp = 72,
            hDp = 64,
            gridCol = 0,
            gridRow = 0
        )
        val duplicateAction = QuickActionItem(
            id = "dup-1",
            title = "重复脏项",
            intentUri = "intent://duplicate",
            xDp = 180,
            yDp = 120,
            wDp = 96,
            hDp = 80,
            gridCol = 2,
            gridRow = 1
        )
        val secondAction = QuickActionItem(
            id = "ok-2",
            title = "次项",
            intentUri = "intent://second",
            xDp = 96,
            yDp = 16,
            wDp = 72,
            hDp = 64,
            gridCol = 1,
            gridRow = 0
        )

        val unique = deduplicateLegacyContainerActions(listOf(firstAction, duplicateAction, secondAction))
        assertEquals(listOf(firstAction, secondAction), unique)
        assertEquals(unique, deduplicateLegacyContainerActions(unique))

        val freeContainer = ComponentItem(
            id = "legacy-free",
            type = ComponentType.CONTAINER_BOX,
            containerLayout = ContainerLayoutType.FREE,
            containerColumns = 3,
            containerActions = listOf(firstAction, duplicateAction, secondAction)
        )
        val freeGeometries = buildLegacyActionGeometries(
            previewItem = freeContainer,
            free = true,
            cols = 3,
            widthDp = 300f,
            tileDp = 64f,
            gapDp = 8,
            fontScale = 1f
        )
        assertEquals(setOf("dup-1", "ok-2"), freeGeometries.keys)
        // First action geometry must survive instead of being overwritten by duplicateAction (180, 120).
        assertEquals(12f, freeGeometries.getValue("dup-1").x, 0.01f)
        assertEquals(16f, freeGeometries.getValue("dup-1").y, 0.01f)

        val gridContainer = freeContainer.copy(id = "legacy-grid", containerLayout = ContainerLayoutType.GRID)
        val gridGeometries = buildLegacyActionGeometries(
            previewItem = gridContainer,
            free = false,
            cols = 3,
            widthDp = 300f,
            tileDp = 64f,
            gapDp = 8,
            fontScale = 1f
        )
        assertEquals(setOf("dup-1", "ok-2"), gridGeometries.keys)
        // First action occupies column 0 (x == 0f); duplicateAction's column 2 must not overwrite it.
        assertEquals(0f, gridGeometries.getValue("dup-1").x, 0.01f)
        assertTrue(gridGeometries.getValue("ok-2").x > gridGeometries.getValue("dup-1").x)
    }

    @Test
    fun aiAgentWindowOpenTokenDrivesFloatingCollapseResetOnSameFrameReopen() {
        try {
            ScreenCaptureAiBridge.openPanelAiWindow(diagnostics = false)
            val firstState = ScreenCaptureAiBridge.panelAiWindow.value
            assertTrue(firstState.open)
            val tracker = FloatingWindowCollapseGenerationTracker(
                initialVisible = firstState.open,
                initialOpenGeneration = firstState.requestToken.toInt()
            )
            assertEquals(0, tracker.effectiveResetEpoch)

            // Same-frame close -> reopen advances requestToken and synchronously resets collapse state.
            ScreenCaptureAiBridge.closePanelAiWindow()
            ScreenCaptureAiBridge.openPanelAiWindow(diagnostics = true)
            val reopenedState = ScreenCaptureAiBridge.panelAiWindow.value
            assertTrue(reopenedState.open)
            assertTrue(reopenedState.requestToken > firstState.requestToken)
            assertEquals(1, tracker.advance(visible = reopenedState.open, openGeneration = reopenedState.requestToken.toInt()))
        } finally {
            ScreenCaptureAiBridge.closePanelAiWindow()
        }
    }
}
