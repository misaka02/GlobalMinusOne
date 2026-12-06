package com.example.globalminusone

import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.agent.AgentPromptBuilder
import com.example.globalminusone.data.agent.AgentSafetyTier
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.ai.AiModelPoolConfig
import com.example.globalminusone.data.ai.AiModelPoolPolicy
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.backup.WebDavAutoSyncCoordinator
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.diagnostics.AgentLogRedactor
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.diagnostics.RuntimeLogLevel
import com.example.globalminusone.data.policy.ScenarioRuntimeSignals
import com.example.globalminusone.data.policy.ScenarioSystemCondition
import com.example.globalminusone.data.policy.ScenarioTriggerProtection
import com.example.globalminusone.data.policy.SpotlightCommandPolicy
import com.example.globalminusone.data.policy.resolveMatchingScenarioRule
import com.example.globalminusone.data.policy.resolvePanelOpenTarget
import com.example.globalminusone.data.policy.resolveScenarioTriggerProtection
import com.example.globalminusone.data.policy.resolveSpotlightLocalActions
import com.example.globalminusone.system.ai.AiCaptureMode
import com.example.globalminusone.system.ai.AiCaptureReturnTarget
import com.example.globalminusone.system.ai.AiChatMessage
import com.example.globalminusone.system.ai.AiChatRequest
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.system.ai.SharedAiLlmClient
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

class V2200AiAgentAndDiagnosticsTest {

    @Test
    fun redactorMasksSensitiveTokensPasswordsAndUrls() {
        val raw = "Authorization: Bearer sk-abc1234567890xyz https://user:myPass99@dav.example.com api_key=\"secret999\" token=tok12345"
        val clean = AgentLogRedactor.redact(raw)
        assertFalse(clean.contains("sk-abc123"))
        assertFalse(clean.contains("myPass99"))
        assertFalse(clean.contains("secret999"))
        assertFalse(clean.contains("tok12345"))
        assertTrue(clean.contains("[REDACTED]"))
    }

    @Test
    fun runtimeLogStoreEnforcesRingCapFilteringAndSanitizedReport() {
        AppRuntimeLogStore.clearLogs()
        repeat(320) { idx ->
            val lvl = if (idx % 10 == 0) RuntimeLogLevel.ERROR else RuntimeLogLevel.INFO
            val cat = if (idx % 3 == 0) RuntimeLogCategory.OVERLAY else RuntimeLogCategory.STORAGE
            AppRuntimeLogStore.record(lvl, cat, "CODE_$idx", "event #$idx Bearer sk-secretkey999")
        }
        assertEquals(AppRuntimeLogStore.MAX_RING_ENTRIES, AppRuntimeLogStore.entries.value.size)
        val errStorage = AppRuntimeLogStore.query(level = RuntimeLogLevel.ERROR, category = RuntimeLogCategory.STORAGE, limit = 50)
        assertTrue(errStorage.isNotEmpty())
        assertTrue(errStorage.all { it.level == RuntimeLogLevel.ERROR && it.category == RuntimeLogCategory.STORAGE })

        val report = AppRuntimeLogStore.formatSanitizedReport("服务运行中 · api_key=leakvalue123", limit = 5)
        assertFalse(report.contains("sk-secretkey999"))
        assertFalse(report.contains("leakvalue123"))
        assertTrue(report.contains("最近事件 (5 条)"))
        AppRuntimeLogStore.clearLogs()
    }

