package com.example.globalminusone

import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentToolExecutionTrace
import com.example.globalminusone.data.agent.PersistedAgentSession
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelKind
import com.example.globalminusone.data.policy.LauncherCardPresentationMode
import com.example.globalminusone.data.policy.POPOUT_CAPABLE_CARD_TYPES
import com.example.globalminusone.data.policy.derivePageGridMetrics
import com.example.globalminusone.data.policy.isSingleIconLauncherItem
import com.example.globalminusone.data.policy.resolvePageGridSpan
import com.example.globalminusone.data.policy.withCardPresentationMode
import com.example.globalminusone.system.agent.SelfAgentSessionStore
import com.example.globalminusone.system.ai.AiChatMessage
import com.example.globalminusone.system.ai.AiChatRequest
import com.example.globalminusone.system.ai.AiReasoningStreamParser
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.system.ai.SharedAiLlmClient
import com.example.globalminusone.system.media.MediaSessionMetadataBridge
import com.example.globalminusone.ui.panel.agent.AgentMarkdownBlock
import com.example.globalminusone.ui.panel.agent.AgentMarkdownParser
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class V2210AiRedesignAndPlatformPolishTest {

    @Test
    fun reasoningStreamParserSplitsChunkedThinkTagsAndPreservesComparisons() {
        val parser = AiReasoningStreamParser()
        parser.appendReasoning("先看接口。")
        parser.appendContent("<thi")
        assertFalse(parser.isInThinkTag())
        assertEquals("", parser.currentAnswer())
        parser.appendContent("nk>内部推理 x < y ")
        assertTrue(parser.isInThinkTag())
        parser.appendContent("成立。</th")
        parser.appendContent("ink>\n\n最终结论：`a < b` 正常。")
        parser.flush()

        assertFalse(parser.isInThinkTag())
        assertTrue(parser.currentReasoning().contains("先看接口。"))
        assertTrue(parser.currentReasoning().contains("内部推理 x < y 成立。"))
        assertEquals("最终结论：`a < b` 正常。", parser.currentAnswer())

        val (r, a) = AiReasoningStreamParser.splitStaticReasoningAndAnswer(
            rawContent = "<thinking>思考过程</thinking>\n回答正文",
            explicitReasoning = ""
        )
        assertEquals("思考过程", r)
        assertEquals("回答正文", a)
    }

    @Test
    fun sharedLlmClientStreamsSseReasoningAnswerAndIncrementalToolCalls() = runBlocking {
        val deltas = CopyOnWriteArrayList<String>()
        val handle = startLoopbackHttpServer { server ->
            server.createContext("/v1/chat/completions") { ex ->
                ex.requestBody.use { it.readBytes() }
                val sse = listOf(
                    """data: {"choices":[{"delta":{"reasoning_content":"分析日志"}}]}""",
                    """data: {"choices":[{"delta":{"reasoning_content":"完成。","content":"建议"}}]}""",
                    """data: {"choices":[{"delta":{"content":"检查卡片"}}]}""",
                    """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"tc_1","function":{"name":"query_","arguments":"{\"limit\":"}}]}}]}""",
                    """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"name":"runtime_logs","arguments":"10}"}}]}}]}""",
                    "data: [DONE]"
                ).joinToString("\n\n", postfix = "\n\n").toByteArray(Charsets.UTF_8)
                ex.responseHeaders.set("Content-Type", "text/event-stream; charset=utf-8")
                ex.sendResponseHeaders(200, sse.size.toLong())
                ex.responseBody.use { it.write(sse) }
            }
        }
        val server = handle.server
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}/v1"
            val res = SharedAiLlmClient.chatCompletionStream(
                AiChatRequest(baseUrl, "sk-test", "deepseek-reasoner", listOf(AiChatMessage("user", "hi"))),
                onDelta = { d -> deltas += "${d.reasoning}|${d.text}" }
            )
            assertTrue("SSE stream failed: ${res.exceptionOrNull()?.stackTraceToString()}", res.isSuccess)
            val parsed = res.getOrThrow()
            assertEquals("分析日志完成。", parsed.reasoning)
            assertEquals("建议检查卡片", parsed.text)
            assertEquals(1, parsed.toolCalls.size)
            assertEquals("tc_1", parsed.toolCalls.first().id)
            assertEquals("query_runtime_logs", parsed.toolCalls.first().name)
            assertEquals("{\"limit\":10}", parsed.toolCalls.first().argumentsJson)
            assertTrue(deltas.isNotEmpty())
        } finally {
            handle.stop()
        }
    }

    @Test
    fun sharedLlmClientStreamFallsBackCleanlyOnJsonContentType() = runBlocking {
        val handle = startLoopbackHttpServer { server ->
            server.createContext("/v1/chat/completions") { ex ->
                ex.requestBody.use { it.readBytes() }
                val body = """
                    {
                      "choices": [{
                        "message": {
                          "role": "assistant",
                          "reasoning_content": "纯JSON降级思考",
                          "content": "降级答案"
                        }
                      }]
                    }
                """.trimIndent().toByteArray(Charsets.UTF_8)
                ex.responseHeaders.set("Content-Type", "application/json")
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
        }
        val server = handle.server
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}/v1"
            val res = SharedAiLlmClient.chatCompletionStream(
                AiChatRequest(baseUrl, "", "local-model", listOf(AiChatMessage("user", "test")))
            )
            assertTrue("SSE stream failed: ${res.exceptionOrNull()?.stackTraceToString()}", res.isSuccess)
            val reply = res.getOrThrow()
            assertEquals("纯JSON降级思考", reply.reasoning)
            assertEquals("降级答案", reply.text)
        } finally {
            handle.stop()
        }
    }

    @Test
    fun markdownParserHandlesHeadingsListsQuotesAndCodeBlocks() {
        val md = """
            ## 检查结果
            > 发现 1 个警告
            - 修复项目 **A**
            1. 运行诊断
            ---
            ```kotlin
            val ok = true
            ```
        """.trimIndent()
        val blocks = AgentMarkdownParser.parse(md)
        assertTrue(blocks[0] is AgentMarkdownBlock.Heading)
        assertTrue(blocks[1] is AgentMarkdownBlock.Quote)
        assertTrue(blocks[2] is AgentMarkdownBlock.BulletItem)
        assertTrue(blocks[3] is AgentMarkdownBlock.BulletItem)
        assertTrue(blocks[4] is AgentMarkdownBlock.Divider)
        val code = blocks[5] as AgentMarkdownBlock.CodeBlock
        assertEquals("kotlin", code.language)
        assertEquals("val ok = true", code.code)
    }

    @Test
    fun sessionStorePersistsReasoningDurationAndEnforcesSessionCap() {
        val messages = listOf(
            AgentChatUiMessage(1L, AgentMessageRole.USER, "排查悬浮窗卡顿原因"),
            AgentChatUiMessage(
                id = 2L,
                role = AgentMessageRole.ASSISTANT,
                text = "已定位到渲染耗时较高。",
                modelLabel = "deepseek-reasoner",
                traces = listOf(AgentToolExecutionTrace("get_runtime_health", "ok")),
                reasoning = "首先读取悬浮窗日志",
                thinkingDurationMs = 1850L
            )
        )
        assertEquals("排查悬浮窗卡顿原因", SelfAgentSessionStore.deriveTitle(messages))
        val persisted = SelfAgentSessionStore.toPersistedMessages(messages)
        val roundTripped = SelfAgentSessionStore.toUiMessages(persisted)
        assertEquals(2, roundTripped.size)
        assertEquals("首先读取悬浮窗日志", roundTripped[1].reasoning)
        assertEquals(1850L, roundTripped[1].thinkingDurationMs)
        assertEquals("get_runtime_health", roundTripped[1].traces.first().toolName)

        val overflowSessions = (1..25).map { idx ->
            PersistedAgentSession("s_$idx", "会话 $idx", idx.toLong(), persisted)
        }
        val decoded = SelfAgentSessionStore.decodeSessions(SelfAgentSessionStore.encodeSessions(overflowSessions))
        assertEquals(SelfAgentSessionStore.MAX_SESSIONS, decoded.size)
        assertEquals("s_25", decoded.first().id)
    }

    @Test
    fun panelAiWindowBridgeAndFirstClassEntrypointsWorkProperly() {
        ScreenCaptureAiBridge.closePanelAiWindow()
        ScreenCaptureAiBridge.openPanelAiWindow(diagnostics = true, prefillPrompt = "帮我诊断错误日志")
        val state = ScreenCaptureAiBridge.panelAiWindow.value
        assertTrue(state.open)
        assertTrue(state.initialDiagnostics)
        assertEquals("帮我诊断错误日志", ScreenCaptureAiBridge.consumePanelAiPrefill())
        assertEquals("", ScreenCaptureAiBridge.consumePanelAiPrefill())
        ScreenCaptureAiBridge.closePanelAiWindow()
        assertFalse(ScreenCaptureAiBridge.panelAiWindow.value.open)

        assertTrue(GestureAction.entries.contains(GestureAction.AI_AGENT))
        assertEquals(ComponentType.AI_AGENT_CARD, ComponentType.fromCnum(76))
        assertTrue(ComponentType.AI_AGENT_CARD in POPOUT_CAPABLE_CARD_TYPES)
        assertTrue(SubPanelKind.entries.contains(SubPanelKind.AI_AGENT))

        val span = resolvePageGridSpan(
            ComponentItem(type = ComponentType.AI_AGENT_CARD, title = "AI 管家"),
            derivePageGridMetrics(availableWidthDp = 320f, columnCount = 4)
        )
        assertEquals(4 to 2, span)
        val iconItem = withCardPresentationMode(
            ComponentItem(type = ComponentType.AI_AGENT_CARD, title = "AI 管家"),
            LauncherCardPresentationMode.POPUP_ICON
        )
        assertTrue(isSingleIconLauncherItem(iconItem))
        assertEquals(SubPanelKind.AI_AGENT, SubPanelConfig(kind = SubPanelKind.AI_AGENT).kind)
    }

    @Test
    fun mediaTimeFormattingHandlesBoundsAndMinuteOverflow() {
        assertEquals("00:00", MediaSessionMetadataBridge.formatMediaTimeMs(-500L))
        assertEquals("00:09", MediaSessionMetadataBridge.formatMediaTimeMs(9_200L))
        assertEquals("01:05", MediaSessionMetadataBridge.formatMediaTimeMs(65_000L))
        assertEquals("61:01", MediaSessionMetadataBridge.formatMediaTimeMs(3_661_000L))
    }

    @Test
    fun sharedLlmClientStreamUnblocksImmediatelyOnCancellation() = runBlocking {
        val firstChunkDelivered = CountDownLatch(1)
        val serverRelease = CountDownLatch(1)
        val handle = startLoopbackHttpServer { server ->
            server.createContext("/v1/chat/completions") { ex ->
                ex.requestBody.use { it.readBytes() }
                ex.responseHeaders.set("Content-Type", "text/event-stream; charset=utf-8")
                ex.sendResponseHeaders(200, 0)
                runCatching {
                    ex.responseBody.write(
                        "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"Paused\"}}]}\n\n"
                            .toByteArray(Charsets.UTF_8)
                    )
                    ex.responseBody.flush()
                    serverRelease.await(5, TimeUnit.SECONDS)
                }
                runCatching { ex.responseBody.close() }
            }
        }
        val server = handle.server
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}/v1"
            val t0 = System.currentTimeMillis()
            val job = launch(Dispatchers.IO) {
                SharedAiLlmClient.chatCompletionStream(
                    AiChatRequest(
                        baseUrl, "sk-test", "deepseek-reasoner", listOf(AiChatMessage("user", "hi")), timeoutMs = 20_000
                    ),
                    onDelta = { firstChunkDelivered.countDown() }
                )
            }
            assertTrue("First SSE chunk should arrive quickly", firstChunkDelivered.await(3, TimeUnit.SECONDS))
            job.cancel()
            job.join()
            val elapsed = System.currentTimeMillis() - t0
            assertTrue("Cancelled SSE stream should unblock fast (elapsed=${elapsed}ms)", elapsed < 2500L)
        } finally {
            serverRelease.countDown()
            handle.stop()
        }
    }

    @Test
    fun sharedLlmClientStreamAcceptsObjectToolArgsAndFailsMalformedOnlyStream() = runBlocking {
        val handle = startLoopbackHttpServer { server ->
            server.createContext("/ok/chat/completions") { ex ->
                ex.requestBody.use { it.readBytes() }
                val sse = (
                    """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"tc_obj","function":{"name":"get_runtime_health","arguments":{"detail":true}}}]}}]}""" +
                        "\n\ndata: [DONE]\n\n"
                    ).toByteArray(Charsets.UTF_8)
                ex.responseHeaders.set("Content-Type", "text/event-stream; charset=utf-8")
                ex.sendResponseHeaders(200, sse.size.toLong())
                ex.responseBody.use { it.write(sse) }
            }
            server.createContext("/bad/chat/completions") { ex ->
                ex.requestBody.use { it.readBytes() }
                val sse = "data: {not-valid-json\n\ndata: [DONE]\n\n".toByteArray(Charsets.UTF_8)
                ex.responseHeaders.set("Content-Type", "text/event-stream; charset=utf-8")
                ex.sendResponseHeaders(200, sse.size.toLong())
                ex.responseBody.use { it.write(sse) }
            }
        }
        val server = handle.server
        try {
            val port = server.address.port
            val okRes = SharedAiLlmClient.chatCompletionStream(
                AiChatRequest("http://127.0.0.1:$port/ok", "sk-test", "m", listOf(AiChatMessage("user", "hi")))
            )
            assertTrue("SSE stream failed: ${okRes.exceptionOrNull()?.stackTraceToString()}", okRes.isSuccess)
            assertEquals("{\"detail\":true}", okRes.getOrThrow().toolCalls.single().argumentsJson)

            val badRes = SharedAiLlmClient.chatCompletionStream(
                AiChatRequest("http://127.0.0.1:$port/bad", "sk-test", "m", listOf(AiChatMessage("user", "hi")))
            )
            assertTrue(badRes.isFailure)
        } finally {
            handle.stop()
        }
    }
}
