package com.example.globalminusone.data

import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.ClipboardRecord
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.TodoItem
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.policy.ALL_PRESET_SHORTCUTS
import com.example.globalminusone.data.policy.EXTRA_DEEP_LINK_SHORTCUTS
import com.example.globalminusone.data.policy.PinyinIndexProvider
import com.example.globalminusone.data.policy.QuickSearchResultKind
import com.example.globalminusone.data.policy.SHELL_COMMAND_TEMPLATES
import com.example.globalminusone.data.policy.ScenarioTriggerProtection
import com.example.globalminusone.data.policy.ShellCommandSpec
import com.example.globalminusone.data.policy.collectUnifiedSearchSources
import com.example.globalminusone.data.policy.indexUnifiedSources
import com.example.globalminusone.data.policy.matchUnifiedExtras
import com.example.globalminusone.data.policy.resolveScenarioTriggerProtection
import com.example.globalminusone.service.overlay.OverlayVisibilityPolicy
import com.example.globalminusone.service.overlay.calculateEdgeTriggerWindowLayout
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedQuickSearchAndScenarioProtectionTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun unifiedQuickSearchMatchesNotesClipboardWebsitesFilesAndTodosWithPinyinAndT9() {
        val webComp = ComponentItem(
            id = "w1",
            type = ComponentType.WEBSITE_LINK,
            title = "GitHub 代码库",
            intentUri = "https://github.com/misaka02"
        )
        val fileComp = ComponentItem(
            id = "f1",
            type = ComponentType.FILE_SHORTCUT,
            title = "办公笔记",
            subtitle = "日常备忘",
            intentUri = "content://docs/report.pdf"
        )
        val folderComp = ComponentItem(
            id = "folder1",
            type = ComponentType.FOLDER,
            containerComponents = listOf(
                ComponentItem(
                    id = "note1",
                    type = ComponentType.NOTE_CARD,
                    title = "账号备忘",
                    textContent = "测试服务器地址 10.0.0.1"
                )
            )
        )
        val state = GlobalMinusOneState(
            noteText = "备忘笔记\n快递单号 SF1234",
            todos = listOf(
                TodoItem(id = "t1", content = "买菜提醒", done = false),
                TodoItem(id = "t2", content = "已完成买菜提醒", done = true)
            ),
            clipboardHistory = listOf(
                ClipboardRecord(id = "c1", text = "https://example.org/docs", pinned = false),
                ClipboardRecord(id = "c2", text = "报销单编号 BX2026", pinned = true)
            ),
            pages = listOf(PageConfig(id = "p0", name = "首页", components = listOf(webComp, fileComp, folderComp)))
        )

        val indexed = indexUnifiedSources(collectUnifiedSearchSources(state), PinyinIndexProvider())
        assertTrue(matchUnifiedExtras(indexed, "").isEmpty())

        val webHits = matchUnifiedExtras(indexed, "github")
        assertTrue(webHits.any { it.kind == QuickSearchResultKind.WEBSITE && it.id == "web:w1" })

        val clipHits = matchUnifiedExtras(indexed, "bx2026")
        assertTrue(clipHits.any { it.kind == QuickSearchResultKind.CLIPBOARD && it.id == "clip:c2" })

        val noteHits = matchUnifiedExtras(indexed, "bwbj")
        assertTrue(noteHits.any { it.kind == QuickSearchResultKind.NOTE && it.payload == "备忘笔记" })

        val longNoteComp = ComponentItem(
            id = "longNote",
            type = ComponentType.NOTE_CARD,
            title = "长便签",
            textContent = "A".repeat(70) + " tailtoken99"
        )
        val longIndexed = indexUnifiedSources(
            collectUnifiedSearchSources(state.copy(pages = listOf(PageConfig(id = "p0", name = "首页", components = listOf(longNoteComp))))),
            PinyinIndexProvider()
        )
        assertTrue(matchUnifiedExtras(longIndexed, "tailtoken99").any { it.id == "note:card:longNote" })

        val fileHits = matchUnifiedExtras(indexed, "24" /* bgbj */, t9Mode = true)
        assertTrue(fileHits.any { it.kind == QuickSearchResultKind.FILE && it.id == "file:f1" })

        val todoHits = matchUnifiedExtras(indexed, "mctx")
        assertTrue(todoHits.any { it.kind == QuickSearchResultKind.TODO && it.id == "todo:t1" })
        assertFalse(todoHits.any { it.id == "todo:t2" })
    }

    @Test
    fun scenarioTriggerProtectionResolvesSecondSlideNarrowAndDisableCompatibly() {
        val legacyRule = json.decodeFromString<ScenarioModeItem>("""{"packageName":"com.old","appLabel":"Old"}""")
        assertEquals(ScenarioTriggerProtection.NORMAL, legacyRule.triggerProtection)

        val state = GlobalMinusOneState(
            triggerConfig = TriggerConfig(touchWidthPercent = 8, touchHeightPercent = 30),
            advancedConfig = AdvancedConfig(
                scenarioModes = listOf(
                    ScenarioModeItem("com.game", "某游戏", triggerProtection = ScenarioTriggerProtection.SECOND_SLIDE, enabled = true),
                    ScenarioModeItem("com.reader", "某阅读", triggerProtection = ScenarioTriggerProtection.NARROW_EDGE, enabled = true),
                    ScenarioModeItem("com.video", "某视频", triggerProtection = ScenarioTriggerProtection.DISABLE_TRIGGER, enabled = true),
                    ScenarioModeItem("com.off", "已关闭", triggerProtection = ScenarioTriggerProtection.DISABLE_TRIGGER, enabled = false)
                )
            )
        )

        assertTrue(resolveScenarioTriggerProtection(state, "com.game").forceSecondSlide)
        assertTrue(resolveScenarioTriggerProtection(state, "com.reader").narrowEdgeWidth)
        assertTrue(resolveScenarioTriggerProtection(state, "com.video").hideTrigger)
        assertFalse(resolveScenarioTriggerProtection(state, "com.off").hideTrigger)

        assertFalse(OverlayVisibilityPolicy.shouldShowTrigger(state, "com.video", isLandscape = false, panelVisible = false))
        assertTrue(OverlayVisibilityPolicy.shouldShowTrigger(state, "com.game", isLandscape = false, panelVisible = false))
        assertTrue(OverlayVisibilityPolicy.shouldShowTrigger(state, "com.off", isLandscape = false, panelVisible = false))

        val normalLayout = calculateEdgeTriggerWindowLayout(
            TriggerPosition.RIGHT, 1080, 2400, 3f, state.triggerConfig, 0 to 0, 0, narrowEdgeWidth = false
        )
        val narrowLayout = calculateEdgeTriggerWindowLayout(
            TriggerPosition.RIGHT, 1080, 2400, 3f, state.triggerConfig, 0 to 0, 0, narrowEdgeWidth = true
        )
        assertTrue(narrowLayout.width < normalLayout.width)
        assertEquals(43, narrowLayout.width)
    }

    @Test
    fun extraDeepLinkAndShellTemplatesAreUniqueAndNonHighRisk() {
        val ids = ALL_PRESET_SHORTCUTS.map { it.id }
        assertEquals(ids.distinct().size, ids.size)
        assertTrue(EXTRA_DEEP_LINK_SHORTCUTS.size >= 12)
        assertTrue(SHELL_COMMAND_TEMPLATES.size >= 14)
        SHELL_COMMAND_TEMPLATES.forEach { tpl ->
            assertFalse("Template ${tpl.title} should not trigger high-risk filter", ShellCommandSpec.isHighRiskCommand(tpl.command))
        }
    }
}
