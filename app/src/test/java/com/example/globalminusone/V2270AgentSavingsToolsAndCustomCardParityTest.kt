package com.example.globalminusone

import androidx.compose.ui.layout.ContentScale
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.FileBrowserConfig
import com.example.globalminusone.data.FileBrowserRoot
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TodoItem
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.agent.AppSettingsDictionary
import com.example.globalminusone.data.ai.AiPricingCatalog
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiTokenUsage
import com.example.globalminusone.data.ai.AiUsageLedgerSnapshot
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.backup.BackupExportMode
import com.example.globalminusone.data.backup.CustomCardBackupCodec
import com.example.globalminusone.data.backup.CustomCardBackupState
import com.example.globalminusone.data.backup.DecodedNativeBackup
import com.example.globalminusone.data.backup.NativeBackupCodec
import com.example.globalminusone.data.backup.NativeBackupPayload
import com.example.globalminusone.data.backup.scopeStateForExport
import com.example.globalminusone.data.customcard.CustomCardManifest
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.CustomCardRuntime
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeCardSpec
import com.example.globalminusone.data.customcard.DeclarativeHttpSource
import com.example.globalminusone.data.customcard.DeclarativeNode
import com.example.globalminusone.data.customcard.DeclarativeSpecValidator
import com.example.globalminusone.data.operations.findComponent
import com.example.globalminusone.data.policy.ScenarioRuntimeSignals
import com.example.globalminusone.data.policy.ScenarioSystemCondition
import com.example.globalminusone.data.policy.ScenarioTriggerProtection
import com.example.globalminusone.data.policy.SuspensionBallInteractionMode
import com.example.globalminusone.data.policy.hasActiveConditionalScenarioRules
import com.example.globalminusone.data.storage.TransferStashItem
import com.example.globalminusone.data.storage.TransferStashKind
import com.example.globalminusone.data.storage.TransferStashOperations
import com.example.globalminusone.service.overlay.OverlayVisibilityPolicy
import com.example.globalminusone.service.overlay.ScenarioAdjustmentTracker
import com.example.globalminusone.service.overlay.isImmediateSingleTapBallMode
import com.example.globalminusone.system.agent.AgentStreamConfig
import com.example.globalminusone.system.agent.SelfAgentContextOptimizer
import com.example.globalminusone.system.agent.SelfAgentLayoutExtraExecutors
import com.example.globalminusone.system.agent.SelfAgentWriteTools
import com.example.globalminusone.system.agent.runStreamingAgentLoop
import com.example.globalminusone.system.ai.AiCaptureMode
import com.example.globalminusone.system.ai.AiCaptureReturnTarget
import com.example.globalminusone.system.ai.AiChatMessage
import com.example.globalminusone.system.ai.AiChatResponse
import com.example.globalminusone.system.ai.AiToolCallChunk
import com.example.globalminusone.system.ai.AiClientCompatPolicy
import com.example.globalminusone.system.ai.AiUsageParser
import com.example.globalminusone.system.ai.AiUsageStatsStore
import com.example.globalminusone.system.ai.CapturedScreenAttachment
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.system.customcard.CustomCardBridgeGuard
import com.example.globalminusone.system.customcard.CustomCardImageLoader
import com.example.globalminusone.system.customcard.CustomCardNetworkSecurity
import com.example.globalminusone.system.customcard.CustomCardWebBridgeHandler
import com.example.globalminusone.system.customcard.CustomCardWebSecurity
import com.example.globalminusone.system.customcard.DeclarativeHostActionExecutor
import com.example.globalminusone.system.customcard.WebCardHostCallbacks
import com.example.globalminusone.system.customcard.WebCardThemeTokens
import com.example.globalminusone.system.isSensitiveClipDescription
import com.example.globalminusone.system.media.ActiveMediaTrack
import com.example.globalminusone.ui.panel.customcard.appendWebCardDiagnostic
import com.example.globalminusone.ui.panel.customcard.resolveCountdownOrTimerText
import com.example.globalminusone.ui.panel.customcard.resolveDeclarativeImageScale
import com.example.globalminusone.ui.panel.tools.dispatchStashTextCopy
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URL
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V2270AgentSavingsToolsAndCustomCardParityTest {

    private fun withWorkspaceTempDir(block: (File) -> Unit) {
        val dir = File("build/tmp/v2270-tests/${UUID.randomUUID()}").apply { mkdirs() }
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun resolveSourceRoot(): File = listOf(
        File("src/main/java/com/example/globalminusone"),
        File("app/src/main/java/com/example/globalminusone")
    ).first { it.isDirectory }

    private fun buildCardZip(id: String, name: String, perms: List<String> = listOf("storage", "network")): ByteArray {
        val permJson = perms.joinToString(",") { "\"$it\"" }
        val domains = if ("network" in perms) """["api.example.com"]""" else "[]"
        val manifest = """{"schemaVersion":1,"id":"$id","name":"$name","runtime":"DECLARATIVE",""" +
            """"entry":"card.json","permissions":[$permJson],"allowedDomains":$domains}"""
        val spec = """{"body":[{"type":"text","text":"ok"}]}"""
        return ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json")); zos.write(manifest.toByteArray()); zos.closeEntry()
                zos.putNextEntry(ZipEntry("card.json")); zos.write(spec.toByteArray()); zos.closeEntry()
            }
        }.toByteArray()
    }

    // --- Session A ---

    @Test
    fun `declarative timer counts elapsed up without 已结束 while countdown preserves 已结束`() {
        val now = 1_750_000_000_000L
        assertEquals("02:05", resolveCountdownOrTimerText("timer", now - 125_000L, now))
        assertEquals("00:05", resolveCountdownOrTimerText("timer", 5L, now))
        assertEquals("00:10", resolveCountdownOrTimerText("countdown", now + 10_000L, now))
        assertEquals("已结束", resolveCountdownOrTimerText("countdown", now - 5_000L, now))
    }

    @Test
    fun `AiPricingCatalog and AiUsageStatsStore sanitize NaN Infinity and negative pricing`() {
        val badProf = AiProviderProfile(
            id = "bad", name = "Bad", baseUrl = "https://api.example.com/v1",
            inputPricePerMillion = Double.NaN, outputPricePerMillion = Double.POSITIVE_INFINITY
        )
        val usage = AiTokenUsage(promptTokens = 10_000, completionTokens = 5_000, totalTokens = 15_000)
        val cost = AiPricingCatalog.computeCost(badProf, "custom-unknown-model", usage)
        assertTrue(cost.totalCost.isFinite() && cost.totalCost >= 0.0)

        val poisonedCost = com.example.globalminusone.data.ai.AiCostResult(
            cost.inputCost, cost.outputCost, Double.NaN, cost.currencySymbol,
            cost.isEstimatedPrice, cost.priceConfidence, cost.costSource, cost.cacheSavedCost
        )
        val next = AiUsageStatsStore.applyUsageToLedger(
            AiUsageLedgerSnapshot(), AiUsageSlot.AGENT, "Bad", "m", usage, poisonedCost, "2026-12-04", "2026-12"
        )
        assertTrue(next.today.costCny.isFinite() && next.today.costUsd.isFinite())
        assertTrue(next.allTime.costCny.isFinite() && next.allTime.costUsd.isFinite())
    }

    @Test
    fun `AiClientCompatPolicy filters reasoning models and caches stream_options failures only on verified errors`() {
        AiClientCompatPolicy.resetForTests()
        try {
            assertTrue(AiClientCompatPolicy.shouldAttachReasoningContent("deepseek-reasoner"))
            assertTrue(AiClientCompatPolicy.shouldAttachReasoningContent("deepseek/deepseek-r1"))
            assertFalse(AiClientCompatPolicy.shouldAttachReasoningContent("gpt-4o"))
            assertNull(AiClientCompatPolicy.sanitizeReasoningContentForRequest("gpt-4o", "thoughts"))
            val longThought = "x".repeat(20_000)
            assertEquals(16_000, AiClientCompatPolicy.sanitizeReasoningContentForRequest("deepseek-reasoner", longThought)?.length)

            assertTrue(AiClientCompatPolicy.shouldRetryWithoutStreamOptions(IllegalStateException("HTTP 400: unknown parameter stream_options")))
            assertFalse(AiClientCompatPolicy.shouldRetryWithoutStreamOptions(IllegalStateException("HTTP 400: model_not_found")))

            val endpoint = "https://relay.example.com/v1/"
            assertTrue(AiClientCompatPolicy.shouldSendStreamOptions(endpoint))
            AiClientCompatPolicy.markStreamOptionsUnsupported(endpoint)
            assertFalse(AiClientCompatPolicy.shouldSendStreamOptions("https://relay.example.com/v1"))
        } finally {
            AiClientCompatPolicy.resetForTests()
        }
    }

    @Test
    fun `streaming loop mounts heavy card tool on demand strips images after step 0 and counts tools tokens`() = runBlocking {
        assertFalse(SelfAgentContextOptimizer.shouldMountCustomCardTool("调整面板圆角", emptyList()))
        assertTrue(SelfAgentContextOptimizer.shouldMountCustomCardTool("帮我写一个桌面天气自定义卡片", emptyList()))
        val priorCardTrace = listOf(
            AgentChatUiMessage(
                id = 1L,
                role = AgentMessageRole.ASSISTANT,
                text = "已生成",
                traces = listOf(com.example.globalminusone.data.agent.AgentToolExecutionTrace(AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD, "ok"))
            )
        )
        assertTrue(SelfAgentContextOptimizer.shouldMountCustomCardTool("帮我改一下颜色", priorCardTrace))

        val truncated = SelfAgentContextOptimizer.truncateOlderHistoryText("A".repeat(1200), maxChars = 700)
        assertTrue(truncated.length <= 700 && truncated.contains("已省略"))

        val tools = AgentToolRegistry.buildOpenAiToolsArray(includeCustomCardTool = true)
        val noToolsEst = AiUsageParser.estimateUsageForRequest(listOf(AiChatMessage("user", "hi")), "", "ok")
        val withToolsEst = AiUsageParser.estimateUsageForRequest(listOf(AiChatMessage("user", "hi")), "", "ok", tools = tools)
        assertTrue(withToolsEst.promptTokens > noToolsEst.promptTokens + 500)

        val repo = MinusOneRepository(MemoryPreferences())
        val prof = AiProviderProfile(id = "p", name = "P", baseUrl = "https://api.example.com/v1", supportsVision = true, supportsTools = true)
        val attachment = CapturedScreenAttachment(
            id = 1L,
            capturedAtMs = 1_000L,
            sourceLabel = "屏幕截图",
            ocrText = "OCR",
            imageBase64Jpeg = "ZmFrZUJhc2U2NEltYWdl",
            width = 1080,
            height = 2400
        )
        var step = 0
        val capturedImagesByStep = mutableListOf<String?>()
        val capturedToolCounts = mutableListOf<Int?>()
        val cfg = AgentStreamConfig(
            context = null,
            repo = repo,
            privacy = AgentPrivacySettings(),
            profile = prof,
            model = "gpt-4o",
            apiKey = "sk",
            latestUserText = "看看这张图调整主题",
            attachment = attachment,
            readToolExecutor = { _, _, _, _ -> """{"ok":true}""" }
        )
        var bubble = AgentChatUiMessage(2L, AgentMessageRole.ASSISTANT, "", isStreaming = true)
        runStreamingAgentLoop(cfg, 2L, listOf(AgentChatUiMessage(1L, AgentMessageRole.USER, "看看这张图调整主题")), { req, _ ->
            step++
            capturedImagesByStep += req.messages.firstOrNull { it.role == "user" }?.imageBase64Jpeg
            capturedToolCounts += req.tools?.size
            if (step <= 3) {
                Result.success(AiChatResponse("", listOf(AiToolCallChunk("c$step", "get_runtime_health", "{}")), ""))
            } else {
                Result.success(AiChatResponse("已看完", emptyList(), ""))
            }
        }) { _, tx -> bubble = tx(bubble) }
        assertEquals(4, step)
        assertEquals("ZmFrZUJhc2U2NEltYWdl", capturedImagesByStep[0])
        assertEquals("ZmFrZUJhc2U2NEltYWdl", capturedImagesByStep[1])
        assertEquals("ZmFrZUJhc2U2NEltYWdl", capturedImagesByStep[2])
        assertNull(capturedImagesByStep[3])
        assertEquals(AgentToolRegistry.specs.size - 1, capturedToolCounts[0])

        ScreenCaptureAiBridge.clearAll()
        ScreenCaptureAiBridge.requestCapture(AiCaptureMode.LOCAL_IMAGE, AiCaptureReturnTarget.PANEL_SUB_AI, nowMs = 1_000L)
        assertTrue(ScreenCaptureAiBridge.shouldPreservePanelContext(nowMs = 2_000L))
        ScreenCaptureAiBridge.requestCapture(AiCaptureMode.LOCAL_FILE, AiCaptureReturnTarget.SETTINGS_AI, nowMs = 3_000L)
        assertFalse(ScreenCaptureAiBridge.shouldPreservePanelContext(nowMs = 3_500L))
        ScreenCaptureAiBridge.clearAll()
    }

    // --- Session B ---

    @Test
    fun `declarative validator and SDK dictionary share single source of truth including switch alias`() {
        val sdkMap = AppSettingsDictionary.buildSdkSummaryMap()
        @Suppress("UNCHECKED_CAST")
        val dictNodes = (sdkMap["nodes"] as List<String>).toSet()
        assertEquals(DeclarativeSpecValidator.ALLOWED_NODE_TYPES, dictNodes)
        assertTrue("switch" in dictNodes)

        DeclarativeSpecValidator.validate(DeclarativeCardSpec(body = listOf(DeclarativeNode(type = "switch", key = "flag"))))
        val badRes = runCatching { DeclarativeSpecValidator.validate(DeclarativeCardSpec(body = listOf(DeclarativeNode(type = "unknown_node")))) }
        assertTrue(badRes.isFailure)
        val webApi = sdkMap["webApi"] as String
        assertTrue(webApi.contains("capabilities()") && webApi.contains("clear()") && webApi.contains("openPage("))
    }

    @Test
    fun `agent layout tools support delete_todo move_card reorder_page save_profile default OVERVIEW and partial undo hint`() {
        val repo = MinusOneRepository(MemoryPreferences())
        repo.addTodo("待删除事项")
        val todoId = repo.state.value.todos.last().id
        assertTrue(SelfAgentLayoutExtraExecutors.execDeleteTodo(repo, buildJsonObject { put("todoId", todoId) }).contains("已删除待办"))
        assertFalse(repo.state.value.todos.any { it.id == todoId })

        val page0Id = repo.state.value.pages[0].id
        repo.addPage(PageLayoutType.FREE, "第二页")
        assertTrue(repo.state.value.pages.size >= 2)
        val card = ComponentItem(id = "move-me", type = ComponentType.NOTE_CARD, title = "笔记")
        assertTrue(repo.placeMenuComponent(page0Id, null, card))

        SelfAgentLayoutExtraExecutors.execMoveCard(repo, buildJsonObject {
            put("cardId", "move-me")
            put("targetPageIndex", 1)
        })
        assertNull(repo.state.value.pages[0].components.findComponent("move-me"))
        assertNotNull(repo.state.value.pages[1].components.findComponent("move-me"))

        val secondIdBefore = repo.state.value.pages[1].id
        SelfAgentLayoutExtraExecutors.execReorderPage(repo, buildJsonObject {
            put("pageIndex", 1)
            put("direction", "LEFT")
        })
        assertEquals(secondIdBefore, repo.state.value.pages[0].id)

        val profileMsg = SelfAgentLayoutExtraExecutors.execSaveProfile(repo, buildJsonObject { put("name", "v2.27备份") })
        assertTrue(profileMsg.contains("v2.27备份"))
        assertTrue(repo.state.value.profiles.any { it.name == "v2.27备份" })

        val settingsStage = SelfAgentWriteTools.stageWriteAction(
            File("build/tmp"), repo, AgentToolRegistry.TOOL_INVOKE_FEATURE,
            buildJsonObject { put("feature", "open_settings") }
        )
        assertTrue(settingsStage.pendingAction?.summary?.contains("OVERVIEW") == true)

        val podErr = runCatching { SelfAgentLayoutExtraExecutors.execPanelPodTarget("STASH", "打开中转站") { false } }
        assertTrue(podErr.isFailure)
        val partial = SelfAgentLayoutExtraExecutors.formatBatchSummary(1, 2, listOf("成功1", "失败2"))
        assertTrue(partial.contains("已部分执行 1/2 项") && partial.contains("一键撤销"))
    }

    // --- Session B2 ---

    @Test
    fun `session B2 fixes ball tap guard conditional scenario signals stash rejection redirect header strip and export whitelist`() {
        val simpleTapCfg = SuspensionBallConfig(interactionMode = SuspensionBallInteractionMode.SIMPLE_TAP, doubleTapAction = GestureAction.NONE)
        assertTrue(isImmediateSingleTapBallMode(simpleTapCfg))
        val dualTapCfg = SuspensionBallConfig(interactionMode = SuspensionBallInteractionMode.CUSTOM_GESTURES, doubleTapAction = GestureAction.BACK)
        assertFalse(isImmediateSingleTapBallMode(dualTapCfg))

        val nightHideState = GlobalMinusOneState(
            advancedConfig = GlobalMinusOneState().advancedConfig.copy(
                scenarioModes = listOf(
                    ScenarioModeItem(
                        packageName = "com.video.player",
                        appLabel = "Video",
                        enabled = true,
                        systemCondition = ScenarioSystemCondition.NIGHT,
                        triggerProtection = ScenarioTriggerProtection.DISABLE_TRIGGER
                    )
                )
            )
        )
        assertTrue(hasActiveConditionalScenarioRules(nightHideState))
        assertTrue(OverlayVisibilityPolicy.shouldShowTrigger(nightHideState, "com.video.player", isLandscape = false, panelVisible = false, signals = ScenarioRuntimeSignals("com.video.player", hourOfDay = 14)))
        assertFalse(OverlayVisibilityPolicy.shouldShowTrigger(nightHideState, "com.video.player", isLandscape = false, panelVisible = false, signals = ScenarioRuntimeSignals("com.video.player", hourOfDay = 23)))

        val fullPinned = (1..TransferStashOperations.MAX_ITEMS).map { i ->
            TransferStashItem(id = "pin-$i", kind = TransferStashKind.TEXT, title = "P$i", textPayload = "P$i", pinned = true)
        }
        val addTxtRes = TransferStashOperations.addTextChecked(fullPinned, "new-item")
        assertFalse(addTxtRes.accepted)
        assertEquals(TransferStashOperations.MAX_ITEMS, addTxtRes.items.size)
        val addUriRes = TransferStashOperations.addUriChecked(fullPinned, "content://x/1", "f", localCachePath = "/tmp/x")
        assertFalse(addUriRes.accepted)
        assertTrue(formatStashIngestToast(StashIngestOutcome(savedCount = 0, rejectedFullCount = 1)).contains("均已置顶"))

        var consumed = false
        assertFalse(dispatchStashTextCopy({ false }) { consumed = true })
        assertFalse(consumed)
        assertTrue(dispatchStashTextCopy({ true }) { consumed = true })
        assertTrue(consumed)

        val srcUrl = URL("https://api.a.com/data")
        val sameOriginUrl = URL("https://api.a.com/v2")
        val crossOriginUrl = URL("https://cdn.b.com/blob")
        val manifest = CustomCardManifest(
            id = "user.redir", name = "R", runtime = CustomCardRuntime.DECLARATIVE, entry = "card.json",
            permissions = listOf("network"), allowedDomains = listOf("api.a.com", "cdn.b.com")
        )
        val headers = mapOf("Authorization" to "Bearer secret", "Cookie" to "a=1", "Accept" to "application/json")
        assertEquals(headers, CustomCardNetworkSecurity.sanitizeRedirectHeaders(srcUrl, sameOriginUrl, headers))
        val (_, crossSrc) = CustomCardNetworkSecurity.resolveRedirectStep(srcUrl, 302, "https://cdn.b.com/blob", DeclarativeHttpSource("https://api.a.com/data", headers = headers), manifest)
        assertFalse("Authorization" in crossSrc.headers || "Cookie" in crossSrc.headers)
        assertEquals("application/json", crossSrc.headers["Accept"])

        assertFalse(isSensitiveClipDescription(null))
        assertTrue(File(resolveSourceRoot(), "system/SafeSystemActions.kt").readText().contains("EXTRA_IS_SENSITIVE"))

        val dirtyState = GlobalMinusOneState(
            noteText = "私密便签",
            fileBrowserConfig = FileBrowserConfig(roots = listOf(FileBrowserRoot("content://root", "文档"))),
            favoriteApps = listOf("com.secret.app")
        )
        val settingsScoped = scopeStateForExport(dirtyState, BackupExportMode.SETTINGS_ONLY)
        assertEquals("", settingsScoped.noteText)
        assertTrue(settingsScoped.profiles.isEmpty())
        assertTrue(settingsScoped.fileBrowserConfig.roots.isEmpty())
        assertTrue(settingsScoped.favoriteApps.isEmpty())
        val pagesScoped = scopeStateForExport(dirtyState, BackupExportMode.SELECTED_PAGES)
        assertEquals("", pagesScoped.noteText)
        assertTrue(pagesScoped.profiles.isEmpty())
        assertTrue(pagesScoped.fileBrowserConfig.roots.isEmpty())
        assertEquals("私密便签", scopeStateForExport(dirtyState, BackupExportMode.FULL).noteText)
    }

    @Test
    fun `card overwrite and backup restore preserve local revocations privacy cancellation works and scenarios restore per dimension`() = runBlocking {
        withWorkspaceTempDir { dir ->
            val store = CustomCardPackageStore.forAppFilesDir(dir)
            val id = "user.keep.meta"
            store.commitImport(store.inspectPackage(buildCardZip(id, "V1", listOf("storage", "network")), "$id.zip").getOrThrow()).getOrThrow()
            assertTrue(store.setPermissionRevoked(id, "network", true))
            assertTrue(store.setEnabled(id, false))

            val upgraded = store.commitImport(store.inspectPackage(buildCardZip(id, "V2", listOf("storage")), "$id.zip").getOrThrow()).getOrThrow()
            assertFalse(upgraded.meta.enabled)
            assertEquals(listOf("network"), upgraded.meta.revokedPermissions)

            val incomingPayload = NativeBackupPayload(
                state = GlobalMinusOneState(),
                customCardPackages = mapOf(id to "custom_cards/$id.gmocard.zip"),
                customCardStates = mapOf(id to CustomCardBackupState(enabled = true, revokedPermissions = listOf("storage")))
            )
            val decoded = NativeBackupCodec.read(
                ByteArrayInputStream(ByteArrayOutputStream().apply {
                    NativeBackupCodec.write(this, DecodedNativeBackup(incomingPayload, emptyMap(), mapOf("custom_cards/$id.gmocard.zip" to buildCardZip(id, "V2", listOf("storage", "network")))))
                }.toByteArray())
            )
            val staged = CustomCardBackupCodec.stageForRestore(dir, decoded)
            CustomCardBackupCodec.commitStagedCards(dir, staged, includeStorage = false)
            val restored = store.loadCard(id)!!.record
            assertFalse(restored.meta.enabled)
            assertEquals(listOf("network", "storage"), restored.meta.revokedPermissions)
        }

        val fullPriv = AgentPrivacySettings(allowReadNotes = true, allowReadClipboard = true)
        val tighterPriv = AgentPrivacySettings(allowReadNotes = true, allowReadClipboard = false)
        assertTrue(SelfAgentContextOptimizer.isPrivacyTightened(fullPriv, tighterPriv))
        assertFalse(SelfAgentContextOptimizer.isPrivacyTightened(tighterPriv, fullPriv))

        var dynamicPriv = fullPriv
        val observedReadPriv = mutableListOf<AgentPrivacySettings>()
        val cfg = AgentStreamConfig(
            context = null,
            repo = MinusOneRepository(MemoryPreferences()),
            privacy = fullPriv,
            profile = AiProviderProfile(id = "p", name = "P", baseUrl = "https://api.example.com/v1", supportsTools = true),
            model = "gpt-4o",
            apiKey = "sk",
            latestUserText = "读一下状态",
            attachment = null,
            privacyProvider = { dynamicPriv },
            readToolExecutor = { _, _, priv, _ -> observedReadPriv += priv; """{"ok":true}""" }
        )
        var step = 0
        var bubble = AgentChatUiMessage(1L, AgentMessageRole.ASSISTANT, "", isStreaming = true)
        runStreamingAgentLoop(cfg, 1L, listOf(AgentChatUiMessage(0L, AgentMessageRole.USER, "读一下状态")), { _, _ ->
            step++
            if (step == 1) {
                dynamicPriv = tighterPriv
                Result.success(AiChatResponse("", listOf(AiToolCallChunk("c1", "get_runtime_health", "{}")), ""))
            } else {
                Result.success(AiChatResponse("完成", emptyList(), ""))
            }
        }) { _, tx -> bubble = tx(bubble) }
        assertEquals(listOf(tighterPriv), observedReadPriv)

        var vol = 40
        var bri = 60
        val tracker = ScenarioAdjustmentTracker()
        tracker.apply("com.a", volumeTarget = 10, brightnessTarget = 20, readVolume = { vol }, writeVolume = { vol = it; true }, readBrightness = { bri }, writeBrightness = { bri = it; true })
        assertEquals(10 to 20, vol to bri)
        tracker.apply("com.b", volumeTarget = -1, brightnessTarget = 80, readVolume = { vol }, writeVolume = { vol = it; true }, readBrightness = { bri }, writeBrightness = { bri = it; true })
        assertEquals(40 to 80, vol to bri)
        tracker.restoreAll(writeVolume = { vol = it; true }, writeBrightness = { bri = it; true })
        assertEquals(40 to 60, vol to bri)
        assertNull(tracker.activePackage)
    }

    // --- Session C ---

    @Test
    fun `session C custom card parity image loader media bindings lifecycle hooks storage clear openPage and diagnostics history work`() = runBlocking {
        assertEquals(ContentScale.FillBounds, resolveDeclarativeImageScale("fill"))
        assertEquals(ContentScale.Fit, resolveDeclarativeImageScale("FIT"))
        assertEquals(ContentScale.Crop, resolveDeclarativeImageScale("cover"))

        val allowedManifest = CustomCardManifest(
            id = "user.img", name = "Img", runtime = CustomCardRuntime.DECLARATIVE, entry = "card.json",
            permissions = listOf("network"), allowedDomains = listOf("img.example.com")
        )
        val noPermManifest = allowedManifest.copy(permissions = emptyList())
        assertTrue(CustomCardImageLoader.validateRemoteImageUrl("https://img.example.com/a.png", allowedManifest).isSuccess)
        assertTrue(CustomCardImageLoader.validateRemoteImageUrl("http://img.example.com/a.png", allowedManifest).isFailure)
        assertTrue(CustomCardImageLoader.validateRemoteImageUrl("https://evil.example.com/a.png", allowedManifest).isFailure)
        assertTrue(CustomCardImageLoader.validateRemoteImageUrl("https://img.example.com/a.png", noPermManifest).isFailure)
        assertTrue(CustomCardImageLoader.validateRemoteImageUrl("https://img.example.com/a.png", null).isFailure)

        val mediaExtras = linkedMapOf<String, String>()
        DeclarativeHostActionExecutor.appendMediaHostBindings(mediaExtras, ActiveMediaTrack("晴天", "周杰伦", "com.music", true, 12_000L, 240_000L))
        assertEquals("true", mediaExtras["mediaAvailable"])
        assertEquals("晴天", mediaExtras["mediaTitle"])
        assertEquals("12000", mediaExtras["mediaPositionMs"])
        DeclarativeHostActionExecutor.appendMediaHostBindings(mediaExtras, null)
        assertEquals("false", mediaExtras["mediaAvailable"])

        val validLifecycleSpec = DeclarativeCardSpec(
            body = listOf(DeclarativeNode(type = "text", text = "hi")),
            onMount = listOf(DeclarativeAction(type = "refresh", whenExpr = "true")),
            onPanelOpen = listOf(DeclarativeAction(type = "storage_inc", key = "opens"))
        )
        DeclarativeSpecValidator.validate(validLifecycleSpec)
        val tooManyOnMount = validLifecycleSpec.copy(onMount = List(17) { DeclarativeAction(type = "refresh") })
        assertTrue(runCatching { DeclarativeSpecValidator.validate(tooManyOnMount) }.isFailure)

        val webInitJs = CustomCardWebSecurity.buildGmoSdkInitScript(WebCardThemeTokens("#111", "#222", "#fff", "#aaa", "#0af", "#333", 12, true))
        assertTrue(webInitJs.contains("clear:function()") && webInitJs.contains("openPage:function("))

        val previewStorage = mutableMapOf("a" to "1", "b" to "2")
        var jumpedTo = ""
        val callbacks = object : WebCardHostCallbacks {
            override fun readActivePackage() = ""
            override fun readThemeJson() = JsonObject(emptyMap())
            override fun showToast(message: String) {}
            override fun copyText(text: String) {}
            override fun readClipboard() = ""
            override fun writeStash(text: String): Boolean = true
            override fun openUri(url: String) = false
            override fun requestExpandPod() {}
            override fun openPanelPage(target: String): Boolean {
                jumpedTo = target
                return target == "2"
            }
        }
        val webManifest = allowedManifest.copy(runtime = CustomCardRuntime.WEBVIEW, permissions = listOf("storage"))
        assertTrue(CustomCardWebBridgeHandler.dispatch("storage.clear", "{}", webManifest, emptyMap(), null, callbacks, previewStorage = previewStorage).getOrThrow().jsonPrimitive.booleanOrNull == true)
        assertTrue(previewStorage.isEmpty())
        assertTrue(CustomCardWebBridgeHandler.dispatch("panel.openPage", """{"target":"2"}""", webManifest, emptyMap(), null, callbacks).getOrThrow().jsonPrimitive.booleanOrNull == true)
        assertEquals("2", jumpedTo)
        assertEquals(false, CustomCardWebBridgeHandler.dispatch("panel.openPage", """{"target":"99"}""", webManifest, emptyMap(), null, callbacks).getOrThrow().jsonPrimitive.booleanOrNull)

        var nowMs = 1_000L
        val bridgeGuard = CustomCardBridgeGuard(clockMs = { nowMs })
        assertTrue(bridgeGuard.checkAndConsume("panel.openPage").isFailure)
        bridgeGuard.recordUserInteraction()
        assertTrue(bridgeGuard.checkAndConsume("panel.openPage").isSuccess)
        nowMs += 100L
        assertTrue(bridgeGuard.checkAndConsume("panel.openPage").isFailure)
        assertTrue(bridgeGuard.checkAndConsume("storage.clear").isSuccess)
        nowMs += 100L
        assertTrue(bridgeGuard.checkAndConsume("storage.clear").isFailure)
        nowMs += 300L
        assertTrue(bridgeGuard.checkAndConsume("storage.clear").isSuccess)
        bridgeGuard.recordUserInteraction()
        assertTrue(bridgeGuard.checkAndConsume("panel.openPage").isSuccess)

        var hist = emptyList<String>()
        for (i in 1..12) hist = appendWebCardDiagnostic(hist, "err-$i")
        assertEquals(10, hist.size)
        assertEquals("err-3", hist.first())
        assertEquals("err-12", hist.last())
    }
}
