package com.example.globalminusone.ui.panel

import android.content.SharedPreferences
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.DragTrashRemoveResult
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.PendingIndependentPanelAction
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.addTriggerSpot
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentReaderTab
import com.example.globalminusone.data.agent.AgentReaderTarget
import com.example.globalminusone.data.ai.AiHistoryContextTier
import com.example.globalminusone.data.ai.AiModelPoolConfig
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiReasoningEffort
import com.example.globalminusone.data.ai.findModelOverride
import com.example.globalminusone.data.backup.BackupImportSelection
import com.example.globalminusone.data.backup.PageImportMode
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.PagePresetOption
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.policy.TriggerSpotBindingMode
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.saveTriggerSpotDraftAtomic
import com.example.globalminusone.data.updateSubPanelTheme
import com.example.globalminusone.system.ai.AiModelPoolSerialWriter
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.system.ai.applyGenerationParamsTransform
import com.example.globalminusone.system.ai.applyModelOverrideTransform
import com.example.globalminusone.testsupport.MemoryPreferences
import com.example.globalminusone.ui.panel.agent.AgentActiveOverlay
import com.example.globalminusone.ui.panel.agent.AgentOverlayGuardDecision
import com.example.globalminusone.ui.panel.agent.PendingAgentOverlayAction
import com.example.globalminusone.ui.panel.agent.resolveAgentOverlayTransition
import com.example.globalminusone.ui.panel.agent.resolveVisibleAgentReaderMessage
import com.example.globalminusone.ui.panel.cards.shouldSyncExternalCardText
import com.example.globalminusone.ui.panel.customcard.formatCustomCardImportCommitError
import com.example.globalminusone.ui.panel.editor.CardDragTrashState
import com.example.globalminusone.ui.panel.editor.ComponentEditDraft
import com.example.globalminusone.ui.panel.editor.ComponentEditExternalExitDecision
import com.example.globalminusone.ui.panel.editor.SessionUndoStack
import com.example.globalminusone.ui.panel.editor.ThemeAppearanceScope
import com.example.globalminusone.ui.panel.editor.buildTrashDeleteConfirmMessage
import com.example.globalminusone.ui.panel.editor.decideComponentEditExternalExit
import com.example.globalminusone.ui.panel.editor.formatDragTrashRemoveToast
import com.example.globalminusone.ui.panel.editor.resolveLiveWidgetIdForReconfigure
import com.example.globalminusone.ui.panel.editor.resolveThemeAppearanceScope
import com.example.globalminusone.ui.panel.editor.resolveThemeAppearanceTargetPageId
import com.example.globalminusone.ui.panel.file.DEFAULT_NEW_TEXT_FILE_NAME
import com.example.globalminusone.ui.panel.file.FileTextEditorBackOutcome
import com.example.globalminusone.ui.panel.file.isFileTextEditorDirty
import com.example.globalminusone.ui.panel.file.resolveFileTextEditorBackOutcome
import com.example.globalminusone.ui.panel.keyboard.KeyboardCandidateOverlayHost
import com.example.globalminusone.ui.panel.layout.PageViewportStore
import com.example.globalminusone.ui.panel.shell.CommandSheetReturnState
import com.example.globalminusone.ui.panel.shell.resolveCardDeleteConfirmKey
import com.example.globalminusone.ui.settings.isDestructiveBackupPageReplace
import com.example.globalminusone.ui.settings.resolveEffectiveCustomPageImportMode
import com.example.globalminusone.ui.shared.AiProfileDraft
import com.example.globalminusone.ui.shared.GmoSliderGestureTracker
import com.example.globalminusone.ui.shared.isAiProfileDraftDirty
import com.example.globalminusone.ui.shared.isDialogDismissAllowed
import com.example.globalminusone.ui.shared.mergeFetchedModelsPreservingCustom
import com.example.globalminusone.ui.shared.nudgeSliderValue
import com.example.globalminusone.ui.shared.shouldInvokeSliderFinished
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeUnit

class StepUi6aEditSafetyAndConfirmTest {

    private class ToggleableCommitPrefs(
        private val delegate: MemoryPreferences = MemoryPreferences()
    ) : SharedPreferences by delegate {
        var failCommit: Boolean = false

        override fun edit(): SharedPreferences.Editor {
            val inner = delegate.edit()
            return object : SharedPreferences.Editor by inner {
                override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                    inner.putString(key, value)
                    return this
                }
                override fun putInt(key: String?, value: Int): SharedPreferences.Editor {
                    inner.putInt(key, value)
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
                override fun commit(): Boolean = if (failCommit) false else inner.commit()
                override fun apply() {
                    if (failCommit) throw IllegalStateException("simulated persistence failure")
                    inner.apply()
                }
            }
        }
    }

    private fun createSessionHarness(prefs: SharedPreferences = MemoryPreferences()): Triple<MinusOneRepository, SubPanelNavigationController, PanelSessionUiState> {
        val repo = MinusOneRepository(prefs)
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
        return Triple(repo, nav, session)
    }

    @Test
    fun sessionUndoStack_unpairedGestureDoesNotSwallowDiscreteMutationsAndSupportsRedoRoundTrip() {
        val stack = SessionUndoStack<Int>()
        // Start a slider gesture and simulate interruption (no endGesture called).
        stack.beginGesture(10)
        assertTrue(stack.recordMutation(10, 15))
        assertFalse("Chained gesture move coalesces into single undo step", stack.recordMutation(15, 20))

        // A disjoint discrete mutation (e.g. preset click or grid update) must NOT be swallowed.
        assertTrue(stack.recordMutation(25, 30))
        assertEquals(2, stack.size)

        // Explicit discrete mutation also auto-closes an active gesture.
        stack.beginGesture(30)
        assertTrue(stack.recordMutation(30, 35))
        assertTrue(stack.recordDiscreteMutation(35, 40))
        assertEquals(4, stack.size)

        // Undo/Redo round-trip with current state tracking.
        val u1 = stack.undo(current = 40)
        assertEquals(35, u1)
        assertTrue(stack.canRedo)
        assertEquals(1, stack.redoSize)

        val u2 = stack.undo(current = 35)
        assertEquals(30, u2)
        assertEquals(2, stack.redoSize)

        val r1 = stack.redo(current = 30)
        assertEquals(35, r1)
        val r2 = stack.redo(current = 35)
        assertEquals(40, r2)
        assertFalse(stack.canRedo)

        // New mutation clears redo branch.
        assertEquals(35, stack.undo(current = 40))
        assertTrue(stack.canRedo)
        assertTrue(stack.recordDiscreteMutation(35, 99))
        assertFalse(stack.canRedo)
    }

