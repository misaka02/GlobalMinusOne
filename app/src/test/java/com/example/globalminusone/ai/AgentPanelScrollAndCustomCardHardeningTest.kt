package com.example.globalminusone.ai

import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.customcard.CustomCardPackageStore
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeCardSpec
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeExpressionEngine
import com.example.globalminusone.data.customcard.DeclarativeNode
import com.example.globalminusone.data.customcard.DeclarativeSpecValidator
import com.example.globalminusone.data.customcard.parseTargetEpochMs
import com.example.globalminusone.data.ai.AiModelPoolPolicy
import com.example.globalminusone.system.agent.AgentStreamConfig
import com.example.globalminusone.system.agent.SelfAgentActionRunner
import com.example.globalminusone.system.agent.SelfAgentMutationExecutors
import com.example.globalminusone.system.agent.SelfAgentWriteTools
import com.example.globalminusone.system.agent.runStreamingAgentLoop
import com.example.globalminusone.system.ai.AiChatRequest
import com.example.globalminusone.system.ai.AiChatResponse
import com.example.globalminusone.system.ai.AiToolCallChunk
import com.example.globalminusone.system.ai.SharedAiLlmClient
import com.example.globalminusone.ui.panel.customcard.computeSafeImageSampleSize
import com.example.globalminusone.ui.panel.editor.effectiveDragEdgeVelocity
import com.example.globalminusone.ui.panel.layout.canFreeCanvasScrollVertically
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import com.example.globalminusone.testsupport.MemoryPreferences
import com.example.globalminusone.data.policy.WidgetBindingPolicy

class AgentPanelScrollAndCustomCardHardeningTest {

    private fun sampleCardObject(id: String, name: String): JsonObject = buildJsonObject {
        put("manifest", buildJsonObject {
            put("schemaVersion", 1)
            put("id", id)
            put("name", name)
            put("runtime", "DECLARATIVE")
        })
        put("spec", buildJsonObject {
            put("body", JsonArray(listOf(buildJsonObject {
                put("type", "text")
                put("text", "Hello Card")
            })))
        })
    }

    private fun sampleStreamConfig(repo: MinusOneRepository, filesDir: File): AgentStreamConfig = AgentStreamConfig(
        context = null,
        repo = repo,
        privacy = AgentPrivacySettings(),
        profile = AiProviderProfile(
            id = "ds",
            name = "DeepSeek",
            baseUrl = "https://api.deepseek.com/v1",
            models = listOf("deepseek-reasoner"),
            selectedModel = "deepseek-reasoner",
            supportsVision = false,
            supportsTools = true
        ),
        model = "deepseek-reasoner",
        apiKey = "sk-test",
        latestUserText = "帮我写一个自定义卡片",
        attachment = null,
        customCardFilesDir = filesDir,
        readToolExecutor = { _, _, _, _ -> "{\"pages\":1}" }
    )

