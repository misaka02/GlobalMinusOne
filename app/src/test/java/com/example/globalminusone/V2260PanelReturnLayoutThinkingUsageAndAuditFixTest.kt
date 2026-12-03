package com.example.globalminusone

import android.media.ExifInterface
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.ai.AiPricingCatalog
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiTokenUsage
import com.example.globalminusone.data.ai.AiUsageLedgerSnapshot
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.customcard.CustomCardStoreRegistry
import com.example.globalminusone.data.policy.arrangePageGridComponents
import com.example.globalminusone.data.policy.containerGridChildBounds
import com.example.globalminusone.service.overlay.OverlayVisibilityPolicy
import com.example.globalminusone.system.agent.AgentStreamConfig
import com.example.globalminusone.system.agent.SelfAgentVisualGridFormatter
import com.example.globalminusone.system.agent.runStreamingAgentLoop
import com.example.globalminusone.system.ai.AiCaptureMode
import com.example.globalminusone.system.ai.AiCaptureReturnTarget
import com.example.globalminusone.system.ai.AiChatMessage
import com.example.globalminusone.system.ai.AiChatResponse
import com.example.globalminusone.system.ai.AiStreamDelta
import com.example.globalminusone.system.ai.AiToolCallChunk
import com.example.globalminusone.system.ai.AiUsageParser
import com.example.globalminusone.system.ai.AiUsageStatsStore
import com.example.globalminusone.system.ai.BoundedImageInputStream
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.system.ai.computeInSampleSize
import com.example.globalminusone.system.ai.exifOrientationTransform
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

class V2260PanelReturnLayoutThinkingUsageAndAuditFixTest {
    private fun resolveSourceRoot(): File = listOf(
        File("src/main/java/com/example/globalminusone"),
        File("app/src/main/java/com/example/globalminusone")
    ).first { it.isDirectory }

    @Test
    fun `resolveTriggerOpenSide preserves currentActiveSide for BOTH with FOLLOW_TRIGGER`() {
        assertEquals(
            TriggerSide.RIGHT,
            OverlayVisibilityPolicy.resolveTriggerOpenSide(
                showSideMode = ShowSideMode.FOLLOW_TRIGGER,
                position = TriggerPosition.BOTH,
                action = null,
                currentActiveSide = TriggerSide.RIGHT
            )
        )
        assertEquals(
            TriggerSide.LEFT,
            OverlayVisibilityPolicy.resolveTriggerOpenSide(
                showSideMode = ShowSideMode.FOLLOW_TRIGGER,
                position = TriggerPosition.BOTH,
                action = GestureAction.LEFT_OPEN_NOS,
                currentActiveSide = TriggerSide.RIGHT
            )
        )
        assertEquals(
            TriggerSide.RIGHT,
            OverlayVisibilityPolicy.resolveTriggerOpenSide(
                showSideMode = ShowSideMode.RIGHT,
                position = TriggerPosition.LEFT,
                action = null,
                currentActiveSide = TriggerSide.LEFT
            )
        )
    }

    @Test
    fun `ScreenCaptureAiBridge tracks PANEL_SUB_AI and one-shot context preservation`() {
        ScreenCaptureAiBridge.clearAll()
        ScreenCaptureAiBridge.requestCapture(AiCaptureMode.LOCAL_IMAGE, AiCaptureReturnTarget.PANEL_SUB_AI, nowMs = 10_000L)
        assertTrue(AiCaptureReturnTarget.PANEL_SUB_AI.isPanelOverlayTarget)
        assertFalse(AiCaptureReturnTarget.SETTINGS_AI.isPanelOverlayTarget)
        assertTrue(ScreenCaptureAiBridge.shouldPreservePanelContext(nowMs = 15_000L))
        assertTrue(ScreenCaptureAiBridge.consumePreservePanelContext(nowMs = 15_000L))
        assertFalse(ScreenCaptureAiBridge.shouldPreservePanelContext(nowMs = 15_001L))

        ScreenCaptureAiBridge.requestCapture(AiCaptureMode.LOCAL_FILE, AiCaptureReturnTarget.SETTINGS_AI, nowMs = 20_000L)
        assertFalse(ScreenCaptureAiBridge.shouldPreservePanelContext(nowMs = 20_500L))
        ScreenCaptureAiBridge.clearAll()
    }