    @Test
    fun repositoryEditSession_supportsUndoRedoWhilePreservingDiscardBaseline() {
        val repo = MinusOneRepository(MemoryPreferences())
        val initialCount = repo.state.value.pages.first().components.size
        assertTrue(repo.setEditMode(true))
        assertFalse(repo.editSession.editSlice.value.canUndo)
        assertFalse(repo.editSession.editSlice.value.canRedo)

        val cardA = ComponentItem(id = "undo-a", type = ComponentType.NOTE_CARD, title = "便签A")
        val cardB = ComponentItem(id = "undo-b", type = ComponentType.NOTE_CARD, title = "便签B")
        repo.addComponentToPage(0, cardA)
        repo.addComponentToPage(0, cardB)
        assertEquals(initialCount + 2, repo.state.value.pages.first().components.size)
        assertTrue(repo.editSession.editSlice.value.canUndo)

        // Undo removes cardB, then cardA.
        assertTrue(repo.undoPanelEdit())
        assertEquals(initialCount + 1, repo.state.value.pages.first().components.size)
        assertTrue(repo.editSession.editSlice.value.canRedo)

        assertTrue(repo.undoPanelEdit())
        assertEquals(initialCount, repo.state.value.pages.first().components.size)
        assertFalse(repo.editSession.editSlice.value.canUndo)

        // Redo brings cardA back.
        assertTrue(repo.redoPanelEdit())
        assertEquals(initialCount + 1, repo.state.value.pages.first().components.size)

        // Discard still rolls back cleanly to the pre-edit baseline.
        assertTrue(repo.finishPanelEdit(save = false))
        assertFalse(repo.state.value.editMode)
        assertEquals(initialCount, repo.state.value.pages.first().components.size)
        assertFalse(repo.editSession.editSlice.value.canUndo)
        assertFalse(repo.editSession.editSlice.value.canRedo)
    }

    @Test
    fun themeAppearanceTargetPageId_isolatesSubPanelAndNeverTargetsRootMainPage() {
        val mainPage = PageConfig(id = "main-0", name = "主页", subPanelId = "")
        val subPage = PageConfig(id = "sub-0", name = "子页", subPanelId = "sp-1")
        val pages = listOf(mainPage, subPage)

        // Main panel context targets main page.
        assertEquals("main-0", resolveThemeAppearanceTargetPageId(pages, 0, null))
        assertEquals("main-0", resolveThemeAppearanceTargetPageId(pages, 1, null))

        // Sub-panel context with root index passed must resolve to its own page, NOT main-0.
        assertEquals("sub-0", resolveThemeAppearanceTargetPageId(pages, 0, "sp-1"))
        assertEquals("sub-0", resolveThemeAppearanceTargetPageId(pages, 1, "sp-1"))

        // Tool-only sub-panel with no owned pages must return empty string (refuse editing main page).
        assertEquals("", resolveThemeAppearanceTargetPageId(pages, 0, "sp-tool-only"))
    }

    @Test
    fun panelSessionState_doneBorderCommitsPreviewAndFailedFinishClearsAfterEditExit() {
        val prefs = ToggleableCommitPrefs()
        val (repo, nav, session) = createSessionHarness(prefs)

        // 1. Finishing border mode commits pending preview instead of dropping it.
        val preview = ThemeConfig(panelWidthPercent = 82, panelHeightPercent = 88)
        session.togglePanelGeometryOverlay { true }
        session.previewPanelTheme = preview
        var committed: ThemeConfig? = null
        session.togglePanelGeometryOverlayWithCommit(allowLayoutEdit = { true }, onCommitPreview = { committed = it; true })
        assertFalse(session.panelGeometryExpanded)
        assertNull(session.previewPanelTheme)
        assertEquals(preview, committed)

        // Same for handleEditStudioDone while border overlay is open.
        session.togglePanelGeometryOverlay { true }
        session.previewPanelTheme = preview.copy(panelWidthPercent = 90)
        session.handleEditStudioDone(repo, allowLayoutEdit = { true }, onCommitPreview = { committed = it; true })
        assertFalse(session.panelGeometryExpanded)
        assertEquals(90, committed?.panelWidthPercent)

        // 2. Background tap while exit confirmation is shown must NOT dismiss confirmation or drop afterEditExit.
        assertTrue(repo.setEditMode(true))
        repo.addComponentToPage(0, ComponentItem(id = "c-save", type = ComponentType.NOTE_CARD))
        var followUpRan = 0
        session.afterEditExit = { followUpRan++ }
        session.requestFinishEditing(repo)
        assertTrue(session.showEditExitConfirmation)

        session.handleBackgroundTap(repo, nav, floatingWindowOpen = false, layoutLocked = false, isEditMode = true) {}
        assertTrue(session.showEditExitConfirmation)
        assertNotNull(session.afterEditExit)

        // 3. Failed finishEditing returns false, stays in edit mode, and preserves afterEditExit for retry.
        prefs.failCommit = true
        assertFalse(session.finishEditing(repo, save = true))
        assertTrue(repo.state.value.editMode)
        assertEquals(0, followUpRan)
        assertNotNull("afterEditExit must remain queued when finishEditing fails so user retry runs it", session.afterEditExit)

        // Retrying after storage recovers exits edit mode and executes queued follow-up exactly once.
        prefs.failCommit = false
        assertTrue(session.finishEditing(repo, save = true))
        assertFalse(repo.state.value.editMode)
        assertEquals(1, followUpRan)
        assertNull(session.afterEditExit)
    }

    @Test
    fun deleteConfirmKey_distinguishesDuplicateTitlesByComponentId() {
        val keyA = resolveCardDeleteConfirmKey(selectedCardId = "card-a", selectedCardTitle = "便签")
        val keyB = resolveCardDeleteConfirmKey(selectedCardId = "card-b", selectedCardTitle = "便签")
        assertNotEquals(keyA, keyB)
        assertEquals("title:便签", resolveCardDeleteConfirmKey(selectedCardId = null, selectedCardTitle = "便签"))
    }

    @Test
    fun componentEditDraft_tracksAndRevertsIconUriChanges() {
        val original = ComponentItem(
            id = "app-1",
            type = ComponentType.APP_ICON,
            title = "设置",
            iconUri = "file:///icons/custom.png"
        )
        val draft = ComponentEditDraft(original)
        draft.iconUri = ""
        val applied = draft.applyTo(original)
        assertEquals("", applied.iconUri)
        val reverted = draft.revertOn(applied)
        assertEquals("file:///icons/custom.png", reverted.iconUri)
    }

