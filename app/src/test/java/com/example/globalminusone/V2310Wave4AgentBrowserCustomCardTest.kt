package com.example.globalminusone

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.example.globalminusone.browser.BrowserDataClearStatus
import com.example.globalminusone.browser.BrowserDataCleaner
import com.example.globalminusone.browser.shouldRequireExternalOpenPrivacyConfirm
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.agent.AgentUndoSnapshot
import com.example.globalminusone.data.ai.AiModelPoolConfig
import com.example.globalminusone.data.ai.AiModelPoolPolicy
import com.example.globalminusone.data.ai.AiPriceConfidence
import com.example.globalminusone.data.ai.AiPricingCatalog
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiTokenUsage
import com.example.globalminusone.data.ai.AiUsageBucket
import com.example.globalminusone.data.ai.AiUsageLedgerSnapshot
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardPermission
import com.example.globalminusone.data.customcard.CustomCardStoreRegistry
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.inspectImportTransition
import com.example.globalminusone.system.agent.ARG_RESOLVED_PAGE_ID
import com.example.globalminusone.system.agent.ARG_RESOLVED_TARGET_PAGE_ID
import com.example.globalminusone.system.agent.AgentStreamConfig
import com.example.globalminusone.system.agent.SelfAgentLayoutExtraExecutors
import com.example.globalminusone.system.agent.SelfAgentUndoAndApprovalSupport
import com.example.globalminusone.system.agent.SelfAgentWriteTools
import com.example.globalminusone.system.agent.runStreamingAgentLoop
import com.example.globalminusone.system.ai.AiChatMessage
import com.example.globalminusone.system.ai.AiChatRequest
import com.example.globalminusone.system.ai.AiChatResponse
import com.example.globalminusone.system.ai.AiClientCompatPolicy
import com.example.globalminusone.system.ai.AiUsageParser
import com.example.globalminusone.system.ai.AiUsageStatsStore
import com.example.globalminusone.system.customcard.CustomCardHostGateway
import com.example.globalminusone.system.customcard.CustomCardImageLoader
import com.example.globalminusone.system.customcard.DeclarativeHostActionExecutor
import com.example.globalminusone.ui.panel.customcard.CustomCardSlotState
import com.example.globalminusone.ui.panel.customcard.DeclarativeLifecycleCoordinator
import com.example.globalminusone.ui.panel.customcard.buildDeclarativeHostCallbacks
import com.example.globalminusone.ui.panel.customcard.openCustomCardPanelPage
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.StringReader
import java.nio.file.Files

class V2310Wave4AgentBrowserCustomCardTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private inline fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("gmo-wave4-test").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun stubContext(cacheDir: File, filesDir: File): Context = object : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getCacheDir(): File = cacheDir
        override fun getFilesDir(): File = filesDir
    }

    @Test
    fun d1_1_perSessionUndoSnapshotsIsolateStashDirsAndReportPartialRestore() = withTempDir { root ->
        SelfAgentUndoAndApprovalSupport.resetForTests()
        val ctx = stubContext(File(root, "cache").apply { mkdirs() }, File(root, "files").apply { mkdirs() })
        val opA = "op-session-a"
        val opB = "op-session-b"
        val dirA = SelfAgentUndoAndApprovalSupport.undoStashDirForOperation(ctx, opA).apply { mkdirs() }
        val dirB = SelfAgentUndoAndApprovalSupport.undoStashDirForOperation(ctx, opB).apply { mkdirs() }
        val fileA = File(dirA, "attA.bin").apply { writeText("payload-a") }
        val fileB = File(dirB, "attB.bin").apply { writeText("payload-b") }

        SelfAgentUndoAndApprovalSupport.putSessionUndoSnapshot(ctx, "sess-A", AgentUndoSnapshot("A", "{}", operationId = opA))
        SelfAgentUndoAndApprovalSupport.putSessionUndoSnapshot(ctx, "sess-B", AgentUndoSnapshot("B", "{}", operationId = opB))

        // Both sessions keep their snapshots and isolated stash directories independently.
        assertEquals(opA, SelfAgentUndoAndApprovalSupport.getSessionUndoSnapshot("sess-A")?.operationId)
        assertEquals(opB, SelfAgentUndoAndApprovalSupport.getSessionUndoSnapshot("sess-B")?.operationId)
        assertTrue(fileA.isFile && fileB.isFile)

        // Removing sess-B only removes opB's stash dir, keeping opA intact.
        SelfAgentUndoAndApprovalSupport.removeSessionUndoSnapshot(ctx, "sess-B")
        assertNull(SelfAgentUndoAndApprovalSupport.getSessionUndoSnapshot("sess-B"))
        assertFalse(fileB.exists())
        assertTrue(fileA.isFile)

        // Missing backup file must be explicitly reported as partial failure instead of silent success.
        val missingSnap = AgentUndoSnapshot(
            description = "missing-backup",
            preMutationConfigJson = "{}",
            preTransferStashFilePaths = mapOf(File(root, "orig/missing.bin").absolutePath to File(dirA, "gone.bin").absolutePath),
            operationId = opA
        )
        val report = SelfAgentUndoAndApprovalSupport.restoreSecondaryUndoState(ctx, missingSnap)
        assertFalse(report.isComplete)
        assertTrue(report.failedItems.any { it.contains("missing.bin") })
        SelfAgentUndoAndApprovalSupport.resetForTests()
    }

    @Test
    fun d1_2_approvedLayoutActionsBindStablePageIdsAndReorderAtomically() = withTempDir { root ->
        val repo = MinusOneRepository(Wave4MemoryPreferences())
        val p1Idx = repo.addPage(PageLayoutType.GRID, name = "第二页")
        val p2Idx = repo.addPage(PageLayoutType.GRID, name = "第三页")
        val p1Id = repo.state.value.pages[p1Idx].id
        val p2Id = repo.state.value.pages[p2Idx].id

        // Stage moving card from p0 to targetPageIndex = p2Idx (bound to p2Id) and reordering p2 -> index 0.
        val card = ComponentItem(type = ComponentType.SWITCH_WIFI, title = "WiFi")
        repo.addComponentToPage(0, card)
        val moveStaged = SelfAgentWriteTools.stageWriteAction(
            root, repo, AgentToolRegistry.TOOL_UPDATE_LAYOUT,
            buildJsonObject {
                put("operation", "move_card")
                put("cardId", card.id)
                put("targetPageIndex", p2Idx)
            }
        ).pendingAction!!
        val moveArgs = json.parseToJsonElement(moveStaged.argumentsJson).jsonObject
        assertEquals(p2Id, moveArgs[ARG_RESOLVED_TARGET_PAGE_ID]?.jsonPrimitive?.content)

        val deleteStaged = SelfAgentWriteTools.stageWriteAction(
            root, repo, AgentToolRegistry.TOOL_DELETE_ITEM,
            buildJsonObject { put("target", "page"); put("pageIndex", p1Idx) }
        ).pendingAction!!
        val delArgs = json.parseToJsonElement(deleteStaged.argumentsJson).jsonObject
        assertEquals(p1Id, delArgs[ARG_RESOLVED_PAGE_ID]?.jsonPrimitive?.content)

        // Reorder p2 -> index 0 in ONE atomic movePage call; p1 shifts right by 1!
        val reorderStaged = SelfAgentWriteTools.stageWriteAction(
            root, repo, AgentToolRegistry.TOOL_UPDATE_LAYOUT,
            buildJsonObject { put("operation", "reorder_page"); put("pageIndex", p2Idx); put("targetPageIndex", 0) }
        ).pendingAction!!
        val reorderArgs = json.parseToJsonElement(reorderStaged.argumentsJson).jsonObject
        assertEquals(p2Id, reorderArgs[ARG_RESOLVED_PAGE_ID]?.jsonPrimitive?.content)
        SelfAgentLayoutExtraExecutors.execReorderPage(repo, reorderArgs)
        assertEquals(p2Id, repo.state.value.pages.first().id)

        // Executing move_card after reorder still delivers the card to bound p2Id (now at index 0), not shifted p2Idx!
        SelfAgentLayoutExtraExecutors.execMoveCard(repo, moveArgs)
        assertTrue(repo.state.value.pages[0].components.any { it.id == card.id })

        // Resolving bound delete page after deletion fails cleanly instead of deleting a neighbor page.
        assertTrue(repo.deletePage(repo.state.value.pages.indexOfFirst { it.id == p1Id }))
        val err = runCatching { SelfAgentUndoAndApprovalSupport.resolveBoundPageIndex(repo, delArgs) }.exceptionOrNull()
        assertNotNull(err)
    }

    @Test
    fun d1_3_privacyRevocationCutoffExcludesPreRevocationHistoryFromNextTurn() = runBlocking {
        val repo = MinusOneRepository(Wave4MemoryPreferences())
        val profile = AiProviderProfile(id = "p1", name = "Test", baseUrl = "https://api.example.com/v1", supportsTools = false)
        var capturedRequest: AiChatRequest? = null
        val history = listOf(
            AgentChatUiMessage(id = 10L, role = AgentMessageRole.USER, text = "读取我的隐私便签"),
            AgentChatUiMessage(id = 11L, role = AgentMessageRole.ASSISTANT, text = "便签秘密：SECRET_TOKEN_999"),
            AgentChatUiMessage(id = 12L, role = AgentMessageRole.SYSTEM_NOTICE, text = "已撤权"),
            AgentChatUiMessage(id = 13L, role = AgentMessageRole.USER, text = "帮我总结天气"),
            AgentChatUiMessage(id = 14L, role = AgentMessageRole.ASSISTANT, text = "", isStreaming = true)
        )
        val cfg = AgentStreamConfig(
            context = null, repo = repo, privacy = AgentPrivacySettings(),
            profile = profile, model = "gpt-4o-mini", apiKey = "k",
            latestUserText = "帮我总结天气", attachment = null,
            historyCutoffMessageId = 11L
        )
        runStreamingAgentLoop(cfg, assistantId = 14L, historySnapshot = history, streamExecutor = { req, _ ->
            capturedRequest = req
            Result.success(AiChatResponse("好的", emptyList(), "{}"))
        }) { _, _ -> }

        val sentTexts = capturedRequest?.messages.orEmpty().map { it.text }
        assertTrue(sentTexts.none { it.contains("SECRET_TOKEN_999") })
        assertTrue(sentTexts.any { it.contains("帮我总结天气") })
    }

    @Test
    fun d1_4_compatPolicyCaseSensitivityBoundedSseAndTruncatedReasoningEstimate() {
        AiClientCompatPolicy.resetForTests()
        // Generic unknown field without stream_options/include_usage must NOT trigger stream_options retry.
        assertFalse(AiClientCompatPolicy.shouldRetryWithoutStreamOptions(IllegalStateException("HTTP 400: unknown field tools")))
        assertTrue(AiClientCompatPolicy.shouldRetryWithoutStreamOptions(IllegalStateException("HTTP 400: unknown field stream_options")))
        assertTrue(AiClientCompatPolicy.shouldRetryWithoutStreamOptions(IllegalStateException("HTTP 422: extra_forbidden include_usage")))

        // Case-sensitive model IDs must not collide in stream_options cache.
        AiClientCompatPolicy.markStreamOptionsUnsupported("https://api.example.com/v1", "Vendor/Model-A")
        assertFalse(AiClientCompatPolicy.shouldSendStreamOptions("https://api.example.com/v1", "Vendor/Model-A"))
        assertTrue(AiClientCompatPolicy.shouldSendStreamOptions("https://api.example.com/v1", "vendor/model-a"))

        // Bounded SSE reader rejects oversized single line during read before full allocation.
        val oversized = "data: " + "x".repeat(200)
        val overflow = runCatching {
            AiClientCompatPolicy.readBoundedSseLine(StringReader(oversized), remainingTotalChars = 100, maxLineChars = 100)
        }.exceptionOrNull()
        assertNotNull(overflow)
        assertEquals("data: ok", AiClientCompatPolicy.readBoundedSseLine(StringReader("data: ok\r\n"), 100))

        // Reasoning token estimate matches 16,000-char sanitized payload, not raw 24,000-char reasoning.
        val hugeReasoning = "a".repeat(24_000)
        val est = AiUsageParser.estimateUsageForRequest(
            messages = listOf(AiChatMessage("assistant", "ok", reasoningContent = hugeReasoning)),
            reasoning = "", answer = "done", model = "deepseek-reasoner"
        )
        assertTrue("Expected truncated prompt estimate <= 4200, got ${est.promptTokens}", est.promptTokens <= 4_200)
        AiClientCompatPolicy.resetForTests()
    }

    @Test
    fun d1_5_unknownPricingNotShownAsZeroAndRemoteOllamaNotFree() {
        val remoteOllama = AiProviderProfile(id = "r1", name = "Ollama Cloud Proxy", baseUrl = "https://ollama.example.com/v1")
        val localOllama = AiProviderProfile(id = "l1", name = "Local", baseUrl = "http://127.0.0.1:11434/v1")
        val usage = AiTokenUsage(promptTokens = 1_000, completionTokens = 500, totalTokens = 1_500)

        val remoteCost = AiPricingCatalog.computeCost(remoteOllama, "my-custom-model-v9", usage)
        assertEquals(AiPriceConfidence.UNKNOWN, remoteCost.priceConfidence)
        assertEquals(0.0, remoteCost.totalCost, 0.0001)

        val localCost = AiPricingCatalog.computeCost(localOllama, "my-custom-model-v9", usage)
        assertEquals(AiPriceConfidence.LOCAL_FREE, localCost.priceConfidence)

        val unknownBucket = AiUsageBucket(requestCount = 2, totalTokens = 3000, unknownPriceRequests = 2)
        assertEquals("单价未知", AiPricingCatalog.formatBucketCost(unknownBucket))

        val freeBucket = AiUsageBucket(requestCount = 1, totalTokens = 1500, freeRequests = 1)
        assertEquals("本地免费", AiPricingCatalog.formatBucketCost(freeBucket))

        val compact = AiUsageParser.formatCompactMessageUsage(usage, 0.0, "¥", costEstimated = true, costUnknown = true)
        assertTrue(compact.contains("费用未知"))
        assertFalse(compact.contains("¥0"))
    }

    @Test
    fun d1_6_usageEvalSlotTracksSeparatelyFromAgentChat() {
        val prof = AiProviderProfile(id = "ds", name = "DeepSeek", baseUrl = "https://api.deepseek.com/v1", selectedModel = "deepseek-chat")
        val pool = AiModelPoolConfig(profiles = listOf(prof), activeAgentProfileId = "ds", activeAgentModel = "deepseek-chat")
        assertEquals("deepseek-chat", AiModelPoolPolicy.resolveActiveTarget(pool, AiUsageSlot.USAGE_EVAL)?.model)

        val usage = AiTokenUsage(promptTokens = 400, completionTokens = 100, totalTokens = 500)
        val cost = AiPricingCatalog.computeCost(prof, "deepseek-chat", usage)
        val snap = AiUsageStatsStore.applyUsageToLedger(
            AiUsageLedgerSnapshot(), AiUsageSlot.USAGE_EVAL, "DeepSeek", "deepseek-chat", usage, cost, "2026-12-06", "2026-12"
        )
        assertEquals(1, snap.bySlot[AiUsageSlot.USAGE_EVAL.name]?.requestCount)
        assertNull(snap.bySlot[AiUsageSlot.AGENT.name])
    }

    @Test
    fun d1_7_and_d1_8_browserClearDataReceiptsAndPrivateExternalOpenGuard() {
        var r1: BrowserDataClearStatus? = null
        BrowserDataCleaner.clearBrowserWebData(
            hasWebView = true, clearCacheAction = {}, clearFormDataAction = {},
            removeCookiesAsync = { cb -> cb(true) }, flushCookies = {}
        ) { r1 = it.status }
        assertEquals(BrowserDataClearStatus.COMPLETED, r1)

        var r2: BrowserDataClearStatus? = null
        BrowserDataCleaner.clearBrowserWebData(
            hasWebView = true, clearCacheAction = {}, clearFormDataAction = {},
            removeCookiesAsync = { cb -> cb(false) }, flushCookies = {}
        ) { r2 = it.status }
        assertEquals(BrowserDataClearStatus.COMPLETED_NO_COOKIES, r2)

        var r3: BrowserDataClearStatus? = null
        BrowserDataCleaner.clearBrowserWebData(
            hasWebView = false, clearCacheAction = {}, clearFormDataAction = {},
            removeCookiesAsync = { cb -> cb(true) }, flushCookies = {}
        ) { r3 = it.status }
        assertEquals(BrowserDataClearStatus.PARTIAL_NO_WEBVIEW, r3)

        var r4: BrowserDataClearStatus? = null
        BrowserDataCleaner.clearBrowserWebData(
            hasWebView = true, clearCacheAction = { error("boom") }, clearFormDataAction = {},
            removeCookiesAsync = { cb -> cb(true) }, flushCookies = {}
        ) { r4 = it.status }
        assertEquals(BrowserDataClearStatus.FAILED, r4)

        assertTrue(shouldRequireExternalOpenPrivacyConfirm(privateMode = true, url = "https://example.com/secret"))
        assertFalse(shouldRequireExternalOpenPrivacyConfirm(privateMode = false, url = "https://example.com/secret"))
        assertFalse(shouldRequireExternalOpenPrivacyConfirm(privateMode = true, url = "about:blank"))
    }

    @Test
    fun d2_1_publisherChangeIsolatesPrivateStorageAndRevokesSensitivePerms() = withTempDir { filesDir ->
        val store = CustomCardPackageStore.forAppFilesDir(filesDir)
        val cardA = """
            {"manifest":{"schemaVersion":1,"id":"user.pub.guard","name":"Card A","version":"1.0.0","author":"Alice",
              "runtime":"DECLARATIVE","entry":"card.json","permissions":["storage"]},
             "spec":{"body":[{"type":"text","text":"A"}]}}
        """.trimIndent().toByteArray(Charsets.UTF_8)
        store.commitImport(store.inspectPackage(cardA, "a.gmocard.json").getOrThrow()).getOrThrow()
        store.writeStorage("user.pub.guard", mapOf("secret" to "alice-private")).getOrThrow()

        // Same publisher upgrade preserves storage; simulate prior user disable + explicit storage revocation.
        val cardA2 = """
            {"manifest":{"schemaVersion":1,"id":"user.pub.guard","name":"Card A2","version":"1.1.0","author":"Alice",
              "runtime":"DECLARATIVE","entry":"card.json","permissions":["storage"]},
             "spec":{"body":[{"type":"text","text":"A2"}]}}
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val sameStaged = store.inspectPackage(cardA2, "a2.gmocard.json").getOrThrow()
        assertFalse(store.inspectImportTransition(sameStaged).isPublisherChanged)
        store.commitImport(sameStaged).getOrThrow()
        assertEquals("alice-private", store.readStorage("user.pub.guard")["secret"])
        assertTrue(store.setEnabled("user.pub.guard", false))
        assertTrue(store.updateInstallMeta("user.pub.guard") { it.copy(revokedPermissions = listOf("storage")) })

        // Different publisher with same ID isolates old storage, auto-revokes sensitive perms,
        // and preserves existing disabled state + prior user revocations.
        val cardB = """
            {"manifest":{"schemaVersion":1,"id":"user.pub.guard","name":"Card B","version":"2.0.0","author":"Mallory",
              "runtime":"DECLARATIVE","entry":"card.json","permissions":["storage","clipboard.read"]},
             "spec":{"body":[{"type":"text","text":"B"}]}}
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val diffStaged = store.inspectPackage(cardB, "b.gmocard.json").getOrThrow()
        val inspection = store.inspectImportTransition(diffStaged)
        assertTrue(inspection.isPublisherChanged)
        assertTrue(inspection.willIsolatePreviousStorage)
        assertTrue("clipboard.read" in inspection.newlyRequestedPermissions)

        val installedB = store.commitImport(diffStaged).getOrThrow()
        assertTrue(store.readStorage("user.pub.guard").isEmpty())
        assertFalse(installedB.meta.enabled)
        assertTrue("storage" in installedB.meta.revokedPermissions)
        assertTrue("clipboard.read" in installedB.meta.revokedPermissions)
        assertFalse("clipboard.read" in installedB.meta.grantedPermissionsSnapshot)
        assertFalse(CustomCardPermission.CLIPBOARD_READ in installedB.effectivePermissions())
    }

    @Test
    fun d2_2_storageMutationPublishesPerCardRevisionAndMidChainGuardAborts() = runBlocking {
        withTempDir { filesDir ->
            val store = CustomCardPackageStore.forAppFilesDir(filesDir)
            val cardJson = """
                {"manifest":{"schemaVersion":1,"id":"user.rev.guard","name":"Rev","version":"1.0.0","author":"Dev",
                  "runtime":"DECLARATIVE","entry":"card.json","permissions":["storage"]},
                 "spec":{"body":[{"type":"text","text":"ok"}]}}
            """.trimIndent().toByteArray(Charsets.UTF_8)
            val installed = store.commitImport(store.inspectPackage(cardJson, "rev.gmocard.json").getOrThrow()).getOrThrow()
            val beforeStorageRev = CustomCardStoreRegistry.storageRevisions.value["user.rev.guard"] ?: 0L
            store.writeStorage("user.rev.guard", mapOf("k" to "1")).getOrThrow()
            val afterStorageRev = CustomCardStoreRegistry.storageRevisions.value["user.rev.guard"] ?: 0L
            assertTrue(afterStorageRev > beforeStorageRev)

            val ctx = stubContext(File(filesDir, "c"), filesDir)
            var guardCalls = 0
            val result = CustomCardHostGateway.executeActionChain(
                context = ctx,
                store = store,
                manifest = installed.manifest,
                actions = listOf(
                    DeclarativeAction(type = "storage_set", key = "step1", value = "ok"),
                    DeclarativeAction(type = "storage_set", key = "step2", value = "should-not-write")
                ),
                evalCtx = DeclarativeEvalContext(),
                manifestGuard = {
                    guardCalls++
                    if (guardCalls >= 2) error("卡片版本或权限已变更")
                    installed.manifest
                }
            )
            assertTrue(result.isFailure)
            assertEquals("ok", store.readStorage("user.rev.guard")["step1"])
            assertNull(store.readStorage("user.rev.guard")["step2"])
        }
    }

    @Test
    fun d2_3_imageSampleSizeTightens2047PxPreScaleAllocation() {
        assertEquals(2, CustomCardImageLoader.computeSafeImageSampleSize(2047, 2047))
        assertEquals(1, CustomCardImageLoader.computeSafeImageSampleSize(1024, 1024))
        assertEquals(4, CustomCardImageLoader.computeSafeImageSampleSize(4096, 2048))
        assertNull(CustomCardImageLoader.computeSafeImageSampleSize(9000, 100))
    }

    @Test
    fun d2_4_storageRemoveAtStrictIndexVsListRemoveStrictValue() = withTempDir { filesDir ->
        val store = CustomCardPackageStore.forAppFilesDir(filesDir)
        val cardJson = """
            {"manifest":{"schemaVersion":1,"id":"user.list.sep","name":"Sep","version":"1.0.0",
              "runtime":"DECLARATIVE","entry":"card.json","permissions":["storage"]},
             "spec":{"body":[{"type":"text","text":"ok"}]}}
        """.trimIndent().toByteArray(Charsets.UTF_8)
        store.commitImport(store.inspectPackage(cardJson, "sep.gmocard.json").getOrThrow()).getOrThrow()
        store.writeStorage("user.list.sep", mapOf("items" to "[\"first\",\"0\"]")).getOrThrow()
        val perms = setOf(CustomCardPermission.STORAGE)

        // storage_remove_at value="0" MUST remove index 0 ("first"), leaving ["0"]!
        val afterAt = DeclarativeHostActionExecutor.tryExecuteExtendedAction(
            null, store, "user.list.sep", perms,
            DeclarativeAction(type = "storage_remove_at", key = "items", value = "0"),
            DeclarativeEvalContext(), null
        )
        assertEquals("[\"0\"]", afterAt?.updatedStorage?.get("items"))

        // Out-of-bounds storage_remove_at MUST fail explicitly instead of silently succeeding.
        assertTrue(
            runCatching {
                DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                    null, store, "user.list.sep", perms,
                    DeclarativeAction(type = "storage_remove_at", key = "items", value = "9"),
                    DeclarativeEvalContext(), null
                )
            }.isFailure
        )

        // targetMode="value" must NOT fall back to index and must fail if absent.
        assertTrue(
            runCatching {
                DeclarativeHostActionExecutor.tryExecuteExtendedAction(
                    null, store, "user.list.sep", perms,
                    DeclarativeAction(type = "storage_list_remove", key = "items", value = "missing", targetMode = "value"),
                    DeclarativeEvalContext(), null
                )
            }.isFailure
        )
    }

    @Test
    fun d2_5_lifecycleCoordinatorOrdersOnMountStrictlyBeforeOnPanelOpen() = runBlocking {
        val slot = CustomCardSlotState(emptyMap())
        val trace = mutableListOf<String>()
        val mountActions = listOf(DeclarativeAction(type = "toast", message = "mount"))
        val openActions = listOf(DeclarativeAction(type = "toast", message = "open"))

        // Before initialDataReady, neither runs.
        DeclarativeLifecycleCoordinator.runOrderedLifecycleStep(
            panelActive = true, initialDataReady = false,
            onMountActions = mountActions, onPanelOpenActions = openActions, slotState = slot
        ) { trace += it.first().message }
        assertTrue(trace.isEmpty())

        // On ready + active, onMount completes BEFORE onPanelOpen starts.
        DeclarativeLifecycleCoordinator.runOrderedLifecycleStep(
            panelActive = true, initialDataReady = true,
            onMountActions = mountActions, onPanelOpenActions = openActions, slotState = slot
        ) { actions ->
            if (actions.first().message == "mount") delay(15L)
            trace += actions.first().message
        }
        assertEquals(listOf("mount", "open"), trace)

        // Close and reopen: onMount does NOT repeat, onPanelOpen fires again.
        DeclarativeLifecycleCoordinator.runOrderedLifecycleStep(
            panelActive = false, initialDataReady = true,
            onMountActions = mountActions, onPanelOpenActions = openActions, slotState = slot
        ) { trace += it.first().message }
        DeclarativeLifecycleCoordinator.runOrderedLifecycleStep(
            panelActive = true, initialDataReady = true,
            onMountActions = mountActions, onPanelOpenActions = openActions, slotState = slot
        ) { trace += it.first().message }
        assertEquals(listOf("mount", "open", "open"), trace)
    }

    @Test
    fun d2_6_hostCallbacksReturnHonestReceiptsAndRejectDuplicatePageNames() {
        val prefs = Wave4MemoryPreferences()
        val repo = MinusOneRepository(prefs)
        repo.addPage(PageLayoutType.GRID, name = "工作")
        val dup2Idx = repo.addPage(PageLayoutType.GRID, name = "工作")
        val dup2Id = repo.state.value.pages[dup2Idx].id

        // Ambiguous duplicate page name is rejected; stable page ID succeeds!
        assertFalse(openCustomCardPanelPage(repo, "工作"))
        assertTrue(openCustomCardPanelPage(repo, dup2Id))
        assertEquals(dup2Idx, repo.state.value.currentPageIndex)

        val callbacks = buildDeclarativeHostCallbacks(repo)
        assertFalse(callbacks.addTodo("   "))
        assertTrue(callbacks.addTodo("买牛奶"))
        val todoId = repo.state.value.todos.first().id
        assertTrue(callbacks.toggleTodo(todoId))
        assertFalse(callbacks.toggleTodo("non-existent"))

        // When persistence write throws, host receipt must return false instead of lying true.
        prefs.throwOnWrite = true
        assertFalse(callbacks.writeNoteText("failing-note"))
        assertFalse(callbacks.addTodo("failing-todo"))
    }
}

private class Wave4MemoryPreferences : SharedPreferences {
    private val map = LinkedHashMap<String, Any?>()
    var throwOnWrite: Boolean = false

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(map)
    override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
    override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
    override fun contains(key: String?): Boolean = map.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, Any?>()
        private var clearAll = false
        override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
        override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values }
        override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
        override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
        override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
        override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
        override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
        override fun clear() = apply { clearAll = true }
        override fun commit(): Boolean = !throwOnWrite && applyInternal()
        override fun apply() {
            if (throwOnWrite) throw IllegalStateException("Simulated write failure")
            applyInternal()
        }
        private fun applyInternal(): Boolean {
            if (clearAll) map.clear()
            pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
            return true
        }
    }
}
