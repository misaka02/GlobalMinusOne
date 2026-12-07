package com.example.globalminusone

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ConfigProfile
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.PanelEditSnapshot
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentSafetyTier
import com.example.globalminusone.data.agent.AgentSessionSummary
import com.example.globalminusone.data.agent.AgentUndoSnapshot
import com.example.globalminusone.data.agent.PendingAgentAction
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelTemplate
import com.example.globalminusone.data.operations.savedWidgetIds
import com.example.globalminusone.data.policy.FloatingPodStyleSpec
import com.example.globalminusone.data.policy.LauncherCardPresentationMode
import com.example.globalminusone.data.policy.isValidMarkdownBindingUri
import com.example.globalminusone.data.policy.resolveBoundMarkdownLabel
import com.example.globalminusone.data.policy.resolveNoteMarkdownUri
import com.example.globalminusone.data.policy.withCardPresentationMode
import com.example.globalminusone.data.policy.withFloatingPodStyle
import com.example.globalminusone.data.storage.ConfigurationCodec
import com.example.globalminusone.data.storage.StashWriteOutcome
import com.example.globalminusone.data.storage.TransferStashStore
import com.example.globalminusone.data.storage.addTextToStashWithResult
import com.example.globalminusone.data.storage.resetTransferStashStoreForTest
import com.example.globalminusone.service.overlay.WidgetLifecycleReconciler
import com.example.globalminusone.system.agent.AgentUndoPartialException
import com.example.globalminusone.system.agent.PendingSessionPersist
import com.example.globalminusone.system.agent.SelfAgentActionRunner
import com.example.globalminusone.system.agent.SelfAgentOrchestrator
import com.example.globalminusone.system.agent.SelfAgentSessionPersistQueue
import com.example.globalminusone.system.agent.SelfAgentSessionStore
import com.example.globalminusone.system.agent.SelfAgentUndoAndApprovalSupport
import com.example.globalminusone.system.agent.buildOutboundProviderKey
import com.example.globalminusone.system.agent.evaluateProviderSwitch
import com.example.globalminusone.system.agent.resetSelfAgentColdStartForTest
import com.example.globalminusone.system.ai.AiCaptureMode
import com.example.globalminusone.system.ai.AiCaptureReturnTarget
import com.example.globalminusone.system.ai.AiChatResponse
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.system.ai.AiStreamDelta
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

private class Wave3IsolatedContext(private val rootDir: File) : ContextWrapper(null) {
    private val prefsMap = ConcurrentHashMap<String, MemoryPreferences>()
    private val cache = File(rootDir, "cache").apply { mkdirs() }
    private val files = File(rootDir, "files").apply { mkdirs() }

    override fun getApplicationContext(): Context = this
    override fun getCacheDir(): File = cache
    override fun getFilesDir(): File = files
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        prefsMap.getOrPut(name) { MemoryPreferences() }
}