    @Test
    fun cardDragTrashState_queuesConfirmationAndDescribesContainerImpact() {
        val state = CardDragTrashState()
        val folder = ComponentItem(
            id = "folder-1",
            type = ComponentType.FOLDER,
            title = "常用工具",
            containerComponents = listOf(
                ComponentItem(id = "c1", type = ComponentType.NOTE_CARD),
                ComponentItem(id = "c2", type = ComponentType.NOTE_CARD)
            )
        )
        state.requestDeleteConfirmation("page-1", folder, allowWhenNotEditing = false)
        assertNotNull(state.pendingDelete)
        val msg = buildTrashDeleteConfirmMessage(folder, inEditMode = true)
        assertTrue(msg.contains("2 个子组件"))
        assertTrue(msg.contains("撤销"))

        state.dismissPendingDelete()
        assertNull(state.pendingDelete)
    }

    @Test
    fun sliderPrimitives_nudgeOvercomesStepDeadZoneAndCancelSkipsOnFinished() {
        // Small nudgeStep (< step/2) must still advance by one full step rather than rounding back to current.
        val up = nudgeSliderValue(current = 100f, delta = 2f, valueRange = 0f..800f, step = 10f)
        assertEquals(110f, up, 0.001f)
        val down = nudgeSliderValue(current = 100f, delta = -2f, valueRange = 0f..800f, step = 10f)
        assertEquals(90f, down, 0.001f)

        // Cancelled pointer drag must NOT trigger onFinished even if intermediate values were dispatched.
        assertTrue(shouldInvokeSliderFinished(dispatchedValue = true, pointerCancelled = false))
        assertFalse(shouldInvokeSliderFinished(dispatchedValue = true, pointerCancelled = true))
        assertFalse(shouldInvokeSliderFinished(dispatchedValue = false, pointerCancelled = false))
    }

    @Test
    fun aiModelPool_fetchMergesCustomModelIdsAndDetectsDirtyDraft() {
        val merged = mergeFetchedModelsPreservingCustom(
            existingModelsText = "my-custom-finetune, gpt-4o\ncustom-local-v2",
            fetchedModels = listOf("gpt-4o", "gpt-4.1", "o3-mini")
        )
        assertEquals(
            listOf("my-custom-finetune", "gpt-4o", "custom-local-v2", "gpt-4.1", "o3-mini"),
            merged
        )

        val base = AiProfileDraft(name = "DeepSeek", baseUrl = "https://api.deepseek.com/v1")
        assertFalse(isAiProfileDraftDirty(base, base))
        assertTrue(isAiProfileDraftDirty(base.copy(apiKey = "sk-test"), base))
    }

    @Test
    fun fileTextEditorDirty_detectsNewFileRenameOnlyAndContentEdits() {
        // Brand-new file with default name and empty body is clean.
        assertFalse(
            isFileTextEditorDirty(
                isNewFile = true,
                name = DEFAULT_NEW_TEXT_FILE_NAME,
                text = "",
                originalText = ""
            )
        )
        // Renaming a brand-new file without typing body MUST be treated as dirty.
        assertTrue(
            isFileTextEditorDirty(
                isNewFile = true,
                name = "todo.md",
                text = "",
                originalText = ""
            )
        )
        // Existing file compares text content against originalText.
        assertFalse(isFileTextEditorDirty(isNewFile = false, name = "a.txt", text = "hello", originalText = "hello"))
        assertTrue(isFileTextEditorDirty(isNewFile = false, name = "a.txt", text = "hello!", originalText = "hello"))
    }

    @Test
    fun noteDebounceSync_doesNotOverwriteUncommittedLocalDraftDuringRefresh() {
        // User typed "draft" locally while lastCommitted is still "old"; external emits "old" or "stale".
        assertFalse(shouldSyncExternalCardText(incoming = "stale", localText = "draft", lastCommitted = "old"))
        // Once local draft is clean (localText == lastCommitted), external updates sync normally.
        assertTrue(shouldSyncExternalCardText(incoming = "remote-new", localText = "old", lastCommitted = "old"))
        assertFalse(shouldSyncExternalCardText(incoming = "old", localText = "old", lastCommitted = "old"))
    }

    @Test
    fun dialogGuards_blockDismissWhenBusyOrNonDismissable() {
        assertTrue(isDialogDismissAllowed(busy = false, dismissOnClickOutside = true))
        assertFalse(isDialogDismissAllowed(busy = true, dismissOnClickOutside = true))
        assertFalse(isDialogDismissAllowed(busy = false, dismissOnClickOutside = false))

        val modalHost = PanelModalHostState()
        var dismissed = 0
        val owner = Any()
        modalHost.show(PanelModalEntry(owner = owner, onDismiss = { dismissed++ }, dismissOnBackPress = false) {})
        assertTrue("Modal still consumes back press while blocking dismiss", modalHost.dismiss())
        assertEquals(0, dismissed)

        modalHost.show(PanelModalEntry(owner = owner, onDismiss = { dismissed++ }, dismissOnBackPress = true) {})
        assertTrue(modalHost.dismiss())
        assertEquals(1, dismissed)
    }

    @Test
    fun themeAppearanceScope_missingActiveSubPanelFailsClosedAndNeverMutatesRoot() {
        val sp = SubPanelConfig(id = "sp-1", name = "工具面板")
        assertEquals(ThemeAppearanceScope.Root, resolveThemeAppearanceScope(null, listOf(sp)))
        assertEquals(ThemeAppearanceScope.SubPanel(sp), resolveThemeAppearanceScope("sp-1", listOf(sp)))
        assertEquals(
            ThemeAppearanceScope.MissingSubPanel("sp-deleted"),
            resolveThemeAppearanceScope("sp-deleted", listOf(sp))
        )

        val repo = MinusOneRepository(MemoryPreferences())
        val originalRootAlpha = repo.state.value.themeConfig.panelBgAlphaPercent
        assertFalse(repo.updateSubPanelTheme("sp-deleted") { it.copy(panelBgAlphaPercent = 12) })
        assertEquals(originalRootAlpha, repo.state.value.themeConfig.panelBgAlphaPercent)
    }