    @Test
    fun modelPoolSupportsMultiProviderDynamicSwitchingAndBlocksMetadataHost() {
        val pool = AiModelPoolConfig(
            profiles = listOf(
                AiProviderProfile("ds", "DeepSeek", "https://api.deepseek.com/v1", listOf("deepseek-chat", "deepseek-reasoner"), "deepseek-chat", false, true),
                AiProviderProfile("vl", "Qwen-VL", "https://api.siliconflow.cn/v1", listOf("Qwen2.5-VL-72B"), "Qwen2.5-VL-72B", true, false)
            ),
            activeAgentProfileId = "ds",
            activeAgentModel = "deepseek-chat"
        )
        assertEquals("deepseek-chat", AiModelPoolPolicy.resolveActiveTarget(pool, AiUsageSlot.AGENT)?.model)
        val switched = AiModelPoolPolicy.selectSlotModel(pool, AiUsageSlot.AGENT, "ds", "deepseek-reasoner")
        assertEquals("deepseek-reasoner", AiModelPoolPolicy.resolveActiveTarget(switched, AiUsageSlot.AGENT)?.model)
        val customSwitched = AiModelPoolPolicy.selectSlotModel(switched, AiUsageSlot.VISION_OCR, "vl", "Qwen3-VL-Plus")
        assertEquals("Qwen3-VL-Plus", AiModelPoolPolicy.resolveActiveTarget(customSwitched, AiUsageSlot.VISION_OCR)?.model)
        assertTrue("Qwen3-VL-Plus" in customSwitched.profiles.first { it.id == "vl" }.models)

        assertTrue(AiModelPoolPolicy.validateEndpointSyntactic("http://127.0.0.1:11434/v1").isSuccess)
        assertTrue(AiModelPoolPolicy.validateEndpointSyntactic("https://api.openai.com/v1").isSuccess)
        assertTrue(AiModelPoolPolicy.validateEndpointSyntactic("http://169.254.169.254/latest").isFailure)
        assertTrue(AiModelPoolPolicy.validateEndpointSyntactic("http://public-insecure.example.com/v1").isFailure)

        // Vision slot filters out text-only profiles across choices, selection, and fallback.
        val visionChoices = AiModelPoolPolicy.buildFlatModelChoices(customSwitched, AiUsageSlot.VISION_OCR)
        assertTrue(visionChoices.all { it.profile.supportsVision })
        assertFalse(visionChoices.any { it.profile.id == "ds" })
        val ignoredTextPick = AiModelPoolPolicy.selectSlotModel(customSwitched, AiUsageSlot.VISION_OCR, "ds", "deepseek-chat")
        assertEquals("vl", AiModelPoolPolicy.resolveActiveTarget(ignoredTextPick, AiUsageSlot.VISION_OCR)?.profile?.id)
        val textOnlyPool = AiModelPoolConfig(profiles = listOf(pool.profiles.first()))
        assertNull(AiModelPoolPolicy.resolveActiveTarget(textOnlyPool, AiUsageSlot.VISION_OCR))

        // HTTPS endpoints resolving to loopback, LAN, or CGNAT are rejected by connect guard.
        val privateDns = AiModelPoolPolicy.validateEndpointForConnect("https://rebind.example.com/v1") {
            arrayOf(InetAddress.getByAddress("rebind.example.com", byteArrayOf(127, 0, 0, 1)))
        }
        assertTrue(privateDns.isFailure)
        val cgnatDns = AiModelPoolPolicy.validateEndpointForConnect("https://cgnat.example.com/v1") {
            arrayOf(InetAddress.getByAddress("cgnat.example.com", byteArrayOf(100, 64, 1, 2)))
        }
        assertTrue(cgnatDns.isFailure)
        val publicDns = AiModelPoolPolicy.validateEndpointForConnect("https://api.example.com/v1") {
            arrayOf(InetAddress.getByAddress("api.example.com", byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))
        }
        assertTrue(publicDns.isSuccess)
    }

    @Test
    fun sharedLlmClientLoopbackFetchesModelsAndHandlesMultimodalAndToolCalls() = runBlocking {
        val lastPostBody = AtomicReference("")
        val lastAuthHeader = AtomicReference("")
        val serverExecutor = Executors.newFixedThreadPool(4)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 16).apply {
            executor = serverExecutor
        }
        server.createContext("/v1/models") { ex ->
            ex.requestBody.use { it.readBytes() }
            lastAuthHeader.set(ex.requestHeaders.getFirst("Authorization").orEmpty())
            val resp = """{"data":[{"id":"gpt-4o"},{"id":"deepseek-chat"},{"id":"gpt-4o"}]}""".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
            ex.responseHeaders.set("Connection", "close")
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
            ex.close()
        }
        server.createContext("/v1/chat/completions") { ex ->
            lastPostBody.set(ex.requestBody.bufferedReader().readText())
            val resp = """
                {
                  "choices": [{
                    "message": {
                      "role": "assistant",
                      "content": "<think>hidden</think>已检查运行状态。",
                      "tool_calls": [{
                        "id": "call_1",
                        "type": "function",
                        "function": { "name": "get_runtime_health", "arguments": "{}" }
                      }]
                    }
                  }]
                }
            """.trimIndent().toByteArray(Charsets.UTF_8)
            ex.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
            ex.responseHeaders.set("Connection", "close")
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
            ex.close()
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}/v1"
            val modelsRes = SharedAiLlmClient.fetchAvailableModels(baseUrl, "sk-test-123")
            assertTrue("fetchAvailableModels failed (handlerAuth='${lastAuthHeader.get()}'): ${modelsRes.exceptionOrNull()}", modelsRes.isSuccess)
            assertEquals(listOf("deepseek-chat", "gpt-4o"), modelsRes.getOrThrow())
            assertEquals("Bearer sk-test-123", lastAuthHeader.get())

