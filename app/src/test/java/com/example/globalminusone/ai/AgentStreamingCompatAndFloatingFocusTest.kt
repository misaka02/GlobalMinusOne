package com.example.globalminusone.ai

import android.content.Context
import android.view.WindowManager.LayoutParams
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GestureAction
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentSafetyTier
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.agent.PendingAgentAction
import com.example.globalminusone.service.embedded.applicationWindowFocusFlags
import com.example.globalminusone.service.embedded.shouldOutsideTouchDefocusWindow
import com.example.globalminusone.system.agent.SelfAgentActionRunner
import com.example.globalminusone.system.agent.SelfAgentContextOptimizer
import com.example.globalminusone.system.agent.SelfAgentMutationExecutors
import com.example.globalminusone.system.agent.SelfAgentWriteTools
import com.example.globalminusone.system.agent.applyAdvancedPatch
import com.example.globalminusone.system.agent.applyBallPatch
import com.example.globalminusone.system.agent.applyThemePatch
import com.example.globalminusone.system.agent.parsePureColorLong
import com.example.globalminusone.system.agent.validateBrowserPatch
import com.example.globalminusone.system.ai.AiChatRequest
import com.example.globalminusone.system.ai.AiClientCompatPolicy
import com.example.globalminusone.data.agent.shouldRenderNoticeAsCard
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import com.example.globalminusone.testsupport.FakeTestContext

class AgentStreamingCompatAndFloatingFocusTest {

    @Test
    fun `issue 1 system notice renders multiline or long logs as structured card instead of oval pill`() {
        assertFalse(shouldRenderNoticeAsCard("已切换到新会话"))
        assertTrue(shouldRenderNoticeAsCard("已执行：\n已更新第 1 页排版参数\n已更新卡片属性"))
        assertTrue(shouldRenderNoticeAsCard("执行完成，请查看以下超过二十八个字符的详细执行结果信息说明"))
    }

    @Test
    fun `issue 2 deepseek compat timeout reasoning tool-call loop and search_installed_apps`() {
        val req = AiChatRequest(baseUrl = "https://api.deepseek.com/v1", apiKey = "k", model = "deepseek-chat", messages = emptyList())
        assertEquals(90_000, req.timeoutMs)

        // Custom/relay model names retain reasoning_content during active tool-call loops
        val preserved = AiClientCompatPolicy.sanitizeReasoningContentForRequest("deepseek-v3.2", "step reasoning", hasToolCalls = true)
        assertEquals("step reasoning", preserved)
        assertEquals("", AiClientCompatPolicy.sanitizeReasoningContentForRequest("deepseek-reasoner", "", hasToolCalls = true))

        assertTrue(AgentToolRegistry.isAllowedTool(AgentToolRegistry.TOOL_SEARCH_APPS))
        val dict = com.example.globalminusone.data.agent.AppSettingsDictionary.entries
        assertFalse(dict.any { it.section == "layout_card" })
    }