    @Test
    fun restorePageSnapshot_validatesIdScopeAndComponentTreeUnderLock() {
        val repo = MinusOneRepository(MemoryPreferences())
        val sp = requireNotNull(repo.createSubPanel("测试子面板"))
        val rootPage = repo.state.value.pages.first { it.subPanelId.isEmpty() }
        val subPage = repo.state.value.pages.first { it.subPanelId == sp.id }

        // Blank or missing page id must be rejected.
        assertFalse(repo.restorePageSnapshot(rootPage.copy(id = "")))
        assertFalse(repo.restorePageSnapshot(rootPage.copy(id = "non-existent-page")))

        // Cross-scope subPanelId tampering must be rejected.
        assertFalse(repo.restorePageSnapshot(rootPage.copy(subPanelId = sp.id)))
        assertFalse(repo.restorePageSnapshot(subPage.copy(subPanelId = "")))

        // Duplicate component IDs across pages must fail component-tree validation.
        val sharedCard = ComponentItem(id = "dup-card", type = ComponentType.NOTE_CARD, title = "A")
        repo.addComponentToPage(repo.state.value.pages.indexOfFirst { it.id == subPage.id }, sharedCard)
        assertFalse(repo.restorePageSnapshot(rootPage.copy(components = rootPage.components + sharedCard)))

        // Valid restore updates the page and cleans up dangling selection.
        val cardOnRoot = ComponentItem(id = "temp-selected", type = ComponentType.NOTE_CARD, title = "临时")
        repo.addComponentToPage(0, cardOnRoot)
        repo.selectComponent(cardOnRoot.id)
        assertEquals(cardOnRoot.id, repo.state.value.selectedComponentId)

        assertTrue(repo.restorePageSnapshot(rootPage.copy(name = "已还原主页")))
        assertEquals("已还原主页", repo.state.value.pages.first { it.id == rootPage.id }.name)
        assertNull(repo.state.value.selectedComponentId)

        // Locked layout refuses snapshot restore.
        assertTrue(repo.setLayoutLocked(true))
        assertFalse(repo.restorePageSnapshot(rootPage.copy(name = "锁定时不应写入")))
    }

    @Test
    fun sessionUndoStack_unpairedZeroMoveGestureAndDuplicatePushStayConsistent() {
        val stack = SessionUndoStack<String>()
        // Case 1: beginGesture("A") with zero movement followed by disjoint discrete mutation C -> D.
        stack.beginGesture("A")
        assertTrue(stack.recordMutation("C", "D"))
        assertEquals("Disjoint mutation must push C, never stale A", "C", stack.peekOrNull())
        // Stale inGesture must have been cleared so the next discrete mutation D -> E also pushes D.
        assertTrue(stack.recordMutation("D", "E"))
        assertEquals(2, stack.size)
        assertEquals("D", stack.peekOrNull())

        // Case 2: Pre-existing history top equals gesture baseline -> push returns false; endGesture must NOT pop pre-existing entry.
        val stack2 = SessionUndoStack<Int>()
        assertTrue(stack2.push(10))
        stack2.beginGesture(10)
        assertFalse("Duplicate top push returns false", stack2.recordMutation(10, 15))
        assertFalse("Subsequent gesture move coalesces", stack2.recordMutation(15, 10))
        stack2.endGesture(10)
        assertEquals("Pre-existing history entry must survive cancelled/no-op duplicate gesture", 1, stack2.size)
        assertEquals(10, stack2.peekOrNull())

        // Case 3: Fresh gesture that actually pushed its baseline DOES pop on no-op return.
        stack2.beginGesture(20)
        assertTrue(stack2.recordMutation(20, 25))
        assertEquals(2, stack2.size)
        assertFalse(stack2.recordMutation(25, 20))
        stack2.endGesture(20)
        assertEquals(1, stack2.size)
        assertEquals(10, stack2.peekOrNull())
    }

    @Test
    fun panelModalHostStackAndEditorBack_preserveNestedDialogsAndBlockExitConfirmBypass() {
        val (repo, nav, session) = createSessionHarness()
        val host = session.modalHost
        val parentOwner = Any()
        val childOwner = Any()
        var parentDismissed = 0
        var childDismissed = 0

        host.show(PanelModalEntry(owner = parentOwner, onDismiss = { parentDismissed++ }, dismissOnBackPress = true) {})
        host.show(PanelModalEntry(owner = childOwner, onDismiss = { childDismissed++ }, dismissOnBackPress = false) {})
        assertEquals(2, host.depth)
        assertTrue(host.entry?.owner === childOwner)

        // Updating parent in place must not reorder it above child.
        host.show(PanelModalEntry(owner = parentOwner, onDismiss = { parentDismissed++ }, dismissOnBackPress = true) {})
        assertEquals(2, host.depth)
        assertTrue(host.entry?.owner === childOwner)

        // Non-dismissable child consumes Back without touching parent or underlying theme modal.
        session.showThemeAppearance = true
        assertTrue(session.handleEditorBack(repo, nav, activeScopeId = ""))
        assertEquals(0, childDismissed)
        assertEquals(0, parentDismissed)
        assertTrue(session.showThemeAppearance)

        // Removing child restores parent to top of stack, and Back now dismisses parent.
        host.remove(childOwner)
        assertEquals(1, host.depth)
        assertTrue(host.entry?.owner === parentOwner)
        assertTrue(session.handleEditorBack(repo, nav, activeScopeId = ""))
        assertEquals(1, parentDismissed)
        host.remove(parentOwner)

        // Direct Back dispatch while showEditExitConfirmation is open must NOT bypass dismissOnBackPress = false or clear afterEditExit.
        var followUpRan = 0
        session.showEditExitConfirmation = true
        session.afterEditExit = { followUpRan++ }
        assertTrue(session.handleEditorBack(repo, nav, activeScopeId = ""))
        assertTrue(session.showEditExitConfirmation)
        assertNotNull(session.afterEditExit)
        assertEquals(0, followUpRan)
    }

