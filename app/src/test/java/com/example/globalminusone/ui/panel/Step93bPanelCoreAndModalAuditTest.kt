package com.example.globalminusone.ui.panel

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.customcard.CustomCardPanelImportBridge
import com.example.globalminusone.data.customcard.PanelCustomCardImportTarget
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.ActivePanelSession
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.storage.ConfigurationCodec
import com.example.globalminusone.testsupport.MemoryPreferences
import com.example.globalminusone.ui.panel.cards.SLIDER_POST_COMMIT_SETTLE_MS
import com.example.globalminusone.ui.panel.cards.SliderCommitSyncController
import com.example.globalminusone.ui.panel.cards.SliderScrubSession
import com.example.globalminusone.ui.panel.container.resolveFallbackPortalOrigin
import com.example.globalminusone.ui.panel.container.resolveInitialPortalOriginReady
import com.example.globalminusone.ui.panel.container.resolvePortalOriginAfterTimeout
import com.example.globalminusone.ui.panel.editor.AddActionPickerOutcome
import com.example.globalminusone.ui.panel.editor.AddModalScanController
import com.example.globalminusone.ui.panel.editor.AddModalScanState
import com.example.globalminusone.ui.panel.editor.CardDragTrashState
import com.example.globalminusone.ui.panel.editor.ComponentEditDraft
import com.example.globalminusone.ui.panel.editor.SubPanelEntryLinkGate
import com.example.globalminusone.ui.panel.editor.SubPanelTemplateSelectionGate
import com.example.globalminusone.ui.panel.editor.consumePendingCustomCardImportOnExit
import com.example.globalminusone.ui.panel.editor.createSubPanelAndPlaceEntry
import com.example.globalminusone.ui.panel.editor.launchAddComponentActionPicker
import com.example.globalminusone.ui.panel.editor.linkCreatedSubPanelWithRollback
import com.example.globalminusone.ui.panel.editor.normalizeWebsiteBookmarkUrl
import com.example.globalminusone.ui.panel.editor.resolveAddComponentTargetPageId
import com.example.globalminusone.ui.panel.editor.runSafeAddModalScan
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.PanelGestureOwnership
import com.example.globalminusone.ui.panel.keyboard.KeyboardCandidateOverlayHost
import com.example.globalminusone.ui.panel.layout.PageViewportStore
import com.example.globalminusone.ui.panel.shell.CommandSheetReturnState
import com.example.globalminusone.ui.shared.ConfirmActionSingleFireGuard
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.confirmGuardIdentityOf
import com.example.globalminusone.ui.shared.nudgeSliderValue
import com.example.globalminusone.ui.shared.stepSliderValue
import com.example.globalminusone.ui.shared.valueForSliderFraction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class Step93bPanelCoreAndModalAuditTest {

    private fun newSession(): PanelSessionUiState = PanelSessionUiState(
        overlayPortal = PanelOverlayPortalState(),
        modalHost = PanelModalHostState(),
        keyboardCandidateHost = KeyboardCandidateOverlayHost(),
        folderReturnState = FolderReturnState(),
        commandSheetReturn = CommandSheetReturnState(),
        cardDragTrashState = CardDragTrashState(),
        pageViewports = PageViewportStore()
    )

    @Test
    fun commandSheetEditToggle_rejectsLockedOrFailedEnterWithoutClosingMenu() {
        val repo = MinusOneRepository(MemoryPreferences())
        val session = newSession()
        session.showNineKeyMenu = true

        assertEquals(
            CommandSheetEditToggleOutcome.BLOCKED_BY_GUARD,
            executeCommandSheetEditToggle(repo, session, isEditMode = false, allowLayoutEdit = { false })
        )
        assertTrue(session.showNineKeyMenu)
        assertFalse(repo.state.value.editMode)

        // Even if guard race passes while layout is locked in repo, failed setEditMode must keep menu open.
        assertTrue(repo.setLayoutLocked(true))
        assertEquals(
            CommandSheetEditToggleOutcome.ENTER_FAILED,
            executeCommandSheetEditToggle(repo, session, isEditMode = false, allowLayoutEdit = { true })
        )
        assertTrue(session.showNineKeyMenu)
        assertFalse(repo.state.value.editMode)

        // Unlocked layout succeeds and closes command sheet.
        assertTrue(repo.setLayoutLocked(false))
        assertEquals(
            CommandSheetEditToggleOutcome.ENTERED_EDIT,
            executeCommandSheetEditToggle(repo, session, isEditMode = false, allowLayoutEdit = { true })
        )
        assertFalse(session.showNineKeyMenu)
        assertTrue(repo.state.value.editMode)

        // Toggling while already in edit mode requests exit and closes menu.
        session.showNineKeyMenu = true
        assertEquals(
            CommandSheetEditToggleOutcome.EXIT_REQUESTED,
            executeCommandSheetEditToggle(repo, session, isEditMode = true, allowLayoutEdit = { true })
        )
        assertFalse(session.showNineKeyMenu)
        assertFalse(repo.state.value.editMode)
    }

    @Test
    fun draggedPanelGeometryCommit_rollsBackPreviewOnLockOrPersistFailure() {
        val session = newSession()
        val draftTheme = ThemeConfig(panelWidthPercent = 88)
        session.previewPanelTheme = draftTheme

        var commitCalls = 0
        assertFalse(
            commitDraggedPanelGeometry(
                session = session,
                edited = draftTheme,
                isLandscape = false,
                allowLayoutEdit = { false },
                onCommitPanelGeometry = { _, _ -> commitCalls++; true }
            )
        )
        assertEquals(0, commitCalls)
        assertNull("Locked layout must roll back dragged preview", session.previewPanelTheme)

        session.previewPanelTheme = draftTheme
        assertFalse(
            commitDraggedPanelGeometry(
                session = session,
                edited = draftTheme,
                isLandscape = true,
                allowLayoutEdit = { true },
                onCommitPanelGeometry = { _, _ -> commitCalls++; false }
            )
        )
        assertEquals(1, commitCalls)
        assertNull("Failed persistence must roll back dragged preview", session.previewPanelTheme)

        session.previewPanelTheme = draftTheme
        assertTrue(
            commitDraggedPanelGeometry(
                session = session,
                edited = draftTheme,
                isLandscape = false,
                allowLayoutEdit = { true },
                onCommitPanelGeometry = { _, _ ->
                    session.previewPanelTheme = null
                    true
                }
            )
        )
        assertNull(session.previewPanelTheme)
    }

    @Test
    fun containerAnchoredPopup_unattachedPortalWithoutFallbackStaysHiddenAndAttachedAppliesImeOffset() {
        assertFalse(resolveInitialPortalOriginReady(usePortalWindow = true))
        assertTrue(resolveInitialPortalOriginReady(usePortalWindow = false))

        assertNull(
            "Unattached portal without explicit fallback must not release alpha at (0,0)",
            resolveFallbackPortalOrigin(
                isAttached = false,
                viewOrigin = IntOffset(15, 25),
                fallbackOrigin = null
            )
        )
        assertEquals(
            IntOffset(48, 72),
            resolveFallbackPortalOrigin(
                isAttached = false,
                viewOrigin = IntOffset.Zero,
                fallbackOrigin = IntOffset(48, 72)
            )
        )
        assertEquals(
            IntOffset(32, 48),
            resolveFallbackPortalOrigin(
                isAttached = true,
                viewOrigin = IntOffset(20, 40),
                fallbackOrigin = null,
                imeLeftInsetPx = 12,
                imeTopInsetPx = 8
            )
        )
    }

    @Test
    fun confirmGuard_stableAcrossLambdaRecompositionAndDistinctAcrossTextOrInstanceKey() {
        var tick = 0
        val actionA: () -> Unit = { tick += 1 }
        val actionB: () -> Unit = { tick += 2 }

        val specA = GmoConfirmSpec(
            title = "放弃未保存的修改？",
            message = "当前表单仍有尚未保存的改动，关闭后将丢失这些输入。",
            confirmLabel = "放弃更改",
            cancelLabel = "继续编辑",
            destructive = true,
            onConfirm = actionA
        )
        // Parent recomposition allocating fresh lambda instances must keep the exact same guard identity.
        val specSameTextFreshLambda = specA.copy(onConfirm = actionB)
        assertEquals(
            confirmGuardIdentityOf(specA),
            confirmGuardIdentityOf(specSameTextFreshLambda)
        )

        // Changing business text/labels/destructive flag or explicit instanceKey creates a distinct guard.
        assertNotEquals(confirmGuardIdentityOf(specA), confirmGuardIdentityOf(specA.copy(title = "确认删除？")))
        assertNotEquals(confirmGuardIdentityOf(specA), confirmGuardIdentityOf(specA.copy(message = "删除后不可恢复")))
        assertNotEquals(confirmGuardIdentityOf(specA), confirmGuardIdentityOf(specA.copy(confirmLabel = "删除")))
        assertNotEquals(confirmGuardIdentityOf(specA), confirmGuardIdentityOf(specA.copy(cancelLabel = "返回")))
        assertNotEquals(confirmGuardIdentityOf(specA), confirmGuardIdentityOf(specA.copy(destructive = false)))
        assertNotEquals(confirmGuardIdentityOf(specA), confirmGuardIdentityOf(specA.copy(instanceKey = "dialog-2")))

        // Single-fire guard stays permanently latched once fired (no timed re-arming during slow dismiss).
        val guard = ConfirmActionSingleFireGuard()
        var fireCount = 0
        assertFalse(guard.tryFire(busy = true, onDismiss = {}, onConfirm = { fireCount++ }))
        assertFalse(guard.hasFired)
        assertTrue(guard.tryFire(busy = false, onDismiss = {}, onConfirm = { fireCount++ }))
        assertTrue(guard.hasFired)
        assertFalse(guard.tryFire(busy = false, onDismiss = {}, onConfirm = { fireCount++ }))
        assertEquals(1, fireCount)
    }

    @Test
    fun addModalScan_catchesRuntimeExceptionsAndPreservesCancellation() = runBlocking {
        val failed = runSafeAddModalScan<List<String>>(
            logCode = "TEST_SCAN_FAIL",
            failureMessage = "扫描失败"
        ) {
            throw SecurityException("PackageManager denied")
        }
        assertTrue(failed is AddModalScanState.Failed)
        assertEquals("扫描失败", (failed as AddModalScanState.Failed).message)

        val ready = runSafeAddModalScan(
            logCode = "TEST_SCAN_OK",
            failureMessage = "扫描失败"
        ) {
            listOf("a", "b")
        }
        assertTrue(ready is AddModalScanState.Ready)
        assertEquals(listOf("a", "b"), (ready as AddModalScanState.Ready).data)

        var cancellationRethrown = false
        try {
            runSafeAddModalScan<Int>(
                logCode = "TEST_SCAN_CANCEL",
                failureMessage = "扫描失败"
            ) {
                throw CancellationException("cancelled")
            }
            fail("CancellationException must not be swallowed")
        } catch (_: CancellationException) {
            cancellationRethrown = true
        }
        assertTrue(cancellationRethrown)
    }

    @Test
    fun addComponentTargetPage_actionPickerOrder_importConsume_andBookmarkUrlValidation() {
        val repo = MinusOneRepository(MemoryPreferences())
        val initial = GlobalMinusOneState(
            pages = listOf(
                PageConfig(id = "p-0", name = "页1"),
                PageConfig(id = "p-1", name = "页2")
            ),
            currentPageIndex = 0
        )
        assertTrue(repo.importConfigCodeResult(ConfigurationCodec.encode(initial)).isSuccess)
        val pages = repo.state.value.pages

        // Tracking currentPageIndex when lockedTargetPageId is null must resolve to updated page.
        assertEquals("p-0", resolveAddComponentTargetPageId(pages, null, null, fallbackPageIndex = 0))
        assertEquals("p-1", resolveAddComponentTargetPageId(pages, null, null, fallbackPageIndex = 1))

        // Action picker launch failure must NOT run onLaunched (must keep modal & panel open).
        var closedCount = 0
        assertEquals(
            AddActionPickerOutcome.LAUNCH_FAILED,
            launchAddComponentActionPicker(
                repository = repo,
                targetPageId = "p-1",
                launchPicker = { false },
                onLaunched = { closedCount++ }
            )
        )
        assertEquals(0, closedCount)

        // Layout lock blocks picker launch before invoking launchPicker.
        assertTrue(repo.setLayoutLocked(true))
        var launchAttempted = false
        assertEquals(
            AddActionPickerOutcome.LAYOUT_LOCKED,
            launchAddComponentActionPicker(
                repository = repo,
                targetPageId = "p-1",
                launchPicker = { launchAttempted = true; true },
                onLaunched = { closedCount++ }
            )
        )
        assertFalse(launchAttempted)
        assertEquals(0, closedCount)

        // Unlocked + successful picker launch invokes onLaunched exactly once.
        assertTrue(repo.setLayoutLocked(false))
        assertEquals(
            AddActionPickerOutcome.LAUNCHED,
            launchAddComponentActionPicker(
                repository = repo,
                targetPageId = "p-1",
                launchPicker = { it == "p-1" },
                onLaunched = { closedCount++ }
            )
        )
        assertEquals(1, closedCount)

        // Dismissing AddComponentModal consumes its pending custom card import without clobbering newer publishes.
        CustomCardPanelImportBridge.clear()
        CustomCardPanelImportBridge.publish(target = PanelCustomCardImportTarget(pageId = "p-1"), fileName = "a.json")
        val firstPending = CustomCardPanelImportBridge.pending.value
        assertNotNull(firstPending)
        assertTrue(consumePendingCustomCardImportOnExit(firstPending))
        assertNull(CustomCardPanelImportBridge.pending.value)

        CustomCardPanelImportBridge.publish(target = PanelCustomCardImportTarget(pageId = "p-1"), fileName = "b.json")
        assertFalse(consumePendingCustomCardImportOnExit(firstPending))
        assertNotNull(CustomCardPanelImportBridge.pending.value)
        CustomCardPanelImportBridge.clear()

        // Website URL normalization: case-insensitive scheme check, rejects empty & non-http(s) schemes.
        assertNull(normalizeWebsiteBookmarkUrl(""))
        assertNull(normalizeWebsiteBookmarkUrl("   "))
        assertNull(normalizeWebsiteBookmarkUrl("https://"))
        assertNull(normalizeWebsiteBookmarkUrl("HTTPS://"))
        assertNull(normalizeWebsiteBookmarkUrl("HTTP://"))
        assertNull(normalizeWebsiteBookmarkUrl("javascript:alert(1)"))
        assertNull(normalizeWebsiteBookmarkUrl("JAVASCRIPT:alert(1)"))
        assertNull(normalizeWebsiteBookmarkUrl("file:///etc/passwd"))
        assertNull(normalizeWebsiteBookmarkUrl("intent://scan"))
        assertNull(normalizeWebsiteBookmarkUrl("ftp://example.com"))
        assertNull(normalizeWebsiteBookmarkUrl("hello world"))
        assertNull(normalizeWebsiteBookmarkUrl("https://user:pass@example.com"))
        assertEquals("https://Example.COM/path?q=1", normalizeWebsiteBookmarkUrl("HTTPS://Example.COM/path?q=1"))
        assertEquals("https://example.com", normalizeWebsiteBookmarkUrl("example.com"))
        assertEquals("http://localhost:8080/a", normalizeWebsiteBookmarkUrl("localhost:8080/a"))
        assertEquals("http://192.168.1.1:8080", normalizeWebsiteBookmarkUrl("192.168.1.1:8080"))
    }

    @Test
    fun subPanelNav_rootModeToNormalClearsStackAndNormalSubPanelPersistsPageMemory() {
        val repo = MinusOneRepository(MemoryPreferences())
        val initial = GlobalMinusOneState(
            subPanels = listOf(SubPanelConfig(id = "sub-1", name = "工具子面板")),
            pages = listOf(
                PageConfig(id = "main-1", name = "主页1"),
                PageConfig(id = "main-2", name = "主页2"),
                PageConfig(id = "sub1-p1", name = "子页1", subPanelId = "sub-1"),
                PageConfig(id = "sub1-p2", name = "子页2", subPanelId = "sub-1")
            ),
            currentPageIndex = 1 // start on main-2
        )
        assertTrue(repo.importConfigCodeResult(ConfigurationCodec.encode(initial)).isSuccess)
        assertEquals(PanelOpenPageMode.LAST_VISITED, repo.state.value.advancedConfig.panelOpenPageMode)

        val nav = SubPanelNavigationController(repo, PanelOverlayPortalState(), clockMs = { 1_000L })
        assertEquals(0, nav.stack.depth)

        // Open bound sub-panel in rootMode and flip to sub1-p2.
        nav.applySession(ActivePanelSession(boundSubPanelId = "sub-1", rootMode = true))
        assertEquals("sub-1", nav.sessionRootSubPanelId)
        assertEquals("sub-1", nav.stack.currentId)
        repo.setCurrentPageIndex(3) // sub1-p2

        // Switch back to normal panel open: stack must clear, user returns to main-2, sub-1 lastPageId persisted.
        nav.applySession(ActivePanelSession())
        assertNull(nav.sessionRootSubPanelId)
        assertEquals(0, nav.stack.depth)
        assertNull(nav.stack.currentId)
        assertEquals("main-2", repo.state.value.pages[repo.state.value.currentPageIndex].id)
        assertEquals("sub1-p2", repo.state.value.subPanels.first { it.id == "sub-1" }.lastPageId)

        // Re-opening sub-1 normally must restore persisted sub1-p2.
        nav.open("", "sub-1")
        assertEquals("sub-1", nav.stack.currentId)
        assertEquals("sub1-p2", repo.state.value.pages[repo.state.value.currentPageIndex].id)

        // Flip to sub1-p1 in normal sub-panel and close panel -> must persist lastPageId = sub1-p1.
        repo.setCurrentPageIndex(2) // sub1-p1
        nav.onPanelClosed()
        assertEquals("sub1-p1", repo.state.value.subPanels.first { it.id == "sub-1" }.lastPageId)

        // Flip to sub1-p2 and pop back to main -> must persist sub1-p2 across fresh controller instance.
        repo.setCurrentPageIndex(3) // sub1-p2
        assertTrue(nav.pop("sub-1"))
        assertEquals("sub1-p2", repo.state.value.subPanels.first { it.id == "sub-1" }.lastPageId)

        val freshNav = SubPanelNavigationController(repo, PanelOverlayPortalState(), clockMs = { 2_000L })
        freshNav.open("", "sub-1")
        assertEquals("sub1-p2", repo.state.value.pages[repo.state.value.currentPageIndex].id)
    }

    @Test
    fun subPanelLibrary_exceptionRollbackDeletesOrphanAndSelectionGateBlocksDoubleTap() {
        val repo = MinusOneRepository(MemoryPreferences())
        assertTrue(repo.state.value.subPanels.isEmpty())

        // Exception inside onAddEntry must delete newly created sub-panel (zero orphans).
        var caughtPlacement = false
        try {
            createSubPanelAndPlaceEntry(
                repository = repo,
                create = { repo.createSubPanel("临时子面板") },
                successMessage = { it.name },
                onAddEntry = { _, _ -> throw IllegalStateException("simulated placement crash") }
            )
            fail("Expected simulated exception to propagate after rollback")
        } catch (_: IllegalStateException) {
            caughtPlacement = true
        }
        assertTrue(caughtPlacement)
        assertTrue("Orphan sub-panel must be rolled back on exception", repo.state.value.subPanels.isEmpty())

        // Exception inside syncLive must restore draft and delete newly created sub-panel.
        val created = repo.createSubPanel("待关联子面板")
        assertNotNull(created)
        val draft = ComponentEditDraft(
            ComponentItem(
                id = "entry-1",
                type = ComponentType.SUB_PANEL_ENTRY,
                title = "子面板",
                subPanelId = "old-sub"
            )
        )
        var caughtLink = false
        try {
            linkCreatedSubPanelWithRollback(
                repository = repo,
                draft = draft,
                created = created!!,
                syncLive = { throw IllegalStateException("simulated sync crash") }
            )
            fail("Expected simulated exception to propagate after rollback")
        } catch (_: IllegalStateException) {
            caughtLink = true
        }
        assertTrue(caughtLink)
        assertEquals("old-sub", draft.subPanelId)
        assertEquals("子面板", draft.titleText)
        assertTrue("Orphan sub-panel must be deleted when link throws", repo.state.value.subPanels.isEmpty())

        // SubPanelTemplateSelectionGate blocks rapid double-taps once succeeded, unlocks on failure/throw.
        val gate = SubPanelTemplateSelectionGate()
        var attempts = 0
        assertFalse(gate.runGuarded { attempts++; false })
        assertFalse(gate.isLocked)
        try {
            gate.runGuarded { attempts++; throw IllegalStateException("boom") }
        } catch (_: IllegalStateException) {
            // expected
        }
        assertFalse(gate.isLocked)
        assertTrue(gate.runGuarded { attempts++; true })
        assertTrue(gate.isLocked)
        assertFalse(gate.runGuarded { attempts++; true })
        assertEquals(3, attempts)
    }

    @Test
    fun minusOnePanel_imeOverlap_closeProgressFade_andPagerLockDuringBlockingOverlays() {
        // Close transition must scale brightness/triggerZone alpha by close progress p.
        assertEquals(0.25f, resolvePanelContainerAlpha(1f, isAdjustingBrightness = true, triggerZoneExpanded = false), 0.0001f)
        assertEquals(0.125f, resolvePanelContainerAlpha(0.5f, isAdjustingBrightness = true, triggerZoneExpanded = false), 0.0001f)
        assertEquals(0f, resolvePanelContainerAlpha(0f, isAdjustingBrightness = true, triggerZoneExpanded = false), 0.0001f)
        assertEquals(0.42f, resolvePanelContainerAlpha(1f, isAdjustingBrightness = false, triggerZoneExpanded = true), 0.0001f)
        assertEquals(0.21f, resolvePanelContainerAlpha(0.5f, isAdjustingBrightness = false, triggerZoneExpanded = true), 0.0001f)
        assertEquals(0f, resolvePanelContainerAlpha(0f, isAdjustingBrightness = false, triggerZoneExpanded = true), 0.0001f)
        assertEquals(0.7f, resolvePanelContainerAlpha(0.7f, isAdjustingBrightness = false, triggerZoneExpanded = false), 0.0001f)

        // IME overlap padding helper.
        assertEquals(700f, resolvePanelExtraImeBottomPx(imeBottomPx = 800, navBarBottomPx = 100, panelBottomGapPx = 0f), 0.001f)
        assertEquals(0f, resolvePanelExtraImeBottomPx(imeBottomPx = 800, navBarBottomPx = 100, panelBottomGapPx = 1200f), 0.001f)
        assertEquals(300f, resolvePanelExtraImeBottomPx(imeBottomPx = 800, navBarBottomPx = 100, panelBottomGapPx = 400f), 0.001f)

        // Pager scroll lock under floating windows, sub-panel editor, and blocking overlays.
        val session = newSession()
        assertTrue(resolvePanelPagerUserScrollEnabled(2, floatingWindowOpen = false, editingSubPanelId = null, session = session))
        assertFalse(resolvePanelPagerUserScrollEnabled(1, floatingWindowOpen = false, editingSubPanelId = null, session = session))
        assertFalse(resolvePanelPagerUserScrollEnabled(2, floatingWindowOpen = true, editingSubPanelId = null, session = session))
        assertFalse(resolvePanelPagerUserScrollEnabled(2, floatingWindowOpen = false, editingSubPanelId = "sub-1", session = session))

        session.showQuickToolsPopup = true
        assertFalse(resolvePanelPagerUserScrollEnabled(2, floatingWindowOpen = false, editingSubPanelId = null, session = session))
        session.showQuickToolsPopup = false

        session.showAddComponent = true
        assertFalse(resolvePanelPagerUserScrollEnabled(2, floatingWindowOpen = false, editingSubPanelId = null, session = session))
        session.showAddComponent = false

        session.showNineKeyMenu = true
        assertFalse(resolvePanelPagerUserScrollEnabled(2, floatingWindowOpen = false, editingSubPanelId = null, session = session))
        session.showNineKeyMenu = false
        assertTrue(resolvePanelPagerUserScrollEnabled(2, floatingWindowOpen = false, editingSubPanelId = null, session = session))
    }

    @Test
    fun gmoSlider_nonDivisibleStepReachesMaxAndNudgesSymmetrically() {
        // Range 0..10 with step 3 -> discrete stops 0, 3, 6, 9, 10 (no dead-zone at 10).
        assertEquals(9f, stepSliderValue(9.4f, 0f..10f, 3f), 0.0001f)
        assertEquals(10f, stepSliderValue(9.5f, 0f..10f, 3f), 0.0001f)
        assertEquals(10f, stepSliderValue(10f, 0f..10f, 3f), 0.0001f)
        assertEquals(10f, stepSliderValue(15f, 0f..10f, 3f), 0.0001f)
        assertEquals(10f, valueForSliderFraction(1f, 0f..10f, step = 3f), 0.0001f)

        // Range 0..10 with step 7 -> stops 0, 7, 10.
        assertEquals(7f, stepSliderValue(8.4f, 0f..10f, 7f), 0.0001f)
        assertEquals(10f, stepSliderValue(8.5f, 0f..10f, 7f), 0.0001f)
        assertEquals(10f, stepSliderValue(10f, 0f..10f, 7f), 0.0001f)

        // Range 20..95 with step 10 -> stops 20, ..., 90, 95.
        assertEquals(90f, stepSliderValue(92f, 20f..95f, 10f), 0.0001f)
        assertEquals(95f, stepSliderValue(93f, 20f..95f, 10f), 0.0001f)
        assertEquals(95f, stepSliderValue(95f, 20f..95f, 10f), 0.0001f)

        // Nudge reaches max and steps back cleanly to last grid stop.
        assertEquals(10f, nudgeSliderValue(9f, +3f, 0f..10f, step = 3f), 0.0001f)
        assertEquals(9f, nudgeSliderValue(10f, -3f, 0f..10f, step = 3f), 0.0001f)
        assertEquals(6f, nudgeSliderValue(9f, -3f, 0f..10f, step = 3f), 0.0001f)
    }

    @Test
    fun systemSlider_volumePostCommitSettleAndBrightnessCancelCleanupGuarantee() {
        // 1. Volume post-commit 800ms settlement guard blocks stale echo while accepting real external change.
        assertEquals(800L, SLIDER_POST_COMMIT_SETTLE_MS)
        val sync = SliderCommitSyncController()
        sync.beginDrag()
        val gen = sync.finishDrag()!!
        assertTrue(sync.completeCommit(expectedGeneration = gen, confirmedPercent = 70, staleExternalPercent = 20))
        assertEquals(gen, sync.settleGuardGeneration)
        assertFalse(sync.shouldAcceptExternalUpdate(20))
        assertTrue(sync.shouldAcceptExternalUpdate(55))
        assertNull(sync.settleGuardGeneration)

        // 2. Brightness/Volume SliderScrubSession.cleanup() guarantees synchronous onCancelled even without collector.
        val ownership = PanelGestureOwnership()
        val owner = Any()
        val interactionSource = MutableInteractionSource()
        var dragActive = false
        var cancelCalls = 0
        var lastChange = -1f
        val session = SliderScrubSession(
            axis = PanelGestureAxis.Horizontal,
            ownership = ownership,
            sliderOwner = owner,
            interactionSource = interactionSource,
            percentAt = { 65f },
            onChange = { lastChange = it },
            onFinished = {},
            onCancelled = { cancelCalls++ },
            onDragActiveChange = { dragActive = it }
        )

        session.onScrubStarted(Offset(10f, 10f))
        assertTrue(ownership.active)
        assertTrue(dragActive)
        assertEquals(65f, lastChange, 0.001f)

        // Aborted gesture enters cleanup() directly without onReleased -> must invoke onCancelled and release state.
        session.cleanup()
        assertFalse(ownership.active)
        assertFalse(dragActive)
        assertEquals(1, cancelCalls)

        // Second cleanup is idempotent and does not double-fire onCancelled.
        session.cleanup()
        assertEquals(1, cancelCalls)
    }

    @Test
    fun minusOnePanel_flushAndFloatingImePadding_hasNoDoubleNavBarOrOnePxJump() {
        val imePx = 800
        val navBarPx = 100

        // Flush panel (gap = 0f): navigationBarsPadding (100) + extra (700) == 800 (no double navBar).
        assertEquals(700, computePanelExtraImeBottomPx(imePx, navBarPx, panelBottomGapPx = 0f))
        assertEquals(800, navBarPx + computePanelExtraImeBottomPx(imePx, navBarPx, panelBottomGapPx = 0f))

        // Continuous across the former 1f branch threshold (no navBarPx discontinuity).
        assertEquals(700, computePanelExtraImeBottomPx(imePx, navBarPx, panelBottomGapPx = 0.4f))
        assertEquals(699, computePanelExtraImeBottomPx(imePx, navBarPx, panelBottomGapPx = 1.0f))
        assertEquals(699, computePanelExtraImeBottomPx(imePx, navBarPx, panelBottomGapPx = 1.4f))
        assertEquals(698, computePanelExtraImeBottomPx(imePx, navBarPx, panelBottomGapPx = 2.0f))
        assertEquals(300, computePanelExtraImeBottomPx(imePx, navBarPx, panelBottomGapPx = 400f))
        assertEquals(0, computePanelExtraImeBottomPx(imePx, navBarPx, panelBottomGapPx = 1200f))

        // Early IME opening frames where ime < navBar produce 0 extra padding (navBar already clears it).
        assertEquals(0, computePanelExtraImeBottomPx(imeBottomPx = 40, navBarBottomPx = 100, panelBottomGapPx = 0f))
        assertEquals(0, computePanelExtraImeBottomPx(imeBottomPx = 0, navBarBottomPx = 100, panelBottomGapPx = 0f))

        // Bounded height clamp prevents over-subtracting constraints.
        assertEquals(240, computePanelExtraImeBottomPx(imePx, navBarPx, panelBottomGapPx = 0f, maxAvailableHeightPx = 240))
        assertEquals(700, computePanelExtraImeBottomPx(imePx, navBarPx, panelBottomGapPx = Float.NaN))
    }

    @Test
    fun addModalScanController_cancellationResetsLoadingToIdleAndIgnoresStaleCancelledRun() = runBlocking {
        val controller = AddModalScanController<List<String>>()
        assertTrue(controller.state is AddModalScanState.Idle)

        // 1. Mid-scan cancellation resets Loading -> Idle so re-entering sub-page can rescan cleanly.
        val enteredScan = CompletableDeferred<Unit>()
        val releaseScan = CompletableDeferred<Unit>()
        var cancelledCaught = false
        val job1 = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                controller.runIfNeeded("TEST_SCAN", "扫描失败") {
                    enteredScan.complete(Unit)
                    releaseScan.await()
                    listOf("never")
                }
            } catch (_: CancellationException) {
                cancelledCaught = true
            }
        }
        enteredScan.await()
        assertTrue(controller.state is AddModalScanState.Loading)
        job1.cancel()
        job1.join()
        assertTrue("CancellationException must still propagate", cancelledCaught)
        assertTrue("Cancelled scan must reset Loading back to Idle", controller.state is AddModalScanState.Idle)

        // 2. Re-entering after cancellation succeeds and reaches Ready.
        controller.runIfNeeded("TEST_SCAN", "扫描失败") { listOf("app-a", "app-b") }
        val ready = controller.state as? AddModalScanState.Ready
        assertNotNull(ready)
        assertEquals(listOf("app-a", "app-b"), ready!!.data)

        // 3. Overlapping stale cancelled run must not clobber a newer active scan's state.
        val overlapping = AddModalScanController<String>()
        val oldEntered = CompletableDeferred<Unit>()
        val allowOldFinally = CompletableDeferred<Unit>()
        val staleJob = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                overlapping.runIfNeeded("TEST_SCAN", "失败") {
                    oldEntered.complete(Unit)
                    try {
                        CompletableDeferred<Unit>().await()
                    } finally {
                        withContext(NonCancellable) { allowOldFinally.await() }
                    }
                    "stale"
                }
            } catch (_: CancellationException) {
                // expected
            }
        }
        oldEntered.await()
        staleJob.cancel()
        yield()

        // Start newer scan while stale run is still unwinding in NonCancellable.
        val newEntered = CompletableDeferred<Unit>()
        val finishNew = CompletableDeferred<Unit>()
        val freshJob = launch(start = CoroutineStart.UNDISPATCHED) {
            overlapping.runIfNeeded("TEST_SCAN", "失败") {
                newEntered.complete(Unit)
                finishNew.await()
                "fresh-result"
            }
        }
        newEntered.await()
        assertTrue(overlapping.state is AddModalScanState.Loading)

        // Let stale run finish unwinding: must NOT reset newer run's Loading state to Idle.
        allowOldFinally.complete(Unit)
        staleJob.join()
        assertTrue("Stale cancelled run must not clobber active scan", overlapping.state is AddModalScanState.Loading)

        finishNew.complete(Unit)
        freshJob.join()
        assertEquals("fresh-result", (overlapping.state as AddModalScanState.Ready).data)
    }

    @Test
    fun containerAnchoredPopup_unattachedPortalAfterTimeoutRecoversOnAttachWithoutZeroFlash() = runBlocking {
        // Negative IME insets are clamped to 0 in resolveFallbackPortalOrigin.
        assertEquals(
            IntOffset(20, 40),
            resolveFallbackPortalOrigin(
                isAttached = true,
                viewOrigin = IntOffset(20, 40),
                fallbackOrigin = null,
                imeLeftInsetPx = -12,
                imeTopInsetPx = -8
            )
        )

        // 1. Unattached at timeout stays hidden (no (0,0) flash), survives spurious wake, then resolves on attach.
        var ready = false
        var attached = false
        var origin = IntOffset(30, 50)
        var resolvedOrigin: IntOffset? = null
        var attachWaitCount = 0
        val attachSignals = listOf(CompletableDeferred<Unit>(), CompletableDeferred<Unit>())

        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            resolvePortalOriginAfterTimeout(
                delayMs = 0L,
                isReady = { ready },
                isAttached = { attached },
                readViewOrigin = { origin },
                fallbackOrigin = null,
                readImeLeftInsetPx = { 10 },
                readImeTopInsetPx = { 12 },
                awaitAttach = {
                    val idx = attachWaitCount++
                    attachSignals[idx].await()
                },
                onResolved = { resolved ->
                    resolvedOrigin = resolved
                    ready = true
                }
            )
        }

        assertEquals(1, attachWaitCount)
        assertNull("Unattached portal must stay hidden instead of flashing (0,0)", resolvedOrigin)
        assertFalse(ready)

        // Spurious wake while still detached must not resolve and must re-suspend waiting for attach.
        attachSignals[0].complete(Unit)
        yield()
        assertEquals(2, attachWaitCount)
        assertNull(resolvedOrigin)
        assertFalse(ready)

        // Once view attaches, recovery resolves with window origin + IME insets.
        attached = true
        origin = IntOffset(30, 50)
        attachSignals[1].complete(Unit)
        job.join()
        assertTrue(ready)
        assertEquals(IntOffset(40, 62), resolvedOrigin)

        // 2. If onGloballyPositioned already marked ready before attach fires, fallback exits without overwriting.
        var alreadyReady = false
        var overwriteCount = 0
        val secondSignal = CompletableDeferred<Unit>()
        val secondJob = launch(start = CoroutineStart.UNDISPATCHED) {
            resolvePortalOriginAfterTimeout(
                delayMs = 0L,
                isReady = { alreadyReady },
                isAttached = { false },
                readViewOrigin = { IntOffset(1, 2) },
                fallbackOrigin = null,
                readImeLeftInsetPx = { 0 },
                readImeTopInsetPx = { 0 },
                awaitAttach = { secondSignal.await() },
                onResolved = { overwriteCount++ }
            )
        }
        alreadyReady = true
        secondSignal.complete(Unit)
        secondJob.join()
        assertEquals(0, overwriteCount)

        // 3. Cancellation while awaiting attach propagates CancellationException cleanly without resolving.
        var cancelResolved = 0
        var cancelCaught = false
        val thirdJob = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                resolvePortalOriginAfterTimeout(
                    delayMs = 0L,
                    isReady = { false },
                    isAttached = { false },
                    readViewOrigin = { IntOffset(1, 2) },
                    fallbackOrigin = null,
                    readImeLeftInsetPx = { 0 },
                    readImeTopInsetPx = { 0 },
                    awaitAttach = { CompletableDeferred<Unit>().await() },
                    onResolved = { cancelResolved++ }
                )
            } catch (_: CancellationException) {
                cancelCaught = true
            }
        }
        thirdJob.cancel()
        thirdJob.join()
        assertTrue(cancelCaught)
        assertEquals(0, cancelResolved)
    }

    @Test
    fun subPanelEntryLinkGate_preventsDuplicateBlankOrphansEnforcesMutualExclusionAndUnlocksOnFailure() {
        val repo = MinusOneRepository(MemoryPreferences())
        val draft = ComponentEditDraft(
            ComponentItem(
                id = "entry-link-1",
                type = ComponentType.SUB_PANEL_ENTRY,
                title = "子面板",
                subPanelId = ""
            )
        )
        val gate = SubPanelEntryLinkGate()

        // 1. Failed blank creation or exception rolls back orphan and unlocks the gate for retry.
        assertFalse(
            gate.runCreateBlank {
                val created = repo.createSubPanel("子面板")!!
                linkCreatedSubPanelWithRollback(repo, draft, created, syncLive = { false })
            }
        )
        assertTrue(repo.state.value.subPanels.isEmpty())
        assertTrue(gate.canCreateSubPanel)
        assertTrue(gate.canSelectExisting)

        var caughtException = false
        try {
            gate.runCreateBlank {
                val created = repo.createSubPanel("子面板")!!
                linkCreatedSubPanelWithRollback(repo, draft, created, syncLive = { throw IllegalStateException("sync fail") })
            }
        } catch (_: IllegalStateException) {
            caughtException = true
        }
        assertTrue(caughtException)
        assertTrue(repo.state.value.subPanels.isEmpty())
        assertTrue(gate.canCreateSubPanel)
        assertTrue(gate.canSelectExisting)

        // 2. Opening library picker mutually excludes blank creation and existing-chip switches until dismissed.
        assertTrue(gate.tryOpenLibraryPicker())
        assertTrue(gate.libraryPickerOpen)
        assertFalse(gate.canCreateSubPanel)
        assertFalse(gate.canSelectExisting)
        assertFalse(gate.runCreateBlank { true })
        assertFalse(gate.runSelectExisting { true })
        assertFalse(gate.tryOpenLibraryPicker())

        gate.dismissLibraryPicker()
        assertFalse(gate.libraryPickerOpen)
        assertTrue(gate.canCreateSubPanel)
        assertTrue(gate.canSelectExisting)

        // 3. Successful blank creation creates exactly 1 sub-panel, locks creation against double-taps & library picker.
        assertTrue(
            gate.runCreateBlank {
                val created = repo.createSubPanel("子面板")!!
                linkCreatedSubPanelWithRollback(repo, draft, created, syncLive = { true })
            }
        )
        assertEquals(1, repo.state.value.subPanels.size)
        val firstCreatedId = repo.state.value.subPanels.single().id
        assertEquals(firstCreatedId, draft.subPanelId)
        assertTrue(gate.creationLocked)
        assertFalse(gate.canCreateSubPanel)

        // Second rapid tap on "+新建空白" or "从仓库选择" is blocked -> zero duplicate orphans.
        assertFalse(
            gate.runCreateBlank {
                val created = repo.createSubPanel("子面板")!!
                linkCreatedSubPanelWithRollback(repo, draft, created, syncLive = { true })
            }
        )
        assertFalse(gate.tryOpenLibraryPicker())
        assertEquals(1, repo.state.value.subPanels.size)
        assertEquals(firstCreatedId, draft.subPanelId)

        // Existing chip switch remains allowed when idle and unlocks cleanly if sync throws.
        assertTrue(gate.canSelectExisting)
        assertTrue(gate.runSelectExisting { true })
        try {
            gate.runSelectExisting { throw IllegalStateException("chip sync fail") }
        } catch (_: IllegalStateException) {
            // expected
        }
        assertTrue(gate.canSelectExisting)

        // 4. Successful creation from library picker closes picker and locks further creation.
        val libraryGate = SubPanelEntryLinkGate()
        assertTrue(libraryGate.tryOpenLibraryPicker())
        assertFalse(libraryGate.runCreateFromLibrary { false })
        assertTrue("Failed template pick keeps picker open for retry", libraryGate.libraryPickerOpen)
        assertFalse(libraryGate.creationLocked)
        assertTrue(libraryGate.runCreateFromLibrary { true })
        assertFalse(libraryGate.libraryPickerOpen)
        assertTrue(libraryGate.creationLocked)
        assertFalse(libraryGate.canCreateSubPanel)
        assertFalse(libraryGate.runCreateBlank { true })
    }
}