    @Test
    fun `issue 2 expanded patchers batch_update_cards reorder_card same-turn unlock and history memory`(): Unit = runBlocking {
        val dir = Files.createTempDirectory("gmo-v2356-ai-").toFile()
        try {
            val ctx = FakeTestContext(dir)
            val repo = MinusOneRepository(ctx.getSharedPreferences("repo", Context.MODE_PRIVATE))

            val theme = applyThemePatch(
                com.example.globalminusone.data.ThemeConfig(),
                buildJsonObject { put("accentColorHex", "#FF5722"); put("panelBgAlphaPercent", 80) }
            )
            assertEquals(0xFFFF5722L, theme.accentColorHex)
            assertEquals(80, theme.panelBgAlphaPercent)

            val ball = applyBallPatch(
                com.example.globalminusone.data.SuspensionBallConfig(),
                buildJsonObject { put("swipeUpAction", "AI_AGENT"); put("showIcon", true) }
            )
            assertEquals(GestureAction.AI_AGENT, ball.swipeUpAction)
            assertTrue(ball.showIcon)

            val adv = applyAdvancedPatch(
                com.example.globalminusone.data.AdvancedConfig(),
                buildJsonObject { put("gridColumns", 24); put("heightUnitDp", 12) }
            )
            assertEquals(24, adv.gridColumns)
            assertEquals(12, adv.heightUnitDp)

            validateBrowserPatch(buildJsonObject { put("searchEngine", "BING"); put("nightMode", true); put("readerFontSp", 18) })
            assertThrows(IllegalArgumentException::class.java) {
                validateBrowserPatch(buildJsonObject { put("searchEngine", "INVALID_ENGINE") })
            }

            // Same-turn unlock + layout staging while layoutLocked == true
            assertTrue(repo.setLayoutLocked(true))
            val unlockAction = PendingAgentAction(
                actionId = "u1",
                toolName = AgentToolRegistry.TOOL_UPDATE_SETTINGS,
                title = "解锁",
                summary = "解锁",
                tier = AgentSafetyTier.WRITE_CONFIRM,
                argumentsJson = """{"section":"advanced","patch":{"layoutLocked":false}}"""
            )
            assertTrue(SelfAgentContextOptimizer.hasStagedLayoutUnlock(listOf(unlockAction)))
            val blocked = SelfAgentWriteTools.stageWriteAction(
                ctx, repo, AgentToolRegistry.TOOL_UPDATE_LAYOUT,
                buildJsonObject { put("operation", "add_page"); put("title", "Blocked") },
                stagedUnlocksLayout = false
            )
            assertNull(blocked.pendingAction)
            val allowed = SelfAgentWriteTools.stageWriteAction(
                ctx, repo, AgentToolRegistry.TOOL_UPDATE_LAYOUT,
                buildJsonObject { put("operation", "add_page"); put("title", "Allowed") },
                stagedUnlocksLayout = true
            )
            assertNotNull(allowed.pendingAction)

            assertThrows(IllegalArgumentException::class.java) {
                parsePureColorLong("+12345")
            }
            assertThrows(IllegalArgumentException::class.java) {
                parsePureColorLong("-12345")
            }

            // Batch update & reorder cards execution
            repo.setLayoutLocked(false)
            val c1 = ComponentItem(type = ComponentType.SWITCH_WIFI, title = "WiFi")
            val c2 = ComponentItem(type = ComponentType.SWITCH_BLUETOOTH, title = "蓝牙")
            repo.addComponentToPage(0, c1)
            repo.addComponentToPage(0, c2)
            val batchMsg = SelfAgentMutationExecutors.applyLayoutMutation(
                repo,
                buildJsonObject {
                    put("operation", "batch_update_cards")
                    put("cardIds", buildJsonArray { add(c1.id); add(c2.id) })
                    put("bgColorHex", "#1E293B")
                    put("cornerRadiusDp", 16)
                }
            )
            assertTrue(batchMsg.contains("2/2"))
            val expectedLastPos = repo.state.value.pages[0].components.size
            val reorderMsg = SelfAgentMutationExecutors.applyLayoutMutation(
                repo,
                buildJsonObject { put("operation", "reorder_card"); put("cardId", c2.id); put("targetIndex", 99) }
            )
            assertTrue(reorderMsg.contains("第 $expectedLastPos 位"))
            SelfAgentMutationExecutors.applyLayoutMutation(
                repo,
                buildJsonObject { put("operation", "reorder_card"); put("cardId", c2.id); put("targetIndex", 0) }
            )
            assertEquals(c2.id, repo.state.value.pages[0].components.first().id)

            // Multi-turn history keeps SYSTEM_NOTICE execution receipts & action resolution state
            val msgs = listOf(
                AgentChatUiMessage(id = 1L, role = AgentMessageRole.USER, text = "改圆角"),
                AgentChatUiMessage(
                    id = 2L, role = AgentMessageRole.ASSISTANT, text = "请确认",
                    pendingActions = listOf(unlockAction), actionsResolved = true, actionsConfirmed = true
                ),
                AgentChatUiMessage(id = 3L, role = AgentMessageRole.SYSTEM_NOTICE, text = "已执行：更新第 1 页排版"),
                AgentChatUiMessage(id = 4L, role = AgentMessageRole.USER, text = "继续")
            )
            val llmMsgs = SelfAgentContextOptimizer.buildHistoryMessages(msgs, "sys", null, false, 99L)
            assertTrue(llmMsgs.any { it.text.contains("[操作状态: 用户已确认执行") })
            assertTrue(llmMsgs.any { it.text.contains("[系统执行回执] 已执行：更新第 1 页排版") })
            SelfAgentActionRunner.clearUndoStashCache(ctx)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `issue 3 4 5 floating window focus flags and outside touch defocus invariants`() {
        val visible = applicationWindowFocusFlags(0, hidden = false, remoteInput = false, windowFocused = true)
        assertTrue(visible and LayoutParams.FLAG_NOT_FOCUSABLE != 0)
        assertTrue(visible and LayoutParams.FLAG_NOT_TOUCH_MODAL != 0)
        assertTrue(shouldOutsideTouchDefocusWindow(0f, 0f, 1080, 2400, 36, 36, 48, 36, 0, false))
    }
}
