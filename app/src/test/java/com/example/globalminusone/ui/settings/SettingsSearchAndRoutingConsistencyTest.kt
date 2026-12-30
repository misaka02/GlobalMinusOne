package com.example.globalminusone.ui.settings

import com.example.globalminusone.data.TriggerWay
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.diagnostics.RuntimeLogEntry
import com.example.globalminusone.data.diagnostics.RuntimeLogLevel
import com.example.globalminusone.ui.panel.agent.DIAGNOSTIC_CATEGORY_FILTERS
import com.example.globalminusone.ui.panel.agent.buildSanitizedDiagnosticsExportText
import com.example.globalminusone.ui.panel.agent.filterRuntimeLogEntries
import com.example.globalminusone.ui.panel.agent.resolveDiagnosticsExportFileName
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchAndRoutingConsistencyTest {

    private val knownScreens = setOf(
        "MAIN", "OVERVIEW", "OPERATION", "SB_SETTINGS", "ADVANCE", "THEME",
        "SCREEN_ASSISTANT", "AI_AGENT", "DIAGNOSTICS", "EXTEND", "CUSTOM_CARDS",
        "CUSTOM_CARDS_IMPORT", "CONFIG", "CONFIG_IMPORT_PAGE", "ABOUT", "PERMISSIONS", "TUTORIAL"
    )

    @Test
    fun everyCatalogSearchEntryResolvesToKnownScreenAndRealGroupTarget() {
        val entries = SettingsSearchIndex.entries
        assertTrue("Catalog must contain search entries", entries.size >= 70)

        val uniqueIds = HashSet<String>()
        for (entry in entries) {
            assertTrue("Duplicate search id: ${entry.id}", uniqueIds.add(entry.id))
            assertTrue(
                "Unknown targetScreen '${entry.targetScreen}' for entry '${entry.id}'",
                entry.targetScreen in knownScreens
            )
            if (entry.targetGroup.isEmpty()) continue

            when (entry.targetScreen) {
                "OPERATION" -> {
                    val idx = resolveGestureScrollIndex(entry.targetGroup, TriggerWay.SLIDE)
                    assertNotNull("OPERATION group '${entry.targetGroup}' (${entry.id}) must map to a valid index", idx)
                }
                "SB_SETTINGS" -> {
                    val activeIdx = resolveBallScrollIndex(entry.targetGroup, isBallActive = true)
                    val inactiveIdx = resolveBallScrollIndex(entry.targetGroup, isBallActive = false)
                    assertNotNull("SB_SETTINGS group '${entry.targetGroup}' (${entry.id}) must map to a valid index", activeIdx)
                    assertEquals(activeIdx!! + 1, inactiveIdx)
                }
                "ADVANCE" -> {
                    val idx = resolveBehaviorScrollIndex(entry.targetGroup)
                    assertNotNull("ADVANCE group '${entry.targetGroup}' (${entry.id}) must map to a valid index", idx)
                }
                "EXTEND", "CUSTOM_CARDS" -> {
                    val idx = resolveExtendScrollIndex(entry.targetGroup)
                    assertNotNull("EXTEND group '${entry.targetGroup}' (${entry.id}) must map to a valid index", idx)
                }
                "THEME" -> {
                    val section = resolveAppearanceStudioSection(entry.targetGroup)
                    val idx = resolveAppearanceScrollIndex(entry.targetGroup)
                    assertNotNull("THEME group '${entry.targetGroup}' (${entry.id}) must map to a valid card index", idx)
                    assertTrue(
                        "THEME index $idx for '${entry.targetGroup}' must fit section $section",
                        idx!! < resolveAppearanceSectionItemCount(section)
                    )
                }
                "SCREEN_ASSISTANT" -> {
                    val idx = resolveScreenAssistantScrollIndex(entry.targetGroup)
                    assertNotNull("SCREEN_ASSISTANT group '${entry.targetGroup}' (${entry.id}) must map to a valid index", idx)
                }
                "DIAGNOSTICS" -> assertEquals("DIAGNOSTICS", entry.targetGroup)
                else -> error("Unexpected targetGroup '${entry.targetGroup}' on screen '${entry.targetScreen}' (${entry.id})")
            }
        }
    }

    @Test
    fun previouslyMismatchedCatalogEntriesNowMapToRealGroups() {
        val byId = SettingsSearchIndex.entries.associateBy { it.id }

        val batteryUnit = requireNotNull(byId["adv_battery_current_unit"])
        assertEquals("ADVANCE", batteryUnit.targetScreen)
        assertEquals("显示层级与网格", batteryUnit.targetGroup)
        assertEquals(1, resolveBehaviorScrollIndex(batteryUnit.targetGroup))

        val autoA11y = requireNotNull(byId["adv_auto_a11y"])
        assertEquals("ADVANCE", autoA11y.targetScreen)
        assertEquals(1, resolveBehaviorScrollIndex(autoA11y.targetGroup))

        val spotlight = requireNotNull(byId["extend_spotlight_prefix"])
        assertEquals("EXTEND", spotlight.targetScreen)
        assertEquals(2, resolveExtendScrollIndex(spotlight.targetGroup))

        val diagResults = SettingsSearchIndex.search("导出")
        assertTrue(
            "Searching '导出' should surface offline diagnostics export entry",
            diagResults.any { it.id == "tools_runtime_diagnostics" }
        )
    }

    @Test
    fun scrollResolversHandleActiveFlagsAndUnknownGroupsDeterministically() {
        assertEquals(2, resolveBallScrollIndex("动作", isBallActive = true))
        assertEquals(3, resolveBallScrollIndex("动作", isBallActive = false))
        assertEquals(3, resolveBallScrollIndex("外观", isBallActive = true))
        assertEquals(4, resolveBallScrollIndex("外观", isBallActive = false))
        assertEquals(4, resolveBallScrollIndex("鼠标", isBallActive = true))
        assertEquals(5, resolveBallScrollIndex("鼠标", isBallActive = false))
        assertNull(resolveBallScrollIndex("不存在分组", isBallActive = true))

        assertEquals(1, resolveScreenAssistantScrollIndex("OCR"))
        assertEquals(2, resolveScreenAssistantScrollIndex("TRANSLATE"))
        assertEquals(3, resolveScreenAssistantScrollIndex("ATTACHMENTS"))
        assertEquals(4, resolveScreenAssistantScrollIndex("BREENO"))
        assertNull(resolveScreenAssistantScrollIndex("UNKNOWN"))

        assertEquals(AppearanceStudioSection.CANVAS, resolveAppearanceStudioSection("面板尺寸与位置"))
        assertEquals(2, resolveAppearanceScrollIndex("面板尺寸与位置"))
        assertEquals(3, resolveAppearanceSectionItemCount(AppearanceStudioSection.CANVAS))
        assertEquals(AppearanceStudioSection.MOTION, resolveAppearanceStudioSection("动画与其它"))
        assertEquals(3, resolveAppearanceScrollIndex("动画与其它"))
        assertEquals(4, resolveAppearanceSectionItemCount(AppearanceStudioSection.MOTION))
        assertEquals(AppearanceStudioSection.STYLE, resolveAppearanceStudioSection("面板底框"))
        assertEquals(3, resolveAppearanceScrollIndex("面板底框"))
        assertEquals(3, resolveAppearanceScrollIndex("背景遮罩"))
        assertEquals(5, resolveAppearanceScrollIndex("卡片外观与透明度 (长按单个卡片可独立微调)"))
        assertEquals(6, resolveAppearanceSectionItemCount(AppearanceStudioSection.STYLE))
        assertNull(resolveAppearanceScrollIndex("不存在外观组"))
    }

    @Test
    fun diagnosticsRouteOpensStandaloneScreenAndControllerDismissOrderIsDeterministic() {
        val dest = resolveWorkspaceDestination("DIAGNOSTICS")
        assertEquals(MainWorkspaceTab.OVERVIEW, dest.tab)
        assertTrue(dest.showDiagnostics)
        assertFalse(dest.showAbout)

        val aiDest = resolveWorkspaceDestination("AI_AGENT")
        assertEquals(MainWorkspaceTab.TOOLS, aiDest.tab)
        assertEquals(ToolsSegment.AI_AGENT, aiDest.toolsSegment)
        assertFalse(aiDest.showDiagnostics)

        // Dismissal order must strictly match visual priority:
        // showDiagnostics -> showAbout -> searchOpen -> showTutorial -> activeTab
        val ctrl = WorkspaceRouteController(MainWorkspaceDestination(MainWorkspaceTab.OVERVIEW), null)
        ctrl.activeTab = MainWorkspaceTab.TOOLS
        ctrl.showAbout = true
        ctrl.showDiagnostics = true
        ctrl.searchOpen = true
        ctrl.searchQuery = "日志"
        ctrl.showTutorial = true

        assertTrue(ctrl.hasDismissibleLayer(includeTab = true, includeTutorial = true))
        assertTrue(ctrl.dismissTopLayer(includeTutorial = true))
        assertFalse(ctrl.showDiagnostics)
        assertTrue(ctrl.showAbout)
        assertTrue(ctrl.dismissTopLayer(includeTutorial = true))
        assertFalse(ctrl.showAbout)
        assertTrue(ctrl.searchOpen)
        assertTrue(ctrl.dismissTopLayer(includeTutorial = true))
        assertFalse(ctrl.searchOpen)
        assertEquals("", ctrl.searchQuery)
        assertTrue(ctrl.showTutorial)
        assertTrue(ctrl.dismissTopLayer(includeTutorial = true))
        assertFalse(ctrl.showTutorial)
        assertTrue(ctrl.dismissTopLayer(includeTutorial = true))
        assertEquals(MainWorkspaceTab.OVERVIEW, ctrl.activeTab)
        assertFalse(ctrl.dismissTopLayer(includeTutorial = true))

        // External route must clear stale underlying search/tutorial overlays
        ctrl.searchOpen = true
        ctrl.searchQuery = "旧搜索"
        ctrl.showTutorial = true
        ctrl.applyRoute("DIAGNOSTICS", "DIAGNOSTICS")
        assertTrue(ctrl.showDiagnostics)
        assertFalse(ctrl.showAbout)
        assertFalse(ctrl.searchOpen)
        assertEquals("", ctrl.searchQuery)
        assertFalse(ctrl.showTutorial)
        assertEquals("DIAGNOSTICS", ctrl.pendingGroup)

        // Exiting diagnostics clears pendingGroup="DIAGNOSTICS" so manual switch to AI_AGENT won't leak it
        assertTrue(ctrl.dismissTopLayer(includeTutorial = false))
        assertFalse(ctrl.showDiagnostics)
        assertEquals("", ctrl.pendingGroup)

        // Opening diagnostics from About preserves About underneath; AI analyze handoff carries prompt cleanly
        ctrl.openAbout()
        ctrl.openDiagnostics(fromAbout = true)
        assertTrue(ctrl.showDiagnostics)
        assertTrue(ctrl.showAbout)
        ctrl.openAiAgentWithPrompt("  请分析最近错误日志  ")
        assertFalse(ctrl.showDiagnostics)
        assertFalse(ctrl.showAbout)
        assertEquals(MainWorkspaceTab.TOOLS, ctrl.activeTab)
        assertEquals(ToolsSegment.AI_AGENT, ctrl.toolsSegment)
        assertEquals("", ctrl.pendingGroup)
        assertEquals("请分析最近错误日志", ctrl.pendingAiPrompt)
        assertTrue(ctrl.pendingAiPromptNonce > 0L)
        ctrl.consumePendingAiPrompt()
        assertEquals("", ctrl.pendingAiPrompt)
    }

    @Test
    fun runtimeDiagnosticsCoversAllLogCategoriesFiltersAndBuildsExportPayload() {
        assertEquals(RuntimeLogCategory.entries.toSet(), DIAGNOSTIC_CATEGORY_FILTERS.toSet())
        assertEquals(14, DIAGNOSTIC_CATEGORY_FILTERS.size)

        val sample = listOf(
            RuntimeLogEntry(1L, 1_000L, RuntimeLogLevel.INFO, RuntimeLogCategory.OVERLAY, "OV_OK", "mounted"),
            RuntimeLogEntry(2L, 2_000L, RuntimeLogLevel.WARN, RuntimeLogCategory.BACKUP, "BK_WARN", "retry"),
            RuntimeLogEntry(3L, 3_000L, RuntimeLogLevel.ERROR, RuntimeLogCategory.PRIVILEGE, "SU_ERR", "denied"),
            RuntimeLogEntry(4L, 4_000L, RuntimeLogLevel.ERROR, RuntimeLogCategory.BACKUP, "BK_ERR", "timeout")
        )

        assertEquals(listOf(4L, 3L, 2L, 1L), filterRuntimeLogEntries(sample, null, null).map { it.id })
        assertEquals(listOf(4L, 3L), filterRuntimeLogEntries(sample, RuntimeLogLevel.ERROR, null).map { it.id })
        assertEquals(listOf(4L, 2L), filterRuntimeLogEntries(sample, null, RuntimeLogCategory.BACKUP).map { it.id })
        assertEquals(listOf(4L), filterRuntimeLogEntries(sample, RuntimeLogLevel.ERROR, RuntimeLogCategory.BACKUP).map { it.id })
        assertTrue(filterRuntimeLogEntries(sample, RuntimeLogLevel.INFO, RuntimeLogCategory.UPDATE).isEmpty())

        val fileName = resolveDiagnosticsExportFileName(1_700_000_000_000L)
        assertTrue(fileName.startsWith("GlobalMinusOne-diagnostics-"))
        assertTrue(fileName.endsWith(".txt"))

        AppRuntimeLogStore.clearLogs()
        try {
            AppRuntimeLogStore.error(
                RuntimeLogCategory.WEBDAV,
                "SYNC_AUTH",
                "Authorization: Bearer tok_live_dummy_998877 https://davuser:davPass99@dav.example.com/private/cfg"
            )
            val dummyGhToken = "ghp_" + "1234567890abcdefghij1234"
            val report = buildSanitizedDiagnosticsExportText(
                "健康度正常 · api_key=my_secret_key_12345 · key=sk-dummy1234567890abcd · token=$dummyGhToken"
            )
            assertTrue(report.contains("健康度正常"))
            assertTrue(report.contains("dav.example.com/private/cfg"))
            assertTrue(report.contains("[REDACTED]"))
            assertFalse(report.contains("tok_live_dummy_998877"))
            assertFalse(report.contains("davPass99"))
            assertFalse(report.contains("my_secret_key_12345"))
            assertFalse(report.contains("sk-dummy1234567890abcd"))
            assertFalse(report.contains(dummyGhToken))
        } finally {
            AppRuntimeLogStore.clearLogs()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun rootModeAuthControllerPreventsStaleOverwriteAndDuplicateLaunches() = runTest {
        var authCalls = 0
        val pending = mutableListOf<CompletableDeferred<Boolean>>()
        var rootEnabled = false
        val rootWrites = mutableListOf<Boolean>()
        val feedbacks = mutableListOf<Boolean>()
        val authorizingStates = mutableListOf<Boolean>()

        val controller = RootModeAuthController(
            scope = this,
            requestAuthorization = {
                authCalls += 1
                val gate = CompletableDeferred<Boolean>()
                pending += gate
                withContext(NonCancellable) { gate.await() }
            },
            onSetRootModeEnabled = { enabled ->
                rootEnabled = enabled
                rootWrites += enabled
            },
            onAuthorizingChange = { authorizingStates += it },
            onFeedback = { feedbacks += it }
        )

        // Rapid double-tap ON while pending must not launch duplicate auth prompts
        controller.onToggle(true)
        controller.onToggle(true)
        runCurrent()
        assertEquals(1, authCalls)
        assertTrue(controller.isAuthorizing)
        assertEquals(listOf(true), authorizingStates)

        // User turns OFF while auth #1 is suspended; even if #1 later resolves true, it must NOT overwrite false
        controller.onToggle(false)
        runCurrent()
        assertFalse(rootEnabled)
        assertFalse(controller.isAuthorizing)
        assertEquals(listOf(false), rootWrites)

        pending[0].complete(true)
        runCurrent()
        assertFalse("Stale auth #1 must not flip rootModeEnabled back to true", rootEnabled)
        assertEquals(listOf(false), rootWrites)
        assertTrue("Stale auth #1 must not emit feedback", feedbacks.isEmpty())

        // Start auth #2, then turn OFF and start auth #3; stale #2 returning true must not interfere with #3
        controller.onToggle(true)
        runCurrent()
        assertEquals(2, authCalls)
        controller.onToggle(false)
        controller.onToggle(true)
        runCurrent()
        assertEquals(3, authCalls)
        assertTrue(controller.isAuthorizing)

        pending[1].complete(true)
        runCurrent()
        assertFalse(rootEnabled)
        assertTrue(controller.isAuthorizing)
        assertTrue(feedbacks.isEmpty())

        pending[2].complete(true)
        runCurrent()
        assertTrue(rootEnabled)
        assertFalse(controller.isAuthorizing)
        assertEquals(listOf(true), feedbacks)
    }

    @Test
    fun rootModeAuthControllerResetsAuthorizingOnFalseAndException() = runTest {
        var rootEnabled = false
        val authorizingStates = mutableListOf<Boolean>()
        val feedbacks = mutableListOf<Boolean>()
        var mode = 0

        val controller = RootModeAuthController(
            scope = this,
            requestAuthorization = {
                when (mode) {
                    0 -> false
                    else -> throw IllegalStateException("su broker crashed")
                }
            },
            onSetRootModeEnabled = { rootEnabled = it },
            onAuthorizingChange = { authorizingStates += it },
            onFeedback = { feedbacks += it }
        )

        // 1. Authorization returning false resets isAuthorizing and emits false feedback.
        mode = 0
        controller.onToggle(true)
        runCurrent()
        assertFalse(rootEnabled)
        assertFalse(controller.isAuthorizing)
        assertEquals(listOf(true, false), authorizingStates)
        assertEquals(listOf(false), feedbacks)

        // 2. Non-cancellation exception resets isAuthorizing and emits false feedback cleanly.
        mode = 1
        controller.onToggle(true)
        runCurrent()
        assertFalse(rootEnabled)
        assertFalse(controller.isAuthorizing)
        assertEquals(listOf(true, false, true, false), authorizingStates)
        assertEquals(listOf(false, false), feedbacks)
    }
}
