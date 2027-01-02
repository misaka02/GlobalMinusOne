package com.example.globalminusone.ui.panel

import android.content.SharedPreferences
import com.example.globalminusone.browser.BrowserBackAction
import com.example.globalminusone.browser.BROWSER_LOAD_TIMEOUT_MS
import com.example.globalminusone.browser.BROWSER_READER_EXTRACT_TIMEOUT_MS
import com.example.globalminusone.browser.resetBrowserTransientChromeForContextSwitch
import com.example.globalminusone.browser.resolveBrowserBackAction
import com.example.globalminusone.browser.shouldTriggerBrowserLoadTimeout
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AiWindowGeometryState
import com.example.globalminusone.data.ai.AiModelPoolConfig
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardRuntime
import com.example.globalminusone.data.customcard.StagedCustomCardPackage
import com.example.globalminusone.data.operations.SubPanelKind
import com.example.globalminusone.data.style.ThemeStyleResolver
import com.example.globalminusone.system.agent.AgentSendOutcome
import com.example.globalminusone.system.agent.AgentSendResult
import com.example.globalminusone.system.agent.POD_TARGET_BROWSER
import com.example.globalminusone.system.agent.POD_TARGET_FILE_BROWSER
import com.example.globalminusone.system.agent.POD_TARGET_MONITOR
import com.example.globalminusone.system.agent.POD_TARGET_STASH
import com.example.globalminusone.system.agent.SelfAgentMutationExecutors
import com.example.globalminusone.system.agent.SelfAgentOrchestrator
import com.example.globalminusone.system.agent.resetSelfAgentColdStartForTest
import com.example.globalminusone.system.ai.AiChatResponse
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.system.ai.CapturedScreenAttachment
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.testsupport.FakeTestContext
import com.example.globalminusone.testsupport.MemoryPreferences
import com.example.globalminusone.ui.panel.agent.AgentActiveOverlay
import com.example.globalminusone.ui.panel.agent.AgentHostCloseBridge
import com.example.globalminusone.ui.panel.agent.AgentPrefillDecision
import com.example.globalminusone.ui.panel.agent.PendingAgentOverlayAction
import com.example.globalminusone.ui.panel.agent.PodDispatchResult
import com.example.globalminusone.ui.panel.agent.PodDispatchStatus
import com.example.globalminusone.ui.panel.agent.SessionDraftState
import com.example.globalminusone.ui.panel.agent.dispatchAgentPanelPodDetailed
import com.example.globalminusone.ui.panel.agent.executeActiveAgentModelSwitch
import com.example.globalminusone.ui.panel.agent.executeAgentPromptSubmitWithDraftProtection
import com.example.globalminusone.ui.panel.agent.resolveAgentOverlayBusyMessage
import com.example.globalminusone.ui.panel.agent.resolveCommittedAiWindowGeometry
import com.example.globalminusone.ui.panel.agent.resolveIncomingAgentPrefill
import com.example.globalminusone.ui.panel.editor.CardDragTrashState
import com.example.globalminusone.ui.panel.keyboard.KeyboardCandidateOverlayHost
import com.example.globalminusone.ui.panel.layout.PageViewportStore
import com.example.globalminusone.ui.panel.shell.CommandSheetReturnState
import com.example.globalminusone.ui.panel.file.DirectoryWriteAccess
import com.example.globalminusone.ui.panel.file.FileTextEditorCompleteAction
import com.example.globalminusone.ui.panel.file.FileWorkspaceCloseBridge
import com.example.globalminusone.ui.panel.file.VideoPlayButtonAction
import com.example.globalminusone.ui.panel.file.canCloseFileManagementToBrowser
import com.example.globalminusone.ui.panel.file.canTriggerWorkspaceClipboardTransfer
import com.example.globalminusone.ui.panel.file.formatWorkspaceClipboardTargetLabel
import com.example.globalminusone.ui.panel.file.isFileWorkspaceBusy
import com.example.globalminusone.ui.panel.file.resolveDirectoryWriteAccessForInitialAction
import com.example.globalminusone.ui.panel.file.resolveFileDirectoryStatusLabel
import com.example.globalminusone.ui.panel.file.resolveFileTextEditorCompleteAction
import com.example.globalminusone.ui.panel.file.resolveVideoPlayButtonAction
import com.example.globalminusone.ui.panel.file.shouldStartPreparedVideo
import com.example.globalminusone.ui.panel.file.verifyAndOpenFileManagementEntry
import com.example.globalminusone.ui.settings.CustomCardManagerUiState
import com.example.globalminusone.ui.shared.AiPoolDraftSwitchConfirmKind
import com.example.globalminusone.ui.shared.AiProfileDraft
import com.example.globalminusone.ui.shared.resolveAiPoolDraftSwitchConfirmKind
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class Step93c2WorkspaceToolchainAuditTest {

    // ---- P0-18: AI Agent model switch failure must never fork a new empty session ----

    @Test
    fun activeAgentModelSwitchFailureDoesNotStartNewSession() = runTest {
        var startedNewSession = false
        val failedReturn = executeActiveAgentModelSwitch(
            startNewSession = true,
            selectModel = { false },
            onStartNewSession = { startedNewSession = true }
        )
        assertFalse(failedReturn.succeeded)
        assertFalse(failedReturn.startedNewSession)
        assertFalse("Persistence failure must never start a new session", startedNewSession)
        assertFalse(failedReturn.errorMessage.isNullOrBlank())

        val thrownFailure = executeActiveAgentModelSwitch(
            startNewSession = true,
            selectModel = { throw IOException("disk full") },
            onStartNewSession = { startedNewSession = true }
        )
        assertFalse(thrownFailure.succeeded)
        assertFalse(thrownFailure.startedNewSession)
        assertFalse("Exception during model switch must never start a new session", startedNewSession)
        assertTrue(thrownFailure.errorMessage.orEmpty().contains("disk full"))

        val success = executeActiveAgentModelSwitch(
            startNewSession = true,
            selectModel = { true },
            onStartNewSession = { startedNewSession = true }
        )
        assertTrue(success.succeeded)
        assertTrue(success.startedNewSession)
        assertTrue(startedNewSession)
    }

    // ---- Cross-module P1 (from Step 9.3c-1): SelfAgentMutationExecutors theme/trigger return value checks ----

    @Test
    fun selfAgentUpdateThemeAndTriggerFailHonestlyWhenRepositoryPersistFails() {
        val writableRepo = MinusOneRepository(MemoryPreferences())

        // Missing darkMode must fail instead of returning fake success
        try {
            SelfAgentMutationExecutors.applyLayoutMutation(
                writableRepo,
                JsonObject(mapOf("operation" to JsonPrimitive("update_theme")))
            )
            fail("Missing darkMode parameter must fail instead of reporting fake success")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("darkMode"))
        }

        // Read-only repository (e.g. future schema protection) rejects persistence and must throw honestly
        val readOnlyPrefs = MemoryPreferences(mapOf("state_json_v5" to """{"schemaVersion":999}"""))
        val readOnlyRepo = MinusOneRepository(readOnlyPrefs)
        try {
            SelfAgentMutationExecutors.applyLayoutMutation(
                readOnlyRepo,
                JsonObject(
                    mapOf(
                        "operation" to JsonPrimitive("update_theme"),
                        "darkMode" to JsonPrimitive(false)
                    )
                )
            )
            fail("Persisting darkMode failure must throw instead of reporting fake success")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("保存主题设置失败"))
        }

        // Storage write rejection must also fail honestly for update_trigger
        try {
            SelfAgentMutationExecutors.applyLayoutMutation(
                readOnlyRepo,
                JsonObject(
                    mapOf(
                        "operation" to JsonPrimitive("update_trigger"),
                        "touchWidthPercent" to JsonPrimitive(8)
                    )
                )
            )
            fail("Persisting trigger width failure must throw instead of reporting fake success")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("保存触发区宽度失败"))
        }

        // When repository is writable, update_theme succeeds and persists darkMode
        val lightMsg = SelfAgentMutationExecutors.applyLayoutMutation(
            writableRepo,
            JsonObject(
                mapOf(
                    "operation" to JsonPrimitive("update_theme"),
                    "darkMode" to JsonPrimitive(false)
                )
            )
        )
        assertEquals("已更新主题设置", lightMsg)
        assertFalse(writableRepo.state.value.themeConfig.isDarkMode)
    }

    // ---- P0-19: Custom card overwrite confirm cleanup, busy guard, and missing-card reconciliation ----

    @Test
    fun customCardOverwriteConfirmClearsOnConsumeBlocksDismissWhileBusyAndReconcilesMissingDialogs() {
        val state = CustomCardManagerUiState()
        val staged = sampleStagedCustomCard("card.weather")
        state.pendingOverwriteStage = staged

        // While busy, dismiss and re-entry consume are both blocked
        state.busy = true
        assertFalse(state.dismissOverwriteConfirmIfAllowed())
        assertSame(staged, state.pendingOverwriteStage)
        assertNull(state.consumeOverwriteStageForCommit())
        assertSame(staged, state.pendingOverwriteStage)

        // When idle, consuming clears pendingOverwriteStage immediately before commit starts
        state.busy = false
        val consumed = state.consumeOverwriteStageForCommit()
        assertSame(staged, consumed)
        assertNull(state.pendingOverwriteStage)

        // Dismiss when idle clears pendingOverwriteStage
        state.pendingOverwriteStage = staged
        assertTrue(state.dismissOverwriteConfirmIfAllowed())
        assertNull(state.pendingOverwriteStage)

        // Out-of-composition reconciliation clears stale permission/delete dialogs for deleted cards
        state.permissionCardId = "card.deleted"
        state.permissionErrorMessage = "old error"
        state.pendingDeleteId = "card.deleted"
        state.deleteErrorMessage = "old delete error"
        state.reconcileMissingCardDialogs(installedIds = setOf("card.other"))
        assertNull(state.permissionCardId)
        assertNull(state.permissionErrorMessage)
        assertNull(state.pendingDeleteId)
        assertNull(state.deleteErrorMessage)

        // While delete is busy, pendingDeleteId stays anchored until operation completes
        state.pendingDeleteId = "card.deleting"
        state.busy = true
        state.reconcileMissingCardDialogs(installedIds = emptySet())
        assertEquals("card.deleting", state.pendingDeleteId)
    }

    // ---- P0-20: AI Agent prompt & attachment draft protection across failure modes ----

    @Test
    fun agentPromptSubmitPreservesDraftOnCredentialFailureAndRestoresOnStreamFailure() = runTest {
        var activeSid = "session-1"
        val draft = SessionDraftState { activeSid }
        val attachment = CapturedScreenAttachment(
            id = 1L,
            capturedAtMs = 1_700_000_000_000L,
            sourceLabel = "截屏",
            ocrText = "invoice total",
            imageBase64Jpeg = "abc123",
            width = 100,
            height = 100
        )
        draft.text = "请帮我详细分析这张账单截图并按类别汇总"
        draft.attachment = attachment

        // 1. Pre-seed / credential failure: onTurnAccepted is never called, draft and attachment remain intact
        val credRes = executeAgentPromptSubmitWithDraftProtection(
            prompt = draft.text,
            pendingAttachment = draft.attachment,
            submittedSessionId = activeSid,
            draft = draft,
            onAccepted = { draft.clearSubmitted(activeSid) },
            sendAction = { _, _, _ ->
                AgentSendResult(AgentSendOutcome.FAILED_CREDENTIAL, acceptedIntoConversation = false, errorMessage = "缺少 API Key")
            }
        )
        assertNotNull(credRes)
        assertFalse(credRes!!.succeeded)
        assertEquals("请帮我详细分析这张账单截图并按类别汇总", draft.text)
        assertSame(attachment, draft.attachment)

        // 2. Stream failure after acceptance: draft was cleared when accepted, then restored losslessly on failure
        val streamRes = executeAgentPromptSubmitWithDraftProtection(
            prompt = draft.text,
            pendingAttachment = draft.attachment,
            submittedSessionId = activeSid,
            draft = draft,
            onAccepted = { draft.clearSubmitted(activeSid) },
            sendAction = { _, _, onTurnAccepted ->
                onTurnAccepted()
                assertEquals("", draft.text)
                assertNull(draft.attachment)
                AgentSendResult(AgentSendOutcome.FAILED_STREAM, acceptedIntoConversation = true, errorMessage = "HTTP 502")
            }
        )
        assertNotNull(streamRes)
        assertFalse(streamRes!!.succeeded)
        assertEquals("请帮我详细分析这张账单截图并按类别汇总", draft.text)
        assertSame(attachment, draft.attachment)

        // 3. If user typed a brand-new prompt before a failing stream finished, restoreIfEmpty must NOT clobber it
        val noClobberRes = executeAgentPromptSubmitWithDraftProtection(
            prompt = draft.text,
            pendingAttachment = draft.attachment,
            submittedSessionId = activeSid,
            draft = draft,
            onAccepted = { draft.clearSubmitted(activeSid) },
            sendAction = { _, _, onTurnAccepted ->
                onTurnAccepted()
                draft.text = "用户刚刚新输入的内容"
                AgentSendResult(AgentSendOutcome.FAILED_STREAM, acceptedIntoConversation = true, errorMessage = "timeout")
            }
        )
        assertFalse(noClobberRes!!.succeeded)
        assertEquals("用户刚刚新输入的内容", draft.text)
        assertSame(attachment, draft.attachment)

        // 4. Successful send keeps draft cleanly cleared
        val okRes = executeAgentPromptSubmitWithDraftProtection(
            prompt = draft.text,
            pendingAttachment = draft.attachment,
            submittedSessionId = activeSid,
            draft = draft,
            onAccepted = { draft.clearSubmitted(activeSid) },
            sendAction = { _, _, onTurnAccepted ->
                onTurnAccepted()
                AgentSendResult(AgentSendOutcome.SUCCEEDED, acceptedIntoConversation = true)
            }
        )
        assertTrue(okRes!!.succeeded)
        assertEquals("", draft.text)
        assertNull(draft.attachment)
    }

    // ---- P0-21: File management tri-state write access & busy gate on close-to-browser ----

    @Test
    fun fileManagementTriStateWriteAccessPreventsFalseReadOnlyAndGatesBusyClose() = runTest {
        assertEquals("12 项 · 检测权限中", resolveFileDirectoryStatusLabel(12, DirectoryWriteAccess.CHECKING))
        assertEquals("12 项 · 可管理", resolveFileDirectoryStatusLabel(12, DirectoryWriteAccess.WRITABLE))
        assertEquals("12 项 · 只读", resolveFileDirectoryStatusLabel(12, DirectoryWriteAccess.READ_ONLY))

        var checks = 0
        val resolvedWritable = resolveDirectoryWriteAccessForInitialAction(DirectoryWriteAccess.CHECKING) {
            checks++
            true
        }
        assertEquals(DirectoryWriteAccess.WRITABLE, resolvedWritable)
        assertEquals(1, checks)

        val resolvedReadOnly = resolveDirectoryWriteAccessForInitialAction(DirectoryWriteAccess.CHECKING) {
            checks++
            false
        }
        assertEquals(DirectoryWriteAccess.READ_ONLY, resolvedReadOnly)
        assertEquals(2, checks)

        // Already settled states do not redundantly re-query IO
        assertEquals(
            DirectoryWriteAccess.WRITABLE,
            resolveDirectoryWriteAccessForInitialAction(DirectoryWriteAccess.WRITABLE) {
                checks++
                false
            }
        )
        assertEquals(2, checks)

        // Top-bar close-to-browser button must be blocked while background task is busy
        assertFalse(canCloseFileManagementToBrowser(busy = true))
        assertTrue(canCloseFileManagementToBrowser(busy = false))
    }

    // ---- P1-22: Independent Browser back-key hierarchy, private state cleanup & load timeout ----

    @Test
    fun independentBrowserBackHierarchyInterceptsConfirmationsBeforeClosingSheets() {
        // Confirm close-all tabs must intercept Back BEFORE closing the tabs sheet
        assertEquals(
            BrowserBackAction.DISMISS_CLOSE_ALL_TABS_CONFIRM,
            resolveBrowserBackAction(
                hasCustomView = false,
                hasJsDialog = false,
                hasPendingExternalOpen = false,
                confirmDataClear = false,
                confirmHistoryClear = false,
                confirmCloseAllTabs = true,
                hasPendingRemoveBookmark = false,
                menuOpen = false,
                zoomOpen = false,
                tabsOpen = true,
                hasLibraryPane = false,
                readerModeActive = false,
                findOpen = false,
                editingAddress = false
            )
        )

        // Confirm remove bookmark must intercept Back BEFORE closing the bookmarks sheet
        assertEquals(
            BrowserBackAction.DISMISS_REMOVE_BOOKMARK_CONFIRM,
            resolveBrowserBackAction(
                hasCustomView = false,
                hasJsDialog = false,
                hasPendingExternalOpen = false,
                confirmDataClear = false,
                confirmHistoryClear = false,
                confirmCloseAllTabs = false,
                hasPendingRemoveBookmark = true,
                menuOpen = false,
                zoomOpen = false,
                tabsOpen = false,
                hasLibraryPane = true,
                readerModeActive = false,
                findOpen = false,
                editingAddress = false
            )
        )

        // Transient state reset on private switch clears stale article, error, find, and confirmations
        val cleaned = resetBrowserTransientChromeForContextSwitch(restorationError = null)
        assertNull(cleaned.readerArticle)
        assertFalse(cleaned.readerLoading)
        assertNull(cleaned.error)
        assertEquals(100, cleaned.progress)
        assertFalse(cleaned.findOpen)
        assertEquals("", cleaned.findText)
        assertEquals("0 / 0", cleaned.matches)
        assertFalse(cleaned.confirmCloseAllTabs)
        assertNull(cleaned.pendingRemoveBookmark)

        // Load stall timeout only triggers on active non-blank loading pages
        assertTrue(BROWSER_LOAD_TIMEOUT_MS in 15_000L..60_000L)
        assertTrue(BROWSER_READER_EXTRACT_TIMEOUT_MS in 5_000L..30_000L)
        assertTrue(shouldTriggerBrowserLoadTimeout(progress = 35, url = "https://example.com"))
        assertFalse(shouldTriggerBrowserLoadTimeout(progress = 100, url = "https://example.com"))
        assertFalse(shouldTriggerBrowserLoadTimeout(progress = 0, url = "https://example.com"))
        assertFalse(shouldTriggerBrowserLoadTimeout(progress = 40, url = "about:blank"))
    }

    // ---- P1-23: Model pool preset guard, busy feedback, prefill draft guard & finite geometry ----

    @Test
    fun modelPoolPresetConfirmProtectsExistingProfileAndAgentGuardsBusyAndPrefill() {
        val existingProfileDraft = AiProfileDraft(
            editingId = "saved_openai",
            name = "My OpenAI",
            baseUrl = "https://api.openai.com/v1",
            apiKey = "",
            modelsText = "gpt-4o",
            selectedModel = "gpt-4o"
        )
        // Even when NOT dirty, selecting a preset while editing a saved profile must require confirmation
        assertEquals(
            AiPoolDraftSwitchConfirmKind.EXIT_EXISTING_PROFILE_FOR_PRESET,
            resolveAiPoolDraftSwitchConfirmKind(
                draft = existingProfileDraft,
                baseline = existingProfileDraft,
                switchingToNewOrPreset = true
            )
        )
        // Switching to edit another saved profile when clean does not need confirmation
        assertEquals(
            AiPoolDraftSwitchConfirmKind.NONE,
            resolveAiPoolDraftSwitchConfirmKind(
                draft = existingProfileDraft,
                baseline = existingProfileDraft,
                switchingToNewOrPreset = false
            )
        )
        // Dirty edits always trigger UNSAVED_DRAFT confirmation
        assertEquals(
            AiPoolDraftSwitchConfirmKind.UNSAVED_DRAFT,
            resolveAiPoolDraftSwitchConfirmKind(
                draft = existingProfileDraft.copy(name = "Edited"),
                baseline = existingProfileDraft,
                switchingToNewOrPreset = false
            )
        )

        // Busy interception provides visible user feedback for every action type, not only CloseHostWindow
        val allActions = listOf(
            PendingAgentOverlayAction.SwitchOverlay(AgentActiveOverlay.SESSIONS),
            PendingAgentOverlayAction.ToggleMoreMenu,
            PendingAgentOverlayAction.StartNewChat,
            PendingAgentOverlayAction.SelectMode(true),
            PendingAgentOverlayAction.CloseHostWindow {}
        )
        allActions.forEach { action ->
            assertTrue(
                "Busy message must be non-blank for $action",
                resolveAgentOverlayBusyMessage(action).isNotBlank()
            )
        }

        // External prefill protects existing user draft
        assertEquals(AgentPrefillDecision.IGNORE, resolveIncomingAgentPrefill("hello", "   "))
        assertEquals(AgentPrefillDecision.APPLY_DIRECTLY, resolveIncomingAgentPrefill("", "分析日志"))
        assertEquals(AgentPrefillDecision.APPLY_DIRECTLY, resolveIncomingAgentPrefill("  分析日志 ", "分析日志"))
        assertEquals(AgentPrefillDecision.CONFIRM_OVERWRITE, resolveIncomingAgentPrefill("用户未发送的长草稿", "分析日志"))

        // Non-finite geometry updates fall back safely
        val baseGeo = AiWindowGeometryState(0.8f, 0.7f, 0.1f, 0.1f, isExpanded = false)
        val sanitized = resolveCommittedAiWindowGeometry(baseGeo, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0.2f)
        assertTrue(sanitized.widthFraction.isFinite())
        assertTrue(sanitized.heightFraction.isFinite())
        assertTrue(sanitized.xFraction.isFinite())
        assertTrue(sanitized.yFraction.isFinite())
    }

    // ---- P1-24: Text editor complete guard, async file checkRead, video prepared/focus state & pool corrupt save ----

    @Test
    fun textEditorCompleteGuardAsyncFileOpenAndVideoPreparedPolicyEnforceSafety() = runTest {
        // Text editor "完成" button must prompt exit confirmation when dirty even after a root save receipt
        assertEquals(
            FileTextEditorCompleteAction.SHOW_CONFIRM_EXIT,
            resolveFileTextEditorCompleteAction(busy = false, dirty = true, hasCompletedReceipt = true)
        )
        assertEquals(
            FileTextEditorCompleteAction.IGNORED_BUSY,
            resolveFileTextEditorCompleteAction(busy = true, dirty = false, hasCompletedReceipt = true)
        )
        assertEquals(
            FileTextEditorCompleteAction.FINISH_SAVED,
            resolveFileTextEditorCompleteAction(busy = false, dirty = false, hasCompletedReceipt = true)
        )
        assertEquals(
            FileTextEditorCompleteAction.FINISH_CLOSE,
            resolveFileTextEditorCompleteAction(busy = false, dirty = false, hasCompletedReceipt = false)
        )

        // File management openEntry fails cleanly without switching tabs when checkRead fails
        val entry = BrowserEntry(
            location = BrowserLocation(title = "Logs", path = "/storage/emulated/0/Logs"),
            name = "Logs",
            isDirectory = true,
            mimeType = "vnd.android.document/directory",
            size = null,
            modified = null
        )
        var switchedTab = false
        val failedOpen = verifyAndOpenFileManagementEntry(entry) {
            throw SecurityException("目录授权已失效")
        }
        failedOpen.onSuccess { switchedTab = true }
        assertTrue(failedOpen.isFailure)
        assertFalse("Failed checkRead must never switch to management tab", switchedTab)

        val okOpen = verifyAndOpenFileManagementEntry(entry) { /* readable */ }
        okOpen.onSuccess { switchedTab = true }
        assertTrue(okOpen.isSuccess)
        assertTrue(switchedTab)

        // Video preview must wait for onPrepared and never start while collapsed or preparing
        assertEquals(
            VideoPlayButtonAction.PREPARE_AND_START,
            resolveVideoPlayButtonAction(playing = false, preparing = false, ready = false)
        )
        assertEquals(
            VideoPlayButtonAction.IGNORE_PREPARING,
            resolveVideoPlayButtonAction(playing = false, preparing = true, ready = false)
        )
        assertEquals(
            VideoPlayButtonAction.START_READY,
            resolveVideoPlayButtonAction(playing = false, preparing = false, ready = true)
        )
        assertEquals(
            VideoPlayButtonAction.PAUSE,
            resolveVideoPlayButtonAction(playing = true, preparing = false, ready = true)
        )
        assertFalse(
            shouldStartPreparedVideo(
                windowContentVisible = false,
                restoreAfterCollapse = false,
                resumeAfterCollapse = false,
                pendingStartAfterPrepare = true
            )
        )
        assertTrue(
            shouldStartPreparedVideo(
                windowContentVisible = true,
                restoreAfterCollapse = false,
                resumeAfterCollapse = false,
                pendingStartAfterPrepare = true
            )
        )
        assertFalse(
            shouldStartPreparedVideo(
                windowContentVisible = true,
                restoreAfterCollapse = true,
                resumeAfterCollapse = false,
                pendingStartAfterPrepare = true
            )
        )

        // AiModelPoolStore atomic tryUpdateConfigInPrefs returns false on failed commit
        AiModelPoolStore.resetForTest()
        val failPrefs = ToggleFailCommitPreferences(MemoryPreferences(), failCommits = true)
        val updated = AiModelPoolStore.tryUpdateConfigInPrefs(
            prefs = failPrefs,
            loadCurrent = { AiModelPoolConfig(profiles = listOf(AiProviderProfile("p1", "Demo", "https://api.example.com/v1"))) },
            transform = { it.copy(dailyCostAlertCny = 12.5) }
        )
        assertFalse(updated)
        AiModelPoolStore.resetForTest()
    }

    // ---- Step 9.3c-2-fix P1-1: StandaloneToolSubPanel close guards for FILE_MANAGER & AI_AGENT ----

    @Test
    fun standaloneToolSubPanelCloseBridgesGuardFileManagerAndAiAgentExits() {
        val aiBridge = AgentHostCloseBridge()
        val fileBridge = FileWorkspaceCloseBridge()
        var pendingFileApproval: (() -> Unit)? = null
        var pendingAiApproval: (() -> Unit)? = null
        fileBridge.requestClose = { onConfirmed -> pendingFileApproval = onConfirmed }
        aiBridge.requestClose = { onConfirmed -> pendingAiApproval = onConfirmed }

        // FILE_MANAGER exit / pop-out must wait for FileWorkspaceCloseBridge approval
        var fileClosed = 0
        dispatchStandaloneToolHostClose(SubPanelKind.FILE_MANAGER, aiBridge, fileBridge) { fileClosed++ }
        assertEquals("File manager close must be intercepted while guard is pending", 0, fileClosed)
        assertNotNull(pendingFileApproval)
        pendingFileApproval!!.invoke()
        assertEquals(1, fileClosed)

        // AI_AGENT exit / capture / pod close must wait for AgentHostCloseBridge approval
        var aiClosed = 0
        dispatchStandaloneToolHostClose(SubPanelKind.AI_AGENT, aiBridge, fileBridge) { aiClosed++ }
        assertEquals("AI agent close must be intercepted while guard is pending", 0, aiClosed)
        assertNotNull(pendingAiApproval)
        pendingAiApproval!!.invoke()
        assertEquals(1, aiClosed)

        // Other standalone kinds proceed directly without being blocked by AI/File bridges
        var browserClosed = 0
        dispatchStandaloneToolHostClose(SubPanelKind.BROWSER, aiBridge, fileBridge) { browserClosed++ }
        assertEquals(1, browserClosed)

        // Unbound FileWorkspaceCloseBridge safely falls back to direct close
        val emptyFileBridge = FileWorkspaceCloseBridge()
        var directClosed = 0
        emptyFileBridge.requestHostClose { directClosed++ }
        assertEquals(1, directClosed)
    }

    // ---- Step 9.3c-2-fix P1-2: FileWorkspace preparingTransfer & tri-state clipboard gating ----

    @Test
    fun fileWorkspaceBusyAndTriStateClipboardPolicyGatePreparingTransferAndAvoidFalseReadOnly() {
        assertFalse(isFileWorkspaceBusy(transferBusy = false, preparingTransfer = false))
        assertTrue(isFileWorkspaceBusy(transferBusy = true, preparingTransfer = false))
        assertTrue(isFileWorkspaceBusy(transferBusy = false, preparingTransfer = true))

        assertEquals("另一侧尚未选择目标目录", formatWorkspaceClipboardTargetLabel(null, DirectoryWriteAccess.CHECKING))
        assertEquals(
            "/Download · 检测权限中",
            formatWorkspaceClipboardTargetLabel("/Download", DirectoryWriteAccess.CHECKING)
        )
        assertEquals("/Download", formatWorkspaceClipboardTargetLabel("/Download", DirectoryWriteAccess.WRITABLE))
        assertEquals("/Download · 只读", formatWorkspaceClipboardTargetLabel("/Download", DirectoryWriteAccess.READ_ONLY))

        // Clipboard transfer button is blocked during preparingTransfer, closeChecking, CHECKING, or READ_ONLY
        assertFalse(
            canTriggerWorkspaceClipboardTransfer(
                workspaceBusy = true,
                closeChecking = false,
                hasTarget = true,
                targetAccess = DirectoryWriteAccess.WRITABLE
            )
        )
        assertFalse(
            canTriggerWorkspaceClipboardTransfer(
                workspaceBusy = false,
                closeChecking = true,
                hasTarget = true,
                targetAccess = DirectoryWriteAccess.WRITABLE
            )
        )
        assertFalse(
            canTriggerWorkspaceClipboardTransfer(
                workspaceBusy = false,
                closeChecking = false,
                hasTarget = true,
                targetAccess = DirectoryWriteAccess.CHECKING
            )
        )
        assertFalse(
            canTriggerWorkspaceClipboardTransfer(
                workspaceBusy = false,
                closeChecking = false,
                hasTarget = true,
                targetAccess = DirectoryWriteAccess.READ_ONLY
            )
        )
        assertTrue(
            canTriggerWorkspaceClipboardTransfer(
                workspaceBusy = false,
                closeChecking = false,
                hasTarget = false,
                targetAccess = DirectoryWriteAccess.READ_ONLY
            )
        )
        assertTrue(
            canTriggerWorkspaceClipboardTransfer(
                workspaceBusy = false,
                closeChecking = false,
                hasTarget = true,
                targetAccess = DirectoryWriteAccess.WRITABLE
            )
        )
    }

    // ---- Step 9.3c-2-fix P1-4: SessionDraftState frame-gap session switch protection ----

    @Test
    fun sessionDraftStateSurvivesFrameGapSessionSwitchOnRestoreAndClear() {
        var activeSid = "s1"
        val draft = SessionDraftState { activeSid }
        val att = CapturedScreenAttachment(
            id = 42L,
            capturedAtMs = 1_700_000_000_000L,
            sourceLabel = "截屏",
            ocrText = "receipt",
            imageBase64Jpeg = "xyz",
            width = 64,
            height = 64
        )
        draft.text = "待恢复的会话一草稿"
        draft.attachment = att

        // 1. Accepted in s1 -> clears s1 draft; then activeSid switches to s2 BEFORE LaunchedEffect calls switchTo("s2")
        draft.clearSubmitted("s1")
        assertEquals("", draft.text)
        assertNull(draft.attachment)
        activeSid = "s2" // Frame gap: draft.lastSessionId is still "s1"!

        // Stream fails and restores s1's draft during the frame gap, followed by LaunchedEffect's switchTo("s2")
        draft.restoreIfEmpty("s1", "待恢复的会话一草稿", att)
        draft.switchTo("s2")
        assertEquals("s2 must stay clean", "", draft.text)
        assertNull("s2 must not receive s1 attachment", draft.attachment)

        // Switching back to s1 must recover BOTH restored text and attachment intact
        activeSid = "s1"
        draft.switchTo("s1")
        assertEquals("待恢复的会话一草稿", draft.text)
        assertSame(att, draft.attachment)

        // 2. Reverse frame-gap on clearSubmitted: activeSid moves to s2 before switchTo("s2"), late clearSubmitted("s1") runs
        activeSid = "s2"
        draft.clearSubmitted("s1")
        draft.switchTo("s2")
        activeSid = "s1"
        draft.switchTo("s1")
        assertEquals("Cleared draft must never resurrect after delayed switchTo", "", draft.text)
        assertNull(draft.attachment)

        // 3. Switching back to s1 during frame gap before switchTo("s1") preserves s2's draft and restores s1 immediately
        activeSid = "s2"
        draft.switchTo("s2")
        draft.text = "会话二的新草稿"
        activeSid = "s1" // Frame gap: draft.lastSessionId is still "s2"
        draft.restoreIfEmpty("s1", "回到会话一", att)
        assertEquals("回到会话一", draft.text)
        assertSame(att, draft.attachment)
        activeSid = "s2"
        draft.switchTo("s2")
        assertEquals("会话二的新草稿", draft.text)
    }

    // ---- Step 9.3c-2-fix P1-5: SelfAgentOrchestrator credential failure session isolation & non-duplication ----

    @Test
    fun orchestratorCredentialFailurePreservesCleanHistoryAndBlocksCrossSessionLeak() = runBlocking {
        val dir = Files.createTempDirectory("gmo-step93c2-fix").toFile()
        try {
            val ctx = FakeTestContext(dir)
            val repo = MinusOneRepository(MemoryPreferences())
            resetSelfAgentColdStartForTest()
            SelfAgentOrchestrator.startNewSession(ctx)
            val sessionA = SelfAgentOrchestrator.activeSessionId.value

            // 1. Same-session credential failure rejects pre-flight without polluting conversation history
            var acceptedCalled = false
            val sameSessionResult = SelfAgentOrchestrator.sendUserMessage(
                context = ctx,
                repository = repo,
                userText = "帮我整理页面",
                llmDispatcher = Dispatchers.Default,
                credentialResolver = { _, _ -> Result.failure(IllegalStateException("尚未填写 API Key")) },
                onTurnAccepted = { acceptedCalled = true }
            )
            assertEquals(AgentSendOutcome.FAILED_CREDENTIAL, sameSessionResult.outcome)
            assertFalse(sameSessionResult.acceptedIntoConversation)
            assertEquals("尚未填写 API Key", sameSessionResult.errorMessage)
            assertFalse(acceptedCalled)
            assertTrue(
                "Pre-flight credential failure must not append duplicate USER/error bubbles when draft is kept",
                SelfAgentOrchestrator.messages.value.isEmpty()
            )
            assertEquals(sessionA, SelfAgentOrchestrator.activeSessionId.value)

            // 2a. Switching session while blocking credential check is in flight never leaks into the new session
            val resolverEntered = CompletableDeferred<Unit>()
            val releaseResolver = java.util.concurrent.CountDownLatch(1)
            var switchedResult: AgentSendResult? = null
            val sendJob = launch(Dispatchers.Default) {
                switchedResult = SelfAgentOrchestrator.sendUserMessage(
                    context = ctx,
                    repository = repo,
                    userText = "切换会话前的草稿",
                    llmDispatcher = Dispatchers.Default,
                    credentialResolver = { _, _ ->
                        resolverEntered.complete(Unit)
                        releaseResolver.await(5, java.util.concurrent.TimeUnit.SECONDS)
                        Result.failure(IllegalStateException("尚未配置 AI 模型"))
                    },
                    onTurnAccepted = { acceptedCalled = true }
                )
            }
            resolverEntered.await()
            SelfAgentOrchestrator.startNewSession(ctx)
            val sessionB = SelfAgentOrchestrator.activeSessionId.value
            releaseResolver.countDown()
            sendJob.join()

            assertNotNull(switchedResult)
            assertEquals(AgentSendOutcome.FAILED_PRECONDITION, switchedResult!!.outcome)
            assertFalse(switchedResult!!.acceptedIntoConversation)
            assertFalse(acceptedCalled)
            assertEquals(sessionB, SelfAgentOrchestrator.activeSessionId.value)
            assertTrue(
                "New session must remain clean when previous session's credential check fails after switch",
                SelfAgentOrchestrator.messages.value.isEmpty()
            )

            // 2b. Switching session during cancellable credential suspension cancels cleanly with zero leak
            val suspendEntered = CompletableDeferred<Unit>()
            val releaseSuspend = CompletableDeferred<Unit>()
            val cancelledJob = launch(Dispatchers.Default) {
                SelfAgentOrchestrator.sendUserMessage(
                    context = ctx,
                    repository = repo,
                    userText = "挂起校验中的草稿",
                    llmDispatcher = Dispatchers.Default,
                    credentialResolver = { _, _ ->
                        suspendEntered.complete(Unit)
                        releaseSuspend.await()
                        Result.failure(IllegalStateException("尚未配置 AI 模型"))
                    },
                    onTurnAccepted = { acceptedCalled = true }
                )
            }
            suspendEntered.await()
            SelfAgentOrchestrator.startNewSession(ctx)
            val sessionC = SelfAgentOrchestrator.activeSessionId.value
            releaseSuspend.complete(Unit)
            cancelledJob.join()

            assertTrue("Cancellable credential turn should cancel when session switches", cancelledJob.isCancelled)
            assertFalse(acceptedCalled)
            assertEquals(sessionC, SelfAgentOrchestrator.activeSessionId.value)
            assertTrue(SelfAgentOrchestrator.messages.value.isEmpty())
        } finally {
            SelfAgentOrchestrator.clearConversation()
            resetSelfAgentColdStartForTest()
            dir.deleteRecursively()
        }
    }

    // ---- Step 9.3c-2-fix2 P1-A: Standalone tool close coordinator guards outer pill, Back, and background exits ----

    @Test
    fun standaloneToolCloseCoordinatorGuardsOuterPillBackAndBackgroundExits() {
        val repo = MinusOneRepository(MemoryPreferences())
        val fileSub = repo.createSubPanel("独立文件")!!
        assertTrue(repo.updateSubPanel(fileSub.id) { it.copy(kind = SubPanelKind.FILE_MANAGER) })
        val aiSub = repo.createSubPanel("独立AI")!!
        assertTrue(repo.updateSubPanel(aiSub.id) { it.copy(kind = SubPanelKind.AI_AGENT) })
        val cardsSub = repo.createSubPanel("普通卡片子面板")!!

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
        val coordinator = StandaloneToolCloseCoordinator()

        // 1. Non-session-root FILE_MANAGER sub-panel: outer SubPanelHeaderPill exit must be guarded
        nav.open("", fileSub.id)
        assertTrue(nav.canPop())
        assertFalse(nav.isAtSessionRoot())
        coordinator.activeKind = SubPanelKind.FILE_MANAGER
        var pendingFileApproval: (() -> Unit)? = null
        val firstFileToken = coordinator.fileHostCloseBridge.bind { onApproved -> pendingFileApproval = onApproved }

        // Outer pill exit attempt is intercepted while unsaved/busy guard is pending
        coordinator.requestCloseActive { nav.pop(fileSub.id) }
        assertEquals("Outer pill exit must not bypass FileWorkspaceCloseBridge", fileSub.id, nav.stack.currentId)
        assertNotNull(pendingFileApproval)
        pendingFileApproval!!.invoke()
        assertNull("Approved close must pop back to root panel", nav.stack.currentId)

        // 2. System Back via handleEditorBack must honor the same guard without popping prematurely
        nav.open("", fileSub.id)
        pendingFileApproval = null
        val backConsumed = session.handleEditorBack(
            repository = repo,
            subPanelNav = nav,
            activeScopeId = fileSub.id,
            onRequestExitSubPanel = {
                if (nav.canPop()) {
                    coordinator.requestCloseActive { nav.pop(fileSub.id) }
                    true
                } else {
                    false
                }
            }
        )
        assertTrue("Back must be consumed by guarded sub-panel exit", backConsumed)
        assertEquals("Back must not pop FILE_MANAGER before guard approval", fileSub.id, nav.stack.currentId)
        assertNotNull(pendingFileApproval)
        pendingFileApproval!!.invoke()
        assertNull(nav.stack.currentId)

        // 3. Background tap close must also pass through active standalone tool guard
        nav.open("", fileSub.id)
        pendingFileApproval = null
        var panelClosed = 0
        session.handleBackgroundTap(
            repository = repo,
            subPanelNav = nav,
            floatingWindowOpen = false,
            layoutLocked = false,
            isEditMode = false,
            onRequestClose = { coordinator.requestCloseActive { panelClosed++ } }
        )
        assertEquals("Background tap must not close panel while FILE_MANAGER guard blocks", 0, panelClosed)
        pendingFileApproval!!.invoke()
        assertEquals(1, panelClosed)

        // Token isolation: stale unbind from previous node must not clobber a newer active binding
        var secondFileGuardHit = 0
        val secondFileToken = coordinator.fileHostCloseBridge.bind { secondFileGuardHit++ }
        coordinator.fileHostCloseBridge.unbind(firstFileToken)
        coordinator.requestCloseActive { nav.pop(fileSub.id) }
        assertEquals(1, secondFileGuardHit)
        assertEquals(fileSub.id, nav.stack.currentId)
        coordinator.fileHostCloseBridge.unbind(secondFileToken)

        // 4. AI_AGENT sub-panel guard intercepts outer exit, and CARDS sub-panel exits immediately
        nav.pop(fileSub.id)
        nav.open("", aiSub.id)
        coordinator.activeKind = SubPanelKind.AI_AGENT
        var pendingAiApproval: (() -> Unit)? = null
        val aiToken = coordinator.aiHostCloseBridge.bind { onApproved, _ -> pendingAiApproval = onApproved }
        coordinator.requestCloseActive { nav.pop(aiSub.id) }
        assertEquals("Outer pill exit must not bypass AgentHostCloseBridge", aiSub.id, nav.stack.currentId)
        pendingAiApproval!!.invoke()
        assertNull(nav.stack.currentId)
        coordinator.aiHostCloseBridge.unbind(aiToken)

        nav.open("", cardsSub.id)
        coordinator.activeKind = null
        coordinator.requestCloseActive { nav.pop(cardsSub.id) }
        assertNull("Plain CARDS sub-panel must exit immediately without tool guard", nav.stack.currentId)
    }

    // ---- Step 9.3c-2-fix2 P1-B: Floating AI pod router must run host close guard BEFORE opening target ----

    @Test
    fun floatingAiPodRouterEnforcesHostCloseGateBeforeOpeningAnyTarget() {
        val dir = Files.createTempDirectory("gmo-step93c2-fix2-pod").toFile()
        try {
            val ctx = FakeTestContext(dir)
            val repo = MinusOneRepository(MemoryPreferences())
            val overlayHost = KeyboardCandidateOverlayHost()
            val palette = ThemeStyleResolver.resolvePanelStyle(ThemeConfig()).toPanelPalette()
            val ownerToken = Any()
            val events = mutableListOf<String>()
            var browserOpenResult = true
            var fileOpenResult = true
            val panelActions = PanelActions(
                openBrowser = {
                    events += "open_browser"
                    browserOpenResult
                },
                openFileBrowser = {
                    events += "open_file"
                    fileOpenResult
                }
            )
            val bridge = AgentHostCloseBridge()
            var pendingApprove: (() -> Unit)? = null
            var pendingReject: (() -> Unit)? = null
            var rejectSynchronously = false
            val gateToken = bridge.bind { onApproved, onRejected ->
                events += "close_gate"
                if (rejectSynchronously) {
                    onRejected()
                } else {
                    pendingApprove = onApproved
                    pendingReject = onRejected
                }
            }

            // 1. Guard pending (unsaved model pool draft): target window / pod MUST NOT open early
            val asyncResults = mutableListOf<PodDispatchResult>()
            val queuedFile = dispatchAgentPanelPodDetailed(
                context = ctx,
                repository = repo,
                overlayHost = overlayHost,
                panelActions = panelActions,
                palette = palette,
                activeSide = TriggerSide.RIGHT,
                ownerToken = ownerToken,
                target = POD_TARGET_FILE_BROWSER,
                sessionToken = 10L,
                isMainThread = { true },
                onResult = { asyncResults += it },
                onBeforeOpenGate = { ok, rej -> bridge.requestHostClose(ok, rej) },
                onAfterOpenSuccess = { events += "dismiss_ai" },
                onClosePanel = {}
            )
            assertEquals(PodDispatchStatus.QUEUED, queuedFile.status)
            assertEquals(listOf("close_gate"), events)
            assertTrue(asyncResults.isEmpty())

            // Rejecting discard confirm keeps target unopened and AI window open
            pendingReject!!.invoke()
            assertEquals(listOf("close_gate"), events)
            assertEquals(1, asyncResults.size)
            assertEquals(PodDispatchStatus.REJECTED, asyncResults.last().status)
            assertEquals("host_close_blocked", asyncResults.last().reason)

            // 2. Same guarantee for STASH / MONITOR pods: overlayHost must remain empty until approved
            events.clear()
            asyncResults.clear()
            pendingApprove = null
            pendingReject = null
            val queuedStash = dispatchAgentPanelPodDetailed(
                context = ctx,
                repository = repo,
                overlayHost = overlayHost,
                panelActions = panelActions,
                palette = palette,
                activeSide = TriggerSide.RIGHT,
                ownerToken = ownerToken,
                target = POD_TARGET_STASH,
                sessionToken = 11L,
                isMainThread = { true },
                onResult = { asyncResults += it },
                onBeforeOpenGate = { ok, rej -> bridge.requestHostClose(ok, rej) },
                onAfterOpenSuccess = { events += "dismiss_ai" },
                onClosePanel = {}
            )
            assertEquals(PodDispatchStatus.QUEUED, queuedStash.status)
            assertNull("STASH pod must not be published while AI close guard is pending", overlayHost.activeFunctionalPod)
            assertEquals(listOf("close_gate"), events)

            // Approving close guard publishes STASH pod first, then dismisses AI window
            pendingApprove!!.invoke()
            assertNotNull("Approved close guard must publish STASH pod", overlayHost.activeFunctionalPod)
            assertEquals(listOf("close_gate", "dismiss_ai"), events)
            assertEquals(PodDispatchStatus.SHOWN, asyncResults.last().status)
            overlayHost.dismiss()

            // 3. Synchronous busy block rejects immediately with zero opener side effects
            events.clear()
            rejectSynchronously = true
            val blockedMonitor = dispatchAgentPanelPodDetailed(
                context = ctx,
                repository = repo,
                overlayHost = overlayHost,
                panelActions = panelActions,
                palette = palette,
                activeSide = TriggerSide.RIGHT,
                ownerToken = ownerToken,
                target = POD_TARGET_MONITOR,
                sessionToken = 12L,
                isMainThread = { true },
                onBeforeOpenGate = { ok, rej -> bridge.requestHostClose(ok, rej) },
                onAfterOpenSuccess = { events += "dismiss_ai" },
                onClosePanel = {}
            )
            assertEquals(PodDispatchStatus.REJECTED, blockedMonitor.status)
            assertEquals("host_close_blocked", blockedMonitor.reason)
            assertNull(overlayHost.activeFunctionalPod)
            assertEquals(listOf("close_gate"), events)

            // 4. Approved gate + opener returning false (e.g. browser tabs full) must NOT dismiss AI window
            events.clear()
            rejectSynchronously = false
            browserOpenResult = false
            asyncResults.clear()
            val queuedBrowser = dispatchAgentPanelPodDetailed(
                context = ctx,
                repository = repo,
                overlayHost = overlayHost,
                panelActions = panelActions,
                palette = palette,
                activeSide = TriggerSide.RIGHT,
                ownerToken = ownerToken,
                target = POD_TARGET_BROWSER,
                sessionToken = 13L,
                isMainThread = { true },
                onResult = { asyncResults += it },
                onBeforeOpenGate = { ok, rej -> bridge.requestHostClose(ok, rej) },
                onAfterOpenSuccess = { events += "dismiss_ai" },
                onClosePanel = {}
            )
            assertEquals(PodDispatchStatus.QUEUED, queuedBrowser.status)
            pendingApprove!!.invoke()
            assertEquals(listOf("close_gate", "open_browser"), events)
            assertEquals(PodDispatchStatus.REJECTED, asyncResults.last().status)
            assertEquals("open_failed", asyncResults.last().reason)

            // 5. Invalid target fails fast without triggering close guard at all
            events.clear()
            val invalidRes = dispatchAgentPanelPodDetailed(
                context = ctx,
                repository = repo,
                overlayHost = overlayHost,
                panelActions = panelActions,
                palette = palette,
                activeSide = TriggerSide.RIGHT,
                ownerToken = ownerToken,
                target = "unknown_pod_target",
                sessionToken = 14L,
                isMainThread = { true },
                onBeforeOpenGate = { ok, rej -> bridge.requestHostClose(ok, rej) },
                onAfterOpenSuccess = { events += "dismiss_ai" },
                onClosePanel = {}
            )
            assertEquals(PodDispatchStatus.REJECTED, invalidRes.status)
            assertEquals("invalid_or_unavailable", invalidRes.reason)
            assertTrue("Invalid pod target must never trigger host close guard", events.isEmpty())

            bridge.unbind(gateToken)
        } finally {
            dir.deleteRecursively()
        }
    }

    // ---- Step 9.3c-2-fix2 P1-C: regenerateLastReply must never leak across concurrent session switches or clear ----

    @Test
    fun regenerateLastReplyBlocksCrossSessionLeakAfterTrimAndOnClear() = runBlocking {
        val dir = Files.createTempDirectory("gmo-step93c2-fix2-regen").toFile()
        try {
            val ctx = FakeTestContext(dir)
            val repo = MinusOneRepository(MemoryPreferences())
            val profile = AiProviderProfile("p-test", "TestProvider", "https://api.example.com/v1")
            val validCred: suspend (android.content.Context, MinusOneRepository) -> Result<Triple<AiProviderProfile, String, String>> = { _, _ ->
                Result.success(Triple(profile, "test-model", "sk-test-key"))
            }
            val attachment = CapturedScreenAttachment(
                id = 77L,
                capturedAtMs = 1_700_000_000_000L,
                sourceLabel = "截屏",
                ocrText = "session-A-secret-ocr",
                imageBase64Jpeg = "ZmFrZQ==",
                width = 32,
                height = 32
            )

            resetSelfAgentColdStartForTest()

            // Helper to seed one completed user+assistant turn in a fresh session
            suspend fun seedCompletedSession(promptText: String): String {
                SelfAgentOrchestrator.startNewSession(ctx)
                val sid = SelfAgentOrchestrator.activeSessionId.value
                val sendRes = SelfAgentOrchestrator.sendUserMessage(
                    context = ctx,
                    repository = repo,
                    userText = promptText,
                    attachment = attachment,
                    llmDispatcher = Dispatchers.Default,
                    credentialResolver = validCred,
                    streamExecutor = { _, _ -> Result.success(AiChatResponse("初始回复", emptyList(), "{}")) }
                )
                assertTrue(sendRes.succeeded)
                assertEquals(sid, SelfAgentOrchestrator.activeSessionId.value)
                assertTrue(SelfAgentOrchestrator.messages.value.any { it.role == AgentMessageRole.USER && it.text == promptText })
                return sid
            }

            // 1. Exact P1-C race window: startNewSession fires right after trim releases confirmLock and before resend starts
            seedCompletedSession("会话A的敏感问题")
            var streamCallsOnNewSession = 0
            var sessionB = ""
            SelfAgentOrchestrator.regenerateLastReply(
                context = ctx,
                repository = repo,
                llmDispatcher = Dispatchers.Default,
                credentialResolver = validCred,
                onBeforeTrimmedResend = {
                    SelfAgentOrchestrator.startNewSession(ctx)
                    sessionB = SelfAgentOrchestrator.activeSessionId.value
                },
                streamExecutor = { _, _ ->
                    streamCallsOnNewSession++
                    Result.success(AiChatResponse("绝不应写入会话B", emptyList(), "{}"))
                }
            )
            assertEquals("Switched session must abort trimmed resend before streaming", 0, streamCallsOnNewSession)
            assertEquals(sessionB, SelfAgentOrchestrator.activeSessionId.value)
            assertTrue(
                "Session B must stay completely empty without Session A prompt or attachment leak",
                SelfAgentOrchestrator.messages.value.isEmpty()
            )

            // 2. Same window with deleteSession: deleted session must abort trimmed resend cleanly
            val sessionC = seedCompletedSession("会话C将被删除")
            var streamCallsOnDelete = 0
            SelfAgentOrchestrator.regenerateLastReply(
                context = ctx,
                repository = repo,
                llmDispatcher = Dispatchers.Default,
                credentialResolver = validCred,
                onBeforeTrimmedResend = {
                    SelfAgentOrchestrator.deleteSession(ctx, sessionC, ioDispatcher = Dispatchers.Default)
                },
                streamExecutor = { _, _ ->
                    streamCallsOnDelete++
                    Result.success(AiChatResponse("绝不应写入新会话", emptyList(), "{}"))
                }
            )
            assertEquals(0, streamCallsOnDelete)
            val msgsAfterDelete = SelfAgentOrchestrator.messages.value
            val activeAfterDelete = SelfAgentOrchestrator.activeSessionId.value
            assertTrue(activeAfterDelete != sessionC)
            assertTrue(
                "Deleted session C prompt must never leak into active session",
                msgsAfterDelete.none { it.text.contains("会话C将被删除") || it.text.contains("绝不应写入新会话") }
            )
            assertTrue(
                "After deleting session C, any remaining messages must belong only to the previously persisted session A",
                msgsAfterDelete.isEmpty() || msgsAfterDelete.any { it.text.contains("会话A的敏感问题") }
            )

            // 3. Same window with clearConversation: incremented sessionMutationSeq must abort resend
            val sessionD = seedCompletedSession("会话D将被清空")
            var streamCallsOnClear = 0
            SelfAgentOrchestrator.regenerateLastReply(
                context = ctx,
                repository = repo,
                llmDispatcher = Dispatchers.Default,
                credentialResolver = validCred,
                onBeforeTrimmedResend = {
                    SelfAgentOrchestrator.clearConversation()
                },
                streamExecutor = { _, _ ->
                    streamCallsOnClear++
                    Result.success(AiChatResponse("绝不应复活已清空对话", emptyList(), "{}"))
                }
            )
            assertEquals(0, streamCallsOnClear)
            assertEquals(sessionD, SelfAgentOrchestrator.activeSessionId.value)
            assertTrue(SelfAgentOrchestrator.messages.value.isEmpty())

            // 4. Normal unchanged regenerate still works end-to-end and preserves text + attachment summary
            val sessionE = seedCompletedSession("正常重新生成问题")
            var normalRegenCalls = 0
            SelfAgentOrchestrator.regenerateLastReply(
                context = ctx,
                repository = repo,
                llmDispatcher = Dispatchers.Default,
                credentialResolver = validCred,
                streamExecutor = { _, _ ->
                    normalRegenCalls++
                    Result.success(AiChatResponse("重新生成后的新回复", emptyList(), "{}"))
                }
            )
            assertEquals(1, normalRegenCalls)
            assertEquals(sessionE, SelfAgentOrchestrator.activeSessionId.value)
            val msgs = SelfAgentOrchestrator.messages.value
            val userMsg = msgs.lastOrNull { it.role == AgentMessageRole.USER }
            val assistantMsg = msgs.lastOrNull { it.role == AgentMessageRole.ASSISTANT }
            assertNotNull(userMsg)
            assertEquals("正常重新生成问题", userMsg!!.text)
            assertNotNull("Attachment summary must survive normal regenerate", userMsg.attachment)
            assertNotNull(assistantMsg)
            assertEquals("重新生成后的新回复", assistantMsg!!.text)
        } finally {
            SelfAgentOrchestrator.clearConversation()
            resetSelfAgentColdStartForTest()
            dir.deleteRecursively()
        }
    }

    private fun sampleStagedCustomCard(id: String): StagedCustomCardPackage = StagedCustomCardPackage(
        manifest = CustomCardManifest(
            id = id,
            name = "天气卡片",
            version = "1.0.0",
            runtime = CustomCardRuntime.DECLARATIVE,
            entry = "card.json"
        ),
        files = mapOf("card.json" to """{"type":"column","children":[]}""".toByteArray()),
        declarativeSpec = null
    )

    private class ToggleFailCommitPreferences(
        private val delegate: MemoryPreferences,
        @Volatile var failCommits: Boolean
    ) : SharedPreferences by delegate {
        override fun edit(): SharedPreferences.Editor {
            val inner = delegate.edit()
            return object : SharedPreferences.Editor {
                override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply { inner.putString(key, value) }
                override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply { inner.putStringSet(key, values) }
                override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply { inner.putInt(key, value) }
                override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply { inner.putLong(key, value) }
                override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply { inner.putFloat(key, value) }
                override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply { inner.putBoolean(key, value) }
                override fun remove(key: String?): SharedPreferences.Editor = apply { inner.remove(key) }
                override fun clear(): SharedPreferences.Editor = apply { inner.clear() }
                override fun commit(): Boolean = if (failCommits) false else inner.commit()
                override fun apply() {
                    if (!failCommits) inner.apply()
                }
            }
        }
    }
}