    @Test
    fun `SelfAgentVisualGridFormatter builds 1-based grid rows with spans and container bounds parity`() {
        val a = ComponentItem(id = "a", type = ComponentType.APP_ICON, title = "微信", gridSpanX = 1, gridSpanY = 1)
        val b = ComponentItem(id = "b", type = ComponentType.NOTE_CARD, title = "便签", gridSpanX = 1, gridSpanY = 2)
        val c = ComponentItem(id = "c", type = ComponentType.ACTION_LOCK, title = "锁屏", gridSpanX = 1, gridSpanY = 1)
        val gridRes = arrangePageGridComponents(listOf(a, b, c), availableWidthDp = 280f, columnCount = 2)
        val placements = gridRes.placements.associateBy { it.id }
        val sorted = SelfAgentVisualGridFormatter.sortCardsVisually(listOf(c, b, a), PageLayoutType.GRID, placements)
        val rows = SelfAgentVisualGridFormatter.buildVisualGridRows(sorted, placements, gridRes.totalRows)

        assertEquals(2, rows.size)
        val row1Summary = rows[0].jsonObject["summary"]!!.jsonPrimitive.content
        val row2Summary = rows[1].jsonObject["summary"]!!.jsonPrimitive.content
        assertTrue(row1Summary.startsWith("第1行："))
        assertTrue(row1Summary.contains("第1列[微信]") && row1Summary.contains("第2列[便签]"))
        assertTrue(row2Summary.contains("第2列[便签](续占)"))

        val child1 = ComponentItem(id = "c1", type = ComponentType.APP_ICON, title = "浏览器")
        val child2 = ComponentItem(id = "c2", type = ComponentType.APP_ICON, title = "相册")
        val container = ComponentItem(
            id = "box",
            type = ComponentType.FOLDER,
            containerLayout = ContainerLayoutType.GRID,
            containerColumns = 2,
            containerComponents = listOf(child1, child2)
        )
        val state = GlobalMinusOneState()
        val mapped = SelfAgentVisualGridFormatter.computeContainerGridPlacements(container, state, 260f, 1f)
        val direct = containerGridChildBounds(
            children = container.containerComponents,
            columns = state.advancedConfig.gridColumns,
            widthDp = 260f,
            stepYDp = 260f / state.advancedConfig.gridColumns,
            iconColumns = 2,
            rowGapDp = container.containerRowGapDp,
            iconLabelGapDp = container.containerIconLabelGapDp
        ).associateBy { it.item.id }
        assertEquals(direct["c2"]?.col, mapped["c2"]?.col)
        assertEquals(direct["c2"]?.row, mapped["c2"]?.row)
    }

    @Test
    fun `SelfAgentVisualGridFormatter clusters FREE rows and formats LINEAR rows`() {
        val topL = ComponentItem(id = "f1", type = ComponentType.APP_ICON, title = "左上", x = 0, y = 0, w = 8, h = 6)
        val topR = ComponentItem(id = "f2", type = ComponentType.APP_ICON, title = "右上", x = 10, y = 2, w = 8, h = 6)
        val row2 = ComponentItem(id = "f3", type = ComponentType.TEXT_LABEL, title = "第二行", x = 0, y = 9, w = 16, h = 5)
        val freeRows = SelfAgentVisualGridFormatter.buildFreeVisualRows(listOf(row2, topR, topL))
        assertEquals(2, freeRows.size)
        assertTrue(freeRows[0].jsonObject["summary"]!!.jsonPrimitive.content.contains("左上"))
        assertTrue(freeRows[0].jsonObject["summary"]!!.jsonPrimitive.content.contains("右上"))
        assertEquals(1, freeRows[1].jsonObject["items"]!!.jsonArray.size)

        val linearRows = SelfAgentVisualGridFormatter.buildLinearVisualRows(listOf(topL, row2))
        assertEquals("第1行", linearRows[0].jsonObject["posText"]!!.jsonPrimitive.content)
        assertEquals("第2行", linearRows[1].jsonObject["posText"]!!.jsonPrimitive.content)

        val autoText = ComponentItem(
            id = "auto1", type = ComponentType.TEXT_LABEL, title = "长文本",
            textContent = "A\nB\nC\nD\nE\nF\nG\nH", autoHeight = true, x = 0, y = 0, w = 8, h = 1
        )
        val measured = SelfAgentVisualGridFormatter.resolveFreeDisplayCards(
            listOf(autoText), GlobalMinusOneState(), availWidthDp = 280f, fontScale = 1f
        )
        assertTrue(measured.single().h > autoText.h)
    }