    @Test
    fun subPanelDeletePageByIdAndRevert_neverResurrectsDeletedLockedOpenPageId() {
        val repo = MinusOneRepository(MemoryPreferences())
        val sp = requireNotNull(repo.createSubPanel("独立页板"))
        val addedIdx = repo.addPage(PageLayoutType.GRID, "第二页", subPanelId = sp.id)
        assertTrue(addedIdx >= 0)
        val secondPage = repo.state.value.pages[addedIdx]
        assertTrue(
            repo.updateSubPanel(sp.id) {
                it.copy(openPageMode = PanelOpenPageMode.LOCKED_PAGE, lockedOpenPageId = secondPage.id, lastPageId = secondPage.id)
            }
        )
        val initialSnapshot = repo.state.value.subPanels.first { it.id == sp.id }
        assertEquals(secondPage.id, initialSnapshot.lockedOpenPageId)

        // Wrong scope must reject page deletion.
        assertFalse(repo.deletePageById(secondPage.id, expectedSubPanelId = ""))

        // Correct scope deletes the page and clears dangling lockedOpenPageId/lastPageId.
        assertTrue(repo.deletePageById(secondPage.id, expectedSubPanelId = sp.id))
        val afterDelete = repo.state.value.subPanels.first { it.id == sp.id }
        assertEquals("", afterDelete.lockedOpenPageId)
        assertEquals("", afterDelete.lastPageId)

        // User edits name then clicks "还原改动": name reverts, but deleted lockedOpenPageId MUST NOT resurrect.
        assertTrue(repo.updateSubPanel(sp.id) { it.copy(name = "临时改名") })
        assertTrue(repo.revertSubPanelSnapshot(sp.id, initialSnapshot))
        val reverted = repo.state.value.subPanels.first { it.id == sp.id }
        assertEquals(initialSnapshot.name, reverted.name)
        assertEquals("", reverted.lockedOpenPageId)
        assertEquals("", reverted.lastPageId)
    }

    @Test
    fun dragTrashRemove_reportsDistinctFailureReasonsAndRejectsAlreadyDeletedCard() {
        val repo = MinusOneRepository(MemoryPreferences())
        val pageId = repo.state.value.pages.first().id
        val card = ComponentItem(id = "trash-target", type = ComponentType.NOTE_CARD, title = "待删便签")
        repo.addComponentToPage(0, card)

        // Not in edit mode when allowWhenNotEditing = false.
        assertEquals(
            DragTrashRemoveResult.NOT_IN_EDIT_MODE,
            repo.tryRemoveDraggedComponent(pageId, card.id, allowWhenNotEditing = false)
        )
        assertTrue(formatDragTrashRemoveToast("待删便签", DragTrashRemoveResult.NOT_IN_EDIT_MODE).contains("退出编辑"))

        // Locked layout.
        assertTrue(repo.setLayoutLocked(true))
        assertEquals(
            DragTrashRemoveResult.LAYOUT_LOCKED,
            repo.tryRemoveDraggedComponent(pageId, card.id, allowWhenNotEditing = true)
        )
        assertTrue(formatDragTrashRemoveToast("待删便签", DragTrashRemoveResult.LAYOUT_LOCKED).contains("锁定"))
        assertTrue(repo.setLayoutLocked(false))

        // Valid removal in edit mode succeeds once; second removal reports TARGET_MISSING instead of fake success.
        assertTrue(repo.setEditMode(true))
        assertEquals(
            DragTrashRemoveResult.APPLIED,
            repo.tryRemoveDraggedComponent(pageId, card.id, allowWhenNotEditing = false)
        )
        assertEquals(
            DragTrashRemoveResult.TARGET_MISSING,
            repo.tryRemoveDraggedComponent(pageId, card.id, allowWhenNotEditing = false)
        )
        assertTrue(formatDragTrashRemoveToast("待删便签", DragTrashRemoveResult.TARGET_MISSING).contains("不存在"))
    }

    @Test
    fun fileTextEditorBackOutcome_blocksWhileBusyAndUnwindsSubReviewsBeforeConfirmExit() {
        assertEquals(
            FileTextEditorBackOutcome.IGNORED_BUSY,
            resolveFileTextEditorBackOutcome(
                busy = true, errorDetails = true, backupMenu = false, showOrphanDialog = false,
                confirmExit = false, confirmSave = false, hasSafReview = true, hasRootReview = false, dirty = true
            )
        )
        assertEquals(
            FileTextEditorBackOutcome.DISMISS_SAF_REVIEW,
            resolveFileTextEditorBackOutcome(
                busy = false, errorDetails = false, backupMenu = false, showOrphanDialog = false,
                confirmExit = false, confirmSave = false, hasSafReview = true, hasRootReview = false, dirty = true
            )
        )
        assertEquals(
            FileTextEditorBackOutcome.DISMISS_ROOT_REVIEW,
            resolveFileTextEditorBackOutcome(
                busy = false, errorDetails = false, backupMenu = false, showOrphanDialog = false,
                confirmExit = false, confirmSave = false, hasSafReview = false, hasRootReview = true, dirty = true
            )
        )
        assertEquals(
            FileTextEditorBackOutcome.DISMISS_CONFIRM_SAVE,
            resolveFileTextEditorBackOutcome(
                busy = false, errorDetails = false, backupMenu = false, showOrphanDialog = false,
                confirmExit = false, confirmSave = true, hasSafReview = false, hasRootReview = false, dirty = true
            )
        )
        assertEquals(
            FileTextEditorBackOutcome.SHOW_CONFIRM_EXIT,
            resolveFileTextEditorBackOutcome(
                busy = false, errorDetails = false, backupMenu = false, showOrphanDialog = false,
                confirmExit = false, confirmSave = false, hasSafReview = false, hasRootReview = false, dirty = true
            )
        )
        assertEquals(
            FileTextEditorBackOutcome.DISMISS_CONFIRM_EXIT,
            resolveFileTextEditorBackOutcome(
                busy = false, errorDetails = false, backupMenu = false, showOrphanDialog = false,
                confirmExit = true, confirmSave = false, hasSafReview = false, hasRootReview = false, dirty = true
            )
        )
        assertEquals(
            FileTextEditorBackOutcome.CLOSE_EDITOR,
            resolveFileTextEditorBackOutcome(
                busy = false, errorDetails = false, backupMenu = false, showOrphanDialog = false,
                confirmExit = false, confirmSave = false, hasSafReview = false, hasRootReview = false, dirty = false
            )
        )
    }