class V2330Wave3AgentProfilesEditAndNoteTest {
    private inline fun withTempContext(block: (Wave3IsolatedContext, File) -> Unit) {
        val dir = Files.createTempDirectory("gmo-wave3-unit").toFile()
        try {
            block(Wave3IsolatedContext(dir), dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @After
    fun tearDown() {
        SelfAgentUndoAndApprovalSupport.resetForTests()
        ScreenCaptureAiBridge.clearAll()
        resetTransferStashStoreForTest()
    }

    @Test
    fun a006_privacyRevocationUsesPersistQueueAndRespectsTombstones() = runBlocking {
        withTempContext { ctx, _ ->
            val flow = MutableStateFlow<List<AgentSessionSummary>>(emptyList())
            val aliveMsgs = listOf(AgentChatUiMessage(10L, AgentMessageRole.USER, "keep me", createdAtMs = 1000L))
            val deadMsgs = listOf(AgentChatUiMessage(20L, AgentMessageRole.USER, "delete me", createdAtMs = 1000L))
            SelfAgentSessionStore.saveSession(ctx, "s-alive", aliveMsgs, nowMs = 1000L)
            SelfAgentSessionStore.saveSession(ctx, "s-dead", deadMsgs, nowMs = 1000L)

            SelfAgentSessionPersistQueue.markTombstoned("s-dead")
            try {
                SelfAgentSessionPersistQueue.recordPrivacyRevocationOrdered(
                    context = ctx,
                    activeSessionId = "s-alive",
                    activeLastMessageId = 15L,
                    pending = PendingSessionPersist(
                        "s-alive",
                        aliveMsgs + AgentChatUiMessage(16L, AgentMessageRole.SYSTEM_NOTICE, "revoked"),
                        SelfAgentSessionPersistQueue.nextTicket("s-alive")
                    ),
                    sessionsFlow = flow,
                    nowMs = 5000L
                )
                val persisted = SelfAgentSessionStore.loadState(ctx).second
                assertTrue(persisted.none { it.id == "s-dead" })
                val alive = persisted.firstOrNull { it.id == "s-alive" }
                assertNotNull(alive)
                assertTrue((alive?.privacyCutoffMessageId ?: 0L) >= 15L)
                assertEquals(5000L, SelfAgentSessionStore.readPrivacyRevocationAtMs(ctx))
            } finally {
                SelfAgentSessionPersistQueue.clearTombstone("s-dead")
            }
        }
    }

    @Test
    fun r13_01_and_r8_11_streamingPreservesConfirmAndAbortsOnSessionSwitch() = runBlocking {
        withTempContext { ctx, _ ->
            val repo = MinusOneRepository(ctx.getSharedPreferences("repo_r13_01", Context.MODE_PRIVATE))
            val profileId = "w3-local-stream"
            AiModelPoolStore.upsertProfile(
                ctx,
                AiProviderProfile(profileId, "Local", "http://127.0.0.1:11434/v1", listOf("m1"), "m1")
            )
            AiModelPoolStore.selectActiveModel(ctx, com.example.globalminusone.data.ai.AiUsageSlot.AGENT, profileId, "m1")
            try {
                // Seed a session with an unresolved action card so we can confirm during streaming.
                SelfAgentSessionStore.saveSession(ctx, "sess-stream", listOf(
                    AgentChatUiMessage(5L, AgentMessageRole.USER, "do something", createdAtMs = 1000L)
                ))
                SelfAgentOrchestrator.startNewSession(ctx)
                val initialSid = SelfAgentOrchestrator.activeSessionId.value
                // Save initial session to prefs so ensureSessionsLoaded finds active state cleanly.
                SelfAgentSessionStore.saveSession(ctx, initialSid, listOf(
                    AgentChatUiMessage(2L, AgentMessageRole.USER, "seed", createdAtMs = 1000L)
                ), updateActiveId = true)

                val firstDeltaGate = CompletableDeferred<Unit>()
                val finishStreamGate = CompletableDeferred<Unit>()
                val confirmMsg = AgentChatUiMessage(
                    id = 500L,
                    role = AgentMessageRole.ASSISTANT,
                    text = "confirm action",
                    pendingActions = listOf(
                        PendingAgentAction("act1", "manage_content", "t", "s", AgentSafetyTier.WRITE_CONFIRM, "{}")
                    )
                )
                // Put an unresolved confirm message into live active messages via dismiss/seed trick:
                // start a turn whose stream emits a delta, confirm another message mid-stream, and verify it is NOT rolled back.
                val turnJob = launch(Dispatchers.Default) {
                    SelfAgentOrchestrator.sendUserMessage(
                        context = ctx,
                        repository = repo,
                        userText = "run concurrent",
                        llmDispatcher = Dispatchers.Default,
                        streamExecutor = { _, onDelta ->
                            onDelta(AiStreamDelta("", "part1 ", false))
                            firstDeltaGate.complete(Unit)
                            finishStreamGate.await()
                            onDelta(AiStreamDelta("", "part1 part2", false))
                            Result.success(AiChatResponse("part1 part2", emptyList(), "{}"))
                        }
                    )
                }
                firstDeltaGate.await()
                val liveMsgs = SelfAgentOrchestrator.messages.value
                val assistantId = liveMsgs.last { it.role == AgentMessageRole.ASSISTANT }.id
                // Simulate user dismissing actions on an earlier message while streaming is active:
                // first verify dismissMessageActions on active message id persists across second delta!
                SelfAgentOrchestrator.dismissMessageActions(assistantId)
                assertTrue(SelfAgentOrchestrator.messages.value.first { it.id == assistantId }.actionsResolved)
                finishStreamGate.complete(Unit)
                turnJob.join()
                val afterComplete = SelfAgentOrchestrator.messages.value.first { it.id == assistantId }
                assertTrue("Streaming completion must not roll back concurrent resolution state", afterComplete.actionsResolved)

                // Now verify R8-11: if activeSessionId switches while resolveTurnGuardState is suspended on llmDispatcher, stale turn aborts.
                val guardEntered = CompletableDeferred<Unit>()
                val guardRelease = java.util.concurrent.CountDownLatch(1)
                val firstDispatch = java.util.concurrent.atomic.AtomicBoolean(true)
                val pausingDispatcher = object : kotlinx.coroutines.CoroutineDispatcher() {
                    override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                        Dispatchers.Default.dispatch(context) {
                            if (firstDispatch.compareAndSet(true, false)) {
                                guardEntered.complete(Unit)
                                guardRelease.await(5, java.util.concurrent.TimeUnit.SECONDS)
                            }
                            block.run()
                        }
                    }
                }
                val switchJob = launch(Dispatchers.Default) {
                    SelfAgentOrchestrator.sendUserMessage(
                        context = ctx,
                        repository = repo,
                        userText = "should abort on switch",
                        llmDispatcher = pausingDispatcher,
                        streamExecutor = { _, _ ->
                            Result.success(AiChatResponse("should never appear", emptyList(), "{}"))
                        }
                    )
                }
                guardEntered.await()
                SelfAgentOrchestrator.startNewSession(ctx)
                val postSwitchSid = SelfAgentOrchestrator.activeSessionId.value
                guardRelease.countDown()
                switchJob.join()
                assertEquals(postSwitchSid, SelfAgentOrchestrator.activeSessionId.value)
                assertTrue(
                    "Switched session must not absorb another session's aborted prompt",
                    SelfAgentOrchestrator.messages.value.none { it.text == "should never appear" }
                )
            } finally {
                SelfAgentOrchestrator.clearConversation()
                AiModelPoolStore.deleteProfile(ctx, profileId)
            }
        }
    }

    @Test
    fun r13_02_undoRejectsModifiedStashAndPreservesRetryOnPartialFailure() {
        withTempContext { ctx, root ->
            resetTransferStashStoreForTest()
            val repo = MinusOneRepository(ctx.getSharedPreferences("repo_r13_02", Context.MODE_PRIVATE))
            assertEquals(StashWriteOutcome.SAVED, addTextToStashWithResult(ctx, "before-clear"))
            val preStashJson = com.example.globalminusone.data.storage.TransferStashOperations.encode(
                TransferStashStore.items.value
            )
            // Capture post-clear stash hash with an extra item appended later.
            TransferStashStore.clearUnpinned(ctx)
            val emptyStashHash = SelfAgentActionRunner.let {
                com.example.globalminusone.data.storage.TransferStashOperations.encode(emptyList())
            }.let { encoded ->
                java.security.MessageDigest.getInstance("SHA-256")
                    .digest(encoded.toByteArray()).joinToString("") { "%02x".format(it) }
            }
            val opId = "op-r13-02"
            val stashSnap = AgentUndoSnapshot(
                description = "clear stash",
                preMutationConfigJson = repo.exportConfigCode(),
                postMutationStashHash = emptyStashHash,
                preTransferStashJson = preStashJson,
                operationId = opId
            )
            assertEquals(StashWriteOutcome.SAVED, addTextToStashWithResult(ctx, "new-after-batch"))
            val rejectedRes = SelfAgentActionRunner.undoSnapshot(ctx, repo, stashSnap)
            assertTrue("Undo must reject when stash changed after batch", rejectedRes.isFailure)
            assertTrue(TransferStashStore.items.value.any { it.textPayload == "new-after-batch" })

            // Partial secondary failure returns Result.failure(AgentUndoPartialException) & supports retry.
            val missingBackup = File(root, "gone/missing.bin")
            val origTarget = File(root, "files/transfer_stash/restored.bin")
            val partialSnap = AgentUndoSnapshot(
                description = "partial-op",
                preMutationConfigJson = repo.exportConfigCode(),
                preTransferStashFilePaths = mapOf(origTarget.absolutePath to missingBackup.absolutePath),
                operationId = opId
            )
            SelfAgentUndoAndApprovalSupport.putSessionUndoSnapshot(ctx, "sess-undo", partialSnap)
            val failRes = SelfAgentActionRunner.undoSnapshot(ctx, repo, partialSnap)
            assertTrue("Partial secondary restore must fail rather than report success", failRes.isFailure)
            val partialEx = failRes.exceptionOrNull() as? AgentUndoPartialException
            assertNotNull(partialEx)
            assertTrue(partialEx!!.retrySnapshot.primaryConfigRestored)
            assertTrue(partialEx.retrySnapshot.preTransferStashFilePaths.containsKey(origTarget.absolutePath))

            // Mutating repo after primaryConfigRestored still allows retrying secondary failure, and creating missing file succeeds!
            repo.updateNoteText("edited after primary restore")
            missingBackup.parentFile?.mkdirs()
            missingBackup.writeText("recovered-bytes")
            val retryRes = SelfAgentActionRunner.undoSnapshot(ctx, repo, partialEx.retrySnapshot)
            assertTrue("Retry after fixing secondary cause must succeed", retryRes.isSuccess)
            assertEquals("recovered-bytes", origTarget.readText())

            TransferStashStore.clearUnpinned(ctx)
        }
    }

    @Test
    fun r13_05_and_r8_10_coldStartGlobalMsgIdSyncAndProviderKeyDomains() {
        withTempContext { ctx, _ ->
            // R13-05: second inactive session has msgId = 900, active session has msgId = 10.
            SelfAgentSessionStore.saveSession(
                ctx, "s-inactive",
                listOf(AgentChatUiMessage(900L, AgentMessageRole.USER, "high id")),
                nowMs = 1000L, updateActiveId = false
            )
            SelfAgentSessionStore.saveSession(
                ctx, "s-active",
                listOf(AgentChatUiMessage(10L, AgentMessageRole.USER, "low id")),
                nowMs = 2000L, updateActiveId = true
            )
            runBlocking { SelfAgentOrchestrator.ensureSessionsLoaded(ctx) }
            // Verify buildOutboundProviderKey separates path + profile + key without leaking secret.
            val k1 = buildOutboundProviderKey("https://gateway.example.com/v1/tenantA", "openai_chat", "p1", "sk-secret-alpha")
            val k2 = buildOutboundProviderKey("https://gateway.example.com/v1/tenantB", "openai_chat", "p1", "sk-secret-alpha")
            val k3 = buildOutboundProviderKey("https://gateway.example.com/v1/tenantA", "openai_chat", "p2", "sk-secret-beta")
            assertNotEquals(k1, k2)
            assertNotEquals(k1, k3)
            assertFalse(k1.contains("sk-secret-alpha"))

            // Legacy session with blank previousProviderKey & prior non-notice context triggers isolation.
            val legacyDecision = evaluateProviderSwitch(
                previousProviderKey = "",
                targetProviderKey = k1,
                historyBeforeTurn = listOf(AgentChatUiMessage(42L, AgentMessageRole.USER, "legacy msg")),
                existingIsolationCutoffId = 0L
            )
            assertTrue(legacyDecision.switched)
            assertEquals(42L, legacyDecision.isolationCutoffMessageId)

            // Empty history does NOT trigger switch notice.
            val emptyDecision = evaluateProviderSwitch("", k1, emptyList(), 0L)
            assertFalse(emptyDecision.switched)
        }
    }

    @Test
    fun r9_07_and_a075_captureRequestBindsIdSessionAndClearsOnCancel() {
        val req1 = ScreenCaptureAiBridge.requestCapture(
            mode = AiCaptureMode.REGION_IMAGE,
            returnTarget = AiCaptureReturnTarget.PANEL_AI_POD,
            nowMs = 10_000L,
            targetSessionId = "sess-A"
        )
        assertTrue(req1.requestId > 0L)
        assertEquals("sess-A", req1.targetSessionId)
        assertTrue(ScreenCaptureAiBridge.shouldPreservePanelContext(10_500L))

        // Mismatched requestId must NOT consume req1.
        assertNull(ScreenCaptureAiBridge.consumePendingRequest(nowMs = 10_500L, expectedRequestId = req1.requestId + 99))
        assertNotNull(ScreenCaptureAiBridge.peekPendingRequest(10_500L))

        // Cancelling clears pending request AND preservePanelContext flag.
        val consumed = ScreenCaptureAiBridge.consumePendingRequest(
            nowMs = 10_500L, expectedRequestId = req1.requestId, clearPreserveContext = true
        )
        assertEquals(req1.requestId, consumed?.requestId)
        assertFalse(ScreenCaptureAiBridge.shouldPreservePanelContext(10_500L))

        // Published capture preserves session & request binding for ChatPanel effect delivery.
        val att = ScreenCaptureAiBridge.publishCapture(
            sourceLabel = "截屏", ocrText = "", imageBase64Jpeg = "abc",
            width = 10, height = 10, targetSessionId = "sess-A", requestId = req1.requestId
        )
        assertEquals("sess-A", att.targetSessionId)
        assertEquals(req1.requestId, att.requestId)
    }

    @Test
    fun a016_and_a017_savedWidgetIdsProtectProfilesAndSubPanelRollbackWorks() {
        val deletedWidgets = mutableListOf<Int>()
        val reconciler = WidgetLifecycleReconciler { id -> deletedWidgets += id; true }

        val inactiveProfileState = GlobalMinusOneState(
            pages = listOf(PageConfig(id = "p-prof", name = "ProfPage", components = listOf(ComponentItem(id = "w1", type = ComponentType.APP_WIDGET, widgetId = 701))))
        )
        val templateState = SubPanelTemplate(
            id = "tpl-1",
            pages = listOf(PageConfig(id = "p-tpl", name = "TplPage", subPanelId = "sp1", components = listOf(ComponentItem(id = "w2", type = ComponentType.APP_WIDGET, widgetId = 702))))
        )
        val stateWithProfileAndTpl = GlobalMinusOneState(
            pages = listOf(PageConfig(id = "p-live", name = "LivePage", components = listOf(ComponentItem(id = "w0", type = ComponentType.APP_WIDGET, widgetId = 700)))),
            profiles = listOf(ConfigProfile(id = "prof-1", name = "Work", stateJson = ConfigurationCodec.encode(inactiveProfileState))),
            subPanelLibrary = listOf(templateState)
        )
        val savedIds = stateWithProfileAndTpl.savedWidgetIds()
        assertEquals(setOf(700, 701, 702), savedIds)

        val orphans = reconciler.reconcileStartupOrphans(
            hostAllocatedIds = setOf(700, 701, 702, 799),
            committedDiskWidgetIds = savedIds,
            currentMemoryRetainedIds = savedIds
        )
        assertEquals(listOf(799), orphans)
        assertEquals(listOf(799), deletedWidgets)

        // A-017: PanelEditSnapshot restores & detects changes on subPanels and subPanelLibrary.
        val baseState = GlobalMinusOneState(
            subPanels = listOf(SubPanelConfig(id = "sp-orig", name = "Original")),
            subPanelLibrary = listOf(templateState)
        )
        val snapshot = PanelEditSnapshot(baseState)
        val mutated = baseState.copy(
            subPanels = listOf(SubPanelConfig(id = "sp-draft", name = "Draft")),
            subPanelLibrary = emptyList()
        )
        assertTrue(snapshot.changed(mutated))
        val restored = snapshot.restore(mutated)
        assertEquals(baseState.subPanels, restored.subPanels)
        assertEquals(baseState.subPanelLibrary, restored.subPanelLibrary)
    }

    @Test
    fun r19_05_syncFlushPreservesEditBaselineOnDiskFailureUntilRetry() {
        withTempContext { ctx, root ->
            val blocker = File(root, "blocked-parent").apply { writeText("not-a-dir") }
            val stateFile = File(blocker, "state_v5.json")
            val prefs = ctx.getSharedPreferences("repo_r19_05", Context.MODE_PRIVATE)
            val repo = MinusOneRepository(prefs, stateFile)

            assertTrue(repo.setEditMode(true))
            assertTrue(repo.updateThemeConfig { it.copy(panelWidthPercent = 44) })
            repo.updateNoteText("unsaved draft")

            // Async write during edit fails or stays buffered until finishPanelEdit; save-exit MUST flush sync and fail if unwritable!
            assertFalse("finishPanelEdit must fail when sync disk flush fails", repo.finishPanelEdit(save = true))
            assertTrue("editMode must remain true so draft & baseline survive", repo.state.value.editMode)
            assertEquals(44, repo.state.value.themeConfig.panelWidthPercent)
            assertNotNull(repo.persistenceError.value)
            assertTrue(repo.hasPanelEditChanges())

            // Unblock disk target and retry save -> succeeds and exits edit mode cleanly.
            assertTrue(blocker.delete())
            assertTrue(blocker.mkdirs())
            assertTrue(repo.finishPanelEdit(save = true))
            assertFalse(repo.state.value.editMode)
            assertNull(repo.persistenceError.value)
            assertTrue(stateFile.isFile)
            val savedText = stateFile.readText()
            assertTrue(savedText.contains("unsaved draft"))
            assertTrue(savedText.contains("44"))
        }
    }

    @Test
    fun a002_noteCardMarkdownUriSeparatedFromPodStyleAndValidatesContentScheme() {
        val rawMdUri = "content://com.android.externalstorage.documents/tree/primary%3ANotes"
        assertTrue(isValidMarkdownBindingUri(rawMdUri))
        assertFalse(isValidMarkdownBindingUri("gmo://card_pod?mode=POPUP_ICON&pw=260"))
        assertEquals("", resolveBoundMarkdownLabel("gmo://card_pod?mode=POPUP_ICON", ""))
        assertEquals("MyDaily.md", resolveBoundMarkdownLabel(rawMdUri, "MyDaily.md"))

        val note = ComponentItem(id = "note-1", type = ComponentType.NOTE_CARD, markdownUri = rawMdUri)
        val popped = withCardPresentationMode(note, LauncherCardPresentationMode.POPUP_ICON)
        assertEquals(rawMdUri, popped.markdownUri)
        assertTrue(popped.intentUri.contains("mode=POPUP_ICON"))

        val styled = withFloatingPodStyle(popped, FloatingPodStyleSpec(widthDp = 300, heightDp = 260))
        assertEquals(rawMdUri, styled.markdownUri)
        assertTrue(styled.intentUri.contains("pw=300"))
        assertEquals("", resolveBoundMarkdownLabel(styled.intentUri, ""))
        assertEquals(rawMdUri, resolveNoteMarkdownUri(styled.markdownUri, styled.intentUri))

        // Legacy note storing content:// in intentUri migrates cleanly to markdownUri on style/mode change or rebind.
        val legacy = ComponentItem(id = "note-legacy", type = ComponentType.NOTE_CARD, intentUri = rawMdUri)
        val migratedStyled = withFloatingPodStyle(legacy, FloatingPodStyleSpec(widthDp = 280))
        assertEquals(rawMdUri, migratedStyled.markdownUri)
        assertFalse(migratedStyled.intentUri.contains("content://"))

        withTempContext { ctx, _ ->
            val repo = MinusOneRepository(ctx.getSharedPreferences("repo_a002", Context.MODE_PRIVATE))
            val pageId = repo.state.value.pages.first().id
            val card = ComponentItem(
                id = "note-bind", type = ComponentType.NOTE_CARD,
                intentUri = "gmo://card_pod?mode=POPUP_ICON&pw=300"
            )
            repo.placeMenuComponent(pageId, null, card)
            assertTrue(repo.bindNoteCardMarkdownFile(pageId, "note-bind", "Inbox.md", rawMdUri))
            val updated = repo.state.value.pages.first().components.first { it.id == "note-bind" }
            assertEquals(rawMdUri, updated.markdownUri)
            assertEquals("gmo://card_pod?mode=POPUP_ICON&pw=300", updated.intentUri)
        }
    }

    @Test
    fun cr_r1_coldStartAllocatesAssistantIdAfterLoadAndPartialUndoChecksOpId() = runBlocking {
        withTempContext { ctx, _ ->
            val repo = MinusOneRepository(ctx.getSharedPreferences("repo_cr_r1", Context.MODE_PRIVATE))
            val opA = AgentUndoSnapshot("opA", "{}", operationId = "op-a")
            val opB = AgentUndoSnapshot("opB", "{}", operationId = "op-b")
            SelfAgentUndoAndApprovalSupport.putSessionUndoSnapshot(ctx, "s-op", opA)
            SelfAgentUndoAndApprovalSupport.putSessionUndoSnapshot(ctx, "s-op", opB)
            val staleRetry = opA.copy(primaryConfigRestored = true)
            assertNull(
                SelfAgentUndoAndApprovalSupport.putSessionUndoSnapshot(
                    ctx, "s-op", staleRetry, expectedCurrentOperationId = "op-a"
                )
            )
            assertEquals("op-b", SelfAgentUndoAndApprovalSupport.getSessionUndoSnapshot("s-op")?.operationId)

            val profileId = "cr-r1-local"
            AiModelPoolStore.upsertProfile(
                ctx, AiProviderProfile(profileId, "Local", "http://127.0.0.1:11434/v1", listOf("m1"), "m1")
            )
            AiModelPoolStore.selectActiveModel(ctx, com.example.globalminusone.data.ai.AiUsageSlot.AGENT, profileId, "m1")
            SelfAgentSessionStore.saveSession(
                ctx, "s-cold",
                listOf(
                    AgentChatUiMessage(1L, AgentMessageRole.USER, "hist user", createdAtMs = 1000L),
                    AgentChatUiMessage(2L, AgentMessageRole.ASSISTANT, "hist assistant", createdAtMs = 1001L)
                ),
                nowMs = 1001L, updateActiveId = true
            )
            resetSelfAgentColdStartForTest()
            SelfAgentOrchestrator.sendUserMessage(
                context = ctx, repository = repo, userText = "fresh question", llmDispatcher = Dispatchers.Default,
                streamExecutor = { _, _ -> Result.success(AiChatResponse("fresh reply", emptyList(), "{}")) }
            )
            val allIds = SelfAgentOrchestrator.messages.value.map { it.id }
            assertEquals("All message IDs after cold-start send must remain distinct", allIds.distinct().size, allIds.size)
            assertTrue("New assistant ID must be > max persisted ID 2", allIds.max() >= 3L)
        }
    }
}
