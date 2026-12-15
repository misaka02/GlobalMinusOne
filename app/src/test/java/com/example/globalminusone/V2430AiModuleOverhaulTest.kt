package com.example.globalminusone

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.agent.AgentPromptBuilder
import com.example.globalminusone.data.agent.AgentToolExecutionTrace
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.ai.AiCostSource
import com.example.globalminusone.data.ai.AiGenerationParams
import com.example.globalminusone.data.ai.AiHistoryContextTier
import com.example.globalminusone.data.ai.AiLiveModelMeta
import com.example.globalminusone.data.ai.AiModelOverride
import com.example.globalminusone.data.ai.AiPricingCatalog
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiReasoningEffort
import com.example.globalminusone.data.ai.AiTokenUsage
import com.example.globalminusone.data.ai.AiUsageLedgerSnapshot
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.ai.encodeModelOverride
import com.example.globalminusone.data.ai.resolveEffectiveCapabilities
import com.example.globalminusone.system.agent.AgentStreamConfig
import com.example.globalminusone.system.agent.SelfAgentContextOptimizer
import com.example.globalminusone.system.agent.runStreamingAgentLoop
import com.example.globalminusone.system.ai.AiChatMessage
import com.example.globalminusone.system.ai.AiChatRequest
import com.example.globalminusone.system.ai.AiChatResponse
import com.example.globalminusone.system.ai.AiClientCompatPolicy
import com.example.globalminusone.system.ai.AiLivePricingStore
import com.example.globalminusone.system.ai.AiRejectedParamKind
import com.example.globalminusone.system.ai.AiRequestCompatFlags
import com.example.globalminusone.system.ai.AiStreamDelta
import com.example.globalminusone.system.ai.AiUsageParser
import com.example.globalminusone.system.ai.AiUsageStatsStore
import com.example.globalminusone.system.ai.SharedAiLlmClient
import com.example.globalminusone.system.ai.applyRejectedParamFallback
import com.example.globalminusone.system.ai.parseLiteLlmPricingJson
import com.example.globalminusone.system.ai.parseModelsDevJson
import com.example.globalminusone.system.ai.parseModelsWithMetadata
import com.example.globalminusone.system.ai.parseOpenRouterModelsMeta
import com.example.globalminusone.ui.panel.agent.AgentMarkdownBlock
import com.example.globalminusone.ui.panel.agent.AgentMarkdownParser
import com.example.globalminusone.ui.panel.agent.extractMarkdownHeadings
import com.example.globalminusone.ui.panel.agent.findBlockSearchMatches
import com.example.globalminusone.ui.panel.agent.isAgentListNearBottom
import com.example.globalminusone.ui.settings.AiProfileDraft
import com.example.globalminusone.ui.settings.buildSavedDraftProfile
import com.example.globalminusone.ui.settings.switchDraftSelectedModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.UUID

class V2430AiModuleOverhaulTest {

    @After
    fun tearDown() {
        AiClientCompatPolicy.resetForTests()
        AiLivePricingStore.resetForTests()
    }