    @Test
    fun triggerSpotSaveAtomic_leavesZeroOrphanSubPanelOnFailureAndBindsOnSuccess() {
        val repo = MinusOneRepository(MemoryPreferences())
        val spot = TriggerSpotConfig(id = "spot-test-1", name = "右侧栏")
        assertTrue(repo.addTriggerSpot(spot))
        val initialSubPanels = repo.state.value.subPanels.size

        // Failing update (missing spot id) must NOT leave an orphan SubPanelConfig behind.
        val draftMissing = spot.copy(bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL)
        assertFalse(repo.saveTriggerSpotDraftAtomic("missing-spot", draftMissing, PendingIndependentPanelAction.CLONE_MAIN))
        assertEquals(initialSubPanels, repo.state.value.subPanels.size)

        // Failing update (layout locked) must NOT leave an orphan SubPanelConfig behind.
        assertTrue(repo.setLayoutLocked(true))
        assertFalse(repo.saveTriggerSpotDraftAtomic(spot.id, draftMissing, PendingIndependentPanelAction.NEW_BLANK))
        assertEquals(initialSubPanels, repo.state.value.subPanels.size)
        assertTrue(repo.setLayoutLocked(false))

        // Valid atomic save creates one independent panel and binds the trigger spot to it.
        val draftValid = spot.copy(name = "工作台", bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL)
        assertTrue(repo.saveTriggerSpotDraftAtomic(spot.id, draftValid, PendingIndependentPanelAction.NEW_BLANK))
        assertEquals(initialSubPanels + 1, repo.state.value.subPanels.size)
        val savedSpot = repo.state.value.triggerSpots.first { it.id == spot.id }
        assertEquals("工作台", savedSpot.name)
        assertTrue(savedSpot.boundSubPanelId.isNotBlank())
        assertTrue(repo.state.value.subPanels.any { it.id == savedSpot.boundSubPanelId })
    }

    @Test
    fun sliderGestureTracker_midDragConsumedOrNullEventCancelsAndSkipsFinish() {
        val dragStates = mutableListOf<Boolean>()
        val dispatched = mutableListOf<Float>()
        val tracker = GmoSliderGestureTracker(
            downPosition = Offset(10f, 10f),
            touchSlop = 8f,
            dispatchAt = { dispatched += it },
            onDragState = { dragStates += it }
        )

        // Move past horizontal touch slop -> starts drag and dispatches value.
        val move1 = PointerInputChange(
            id = PointerId(1L),
            uptimeMillis = 10L,
            position = Offset(40f, 10f),
            pressed = true,
            pressure = 1f,
            previousUptimeMillis = 0L,
            previousPosition = Offset(10f, 10f),
            previousPressed = true,
            isInitiallyConsumed = false
        )
        assertTrue(tracker.onPointerChange(move1))
        assertTrue(tracker.startedDrag)
        assertTrue(tracker.dispatchedValue)
        assertEquals(listOf(true), dragStates)
        assertEquals(listOf(40f), dispatched)

        // Next event arrives already consumed mid-drag -> must cancel and suppress onFinished.
        val consumedMove = PointerInputChange(
            id = PointerId(1L),
            uptimeMillis = 20L,
            position = Offset(60f, 10f),
            pressed = true,
            pressure = 1f,
            previousUptimeMillis = 10L,
            previousPosition = Offset(40f, 10f),
            previousPressed = true,
            isInitiallyConsumed = true
        )
        assertFalse(tracker.onPointerChange(consumedMove))
        assertTrue(tracker.pointerCancelled)
        assertFalse(shouldInvokeSliderFinished(tracker.dispatchedValue, tracker.pointerCancelled))
        assertEquals("Consumed mid-drag event must not dispatch further values", 1, dispatched.size)

        // Null pointer change also marks cancelled.
        val tracker2 = GmoSliderGestureTracker(Offset(0f, 0f), 8f, {}, {})
        assertFalse(tracker2.onPointerChange(null))
        assertTrue(tracker2.pointerCancelled)
    }

    @Test
    fun backupImportSelection_zeroSelectedPagesForcesAppendAndIsNotDestructive() {
        assertEquals(
            PageImportMode.APPEND,
            resolveEffectiveCustomPageImportMode(
                isSettingsOnly = false,
                selectedPageIds = emptySet(),
                selectedMode = PageImportMode.REPLACE_ALL
            )
        )
        assertEquals(
            PageImportMode.REPLACE_ALL,
            resolveEffectiveCustomPageImportMode(
                isSettingsOnly = false,
                selectedPageIds = setOf("p1"),
                selectedMode = PageImportMode.REPLACE_ALL
            )
        )
        val zeroPageSelection = BackupImportSelection(
            selectedPageIds = emptySet(),
            pageImportMode = PageImportMode.REPLACE_ALL
        )
        assertFalse(isDestructiveBackupPageReplace(isSettingsOnly = false, selection = zeroPageSelection))
        val nonEmptyReplace = BackupImportSelection(
            selectedPageIds = setOf("p1"),
            pageImportMode = PageImportMode.REPLACE_ALL
        )
        assertTrue(isDestructiveBackupPageReplace(isSettingsOnly = false, selection = nonEmptyReplace))
    }

    @Test
    fun panelModalHost_updateDismissOnBackPressPreservesLifoOrderAndNeverResurrectsRemovedOwner() {
        val host = PanelModalHostState()
        val parentOwner = Any()
        val childOwner = Any()
        var parentDismissed = 0
        var childDismissed = 0

        host.show(PanelModalEntry(owner = parentOwner, onDismiss = { parentDismissed++ }, dismissOnBackPress = true) {})
        host.show(PanelModalEntry(owner = childOwner, onDismiss = { childDismissed++ }, dismissOnBackPress = true) {})
        assertEquals(2, host.depth)
        assertTrue(host.entry?.owner === childOwner)

        // Flipping parent's dismissOnBackPress (e.g. parent busy toggling) must update in place without moving parent above child.
        assertTrue(host.updateDismissOnBackPress(parentOwner, dismissOnBackPress = false))
        assertEquals(2, host.depth)
        assertTrue("Child modal must stay on top of LIFO stack", host.entry?.owner === childOwner)
        assertTrue(host.dismiss())
        assertEquals(1, childDismissed)
        assertEquals(0, parentDismissed)

        // Removing child exposes parent with its updated dismissOnBackPress = false flag intact.
        host.remove(childOwner)
        assertEquals(1, host.depth)
        assertTrue(host.entry?.owner === parentOwner)
        assertTrue(host.dismiss())
        assertEquals("Updated dismissOnBackPress=false on parent must still block dismiss", 0, parentDismissed)

        // Flipping parent back to dismissable allows Back dismiss.
        assertTrue(host.updateDismissOnBackPress(parentOwner, dismissOnBackPress = true))
        assertTrue(host.dismiss())
        assertEquals(1, parentDismissed)

        // Removed owner must never be resurrected by late update calls.
        host.remove(parentOwner)
        assertEquals(0, host.depth)
        assertFalse(host.updateDismissOnBackPress(parentOwner, dismissOnBackPress = false))
        assertEquals(0, host.depth)
    }

    @Test
    fun customCardImportCommitError_formatsReadableNonNullMessage() {
        assertEquals(
            "安装失败：磁盘空间不足",
            formatCustomCardImportCommitError(IllegalStateException("磁盘空间不足"))
        )
        assertEquals(
            "安装失败：IOException",
            formatCustomCardImportCommitError(IOException())
        )
        assertEquals(
            "安装失败：IllegalArgumentException",
            formatCustomCardImportCommitError(IllegalArgumentException("   "))
        )
    }

