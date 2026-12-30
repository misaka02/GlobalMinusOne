package com.example.globalminusone.ai

import android.content.Context
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.agent.AgentSessionSummary
import com.example.globalminusone.data.agent.AgentToolRegistry
import com.example.globalminusone.data.agent.filterAndGroupAgentSessions
import com.example.globalminusone.data.agent.formatNoticeCollapsedSummary
import com.example.globalminusone.data.agent.shouldAutoScrollOnSessionOpen
import com.example.globalminusone.data.operations.SubPanelKind
import com.example.globalminusone.data.policy.PinyinIndexProvider
import com.example.globalminusone.data.policy.QuickSearchResultKind
import com.example.globalminusone.data.policy.collectUnifiedSearchSources
import com.example.globalminusone.data.policy.indexUnifiedSources
import com.example.globalminusone.data.policy.matchUnifiedExtras
import com.example.globalminusone.system.agent.SelfAgentLayoutInspector
import com.example.globalminusone.system.agent.SelfAgentMutationExecutors
import com.example.globalminusone.system.agent.SelfAgentSettingsCatalog
import com.example.globalminusone.system.agent.SelfAgentWriteTools
import com.example.globalminusone.system.agent.execAgentProfileAction
import com.example.globalminusone.testsupport.FakeTestContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class AgentUiHelpersAndCoverageTest {

    @Test
    fun `ai ui helpers handle auto-scroll on open collapsed logs and session search grouping`() {
        assertFalse(shouldAutoScrollOnSessionOpen("s1", null, 0))
        assertTrue(shouldAutoScrollOnSessionOpen("s1", null, 5))
        assertFalse(shouldAutoScrollOnSessionOpen("s1", "s1", 5))
        assertTrue(shouldAutoScrollOnSessionOpen("s2", "s1", 3))

        val collapsed = formatNoticeCollapsedSummary("已执行：\n已更新第 1 页排版\n已修改卡片「A」")
        assertTrue(collapsed.contains("已执行") && collapsed.contains("2 项详情"))

        val now = 1_765_000_000_000L
        val sessions = listOf(
            AgentSessionSummary("s_today", "布局整理", now - 60_000L, 4, "已调为 4 列", "4列网格 居中"),
            AgentSessionSummary("s_week", "卡片生成", now - 3L * 86_400_000L, 6, "JSON倒计时卡片", "倒计时 JSON"),
            AgentSessionSummary("s_old", "主题配色", now - 15L * 86_400_000L, 2, "深色毛玻璃", "毛玻璃 配色")
        )
        val allGrouped = filterAndGroupAgentSessions(sessions, "", now)
        assertEquals(listOf("今天", "近 7 天", "更早"), allGrouped.map { it.first })

        val filtered = filterAndGroupAgentSessions(sessions, "倒计时", now)
        assertEquals(1, filtered.size)
        assertEquals("近 7 天", filtered.first().first)
        assertEquals("s_week", filtered.first().second.single().id)
    }

    @Test
    fun `ai full coverage supports appearance subpanel props profile delete and cross-panel search`() {
        val dir = Files.createTempDirectory("gmo-v2360-test-").toFile()
        try {
            val ctx = FakeTestContext(dir)
            val repo = MinusOneRepository(ctx.getSharedPreferences("global_minus_one_prefs", Context.MODE_PRIVATE))

            // appearance patch
            val msg = SelfAgentMutationExecutors.applySettingsMutation(
                ctx, repo,
                buildJsonObject {
                    put("section", "appearance")
                    put("patch", buildJsonObject { put("useDynamicColor", true); put("accentColorHex", "#1E88E5") })
                }
            )
            assertTrue(msg.contains("appearance"))
            assertTrue(repo.state.value.appearanceConfig.useDynamicColor)
            assertEquals("#FF1E88E5", repo.state.value.appearanceConfig.accentColorHex)

            // subpanel add + full update + catalog inspection
            val addSp = SelfAgentMutationExecutors.applyLayoutMutation(
                repo,
                buildJsonObject { put("operation", "add_sub_panel"); put("title", "测试浏览器子面板"); put("kind", "BROWSER") }
            )
            val spId = Regex("ID=([^,)]+)").find(addSp)!!.groupValues[1]
            SelfAgentMutationExecutors.applyLayoutMutation(
                repo,
                buildJsonObject {
                    put("operation", "update_sub_panel")
                    put("subPanelId", spId)
                    put("isDarkMode", true)
                    put("panelBgColorHex", "#FF101820")
                    put("panelBgAlphaPercent", 88)
                    put("panelWidthPercent", 82)
                    put("kind", SubPanelKind.FILE_MANAGER.name)
                }
            )
            val updatedSp = repo.state.value.subPanels.first { it.id == spId }
            assertEquals(SubPanelKind.FILE_MANAGER, updatedSp.kind)
            assertTrue(updatedSp.isDarkMode)
            assertEquals(88, updatedSp.panelBgAlphaPercent)
            assertEquals(82, updatedSp.panelWidthPercent)

            val spCatalogJson = SelfAgentSettingsCatalog.inspectAllSettings(
                ctx, repo, buildJsonObject { put("section", "sub_panels") }
            )
            assertTrue(spCatalogJson.contains("#FF101820"))
            assertTrue(spCatalogJson.contains("\"panelWidthPercent\":82"))

            // profile save + delete (active profile protected; non-active deletable)
            execAgentProfileAction(repo, buildJsonObject { put("operation", "save"); put("name", "临时方案X") })
            execAgentProfileAction(repo, buildJsonObject { put("operation", "save"); put("name", "主用方案A") })
            val activeId = repo.state.value.activeProfileId
            val activeStageDel = SelfAgentWriteTools.stageWriteAction(
                ctx, repo, AgentToolRegistry.TOOL_APPLY_PROFILE,
                buildJsonObject { put("operation", "delete"); put("profileId", activeId) }
            )
            assertNull(activeStageDel.pendingAction)
            val pId = repo.state.value.profiles.first { it.name == "临时方案X" && it.id != activeId }.id
            val stageDel = SelfAgentWriteTools.stageWriteAction(
                ctx, repo, AgentToolRegistry.TOOL_APPLY_PROFILE,
                buildJsonObject { put("operation", "delete"); put("profileId", pId) }
            )
            assertNotNull(stageDel.pendingAction)
            execAgentProfileAction(
                repo, buildJsonObject { put("operation", "delete"); put("profileId", pId) }
            )
            assertFalse(repo.state.value.profiles.any { it.id == pId })

            // cross-panel keyword search
            repo.addComponentToPage(
                0,
                ComponentItem(id = "c_kw", type = ComponentType.NOTE_CARD, title = "项目待办备忘", subtitle = "重要事项")
            )
            val inspectJson = SelfAgentLayoutInspector.inspectPanelStructure(
                ctx, repo, buildJsonObject { put("query", "项目待办") }
            )
            val pagesArr = Json.parseToJsonElement(inspectJson).jsonObject["pages"] as JsonArray
            assertEquals(1, pagesArr.size)
            assertTrue(inspectJson.contains("c_kw"))

            // Unified quick search STASH + PAGE
            val state = repo.state.value
            val sources = collectUnifiedSearchSources(state, listOf("st1" to "验证码 952700"))
            assertTrue(sources.any { it.kind == QuickSearchResultKind.STASH && it.payload.contains("952700") })
            assertTrue(sources.any { it.kind == QuickSearchResultKind.PAGE && it.title == "测试浏览器子面板" })
            val idx = indexUnifiedSources(sources, PinyinIndexProvider())
            val stashHits = matchUnifiedExtras(idx, "952700")
            assertEquals(QuickSearchResultKind.STASH, stashHits.first().kind)
        } finally {
            dir.deleteRecursively()
        }
    }
}