    @Test
    fun `AiUsageParser parses OpenAI usage details, detects HTTP 400 retry, and falls back to estimation`() {
        val root = Json.parseToJsonElement(
            """
            {"usage":{"prompt_tokens":1200,"completion_tokens":340,"total_tokens":1540,
            "prompt_tokens_details":{"cached_tokens":400},
            "completion_tokens_details":{"reasoning_tokens":180}}}
            """.trimIndent()
        ).jsonObject
        val parsed = AiUsageParser.parseUsageFromJson(root)
        assertNotNull(parsed)
        assertEquals(1200, parsed!!.promptTokens)
        assertEquals(340, parsed.completionTokens)
        assertEquals(1540, parsed.totalTokens)
        assertEquals(400, parsed.cachedTokens)
        assertEquals(180, parsed.reasoningTokens)
        assertFalse(parsed.estimated)

        assertTrue(AiUsageParser.shouldRetryWithoutStreamOptions(IllegalStateException("HTTP 400: unknown stream_options")))
        assertFalse(AiUsageParser.shouldRetryWithoutStreamOptions(IllegalStateException("HTTP 401: Unauthorized")))

        val est = AiUsageParser.estimateUsageForRequest(
            listOf(AiChatMessage("user", "请帮我分析这张图", imageBase64Jpeg = "abc")),
            reasoning = "思考过程",
            answer = "分析结论"
        )
        assertTrue(est.estimated)
        assertTrue(est.promptTokens >= 256)
        assertTrue(est.completionTokens > 0)
        assertNull(AiUsageParser.parseUsageFromJson(Json.parseToJsonElement("""{"choices":[]}""").jsonObject))
    }

    @Test
    fun `AiPricingCatalog applies custom prices first, localhost zero cost, and reference defaults`() {
        val usage = AiTokenUsage(promptTokens = 1_000_000, completionTokens = 500_000, totalTokens = 1_500_000)
        val custom = AiProviderProfile(
            id = "p1", name = "Custom", baseUrl = "https://api.example.com/v1",
            inputPricePerMillion = 3.0, outputPricePerMillion = 12.0, currencySymbol = "$"
        )
        val customCost = AiPricingCatalog.computeCost(custom, "deepseek-chat", usage)
        assertEquals(9.0, customCost.totalCost, 1e-6)
        assertEquals("$", customCost.currencySymbol)
        assertFalse(customCost.isEstimatedPrice)

        val local = AiProviderProfile(id = "p2", name = "Ollama", baseUrl = "http://127.0.0.1:11434/v1")
        val localCost = AiPricingCatalog.computeCost(local, "qwen2.5:7b", usage)
        assertEquals(0.0, localCost.totalCost, 1e-9)
        assertFalse(localCost.isEstimatedPrice)

        val refRate = AiPricingCatalog.resolveRate(null, "deepseek-reasoner")
        assertEquals(4.0, refRate.inputPerMillion, 1e-6)
        assertEquals(16.0, refRate.outputPerMillion, 1e-6)
        assertEquals("¥", refRate.currencySymbol)
        assertTrue(refRate.isReference)
        assertEquals("¥0.0042", AiPricingCatalog.formatCost(0.0042, "¥"))
        assertEquals("125.0k", AiPricingCatalog.formatTokenCount(125_000L))
    }