    @Test
    fun streamingRunnerExecutesFinalStepCardBuildAndPreservesReasoningContent() = runBlocking {
        val tempDir = Files.createTempDirectory("v2230_stream_final").toFile()
        try {
            val repo = MinusOneRepository(MemoryPreferences())
            var bubble = AgentChatUiMessage(id = 2L, role = AgentMessageRole.ASSISTANT, text = "", isStreaming = true)
            val history = listOf(AgentChatUiMessage(id = 1L, role = AgentMessageRole.USER, text = "做个卡片"), bubble)
            val capturedRequests = mutableListOf<AiChatRequest>()
            var callIndex = 0
            val executor: suspend (AiChatRequest, (com.example.globalminusone.system.ai.AiStreamDelta) -> Unit) -> Result<AiChatResponse> =
                { req, _ ->
                    capturedRequests += req
                    val step = callIndex++
                    if (step < 11) {
                        val tc = AiToolCallChunk("call_$step", AgentToolRegistry.TOOL_INSPECT_PANEL, "{}")
                        Result.success(AiChatResponse("", listOf(tc), "{}", reasoning = "step$step-thought"))
                    } else {
                        val args = buildJsonObject { put("code", sampleCardObject("v2230.step6.card", "末步卡片")) }.toString()
                        val tc = AiToolCallChunk("call_11", AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD, args)
                        Result.success(AiChatResponse("", listOf(tc), "{}", reasoning = "step11-thought"))
                    }
                }
            runStreamingAgentLoop(sampleStreamConfig(repo, tempDir), 2L, history, executor) { id, transform ->
                if (id == 2L) bubble = transform(bubble)
            }
            assertEquals(12, capturedRequests.size)
            val step1Payload = SharedAiLlmClient.buildChatPayload(capturedRequests[1])
            val assistantMsg = step1Payload["messages"]!!.jsonArray[2].jsonObject
            assertEquals("step0-thought", assistantMsg["reasoning_content"]?.jsonPrimitive?.content)
            assertFalse(bubble.isStreaming)
            assertEquals(1, bubble.pendingActions.size)
            assertEquals("v2230.step6.card", bubble.pendingActions.first().stagedCustomCard?.manifest?.id)
            assertTrue(bubble.traces.any { it.toolName == AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD && !it.isError })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun streamingRunnerPreservesStagedPreviewWhenNextStepFails() = runBlocking {
        val tempDir = Files.createTempDirectory("v2230_stream_keep").toFile()
        try {
            val repo = MinusOneRepository(MemoryPreferences())
            var bubble = AgentChatUiMessage(id = 2L, role = AgentMessageRole.ASSISTANT, text = "", isStreaming = true)
            val history = listOf(AgentChatUiMessage(id = 1L, role = AgentMessageRole.USER, text = "做个卡片"), bubble)
            var step = 0
            val executor: suspend (AiChatRequest, (com.example.globalminusone.system.ai.AiStreamDelta) -> Unit) -> Result<AiChatResponse> =
                { _, _ ->
                    if (step++ == 0) {
                        val args = buildJsonObject {
                            put("code", sampleCardObject("v2230.kept.card", "断点保留卡").toString())
                        }.toString()
                        Result.success(AiChatResponse("", listOf(AiToolCallChunk("c0", AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD, args)), "{}"))
                    } else {
                        Result.failure(IllegalStateException("network dropped"))
                    }
                }
            runStreamingAgentLoop(sampleStreamConfig(repo, tempDir), 2L, history, executor) { id, transform ->
                if (id == 2L) bubble = transform(bubble)
            }
            assertFalse(bubble.isStreaming)
            assertFalse(bubble.isError)
            assertEquals(1, bubble.pendingActions.size)
            assertEquals("v2230.kept.card", bubble.pendingActions.first().stagedCustomCard?.manifest?.id)
            assertTrue(bubble.text.contains("已保留已生成的卡片预览"))
            assertTrue(bubble.traces.isNotEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun streamingRunnerStagesFallbackCardFromProseWhenNoToolCalled() = runBlocking {
        val tempDir = Files.createTempDirectory("v2230_stream_fallback").toFile()
        try {
            val repo = MinusOneRepository(MemoryPreferences())
            var bubble = AgentChatUiMessage(id = 2L, role = AgentMessageRole.ASSISTANT, text = "", isStreaming = true)
            val history = listOf(AgentChatUiMessage(id = 1L, role = AgentMessageRole.USER, text = "做个卡片"), bubble)
            val fenced = "直接给你卡片：\n```json\n${sampleCardObject("v2230.fallback.card", "正文兜底卡")}\n```"
            val executor: suspend (AiChatRequest, (com.example.globalminusone.system.ai.AiStreamDelta) -> Unit) -> Result<AiChatResponse> =
                { _, _ -> Result.success(AiChatResponse(fenced, emptyList(), "{}")) }
            runStreamingAgentLoop(sampleStreamConfig(repo, tempDir), 2L, history, executor) { id, transform ->
                if (id == 2L) bubble = transform(bubble)
            }
            assertEquals(1, bubble.pendingActions.size)
            assertEquals("v2230.fallback.card", bubble.pendingActions.first().stagedCustomCard?.manifest?.id)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun layoutLockedAllowsCustomCardPreviewAndLibraryOnlyInstall() {
        val tempDir = Files.createTempDirectory("v2230_locked_card").toFile()
        try {
            val repo = MinusOneRepository(MemoryPreferences())
            assertTrue(repo.setLayoutLocked(true))
            val beforeCount = repo.state.value.pages.first().components.size
            val args = buildJsonObject { put("code", sampleCardObject("v2230.locked.card", "锁定预览卡")) }
            val staged = SelfAgentWriteTools.stageWriteAction(tempDir, repo, AgentToolRegistry.TOOL_BUILD_CUSTOM_CARD, args)
            val action = staged.pendingAction
            assertNotNull(action)
            assertNotNull(action!!.stagedCustomCard)
            assertTrue(action.summary.contains("布局已锁定"))
            val resultMsg = SelfAgentActionRunner.applyCustomCardInstallForDir(tempDir, repo, action)
            assertTrue(resultMsg.contains("本地卡片库"))
            assertTrue(resultMsg.contains("布局已锁定"))
            assertTrue(CustomCardPackageStore.forAppFilesDir(tempDir).listInstalled().any { it.manifest.id == "v2230.locked.card" })
            assertEquals(beforeCount, repo.state.value.pages.first().components.size)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun editDragEdgeVelocityFreezesOverTrashAndFreeLayoutScrollReactsToCanvasGrowth() {
        assertTrue(effectiveDragEdgeVelocity(y = 990f, height = 1000f, edge = 64f, maximum = 620f, hoveringTrash = false) > 0f)
        assertEquals(0f, effectiveDragEdgeVelocity(y = 990f, height = 1000f, edge = 64f, maximum = 620f, hoveringTrash = true), 0.0001f)
        assertFalse(canFreeCanvasScrollVertically(scrollMaxValue = 0, scrollValue = 0, canvasHeightPx = 800f, viewportMaxHeightPx = 900f))
        assertTrue(canFreeCanvasScrollVertically(scrollMaxValue = 0, scrollValue = 0, canvasHeightPx = 1200f, viewportMaxHeightPx = 900f))
    }

    @Test
    fun imageSampleSizeRejectsDecompressionBombsAndDownsamplesLargeImages() {
        assertNull(computeSafeImageSampleSize(0, 100))
        assertNull(computeSafeImageSampleSize(9000, 100))
        assertNull(computeSafeImageSampleSize(7000, 6000))
        assertEquals(1, computeSafeImageSampleSize(800, 600))
        assertEquals(4, computeSafeImageSampleSize(4096, 2048))
    }

    @Test
    fun expressionBoundsJsonArrayLengthActionChainCapAndCountdownDateParsing() {
        val ctx = DeclarativeEvalContext(props = mapOf("status" to "ok"))
        assertNotNull(DeclarativeExpressionEngine.validateExpression("a".repeat(1025)))
        val bigReplace = DeclarativeExpressionEngine.evaluateText("replace('aaaaaaaaaa', 'a', '${"x".repeat(500)}')", ctx)
        assertTrue(bigReplace.length <= 4096)
        assertEquals("1", DeclarativeExpressionEngine.evaluateText("len('[{\"a\":1,\"b\":2}]')", ctx))
        assertTrue(DeclarativeExpressionEngine.evaluateCondition("props.status == ok", ctx))
        val tooManyActions = DeclarativeCardSpec(
            body = listOf(DeclarativeNode(type = "button", text = "Go", actions = List(17) { DeclarativeAction(type = "toast", message = "hi") }))
        )
        try {
            DeclarativeSpecValidator.validate(tooManyActions)
            fail("Expected >16 actions to fail validation")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        val dayEpoch = parseTargetEpochMs("2026-12-31")
        val timeEpoch = parseTargetEpochMs("2026-12-31 23:59")
        assertTrue(dayEpoch > 0L)
        assertTrue(timeEpoch > dayEpoch)
        assertEquals(0L, parseTargetEpochMs("bad-date"))
    }

    @Test
    fun mutationExecutorsClampCoordinatesPersistLayoutLockAndGuardDeletePage() {
        val repo = MinusOneRepository(MemoryPreferences())
        assertTrue(repo.addPage(PageLayoutType.GRID, "第二页") >= 1)
        SelfAgentMutationExecutors.applyLayoutMutation(repo, buildJsonObject {
            put("operation", "add_card")
            put("pageIndex", 0)
            put("componentType", ComponentType.NOTE_CARD.name)
            put("gridCol", 999); put("gridRow", 999); put("gridSpanX", 500); put("gridSpanY", 500)
            put("x", 999); put("y", 999)
        })
        val added = repo.state.value.pages[0].components.last { it.type == ComponentType.NOTE_CARD }
        assertEquals(64, added.gridCol); assertEquals(64, added.gridRow)
        assertEquals(99, added.gridSpanX); assertEquals(20, added.gridSpanY)
        assertEquals(200, added.x); assertEquals(200, added.y)
        val wrongDelete = runCatching {
            SelfAgentMutationExecutors.applyLayoutMutation(repo, buildJsonObject {
                put("operation", "delete_card"); put("cardId", added.id); put("pageIndex", 1)
            })
        }
        assertTrue(wrongDelete.isFailure)
        assertTrue(repo.state.value.pages[0].components.any { it.id == added.id })
        SelfAgentMutationExecutors.applyLayoutMutation(repo, buildJsonObject {
            put("operation", "delete_card"); put("cardId", added.id); put("pageIndex", 0)
        })
        assertFalse(repo.state.value.pages[0].components.any { it.id == added.id })
        SelfAgentMutationExecutors.applySettingsMutation(null, repo, buildJsonObject {
            put("section", "advanced")
            put("patch", buildJsonObject { put("layoutLocked", true) })
        })
        assertTrue(repo.state.value.advancedConfig.layoutLocked)
        SelfAgentMutationExecutors.applySettingsMutation(null, repo, buildJsonObject {
            put("section", "advanced")
            put("patch", buildJsonObject { put("layoutLocked", false) })
        })
        assertFalse(repo.state.value.advancedConfig.layoutLocked)
        assertTrue(AiModelPoolPolicy.isLocalHostUrl("http://127.0.0.1:11434/v1"))
        assertTrue(AiModelPoolPolicy.isLocalHostUrl("http://localhost:8080/v1"))
        assertFalse(AiModelPoolPolicy.isLocalHostUrl("https://api.openai.com/v1"))
    }

    @Test
    fun advancedSettingsMutationRejectsInvalidLockWithoutPartialMutation() {
        val repo = MinusOneRepository(MemoryPreferences())
        val beforeEye = repo.state.value.advancedConfig.eyeProtectionEnabled
        assertTrue(repo.setEditMode(true))
        repo.addPage(PageLayoutType.GRID, "编辑改动页")
        val atomicFail = runCatching {
            SelfAgentMutationExecutors.applySettingsMutation(null, repo, buildJsonObject {
                put("section", "advanced")
                put("patch", buildJsonObject { put("eyeProtectionEnabled", !beforeEye); put("layoutLocked", true) })
            })
        }
        assertTrue(atomicFail.isFailure)
        assertEquals(beforeEye, repo.state.value.advancedConfig.eyeProtectionEnabled)
        assertFalse(repo.state.value.advancedConfig.layoutLocked)
    }

    @Test
    fun widgetBindingPolicyHandlesOptionalConfigureAndHiddenPickerFlags() {
        assertTrue(WidgetBindingPolicy.shouldSkipInitialConfigure(31, WidgetBindingPolicy.WIDGET_FEATURE_CONFIGURATION_OPTIONAL_FLAG, true))
        assertFalse(WidgetBindingPolicy.shouldSkipInitialConfigure(30, WidgetBindingPolicy.WIDGET_FEATURE_CONFIGURATION_OPTIONAL_FLAG, true))
        assertFalse(WidgetBindingPolicy.shouldSkipInitialConfigure(34, 0, true))
        assertTrue(WidgetBindingPolicy.shouldSkipInitialConfigure(34, 0, false))
        assertTrue(WidgetBindingPolicy.shouldHideFromWidgetPicker(28, WidgetBindingPolicy.WIDGET_FEATURE_HIDE_FROM_PICKER_FLAG))
        assertFalse(WidgetBindingPolicy.shouldHideFromWidgetPicker(27, WidgetBindingPolicy.WIDGET_FEATURE_HIDE_FROM_PICKER_FLAG))
        assertFalse(WidgetBindingPolicy.shouldHideFromWidgetPicker(35, 0))
    }
}