    @Test
    fun `generation params adapt per model family and fall back cleanly on HTTP 400 param errors`() {
        val o3Req = AiChatRequest(
            baseUrl = "https://api.openai.com/v1",
            apiKey = "sk",
            model = "o3-mini",
            messages = listOf(AiChatMessage("user", "hi")),
            generationParams = AiGenerationParams(reasoningEffort = AiReasoningEffort.HIGH, maxOutputTokens = 8192)
        )
        val o3Payload = SharedAiLlmClient.buildChatPayload(o3Req)
        assertNull("Strict reasoning models omit default temperature", o3Payload["temperature"])
        assertEquals("high", o3Payload["reasoning_effort"]?.jsonPrimitive?.contentOrNull)
        assertEquals(8192, o3Payload["max_completion_tokens"]?.jsonPrimitive?.intOrNull)

        val qwenOffReq = AiChatRequest(
            baseUrl = "https://api.siliconflow.cn/v1",
            apiKey = "sk",
            model = "Qwen/Qwen3-32B",
            messages = listOf(AiChatMessage("user", "hi")),
            generationParams = AiGenerationParams(reasoningEffort = AiReasoningEffort.OFF, temperature = 0.7, maxOutputTokens = 4096)
        )
        val qwenPayload = SharedAiLlmClient.buildChatPayload(qwenOffReq)
        assertEquals(false, qwenPayload["enable_thinking"]?.jsonPrimitive?.booleanOrNull)
        assertEquals(0.7, qwenPayload["temperature"]?.jsonPrimitive?.doubleOrNull ?: 0.0, 1e-6)
        assertEquals(4096, qwenPayload["max_tokens"]?.jsonPrimitive?.intOrNull)

        val orReq = AiChatRequest(
            baseUrl = "https://openrouter.ai/api/v1",
            apiKey = "sk",
            model = "anthropic/claude-sonnet-4",
            messages = listOf(AiChatMessage("user", "hi")),
            generationParams = AiGenerationParams(reasoningEffort = AiReasoningEffort.MEDIUM)
        )
        val orPayload = SharedAiLlmClient.buildChatPayload(orReq)
        assertEquals("medium", orPayload["reasoning"]?.jsonObject?.get("effort")?.jsonPrimitive?.contentOrNull)

        assertEquals(
            AiRejectedParamKind.REASONING_PARAM,
            AiClientCompatPolicy.detectRejectedParamKind(IllegalStateException("HTTP 400: unknown parameter reasoning_effort"))
        )
        assertEquals(
            AiRejectedParamKind.TEMPERATURE,
            AiClientCompatPolicy.detectRejectedParamKind(IllegalStateException("HTTP 400: Invalid temperature for this reasoning model"))
        )
        assertEquals(
            AiRejectedParamKind.MAX_COMPLETION_TOKENS_FALLBACK,
            AiClientCompatPolicy.detectRejectedParamKind(IllegalStateException("HTTP 422: extra_forbidden max_completion_tokens"))
        )
        val step1 = applyRejectedParamFallback(
            AiRequestCompatFlags(useMaxCompletionTokens = true),
            AiRejectedParamKind.MAX_COMPLETION_TOKENS_FALLBACK
        )
        assertNotNull(step1)
        assertFalse(step1!!.useMaxCompletionTokens)
        assertTrue(step1.sendMaxTokens)
        assertNull("Never silently drop max_tokens after falling back", applyRejectedParamFallback(step1, AiRejectedParamKind.MAX_COMPLETION_TOKENS_FALLBACK))
        assertNull("Never silently drop explicit user temperature", applyRejectedParamFallback(AiRequestCompatFlags(), AiRejectedParamKind.TEMPERATURE, hasExplicitTemperature = true))
        assertNotNull("Implicit default temperature can be omitted", applyRejectedParamFallback(AiRequestCompatFlags(), AiRejectedParamKind.TEMPERATURE, hasExplicitTemperature = false))

        // OpenRouter Qwen3 OFF uses OpenRouter reasoning dialect
        val orQwenOff = SharedAiLlmClient.buildChatPayload(
            AiChatRequest(
                baseUrl = "https://openrouter.ai/api/v1", apiKey = "sk", model = "qwen/qwen3-32b",
                messages = listOf(AiChatMessage("user", "hi")),
                generationParams = AiGenerationParams(reasoningEffort = AiReasoningEffort.OFF)
            )
        )
        assertEquals("none", orQwenOff["reasoning"]?.jsonObject?.get("effort")?.jsonPrimitive?.contentOrNull)
        assertNull(orQwenOff["enable_thinking"])
    }