    @Test
    fun aiModelPoolSerialWriter_mergesRapidSequentialUpdatesAndSurvivesCancelledLocalScope() {
        AiModelPoolStore.resetForTest()
        val prefs = MemoryPreferences()
        val profile = AiProviderProfile(
            id = "p-serial",
            name = "TestProvider",
            baseUrl = "https://api.example.com/v1",
            models = listOf("m1"),
            selectedModel = "m1",
            supportsVision = false,
            supportsTools = true
        )
        assertTrue(AiModelPoolStore.upsertProfileInPrefs(prefs, profile, newApiKey = null))

        val writer = AiModelPoolSerialWriter()
        val f1 = writer.submit {
            AiModelPoolStore.updateConfigInPrefs(prefs) { cfg ->
                applyGenerationParamsTransform(cfg) { it.copy(reasoningEffort = AiReasoningEffort.HIGH) }
            }
        }
        val f2 = writer.submit {
            AiModelPoolStore.updateConfigInPrefs(prefs) { cfg ->
                applyGenerationParamsTransform(cfg) { it.copy(maxOutputTokens = 8192) }
            }
        }
        val f3 = writer.submit {
            AiModelPoolStore.updateConfigInPrefs(prefs) { cfg ->
                applyGenerationParamsTransform(cfg) { it.copy(contextTier = AiHistoryContextTier.EXTENDED) }
            }
        }
        val f4 = writer.submit {
            AiModelPoolStore.updateConfigInPrefs(prefs) { cfg ->
                applyModelOverrideTransform(cfg, "p-serial", "m1") { it.copy(supportsVision = true) }
            }
        }
        val f5 = writer.submit {
            AiModelPoolStore.updateConfigInPrefs(prefs) { cfg ->
                applyModelOverrideTransform(cfg, "p-serial", "m1") { it.copy(supportsTools = false) }
            }
        }
        listOf(f1, f2, f3, f4, f5).forEach { it.get(5, TimeUnit.SECONDS) }

        // Simulate overlay onDispose after local rememberCoroutineScope() is already cancelled.
        val cancelledUiScope = CoroutineScope(Job() + Dispatchers.Unconfined)
        cancelledUiScope.cancel()
        val disposeFlush = writer.submit {
            AiModelPoolStore.updateConfigInPrefs(prefs) { cfg ->
                applyGenerationParamsTransform(cfg) { it.copy(temperature = 1.25) }
            }
        }
        val finalCfg = disposeFlush.get(5, TimeUnit.SECONDS)

        assertEquals(AiReasoningEffort.HIGH, finalCfg.generationParams.reasoningEffort)
        assertEquals(8192, finalCfg.generationParams.maxOutputTokens)
        assertEquals(AiHistoryContextTier.EXTENDED, finalCfg.generationParams.contextTier)
        assertEquals(1.25, finalCfg.generationParams.temperature ?: -1.0, 0.0001)
        val mergedOverride = findModelOverride(finalCfg.profiles.first { it.id == "p-serial" }, "m1")
        assertNotNull(mergedOverride)
        assertEquals(true, mergedOverride?.supportsVision)
        assertEquals(false, mergedOverride?.supportsTools)

        // Reloading from prefs confirms all merged fields were persisted to disk.
        AiModelPoolStore.resetForTest()
        val reloaded = AiModelPoolStore.loadFromPrefs(prefs)
        assertEquals(AiReasoningEffort.HIGH, reloaded.generationParams.reasoningEffort)
        assertEquals(8192, reloaded.generationParams.maxOutputTokens)
        assertEquals(1.25, reloaded.generationParams.temperature ?: -1.0, 0.0001)
        val reloadedOv = findModelOverride(reloaded.profiles.first { it.id == "p-serial" }, "m1")
        assertEquals(true, reloadedOv?.supportsVision)
        assertEquals(false, reloadedOv?.supportsTools)
    }

    @Test
    fun selfAgentOverlayGuard_blocksBusyAndPromptsDirtyAcrossAllExitActionsAndClearsStaleReader() {
        val exitActions = listOf(
            PendingAgentOverlayAction.SwitchOverlay(AgentActiveOverlay.NONE),
            PendingAgentOverlayAction.SwitchOverlay(AgentActiveOverlay.PARAMS),
            PendingAgentOverlayAction.SwitchOverlay(AgentActiveOverlay.SESSIONS),
            PendingAgentOverlayAction.ToggleMoreMenu,
            PendingAgentOverlayAction.StartNewChat,
            PendingAgentOverlayAction.SelectMode(showDiagnostics = true)
        )

        // Busy MODEL_POOL blocks every leaving action.
        exitActions.forEach { action ->
            assertEquals(
                AgentOverlayGuardDecision.BlockedBusy,
                resolveAgentOverlayTransition(
                    currentOverlay = AgentActiveOverlay.MODEL_POOL,
                    overlayBusy = true,
                    overlayDirty = false,
                    action = action
                )
            )
        }

        // Dirty MODEL_POOL intercepts every leaving action and preserves the pending target action.
        exitActions.forEach { action ->
            assertEquals(
                AgentOverlayGuardDecision.RequireDiscardConfirm(action),
                resolveAgentOverlayTransition(
                    currentOverlay = AgentActiveOverlay.MODEL_POOL,
                    overlayBusy = false,
                    overlayDirty = true,
                    action = action
                )
            )
        }

        // Re-selecting MODEL_POOL itself or navigating outside MODEL_POOL proceeds immediately.
        assertEquals(
            AgentOverlayGuardDecision.Proceed(PendingAgentOverlayAction.SwitchOverlay(AgentActiveOverlay.MODEL_POOL)),
            resolveAgentOverlayTransition(
                currentOverlay = AgentActiveOverlay.MODEL_POOL,
                overlayBusy = true,
                overlayDirty = true,
                action = PendingAgentOverlayAction.SwitchOverlay(AgentActiveOverlay.MODEL_POOL)
            )
        )
        assertEquals(
            AgentOverlayGuardDecision.Proceed(PendingAgentOverlayAction.SwitchOverlay(AgentActiveOverlay.SESSIONS)),
            resolveAgentOverlayTransition(
                currentOverlay = AgentActiveOverlay.PARAMS,
                overlayBusy = false,
                overlayDirty = true,
                action = PendingAgentOverlayAction.SwitchOverlay(AgentActiveOverlay.SESSIONS)
            )
        )

        // Reader target resolves only when message exists in active session; switching/deleting session hides it so Back is not swallowed.
        val msg1 = AgentChatUiMessage(id = 101L, role = AgentMessageRole.ASSISTANT, text = "Session 1 answer")
        val msg2 = AgentChatUiMessage(id = 202L, role = AgentMessageRole.ASSISTANT, text = "Session 2 answer")
        val readerTarget = AgentReaderTarget(messageId = 101L, initialTab = AgentReaderTab.ANSWER)
        assertEquals(msg1, resolveVisibleAgentReaderMessage(readerTarget, listOf(msg1)))
        assertNull(resolveVisibleAgentReaderMessage(readerTarget, listOf(msg2)))
        assertNull(resolveVisibleAgentReaderMessage(readerTarget, emptyList()))
    }