            val chatRes = SharedAiLlmClient.chatCompletion(
                AiChatRequest(
                    baseUrl = baseUrl,
                    apiKey = "sk-test-123",
                    model = "gpt-4o",
                    messages = listOf(
                        AiChatMessage("system", "sys"),
                        AiChatMessage("user", "look at this screenshot", imageBase64Jpeg = "AAAA")
                    ),
                    tools = AgentToolRegistry.buildOpenAiToolsArray()
                )
            )
            assertTrue("chatCompletion failed: ${chatRes.exceptionOrNull()}", chatRes.isSuccess)
            val parsed = chatRes.getOrThrow()
            assertEquals("已检查运行状态。", parsed.text)
            assertEquals(1, parsed.toolCalls.size)
            assertEquals("get_runtime_health", parsed.toolCalls.first().name)
            assertTrue(lastPostBody.get().contains("data:image/jpeg;base64,AAAA"))
        } finally {
            server.stop(0)
            serverExecutor.shutdownNow()
        }
    }

    @Test
    fun agentToolRegistryEnforcesStrictSelfAllowlistAndParsesFallbackBlocks() {
        assertTrue(AgentToolRegistry.isAllowedTool(AgentToolRegistry.TOOL_GET_HEALTH))
        assertTrue(AgentToolRegistry.isAllowedTool(AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD))
        assertFalse(AgentToolRegistry.isAllowedTool("run_shell"))
        assertFalse(AgentToolRegistry.isAllowedTool("read_external_file"))
        assertFalse(AgentToolRegistry.isAllowedTool("exec_root_command"))
        assertEquals(AgentSafetyTier.READ_ONLY, AgentToolRegistry.findSpec(AgentToolRegistry.TOOL_QUERY_LOGS)?.tier)
        assertEquals(AgentSafetyTier.WRITE_CONFIRM, AgentToolRegistry.findSpec(AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD)?.tier)
        assertEquals(AgentSafetyTier.HIGH_RISK_CONFIRM, AgentToolRegistry.findSpec(AgentToolRegistry.TOOL_DELETE_ITEM)?.tier)

        val fallback = AgentToolRegistry.parseFallbackToolCalls(
            """
            好，先查一下：
            ```json
            {"tool":"query_runtime_logs","args":{"level":"ERROR","limit":10}}
            ```
            """.trimIndent()
        )
        assertEquals(1, fallback.size)
        assertEquals("query_runtime_logs", fallback.first().name)
        assertTrue(AgentPromptBuilder.buildAttachmentContextPrefix("区域截屏", 400, 200, "hello").contains("hello"))
    }

    @Test
    fun repositoryUndoSnapshotAndPrivacyDefaultsBehaveSafely() {
        val prefs = MemoryPreferences()
        val repo = MinusOneRepository(prefs)
        val initialJson = repo.exportConfigCode()
        val beforeCount = repo.state.value.todos.size
        repo.addTodo("待撤销事项")
        assertEquals(beforeCount + 1, repo.state.value.todos.size)
        assertTrue(repo.state.value.todos.any { it.content == "待撤销事项" })

        assertTrue(repo.importConfigCodeResult(initialJson).isSuccess)
        assertEquals(beforeCount, repo.state.value.todos.size)
        assertFalse(repo.state.value.todos.any { it.content == "待撤销事项" })

        val defaultPrivacy = AgentPrivacySettings()
        assertFalse(defaultPrivacy.allowReadNotes)
        assertFalse(defaultPrivacy.allowReadClipboard)
        assertFalse(defaultPrivacy.allowReadTodos)
        assertFalse(defaultPrivacy.allowReadStash)
    }

    @Test
    fun screenCaptureAiBridgeHandlesRequestsConsumeAndMemoryClear() {
        ScreenCaptureAiBridge.clearAll()
        ScreenCaptureAiBridge.requestCapture(AiCaptureMode.REGION_OCR_TEXT, AiCaptureReturnTarget.PANEL_AI_POD, nowMs = 1000L)
        assertNull(ScreenCaptureAiBridge.peekPendingRequest(nowMs = 100_000L))

        ScreenCaptureAiBridge.requestCapture(AiCaptureMode.REGION_IMAGE, AiCaptureReturnTarget.SETTINGS_AI, nowMs = 2000L)
        val req = ScreenCaptureAiBridge.consumePendingRequest(nowMs = 3000L)
        assertEquals(AiCaptureMode.REGION_IMAGE, req?.mode)
        assertNull(ScreenCaptureAiBridge.consumePendingRequest(nowMs = 3100L))

        ScreenCaptureAiBridge.publishCapture("区域截屏", "提取文本", "BASE64", 300, 200, deliverToChat = true)
        assertNotNull(ScreenCaptureAiBridge.latestSnapshot.value)
        val consumed = ScreenCaptureAiBridge.consumeDeliveredAttachment()
        assertEquals("提取文本", consumed?.ocrText)
        assertNull(ScreenCaptureAiBridge.deliveredAttachment.value)
        assertNotNull(ScreenCaptureAiBridge.latestSnapshot.value)

        assertFalse(ScreenCaptureAiBridge.consumeReopenPanelPodRequest())
        ScreenCaptureAiBridge.requestReopenPanelPod()
        assertTrue(ScreenCaptureAiBridge.reopenPanelPodRequested.value)
        assertTrue(ScreenCaptureAiBridge.consumeReopenPanelPodRequest())
        assertFalse(ScreenCaptureAiBridge.reopenPanelPodRequested.value)

        ScreenCaptureAiBridge.clearAll()
        assertNull(ScreenCaptureAiBridge.latestSnapshot.value)
    }

    @Test
    fun scenarioSystemConditionsPrioritizeAppPlusConditionAndMatchNightBluetoothCharging() {
        val page1 = PageConfig(id = "p1", name = "默认", layoutType = PageLayoutType.GRID)
        val pageNight = PageConfig(id = "p_night", name = "夜间", layoutType = PageLayoutType.GRID)
        val pageVideo = PageConfig(id = "p_vid", name = "影音", layoutType = PageLayoutType.GRID)
        val rules = listOf(
            ScenarioModeItem("*", "夜间模式", targetPageId = "p_night", systemCondition = ScenarioSystemCondition.NIGHT),
            ScenarioModeItem("*", "蓝牙耳机", targetPageId = "p_vid", systemCondition = ScenarioSystemCondition.BLUETOOTH_AUDIO),
            ScenarioModeItem("com.video.app", "视频App", targetPageId = "p1", triggerProtection = ScenarioTriggerProtection.SECOND_SLIDE),
            ScenarioModeItem("com.video.app", "视频App充电时", targetPageId = "p_vid", systemCondition = ScenarioSystemCondition.CHARGING, triggerProtection = ScenarioTriggerProtection.DISABLE_TRIGGER)
        )
        val state = GlobalMinusOneState(pages = listOf(page1, pageNight, pageVideo)).let {
            it.copy(advancedConfig = it.advancedConfig.copy(scenarioModes = rules))
        }

        val chargingVideo = ScenarioRuntimeSignals("com.video.app", isCharging = true, hourOfDay = 23)
        assertEquals("视频App充电时", resolveMatchingScenarioRule(rules, chargingVideo)?.appLabel)
        assertTrue(resolveScenarioTriggerProtection(state, "com.video.app", chargingVideo).hideTrigger)
        assertEquals(2, resolvePanelOpenTarget(state, "com.video.app", chargingVideo)?.pageIndex)

        val nightOnly = ScenarioRuntimeSignals("com.other.app", isCharging = false, hourOfDay = 23)
        assertEquals(1, resolvePanelOpenTarget(state, "com.other.app", nightOnly)?.pageIndex)

        val actions = resolveSpotlightLocalActions("/")
        assertTrue(actions.any { it.payload == SpotlightCommandPolicy.ACTION_OPEN_AGENT })
        assertTrue(actions.any { it.payload == SpotlightCommandPolicy.ACTION_OPEN_DIAGNOSTICS })
    }

    @Test
    fun webDavAutoSyncChecksEligibilityFlag() {
        WebDavAutoSyncCoordinator.resetForTest()
        assertFalse(WebDavAutoSyncCoordinator.isEligibleConfig(WebDavSyncConfig(serverUrl = "https://dav.example.com", encryptionPassphrase = "secret12", autoSyncWifiEnabled = false)))
        assertFalse(WebDavAutoSyncCoordinator.isEligibleConfig(WebDavSyncConfig(serverUrl = "https://dav.example.com", encryptionPassphrase = "123", autoSyncWifiEnabled = true)))
        assertTrue(WebDavAutoSyncCoordinator.isEligibleConfig(WebDavSyncConfig(serverUrl = "https://dav.example.com", encryptionPassphrase = "secret12", autoSyncWifiEnabled = true)))
    }
}