    @Test
    fun `live pricing parsers and cache-hit discount compute accurate per-model costs`() {
        val orRaw = """
            {"data":[{
              "id":"anthropic/claude-sonnet-4-5",
              "context_length":200000,
              "architecture":{"input_modalities":["text","image"]},
              "supported_parameters":["tools","reasoning","temperature"],
              "pricing":{"prompt":"0.000003","completion":"0.000015","input_cache_read":"0.0000003"}
            }]}
        """.trimIndent()
        val orParsed = parseOpenRouterModelsMeta(orRaw)
        val sonnet = orParsed["claude-sonnet-4-5"]
        assertNotNull(sonnet)
        assertEquals(3.0, sonnet!!.inputPerMillion, 1e-6)
        assertEquals(15.0, sonnet.outputPerMillion, 1e-6)
        assertEquals(0.3, sonnet.cacheReadPerMillion ?: 0.0, 1e-6)
        assertEquals(true, sonnet.supportsVision)
        assertEquals(true, sonnet.supportsTools)
        assertEquals(true, sonnet.supportsReasoning)

        val devRaw = """{"deepseek":{"models":{"deepseek-v3.2":{"reasoning":true,"tool_call":true,"limit":{"context":128000},"cost":{"input":0.28,"output":0.42,"cache_read":0.028}}}}}"""
        val devParsed = parseModelsDevJson(devRaw)
        assertEquals(0.28, devParsed["deepseek-v3.2"]!!.inputPerMillion, 1e-6)
        assertEquals(0.028, devParsed["deepseek-v3.2"]!!.cacheReadPerMillion ?: 0.0, 1e-6)

        val liteRaw = """{"gpt-5":{"mode":"chat","input_cost_per_token":0.00000125,"output_cost_per_token":0.00001,"cache_read_input_token_cost":0.000000125,"supports_vision":true,"supports_function_calling":true,"supports_reasoning":true}}"""
        val liteParsed = parseLiteLlmPricingJson(liteRaw)
        assertEquals(1.25, liteParsed["gpt-5"]!!.inputPerMillion, 1e-6)

        val fetched = parseModelsWithMetadata(orRaw, "OpenRouter")
        assertEquals(listOf("anthropic/claude-sonnet-4-5"), fetched.models)
        assertTrue("anthropic/claude-sonnet-4-5" in fetched.metadataByModel)

        val usageWithCache = AiTokenUsage(promptTokens = 1_000_000, completionTokens = 100_000, totalTokens = 1_100_000, cachedTokens = 800_000)
        val cost = AiPricingCatalog.computeCost(null, "claude-sonnet-4-5", usageWithCache, liveMeta = sonnet)
        // uncached 0.2M * 3 = 0.6; cached 0.8M * 0.3 = 0.24; output 0.1M * 15 = 1.5 -> total 2.34 (saved 2.16)
        assertEquals(2.34, cost.totalCost, 1e-6)
        assertEquals(2.16, cost.cacheSavedCost, 1e-6)
        assertEquals(AiCostSource.LIVE_CATALOG, cost.costSource)

        // Per-model override beats profile-level pricing
        val multiProfile = AiProviderProfile(
            id = "agg", name = "Agg", baseUrl = "https://relay.example.com/v1",
            models = listOf("cheap", "expensive"), selectedModel = "cheap",
            inputPricePerMillion = 10.0, outputPricePerMillion = 30.0, currencySymbol = "$",
            modelOverridesEncoded = mapOf(
                "cheap" to encodeModelOverride(
                    AiModelOverride(inputPricePerMillion = 0.5, outputPricePerMillion = 1.5, cacheReadPricePerMillion = 0.05, currencySymbol = "$")
                )
            )
        )
        val cheapRate = AiPricingCatalog.resolveRate(multiProfile, "cheap")
        assertEquals(0.5, cheapRate.inputPerMillion, 1e-6)
        assertEquals(0.05, cheapRate.cacheReadPerMillion ?: 0.0, 1e-6)
    }