    @Test
    fun componentEditExternalExit_flushesTextDirtyBeforeWidgetReconfigureAndResolvesLiveWidgetId() {
        var syncCalls = 0
        // 1. Inside 220ms debounce window: textDirty=true flushes via syncLive; success proceeds.
        val proceedDecision = decideComponentEditExternalExit(
            textDirty = true,
            pendingDraft = false,
            syncLive = { syncCalls++; true }
        )
        assertEquals(ComponentEditExternalExitDecision.PROCEED, proceedDecision)
        assertEquals(1, syncCalls)

        // 2. If syncLive fails (e.g. locked or storage rejected), require confirmation instead of dropping draft.
        val confirmDecision = decideComponentEditExternalExit(
            textDirty = true,
            pendingDraft = false,
            syncLive = { syncCalls++; false }
        )
        assertEquals(ComponentEditExternalExitDecision.REQUIRE_CONFIRM, confirmDecision)
        assertEquals(2, syncCalls)

        // 3. Existing pendingDraft without new textDirty directly requests confirmation.
        val pendingDecision = decideComponentEditExternalExit(
            textDirty = false,
            pendingDraft = true,
            syncLive = { syncCalls++; true }
        )
        assertEquals(ComponentEditExternalExitDecision.REQUIRE_CONFIRM, pendingDecision)
        assertEquals(2, syncCalls)

        // 4. Live widgetId resolution uses latest repository page state over stale initial snapshot.
        val page = PageConfig(
            id = "p-widget",
            name = "主页",
            components = listOf(ComponentItem(id = "w-1", type = ComponentType.APP_WIDGET, widgetId = 88))
        )
        assertEquals(88, resolveLiveWidgetIdForReconfigure(listOf(page), "p-widget", "w-1"))
        assertNull(resolveLiveWidgetIdForReconfigure(listOf(page), "p-widget", "missing"))
    }

    @Test
    fun addPagePresetAndAppendImportedPages_rejectDeletedSubPanelAndDeletePageClearsTriggerSpotInitialPage() {
        val repo = MinusOneRepository(MemoryPreferences())
        val sp = requireNotNull(repo.createSubPanel("临时子面板"))
        val spId = sp.id
        assertTrue(repo.deleteSubPanel(spId))
        val pagesBefore = repo.state.value.pages.size

        // addPagePreset must refuse creating an orphan page for a deleted subPanelId.
        assertEquals(-1, repo.addPagePreset(PagePresetOption.CONTROL_CENTER, "孤儿预设", subPanelId = spId))
        assertEquals(pagesBefore, repo.state.value.pages.size)
        assertTrue(repo.state.value.pages.none { it.subPanelId == spId })

        // appendImportedPages must likewise reject pages bound to non-existent subPanelId.
        assertFalse(repo.appendImportedPages(listOf(PageConfig(id = "imp-orphan", name = "孤儿导入页", subPanelId = spId))))
        assertEquals(pagesBefore, repo.state.value.pages.size)

        // Deleting a page must also clear triggerSpots[].initialPageId pointing to that page.
        val extraIdx = repo.addPage(PageLayoutType.GRID, "触发目标页")
        assertTrue(extraIdx >= 0)
        val extraPageId = repo.state.value.pages[extraIdx].id
        val spot = TriggerSpotConfig(id = "spot-initial-page", name = "左侧条", initialPageId = extraPageId)
        assertTrue(repo.addTriggerSpot(spot))
        assertEquals(extraPageId, repo.state.value.triggerSpots.first { it.id == spot.id }.initialPageId)

        assertTrue(repo.deletePageById(extraPageId))
        assertEquals("", repo.state.value.triggerSpots.first { it.id == spot.id }.initialPageId)
    }

    @Test
    fun dragTrashWriteRejectedAndTriggerSpotCloneMainSuccess_behaveDeterministically() {
        val prefs = ToggleableCommitPrefs()
        val repo = MinusOneRepository(prefs)
        val pageId = repo.state.value.pages.first().id
        val card = ComponentItem(id = "trash-write-fail", type = ComponentType.NOTE_CARD, title = "写盘失败卡")
        repo.addComponentToPage(0, card)

        // Outside edit mode (direct persistence), commit failure must report WRITE_REJECTED and preserve the card.
        prefs.failCommit = true
        assertEquals(
            DragTrashRemoveResult.WRITE_REJECTED,
            repo.tryRemoveDraggedComponent(pageId, card.id, allowWhenNotEditing = true)
        )
        assertTrue(repo.state.value.pages.first().components.any { it.id == card.id })
        assertEquals("移除「写盘失败卡」失败，请重试", formatDragTrashRemoveToast("写盘失败卡", DragTrashRemoveResult.WRITE_REJECTED))
        prefs.failCommit = false

        // CLONE_MAIN atomic trigger-spot save clones main pages & theme into a new bound independent panel.
        val spot = TriggerSpotConfig(id = "spot-clone-main", name = "克隆测试")
        assertTrue(repo.addTriggerSpot(spot))
        val mainPageCount = repo.state.value.pages.count { it.subPanelId.isEmpty() }
        val draft = spot.copy(bindingMode = TriggerSpotBindingMode.INDEPENDENT_PANEL)
        assertTrue(repo.saveTriggerSpotDraftAtomic(spot.id, draft, PendingIndependentPanelAction.CLONE_MAIN))
        val savedSpot = repo.state.value.triggerSpots.first { it.id == spot.id }
        assertTrue(savedSpot.boundSubPanelId.isNotBlank())
        assertEquals(
            mainPageCount,
            repo.state.value.pages.count { it.subPanelId == savedSpot.boundSubPanelId }
        )
    }
}