    @Test
    fun `AiUsageStatsStore applyUsageToLedger rolls over day and month while preserving allTime`() {
        val usage = AiTokenUsage(promptTokens = 1000, completionTokens = 500, totalTokens = 1500)
        val prof = AiProviderProfile(id = "ds", name = "DeepSeek", baseUrl = "https://api.deepseek.com/v1")
        val cost = AiPricingCatalog.computeCost(prof, "deepseek-chat", usage)

        val s1 = AiUsageStatsStore.applyUsageToLedger(
            AiUsageLedgerSnapshot(), AiUsageSlot.AGENT, "DeepSeek", "deepseek-chat", usage, cost, "2026-12-03", "2026-12"
        )
        assertEquals(1500L, s1.today.totalTokens)
        assertEquals(1500L, s1.month.totalTokens)
        assertEquals(1500L, s1.allTime.totalTokens)

        val s2 = AiUsageStatsStore.applyUsageToLedger(
            s1, AiUsageSlot.TRANSLATE, "DeepSeek", "deepseek-chat", usage, cost, "2026-12-04", "2026-12"
        )
        assertEquals(1500L, s2.today.totalTokens)
        assertEquals(3000L, s2.month.totalTokens)
        assertEquals(3000L, s2.allTime.totalTokens)
        assertEquals(1500L, s2.bySlot[AiUsageSlot.TRANSLATE.name]?.totalTokens)
    }

    @Test
    fun `runStreamingAgentLoop accumulates usage and keeps thinking open across tool steps`() = runBlocking {
        val repo = MinusOneRepository(MemoryPreferences())
        val prof = AiProviderProfile(
            id = "ds", name = "DeepSeek", baseUrl = "https://api.deepseek.com/v1",
            inputPricePerMillion = 2.0, outputPricePerMillion = 8.0, currencySymbol = "¥"
        )
        val cfg = AgentStreamConfig(
            context = null,
            repo = repo,
            privacy = AgentPrivacySettings(),
            profile = prof,
            model = "deepseek-reasoner",
            apiKey = "sk-test",
            latestUserText = "检查健康度",
            attachment = null,
            readToolExecutor = { _, _, _, _ -> """{"ok":true}""" }
        )
        var bubble = AgentChatUiMessage(id = 10L, role = AgentMessageRole.ASSISTANT, text = "", isStreaming = true)
        val seed = listOf(AgentChatUiMessage(9L, AgentMessageRole.USER, "检查健康度"), bubble)
        val sawThinkingTrue = mutableListOf<Boolean>()
        val sawThinkingClearedWhileStreaming = mutableListOf<Boolean>()
        var step = 0
        runStreamingAgentLoop(
            cfg = cfg,
            assistantId = 10L,
            historySnapshot = seed,
            streamExecutor = { _, onDelta ->
                step++
                if (step == 1) {
                    onDelta(AiStreamDelta(reasoning = "先调用只读健康检查", text = "", isThinking = true))
                    onDelta(AiStreamDelta(reasoning = "先调用只读健康检查", text = "", isThinking = false))
                    Result.success(
                        AiChatResponse(
                            text = "",
                            toolCalls = listOf(AiToolCallChunk("c1", "get_runtime_health", "{}")),
                            rawBody = "",
                            reasoning = "先调用只读健康检查",
                            usage = AiTokenUsage(promptTokens = 500, completionTokens = 100, totalTokens = 600)
                        )
                    )
                } else {
                    onDelta(AiStreamDelta(reasoning = "汇总结论", text = "一切正常。", isThinking = false))
                    Result.success(
                        AiChatResponse(
                            text = "一切正常。",
                            toolCalls = emptyList(),
                            rawBody = "",
                            reasoning = "汇总结论",
                            usage = AiTokenUsage(promptTokens = 700, completionTokens = 200, totalTokens = 900)
                        )
                    )
                }
            },
            patchBubble = { _, transform ->
                bubble = transform(bubble)
                if (step == 1 && bubble.isStreaming) {
                    if (bubble.isThinkingNow) sawThinkingTrue += true
                    if (!bubble.isThinkingNow && bubble.text.isBlank()) sawThinkingClearedWhileStreaming += true
                }
            }
        )
        assertTrue(sawThinkingTrue.isNotEmpty())
        assertTrue(sawThinkingClearedWhileStreaming.isNotEmpty())
        assertFalse(bubble.isStreaming)
        assertFalse(bubble.isThinkingNow)
        assertEquals(1200, bubble.usage?.promptTokens)
        assertEquals(300, bubble.usage?.completionTokens)
        assertEquals(1500, bubble.usage?.totalTokens)
        assertEquals((1200 / 1_000_000.0) * 2.0 + (300 / 1_000_000.0) * 8.0, bubble.costAmount, 1e-8)
    }