    @Test
    fun `live pricing store falls back across sources and persists compact cache`() = runBlocking {
        val dir = File("build/tmp/v2430-pricing-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val ctx = V2430TestContext(dir)
            val res = AiLivePricingStore.refreshNow(ctx, nowMs = 1_700_000_000_000L) { url ->
                if (url.contains("openrouter")) throw IOException("network blocked")
                """{"openai":{"models":{"gpt-5-mini":{"reasoning":true,"tool_call":true,"cost":{"input":0.25,"output":2.0,"cache_read":0.025}}}}}"""
            }
            assertTrue(res.isSuccess)
            assertEquals("models.dev", res.getOrThrow().sourceName)
            val looked = AiPricingCatalog.lookupLiveMeta("openai/gpt-5-mini-20260101")
            assertNotNull(looked)
            assertEquals(0.25, looked!!.inputPerMillion, 1e-6)

            // Provider-scoped endpoint metadata does not leak across providers
            AiLivePricingStore.mergeProviderEndpointMeta(
                ctx, "ProviderA",
                mapOf("shared-model" to AiLiveModelMeta(inputPerMillion = 1.0, outputPerMillion = 2.0, currencySymbol = "$")),
                providerBaseUrl = "https://a.example.com/v1"
            )
            AiLivePricingStore.mergeProviderEndpointMeta(
                ctx, "ProviderB",
                mapOf("shared-model" to AiLiveModelMeta(inputPerMillion = 9.0, outputPerMillion = 18.0, currencySymbol = "$")),
                providerBaseUrl = "https://b.example.com/v1"
            )
            assertEquals(1.0, AiPricingCatalog.lookupLiveMeta("shared-model", "https://a.example.com/v1")?.inputPerMillion ?: 0.0, 1e-6)
            assertEquals(9.0, AiPricingCatalog.lookupLiveMeta("shared-model", "https://b.example.com/v1")?.inputPerMillion ?: 0.0, 1e-6)

            // OCR slot resolves a vision-capable model, not a non-vision selectedModel; qualified overrides stay isolated
            val mixed = AiProviderProfile(
                id = "mix", name = "Mix", baseUrl = "https://mix.example.com/v1",
                models = listOf("vendor-a/shared", "vendor-b/shared"), selectedModel = "vendor-a/shared",
                supportsVision = false,
                modelOverridesEncoded = mapOf("vendor-b/shared" to encodeModelOverride(AiModelOverride(supportsVision = true)))
            )
            val ocrTarget = com.example.globalminusone.data.ai.AiModelPoolPolicy.resolveActiveTarget(
                com.example.globalminusone.data.ai.AiModelPoolConfig(profiles = listOf(mixed)),
                AiUsageSlot.VISION_OCR
            )
            assertEquals("vendor-b/shared", ocrTarget?.model)
            assertFalse(resolveEffectiveCapabilities(mixed, "vendor-a/shared").supportsVision)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `per-model draft switching isolates prices and cancel records in-flight step estimate`() = runBlocking {
        val d0 = AiProfileDraft(
            name = "OR", baseUrl = "https://openrouter.ai/api/v1",
            modelsText = "m1, m2", selectedModel = "m1",
            inputPriceText = "1.5", outputPriceText = "6.0", cachePriceText = "0.15", currencySymbol = "$"
        )
        val d1 = switchDraftSelectedModel(d0, "m2").copy(inputPriceText = "0.2", outputPriceText = "0.8")
        val saved = buildSavedDraftProfile(d1).getOrThrow()
        assertEquals(1.5, saved.decodedOverrides()["m1"]?.inputPricePerMillion ?: 0.0, 1e-6)
        assertEquals(0.2, saved.decodedOverrides()["m2"]?.inputPricePerMillion ?: 0.0, 1e-6)
        assertEquals(0.0, saved.inputPricePerMillion, 1e-6)

        val repo = MinusOneRepository(MemoryPreferences())
        val prof = AiProviderProfile(
            id = "p", name = "P", baseUrl = "https://api.example.com/v1",
            modelOverridesEncoded = mapOf("gpt-5" to encodeModelOverride(AiModelOverride(supportsVision = true, supportsTools = false)))
        )
        assertFalse(resolveEffectiveCapabilities(prof, "gpt-5").supportsTools)
        var bubble = AgentChatUiMessage(2L, AgentMessageRole.ASSISTANT, "", isStreaming = true)
        val cfg = AgentStreamConfig(
            context = null, repo = repo, privacy = AgentPrivacySettings(),
            profile = prof, model = "gpt-5", apiKey = "sk", latestUserText = "分析一下长文档", attachment = null
        )
        var cancelled = false
        try {
            runStreamingAgentLoop(cfg, 2L, listOf(AgentChatUiMessage(1L, AgentMessageRole.USER, "分析一下长文档")), { _, onDelta ->
                onDelta(AiStreamDelta("正在深入分析第一段与第二段", "这是已经输出的部分正文内容", isThinking = false))
                throw CancellationException("user stopped")
            }) { _, tx -> bubble = tx(bubble) }
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertNotNull("Cancelled in-flight step must still record estimated usage", bubble.usage)
        assertTrue(bubble.usage!!.totalTokens > 0)
        assertTrue(bubble.usage!!.estimated)

        val snap = AiUsageStatsStore.applyUsageToLedger(
            AiUsageLedgerSnapshot(), AiUsageSlot.AGENT, "P", "gpt-5",
            AiTokenUsage(1000, 500, 1500, cachedTokens = 600),
            AiPricingCatalog.computeCost(prof, "gpt-5", AiTokenUsage(1000, 500, 1500, cachedTokens = 600)),
            "2026-12-15", "2026-12", apiCalls = 4
        )
        assertEquals(1, snap.today.requestCount)
        assertEquals(4, snap.today.apiCallCount)
        assertEquals(600L, snap.today.cachedTokens)
    }

    @Test
    fun `tool schemas include strict enums, prompt avoids false custom card mounts, and reader parses tables`() {
        val tools = AgentToolRegistry.buildOpenAiToolsArray(includeCustomCardTool = true)
        val queryLogs = tools.first { it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.contentOrNull == "query_runtime_logs" }
        val levelEnum = queryLogs.jsonObject["function"]!!.jsonObject["parameters"]!!.jsonObject["properties"]!!
            .jsonObject["level"]!!.jsonObject["enum"]?.jsonArray?.map { it.jsonPrimitive.contentOrNull }
        assertEquals(listOf("INFO", "WARN", "ERROR"), levelEnum)

        assertFalse(AgentPromptBuilder.shouldIncludeCustomCardGuide("把我的微信应用卡片删掉"))
        assertFalse(AgentPromptBuilder.shouldIncludeCustomCardGuide("修复悬浮窗无法呼出的问题"))
        assertTrue(AgentPromptBuilder.shouldIncludeCustomCardGuide("帮我写一个自定义卡片"))

        val hist = SelfAgentContextOptimizer.buildHistoryMessages(
            allMessages = listOf(
                AgentChatUiMessage(1L, AgentMessageRole.USER, "检查布局"),
                AgentChatUiMessage(2L, AgentMessageRole.ASSISTANT, "已检查完成", traces = listOf(AgentToolExecutionTrace("inspect_panel_structure", "2页 12卡")))
            ),
            systemPrompt = "sys", latestAttachment = null, supportsVision = false, excludeMessageId = 99L,
            contextTier = AiHistoryContextTier.EXTENDED
        )
        assertTrue(hist.last().text.contains("[工具摘要: inspect_panel_structure"))

        val md = """
            # 方案总览
            | 模块 | 状态 |
            | --- | --- |
            | 计费 | 已优化 |
            | 阅读器 | 已上线 |
            ## 细节说明
            普通段落包含关键词缓存折扣。
        """.trimIndent()
        val blocks = AgentMarkdownParser.parse(md)
        val table = blocks.filterIsInstance<AgentMarkdownBlock.Table>().single()
        assertEquals(listOf("模块", "状态"), table.headers)
        assertEquals(2, table.rows.size)
        assertEquals(2, extractMarkdownHeadings(blocks).size)
        assertEquals(1, findBlockSearchMatches(blocks, "缓存折扣").size)

        assertTrue(isAgentListNearBottom(totalItemsCount = 5, lastVisibleIndex = 4, lastVisibleBottomPx = 1020, viewportEndPx = 1000))
        assertFalse(isAgentListNearBottom(totalItemsCount = 5, lastVisibleIndex = 4, lastVisibleBottomPx = 1500, viewportEndPx = 1000))
        assertTrue(AiUsageParser.estimateImageTokens("a".repeat(100_000)) >= 765)
    }
}

private class V2430TestContext(private val root: File) : ContextWrapper(null) {
    private val prefs = LinkedHashMap<String, SharedPreferences>()
    override fun getApplicationContext(): Context = this
    override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
        prefs.getOrPut(name ?: "default") { V2430MemoryPrefs() }
}

private class V2430MemoryPrefs : SharedPreferences {
    private val map = LinkedHashMap<String, Any?>()
    override fun getAll(): MutableMap<String, *> = map.toMutableMap()
    override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
    override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
    override fun contains(key: String?): Boolean = key != null && key in map
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val staged = LinkedHashMap<String, Any?>()
        override fun putString(k: String?, v: String?) = apply { if (k != null) staged[k] = v }
        override fun putStringSet(k: String?, v: MutableSet<String>?) = this
        override fun putInt(k: String?, v: Int) = apply { if (k != null) staged[k] = v }
        override fun putLong(k: String?, v: Long) = apply { if (k != null) staged[k] = v }
        override fun putFloat(k: String?, v: Float) = apply { if (k != null) staged[k] = v }
        override fun putBoolean(k: String?, v: Boolean) = apply { if (k != null) staged[k] = v }
        override fun remove(k: String?) = apply { if (k != null) staged[k] = null }
        override fun clear() = apply { map.clear() }
        override fun commit(): Boolean { staged.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }; return true }
        override fun apply() { commit() }
    }
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}