    @Test
    fun `AiAttachmentImporter pixel cap and EXIF orientation transform work accurately`() {
        val sample = computeInSampleSize(srcW = 10_000, srcH = 500, maxDim = 2048, maxPixels = 2_000_000L)
        assertTrue((10_000 / sample).toLong() * (500 / sample) <= 2_000_000L)
        assertEquals(90f to false, exifOrientationTransform(ExifInterface.ORIENTATION_ROTATE_90))
        assertEquals(180f to false, exifOrientationTransform(ExifInterface.ORIENTATION_ROTATE_180))
        assertEquals(270f to false, exifOrientationTransform(ExifInterface.ORIENTATION_ROTATE_270))
        assertEquals(0f to true, exifOrientationTransform(ExifInterface.ORIENTATION_FLIP_HORIZONTAL))
        assertEquals(180f to true, exifOrientationTransform(ExifInterface.ORIENTATION_FLIP_VERTICAL))
        assertEquals(90f to true, exifOrientationTransform(ExifInterface.ORIENTATION_TRANSPOSE))
        assertEquals(270f to true, exifOrientationTransform(ExifInterface.ORIENTATION_TRANSVERSE))

        val okStream = BoundedImageInputStream(ByteArrayInputStream(ByteArray(16)), maxBytes = 16L)
        assertEquals(16, okStream.read(ByteArray(32)))
        val overLimitErr = runCatching {
            BoundedImageInputStream(ByteArrayInputStream(ByteArray(32)), maxBytes = 16L).use { s ->
                val buf = ByteArray(32)
                s.read(buf)
            }
        }.exceptionOrNull()
        assertTrue(overLimitErr is IOException)
    }

    @Test
    fun `CustomCardStoreRegistry atomic update and Audit 10 static source guards hold`() {
        val before = CustomCardStoreRegistry.revision.value
        CustomCardStoreRegistry.notifyChanged()
        assertEquals(before + 1L, CustomCardStoreRegistry.revision.value)

        val root = resolveSourceRoot()
        val rootsRows = File(root, "ui/panel/file/FileBrowserRootsAndRows.kt").readText()
        assertTrue(rootsRows.contains("vol-\${it.index}-\${it.value.title}"))

        val browserSheets = File(root, "browser/BrowserReaderAndSheets.kt").readText()
        assertTrue(browserSheets.contains("entries.distinctBy { it.url }"))

        val mgmtPanel = File(root, "ui/panel/file/FileManagementPanel.kt").readText()
        assertTrue(mgmtPanel.contains("config.favorites.distinctBy"))
        assertTrue(mgmtPanel.contains("config.roots.distinctBy"))

        val shell = File(root, "ui/settings/MainWorkspaceShell.kt").readText()
        assertFalse(shell.contains("MainWorkspaceTab.valueOf"))
        assertFalse(shell.contains("TriggerSegment.valueOf"))
        assertFalse(shell.contains("ToolsSegment.valueOf"))

        val appFile = File(root, "GlobalMinusOneApplication.kt").readText()
        assertTrue(appFile.contains("TRIM_MEMORY_COMPLETE -> MemoryTrimAction.SEVERE_TRIM"))
        assertTrue(appFile.contains("SelfAgentOrchestrator.trimMemoryCaches()"))

        val orch = File(root, "system/agent/SelfAgentOrchestrator.kt").readText()
        assertTrue(orch.contains("fun trimMemoryCaches() = synchronized(confirmLock)"))

        val subPanel = File(root, "ui/panel/StandaloneToolSubPanel.kt").readText()
        assertTrue(subPanel.contains("AiCaptureReturnTarget.PANEL_SUB_AI"))
    }
}
