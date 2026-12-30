package com.example.globalminusone.ui.panel

import androidx.compose.runtime.Composable
import com.example.globalminusone.data.AppLaunchMode
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentOrientation
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ConfigProfile
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.SubPanelTransitionStyle
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.agent.AiWindowGeometryState
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeNode
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelTemplate
import com.example.globalminusone.data.policy.PagePresetOption
import com.example.globalminusone.data.storage.ConfigurationCodec
import com.example.globalminusone.service.clearPendingPanelPodForToken
import com.example.globalminusone.service.overlay.OverlayStartReceipt
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import com.example.globalminusone.system.customcard.WebCardHostCallbacks
import com.example.globalminusone.system.file.BrowserEntry
import com.example.globalminusone.system.file.BrowserLocation
import com.example.globalminusone.system.file.FileScanResult
import com.example.globalminusone.system.file.FileSearchResult
import com.example.globalminusone.testsupport.MemoryPreferences
import com.example.globalminusone.ui.panel.agent.AgentActiveOverlay
import com.example.globalminusone.ui.panel.agent.AgentHostCloseBridge
import com.example.globalminusone.ui.panel.agent.AgentOverlayGuardDecision
import com.example.globalminusone.ui.panel.agent.PendingAgentOverlayAction
import com.example.globalminusone.ui.panel.agent.resolveAgentInternalBackEnabled
import com.example.globalminusone.ui.panel.agent.resolveAgentOverlayTransition
import com.example.globalminusone.ui.panel.agent.resolveCommittedAiWindowGeometry
import com.example.globalminusone.ui.panel.cards.CardLayoutActions
import com.example.globalminusone.ui.panel.cards.CardLayoutSnapshot
import com.example.globalminusone.ui.panel.container.ContainerQuickLayoutUiState
import com.example.globalminusone.ui.panel.container.appendContainerPopupChain
import com.example.globalminusone.ui.panel.container.dispatchContainerAddChild
import com.example.globalminusone.ui.panel.container.isQuickLayoutSheetActive
import com.example.globalminusone.ui.panel.container.resolveEnclosingFolderIdForEditToggle
import com.example.globalminusone.ui.panel.container.resolveEnclosingFolderIdsForEditToggle
import com.example.globalminusone.ui.panel.container.sanitizePortalOrigin
import com.example.globalminusone.ui.panel.container.sanitizeWindowAnchorRect
import com.example.globalminusone.ui.panel.container.updateQuickLayoutContainerIfUnlocked
import com.example.globalminusone.ui.panel.customcard.BuiltInTemplatesInstallResult
import com.example.globalminusone.ui.panel.customcard.GuardedWebCardHostCallbacks
import com.example.globalminusone.ui.panel.customcard.commitDeclarativeSliderValue
import com.example.globalminusone.ui.panel.customcard.formatBuiltInTemplatesInstallToast
import com.example.globalminusone.ui.panel.customcard.formatSliderNumber
import com.example.globalminusone.ui.panel.customcard.isDeclarativeSliderInteractive
import com.example.globalminusone.ui.panel.customcard.resolveDeclarativeSliderSpec
import com.example.globalminusone.ui.panel.customcard.snapToSliderStep
import com.example.globalminusone.ui.panel.editor.AnimationDurationDraftController
import com.example.globalminusone.ui.panel.editor.CardDragTrashState
import com.example.globalminusone.ui.panel.editor.ComponentEditDraft
import com.example.globalminusone.ui.panel.editor.NewPageCommitOutcome
import com.example.globalminusone.ui.panel.editor.captureSubPanelGlobalAnimation
import com.example.globalminusone.ui.panel.editor.commitComponentLayoutEdit
import com.example.globalminusone.ui.panel.editor.createSubPanelAndPlaceEntry
import com.example.globalminusone.ui.panel.editor.dispatchNewPageSelection
import com.example.globalminusone.ui.panel.editor.resolveAddComponentTargetPageId
import com.example.globalminusone.ui.panel.editor.resolveComponentEditTargetPageId
import com.example.globalminusone.ui.panel.editor.resolveLiveWidgetIdForReconfigure
import com.example.globalminusone.ui.panel.editor.resolveThemeAppearanceTargetPageId
import com.example.globalminusone.ui.panel.editor.revertSubPanelEditorState
import com.example.globalminusone.ui.panel.editor.tryCommitNewPanelPage
import com.example.globalminusone.ui.panel.file.FileManagementAnalyzerState
import com.example.globalminusone.ui.panel.file.pruneEmptyDirsFromAnalyzerState
import com.example.globalminusone.ui.panel.keyboard.KeyboardCandidateOverlayHost
import com.example.globalminusone.ui.panel.layout.PageViewportStore
import com.example.globalminusone.ui.panel.layout.resolveLinearResizeCommit
import com.example.globalminusone.ui.panel.shell.CommandSheetReturnState
import com.example.globalminusone.ui.panel.tools.computeSteppedStreamVolume
import com.example.globalminusone.ui.settings.ConfigProfileSummaryCache
import com.example.globalminusone.ui.settings.CustomCardManagerUiState
import com.example.globalminusone.ui.settings.IdentityProfileRef
import com.example.globalminusone.ui.settings.buildBuiltInTemplatesInstallStatus
import com.example.globalminusone.ui.settings.buildConfigProfilePreviewSummary
import com.example.globalminusone.ui.settings.buildConfigProfileSnapshotCacheKey
import com.example.globalminusone.ui.settings.buildConfigProfileSummaryCacheEntryKey
import com.example.globalminusone.ui.settings.launchPanelPodWithPolicy
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StepUi6b2PanelCardsLayoutAndModalsTest {

    @Test
    fun newPageTypeModal_forwardsTrimmedNameToBothBlankAndPresetCallbacks() {
        var blankType: PageLayoutType? = null
        var blankName: String? = null
        dispatchNewPageSelection(
            option = PagePresetOption.BLANK_GRID,
            rawPageName = "  我的常用页  ",
            onSelectPreset = null,
            onSelectType = { type, name ->
                blankType = type
                blankName = name
            }
        )
        assertEquals(PageLayoutType.GRID, blankType)
        assertEquals("我的常用页", blankName)

        var presetChosen: PagePresetOption? = null
        var presetName: String? = null
        dispatchNewPageSelection(
            option = PagePresetOption.CONTROL_CENTER,
            rawPageName = "  工作台  ",
            onSelectPreset = { option, name ->
                presetChosen = option
                presetName = name
            },
            onSelectType = { _, _ -> error("should not hit fallback when preset handler is provided") }
        )
        assertEquals(PagePresetOption.CONTROL_CENTER, presetChosen)
        assertEquals("工作台", presetName)
    }

    @Test
    fun legacySplitScreenJson_decodesCleanlyAcrossRootNestedAndLibraryWithoutZombieCards() {
        val baseState = GlobalMinusOneState(
            pages = listOf(
                PageConfig(
                    id = "p1",
                    name = "首页",
                    components = listOf(
                        ComponentItem(id = "keep-1", type = ComponentType.ACTION_LOCK, title = "锁屏"),
                        ComponentItem(
                            id = "folder-1",
                            type = ComponentType.FOLDER,
                            title = "工具箱",
                            containerComponents = listOf(
                                ComponentItem(id = "nested-keep", type = ComponentType.ACTION_HOME, title = "桌面")
                            )
                        )
                    )
                )
            ),
            subPanelLibrary = listOf(
                SubPanelTemplate(
                    id = "tpl-1",
                    name = "旧模板",
                    config = SubPanelConfig(id = "sp-tpl", name = "旧模板"),
                    pages = listOf(
                        PageConfig(
                            id = "tpl-p1",
                            name = "模板页",
                            subPanelId = "sp-tpl",
                            components = listOf(
                                ComponentItem(id = "tpl-keep", type = ComponentType.NOTE_CARD, title = "便签")
                            )
                        )
                    )
                )
            )
        )
        val encoded = ConfigurationCodec.encode(baseState)
        // Inject legacy ACTION_SPLIT_SCREEN entries into root page, nested folder, library page, and selectedComponentId.
        val legacyRootCard = """{"id":"split-root","type":"ACTION_SPLIT_SCREEN","title":"分屏","w":8,"h":6}"""
        val legacyNestedCard = """{"id":"split-nested","type":"ACTION_SPLIT_SCREEN","title":"分屏","w":8,"h":6}"""
        val legacyLibCard = """{"id":"split-lib","type":"ACTION_SPLIT_SCREEN","title":"分屏","w":8,"h":6}"""
        val injected = encoded
            .replace("\"id\":\"keep-1\"", "\"id\":\"keep-1\"")
            .replace(
                "\"components\":[{\"id\":\"keep-1\"",
                "\"components\":[$legacyRootCard,{\"id\":\"keep-1\""
            )
            .replace(
                "\"containerComponents\":[{\"id\":\"nested-keep\"",
                "\"containerComponents\":[$legacyNestedCard,{\"id\":\"nested-keep\""
            )
            .replace(
                "\"components\":[{\"id\":\"tpl-keep\"",
                "\"components\":[$legacyLibCard,{\"id\":\"tpl-keep\""
            )
            .replace("\"selectedComponentId\":null", "\"selectedComponentId\":\"split-root\"")

        val decoded = ConfigurationCodec.decodeValidatedState(injected)
        assertEquals(listOf("keep-1", "folder-1"), decoded.pages[0].components.map { it.id })
        val folder = decoded.pages[0].components.first { it.id == "folder-1" }
        assertEquals(listOf("nested-keep"), folder.containerComponents.map { it.id })
        assertEquals(listOf("tpl-keep"), decoded.subPanelLibrary[0].pages[0].components.map { it.id })
        assertNull(decoded.selectedComponentId)
    }

    @Test
    fun configProfilePreviewSummary_rendersRealPagesAndHonestErrorForCorruptSnapshots() {
        val livePages = listOf(
            PageConfig(
                id = "home",
                name = "效率页",
                layoutType = PageLayoutType.GRID,
                components = listOf(
                    ComponentItem(id = "c1", type = ComponentType.NOTE_CARD, title = "晨间便签"),
                    ComponentItem(id = "c2", type = ComponentType.SHELL_COMMAND, title = "ADB 重启")
                )
            )
        )
        val activeSummary = buildConfigProfilePreviewSummary(
            profile = ConfigProfile(id = "p-active", name = "主力"),
            isActive = true,
            livePages = livePages,
            liveSubPanelCount = 2,
            liveDarkMode = true
        )
        assertNull(activeSummary.snapshotError)
        assertEquals(1, activeSummary.pageCount)
        assertEquals(2, activeSummary.componentCount)
        assertEquals(2, activeSummary.subPanelCount)
        assertEquals("效率页", activeSummary.pages[0].title)
        assertEquals(listOf("晨间便签", "ADB 重启"), activeSummary.pages[0].items.map { it.first })

        val inactiveState = GlobalMinusOneState(
            pages = listOf(
                PageConfig(
                    id = "work",
                    name = "办公方案页",
                    layoutType = PageLayoutType.FREE,
                    components = listOf(ComponentItem(id = "w1", type = ComponentType.CALCULATOR_CARD, title = "计算器"))
                )
            ),
            themeConfig = ThemeConfig(isDarkMode = false),
            profiles = emptyList()
        )
        val inactiveSummary = buildConfigProfilePreviewSummary(
            profile = ConfigProfile(
                id = "p-work",
                name = "办公",
                stateJson = ConfigurationCodec.encode(inactiveState)
            ),
            isActive = false,
            livePages = livePages,
            liveSubPanelCount = 2,
            liveDarkMode = true
        )
        assertNull(inactiveSummary.snapshotError)
        assertFalse(inactiveSummary.isDarkTheme)
        assertEquals("办公方案页", inactiveSummary.pages[0].title)
        assertEquals(listOf("计算器"), inactiveSummary.pages[0].items.map { it.first })

        val corruptSummary = buildConfigProfilePreviewSummary(
            profile = ConfigProfile(id = "p-bad", name = "坏快照", stateJson = "{not-valid-json"),
            isActive = false,
            livePages = livePages,
            liveSubPanelCount = 0,
            liveDarkMode = true
        )
        assertNotNull(corruptSummary.snapshotError)
        assertTrue(corruptSummary.pages.isEmpty())
    }

    @Test
    fun panelPodBridge_queuesConsumesExpiresAndClearsOnReject() {
        ScreenCaptureAiBridge.clearAll()
        val token = ScreenCaptureAiBridge.requestOpenPanelPod("stash_pod", nowMs = 1_000L)
        assertTrue(token > 0L)
        assertNotNull(ScreenCaptureAiBridge.pendingPanelPod.value)

        // Wrong token does not consume
        assertNull(ScreenCaptureAiBridge.consumePendingPanelPod(expectedToken = token + 99L, nowMs = 2_000L))
        // Matching token consumes once
        val consumed = ScreenCaptureAiBridge.consumePendingPanelPod(expectedToken = token, nowMs = 2_000L)
        assertEquals("stash_pod", consumed?.target)
        assertNull(ScreenCaptureAiBridge.pendingPanelPod.value)

        // Expired request returns null and clears state
        val expiredToken = ScreenCaptureAiBridge.requestOpenPanelPod("monitor_pod", nowMs = 1_000L)
        assertNull(ScreenCaptureAiBridge.consumePendingPanelPod(expectedToken = expiredToken, nowMs = 200_000L))
        assertNull(ScreenCaptureAiBridge.pendingPanelPod.value)

        // Real launchPanelPodWithPolicy dispatch verifies feedback, reject cleanup, and concurrent token isolation
        val repo = MinusOneRepository(MemoryPreferences())
        val feedback = mutableListOf<String>()
        assertTrue(repo.updateTriggerConfig { it.copy(serviceEnabled = false) })
        assertFalse(
            launchPanelPodWithPolicy(
                repository = repo,
                target = "stash_pod",
                canDrawOverlays = { false },
                dispatchOpenPanel = { error("must not dispatch without overlay permission") },
                onFeedback = { feedback += it }
            )
        )
        assertNull(ScreenCaptureAiBridge.pendingPanelPod.value)
        assertTrue(feedback.last().contains("悬浮窗权限"))

        assertFalse(
            launchPanelPodWithPolicy(
                repository = repo,
                target = "stash_pod",
                canDrawOverlays = { true },
                dispatchOpenPanel = { error("must not dispatch when service is disabled") },
                onFeedback = { feedback += it }
            )
        )
        assertNull(ScreenCaptureAiBridge.pendingPanelPod.value)
        assertTrue(feedback.last().contains("服务"))

        assertTrue(repo.updateTriggerConfig { it.copy(serviceEnabled = true) })
        var seenToken = 0L
        assertFalse(
            launchPanelPodWithPolicy(
                repository = repo,
                target = "file_browser",
                canDrawOverlays = { true },
                dispatchOpenPanel = { tk ->
                    seenToken = tk
                    assertEquals("file_browser", ScreenCaptureAiBridge.pendingPanelPod.value?.target)
                    OverlayStartReceipt.REQUEST_REJECTED
                },
                onFeedback = { feedback += it }
            )
        )
        assertTrue(seenToken > 0L)
        assertNull(ScreenCaptureAiBridge.pendingPanelPod.value)
        assertTrue(feedback.last().contains("无法启动"))

        // Rejecting an older token must NOT erase a newer concurrent pod request
        var newerToken = 0L
        assertFalse(
            launchPanelPodWithPolicy(
                repository = repo,
                target = "old_pod",
                canDrawOverlays = { true },
                dispatchOpenPanel = {
                    newerToken = ScreenCaptureAiBridge.requestOpenPanelPod("new_pod")
                    OverlayStartReceipt.REQUEST_REJECTED
                },
                onFeedback = { feedback += it }
            )
        )
        assertEquals(newerToken, ScreenCaptureAiBridge.pendingPanelPod.value?.token)
        assertEquals("new_pod", ScreenCaptureAiBridge.pendingPanelPod.value?.target)

        // Accepted dispatch keeps queued pod alive for panel consumption
        ScreenCaptureAiBridge.clearAll()
        assertTrue(
            launchPanelPodWithPolicy(
                repository = repo,
                target = "monitor_pod",
                canDrawOverlays = { true },
                dispatchOpenPanel = { OverlayStartReceipt.REQUEST_ACCEPTED },
                onFeedback = { error("accepted dispatch must not emit error feedback") }
            )
        )
        assertEquals("monitor_pod", ScreenCaptureAiBridge.pendingPanelPod.value?.target)
        ScreenCaptureAiBridge.clearAll()
    }

    @Test
    fun declarativeSlider_disablesUnboundSliderAndHonorsConfirmChain() {
        val unboundSlider = DeclarativeNode(type = "slider", label = "假滑块", min = 0.0, max = 100.0)
        assertFalse(isDeclarativeSliderInteractive(unboundSlider, isEditMode = false))

        val boundWithConfirm = DeclarativeNode(
            type = "slider",
            label = "音量",
            key = "vol",
            min = 0.0,
            max = 100.0,
            step = 5.0,
            confirm = "确认将音量调整为 {{input}}？"
        )
        assertTrue(isDeclarativeSliderInteractive(boundWithConfirm, isEditMode = false))
        assertFalse(isDeclarativeSliderInteractive(boundWithConfirm, isEditMode = true))

        var capturedConfirm = ""
        var capturedInput = ""
        var capturedActionsCount = 0
        val awaitedConfirm = commitDeclarativeSliderValue(
            node = boundWithConfirm,
            snappedValue = 75f,
            isEditMode = false,
            ctx = DeclarativeEvalContext(),
            onAction = { _, _ -> error("should route through onActionChain when confirm is present") },
            onActionChain = { actions, confirm, evalCtx ->
                capturedActionsCount = actions.size
                capturedConfirm = confirm
                capturedInput = evalCtx.inputValue
            }
        )
        assertTrue(awaitedConfirm)
        assertEquals(1, capturedActionsCount)
        assertEquals("确认将音量调整为 {{input}}？", capturedConfirm)
        assertEquals("75", capturedInput)
    }

    @Test
    fun guardedWebCardHostCallbacks_blocksAfterDisposeAndDispatchesUiOnMain() {
        var disposed = false
        val events = mutableListOf<String>()
        val mainQueue = mutableListOf<() -> Unit>()
        val delegate = object : WebCardHostCallbacks {
            override fun readActivePackage(): String = "com.demo.app"
            override fun readThemeJson(): JsonObject = JsonObject(emptyMap())
            override fun showToast(message: String) { events += "toast:$message" }
            override fun copyText(text: String) { events += "copy:$text" }
            override fun readClipboard(): String = "clip"
            override fun writeStash(text: String): Boolean { events += "stash:$text"; return true }
            override fun openUri(url: String): Boolean { events += "uri:$url"; return true }
            override fun onExternalNavigationLaunched() { events += "external" }
            override fun requestExpandPod() { events += "expand" }
            override fun readClipboardHistory(limit: Int): JsonArray = JsonArray(emptyList())
            override fun readNoteText(): String = "note"
            override fun writeNoteText(text: String): Boolean { events += "note:$text"; return true }
            override fun readTodos(): JsonArray = JsonArray(emptyList())
            override fun addTodo(content: String): Boolean { events += "todo:$content"; return true }
            override fun toggleTodo(id: String): Boolean = true
            override fun deleteTodo(id: String): Boolean = true
            override fun openAiWindow(prompt: String): Boolean = true
            override fun openPanelPage(target: String): Boolean = true
            override fun performHaptic() { events += "haptic" }
        }
        val guarded = GuardedWebCardHostCallbacks(
            delegate = delegate,
            isDisposed = { disposed },
            runOnMain = { block -> mainQueue += block }
        )

        guarded.showToast("hello")
        guarded.copyText("abc")
        guarded.performHaptic()
        // Not executed directly on caller thread; queued onto main dispatcher
        assertTrue(events.isEmpty())
        assertEquals(3, mainQueue.size)

        // Flush while alive
        mainQueue.removeAt(0).invoke()
        assertEquals(listOf("toast:hello"), events)

        // Dispose before remaining queued main-thread callbacks run
        disposed = true
        mainQueue.forEach { it.invoke() }
        assertEquals(listOf("toast:hello"), events)

        // Direct post-dispose calls are blocked
        assertEquals("", guarded.readActivePackage())
        assertEquals("", guarded.readClipboard())
        assertFalse(guarded.writeStash("late"))
        assertFalse(guarded.openUri("https://example.com"))
        assertFalse(guarded.writeNoteText("late"))
        assertFalse(guarded.addTodo("late"))
        guarded.showToast("after-dispose")
        assertEquals(listOf("toast:hello"), events)
    }

    @Test
    fun mediaControlVolumeStepping_advancesMonotonicallyWithoutStallingOnLowMaxVolume() {
        for (maxVol in listOf(1, 5, 6, 10, 15, 25)) {
            var v = 0
            var stepsUp = 0
            while (v < maxVol) {
                val next = computeSteppedStreamVolume(v, maxVol, deltaPercent = 8)
                assertTrue("Expected volume to increase from $v on maxVol=$maxVol, got $next", next > v)
                v = next
                stepsUp++
                assertTrue("Too many steps on maxVol=$maxVol", stepsUp <= maxVol)
            }
            assertEquals(maxVol, v)

            var stepsDown = 0
            while (v > 0) {
                val next = computeSteppedStreamVolume(v, maxVol, deltaPercent = -8)
                assertTrue("Expected volume to decrease from $v on maxVol=$maxVol, got $next", next < v)
                v = next
                stepsDown++
                assertTrue("Too many steps down on maxVol=$maxVol", stepsDown <= maxVol)
            }
            assertEquals(0, v)
        }
    }

    @Test
    fun linearResizeCommit_preservesPersistedHeightWhenOnlyDraggingWidth() {
        val (w1, h1, heightChanged1) = resolveLinearResizeCommit(
            persistedH = 6,
            initialW = 16,
            initialRenderedRows = 14,
            deltaX = 80f,
            deltaY = 4f,
            sx = 10f,
            sy = 20f,
            columns = 32
        )
        assertEquals(24, w1)
        assertEquals(6, h1)
        assertFalse(heightChanged1)

        val (w2, h2, heightChanged2) = resolveLinearResizeCommit(
            persistedH = 6,
            initialW = 16,
            initialRenderedRows = 14,
            deltaX = 0f,
            deltaY = 60f,
            sx = 10f,
            sy = 20f,
            columns = 32
        )
        assertEquals(16, w2)
        assertEquals(17, h2)
        assertTrue(heightChanged2)
    }

    @Test
    fun subPanelAddEntryRollback_removesOrphanSubPanelWhenPlacementFails() {
        val repo = MinusOneRepository(MemoryPreferences())
        assertTrue(repo.setEditMode(true))
        val initialSubPanels = repo.state.value.subPanels.size
        val initialPages = repo.state.value.pages.size

        val placed = createSubPanelAndPlaceEntry(
            repository = repo,
            create = { repo.createSubPanel("测试孤儿回滚") },
            successMessage = { "ok" },
            onAddEntry = { _, _ -> false }
        )
        assertFalse(placed)
        assertEquals(initialSubPanels, repo.state.value.subPanels.size)
        assertEquals(initialPages, repo.state.value.pages.size)
    }

    @Test
    fun modalTargetPageLocking_folderReturnEditing_andAiWindowDragExpandedState() {
        val pages = listOf(
            PageConfig(id = "root-1", name = "首页", subPanelId = ""),
            PageConfig(id = "root-2", name = "第二页", subPanelId = ""),
            PageConfig(id = "sub-1", name = "子页", subPanelId = "sp-a")
        )
        // Locked pageId survives pager switches to another index
        assertEquals(
            "root-1",
            resolveAddComponentTargetPageId(pages, pendingImportPageId = null, lockedTargetPageId = "root-1", fallbackPageIndex = 1)
        )
        // Deleted locked pageId fails closed instead of writing to wrong page
        assertNull(
            resolveAddComponentTargetPageId(pages, pendingImportPageId = null, lockedTargetPageId = "deleted-id", fallbackPageIndex = 1)
        )
        // Theme modal respects locked target page within active scope and fails closed if missing or cross-scope
        assertEquals(
            "root-1",
            resolveThemeAppearanceTargetPageId(pages, currentPageIndex = 1, targetSubPanelId = null, lockedTargetPageId = "root-1")
        )
        assertEquals(
            "",
            resolveThemeAppearanceTargetPageId(pages, currentPageIndex = 0, targetSubPanelId = "sp-a", lockedTargetPageId = "root-1")
        )
        assertEquals(
            "",
            resolveThemeAppearanceTargetPageId(pages, currentPageIndex = 1, targetSubPanelId = null, lockedTargetPageId = "deleted-id")
        )
        assertEquals(
            "sub-1",
            resolveThemeAppearanceTargetPageId(pages, currentPageIndex = 0, targetSubPanelId = "sp-a", lockedTargetPageId = null)
        )

        // ComponentEditModal target page fails closed when locked page is deleted or component moved off locked page
        val editPages = listOf(
            PageConfig(id = "p-a", name = "A", components = listOf(ComponentItem(id = "c-1", type = ComponentType.NOTE_CARD))),
            PageConfig(id = "p-b", name = "B", components = listOf(ComponentItem(id = "c-2", type = ComponentType.NOTE_CARD)))
        )
        assertEquals("p-a", resolveComponentEditTargetPageId(editPages, pageIndex = 1, componentId = "c-1", lockedPageId = "p-a"))
        assertEquals("", resolveComponentEditTargetPageId(editPages, pageIndex = 0, componentId = "c-1", lockedPageId = "p-b"))
        assertEquals("", resolveComponentEditTargetPageId(editPages, pageIndex = 0, componentId = "c-1", lockedPageId = "deleted"))

        // FolderReturnState preserves editingInside flag across add-component round-trip
        val folderReturn = FolderReturnState()
        folderReturn.markPending("folder-42", restoreEditing = true)
        folderReturn.triggerPendingReopen()
        assertNull(folderReturn.consumeRestoreEditing("other-folder"))
        assertEquals(true, folderReturn.consumeRestoreEditing("folder-42"))
        assertNull(folderReturn.consumeRestoreEditing("folder-42"))

        // Floating AI window drag preserves isExpanded; resize clears isExpanded
        val expanded = AiWindowGeometryState(0.92f, 0.85f, 0.04f, 0.06f, isExpanded = true)
        val afterDragOnly = resolveCommittedAiWindowGeometry(expanded, 0.92f, 0.85f, 0.05f, 0.08f)
        assertTrue(afterDragOnly.isExpanded)
        val afterResize = resolveCommittedAiWindowGeometry(expanded, 0.70f, 0.60f, 0.05f, 0.08f)
        assertFalse(afterResize.isExpanded)
    }

    @Test
    fun p2aCarryoverContracts_widgetReconfigure_aiCloseGuard_subPanelAnimRevert_andBuiltInToast() {
        // 1) PanelPropertyModals: resolveLiveWidgetIdForReconfigure fails closed (null) when deleted or widgetId <= 0
        val pages = listOf(
            PageConfig(
                id = "p1",
                name = "测试页",
                components = listOf(
                    ComponentItem(id = "w-valid", type = ComponentType.APP_WIDGET, widgetId = 88),
                    ComponentItem(id = "w-zero", type = ComponentType.APP_WIDGET, widgetId = 0)
                )
            )
        )
        assertEquals(88, resolveLiveWidgetIdForReconfigure(pages, "p1", "w-valid"))
        assertNull(resolveLiveWidgetIdForReconfigure(pages, "p1", "w-zero"))
        assertNull(resolveLiveWidgetIdForReconfigure(pages, "p1", "w-deleted"))

        // 2) FloatingAiAgentWindow + SelfAgentChatPanel: CloseHostWindow honors busy/dirty guard
        val closeAction = PendingAgentOverlayAction.CloseHostWindow {}
        assertEquals(
            AgentOverlayGuardDecision.BlockedBusy,
            resolveAgentOverlayTransition(AgentActiveOverlay.MODEL_POOL, overlayBusy = true, overlayDirty = true, closeAction)
        )
        assertTrue(
            resolveAgentOverlayTransition(AgentActiveOverlay.MODEL_POOL, overlayBusy = false, overlayDirty = true, closeAction)
                is AgentOverlayGuardDecision.RequireDiscardConfirm
        )
        assertTrue(
            resolveAgentOverlayTransition(AgentActiveOverlay.MODEL_POOL, overlayBusy = false, overlayDirty = false, closeAction)
                is AgentOverlayGuardDecision.Proceed
        )
        var bridgeClosed = false
        AgentHostCloseBridge().requestHostClose { bridgeClosed = true }
        assertTrue(bridgeClosed)

        // 3) SubPanelEditorModal: reverting restores BOTH sub-panel snapshot and global sub-panel animation settings
        val repo = MinusOneRepository(MemoryPreferences())
        assertTrue(repo.setEditMode(true))
        val sub = checkNotNull(repo.createSubPanel("动效子面板"))
        val initialSub = sub
        val initialAnim = captureSubPanelGlobalAnimation(repo.state.value.themeConfig)
        assertTrue(repo.updateSubPanel(sub.id) { it.copy(name = "改名后") })
        assertTrue(
            repo.updateThemeConfig { cfg ->
                cfg.copy(
                    moduleAnimations = cfg.moduleAnimations.copy(
                        subPanelDurationMs = 420,
                        subPanelTransitionStyle = SubPanelTransitionStyle.FADE_SCALE
                    )
                )
            }
        )
        assertTrue(revertSubPanelEditorState(repo, sub.id, initialSub, initialAnim))
        assertEquals("动效子面板", repo.state.value.subPanels.first { it.id == sub.id }.name)
        assertEquals(initialAnim, captureSubPanelGlobalAnimation(repo.state.value.themeConfig))

        // 4) Built-in custom card templates install toast never reports misleading "已安装 0 个" on failure
        val failMsg = formatBuiltInTemplatesInstallToast(
            BuiltInTemplatesInstallResult(installedCount = 0, failedCount = 5, lastError = "磁盘空间不足")
        )
        assertTrue(failMsg.contains("失败"))
        assertTrue(failMsg.contains("磁盘空间不足"))
        val partialMsg = formatBuiltInTemplatesInstallToast(
            BuiltInTemplatesInstallResult(installedCount = 3, failedCount = 2, lastError = "err")
        )
        assertTrue(partialMsg.contains("3"))
        assertTrue(partialMsg.contains("2"))
    }

    @Test
    fun declarativeSlider_handlesNanInfinityAndInvalidRangeWithoutCrash() {
        val validNode = DeclarativeNode(type = "slider", label = "阈值", key = "th", min = 0.0, max = 100.0, step = 1.0)
        val nanSpec = resolveDeclarativeSliderSpec(validNode, "NaN")
        assertTrue(nanSpec.valid)
        assertEquals(0f, nanSpec.value, 0.001f)
        assertEquals("0", formatSliderNumber(Float.NaN, 1.0))
        assertEquals("0", formatSliderNumber(Float.POSITIVE_INFINITY, 0.5))
        assertEquals(0f, snapToSliderStep(Float.NaN, 0f, 100f, 5.0), 0.001f)
        assertEquals(0f, snapToSliderStep(Float.NEGATIVE_INFINITY, 0f, 100f, 5.0), 0.001f)

        val nanRangeNode = DeclarativeNode(type = "slider", label = "坏范围", key = "bad", min = Double.NaN, max = 100.0, step = 1.0)
        assertFalse(isDeclarativeSliderInteractive(nanRangeNode, isEditMode = false))
        assertFalse(resolveDeclarativeSliderSpec(nanRangeNode, "50").valid)

        val nanStepNode = DeclarativeNode(type = "slider", label = "坏步长", key = "bad", min = 0.0, max = 100.0, step = Double.NaN)
        assertFalse(isDeclarativeSliderInteractive(nanStepNode, isEditMode = false))
        assertFalse(resolveDeclarativeSliderSpec(nanStepNode, "50").valid)
    }

    @Test
    fun sessionModalLocks_andNewPageCommit_preserveTargetsAndDrafts() {
        val repo = MinusOneRepository(MemoryPreferences())
        val portal = PanelOverlayPortalState()
        val nav = SubPanelNavigationController(repo, portal)
        val session = PanelSessionUiState(
            overlayPortal = portal,
            modalHost = PanelModalHostState(),
            keyboardCandidateHost = KeyboardCandidateOverlayHost(),
            folderReturnState = FolderReturnState(),
            commandSheetReturn = CommandSheetReturnState(),
            cardDragTrashState = CardDragTrashState(),
            pageViewports = PageViewportStore()
        )
        // Atomic add opener locks pageId and clears stale grid cell
        session.addTargetGridCell = 2 to 3
        assertTrue(session.openAddComponentModal(targetPageId = "page-locked", beforeComponentId = "c1"))
        assertEquals("page-locked", session.addTargetPageId)
        assertNull(session.addTargetGridCell)
        assertEquals("c1", session.addBeforeComponentId)

        assertTrue(session.openAddToContainer("box-9", targetPageId = "page-box") { true })
        assertEquals("page-box", session.addTargetPageId)
        assertEquals("box-9", session.addTargetContainerId)

        // onLayoutLocked preserves open ThemeAppearanceModal's locked themeTargetPageId
        session.openGlobalAppearanceModal(pageId = "page-theme")
        session.onLayoutLocked(nav)
        assertTrue(session.showThemeAppearance)
        assertEquals("page-theme", session.themeTargetPageId)

        // Back and background tap dismissal of ComponentEditModal both clear editingComponentPageId
        val card = ComponentItem(id = "c-1", type = ComponentType.NOTE_CARD)
        assertTrue(session.openComponentEditor(card, pageId = "page-edit") { true })
        assertTrue(session.handleEditorBack(repo, nav, ""))
        assertNull(session.editingComponent)
        assertNull(session.editingComponentPageId)

        assertTrue(session.openComponentEditor(card, pageId = "page-edit") { true })
        session.handleBackgroundTap(repo, nav, floatingWindowOpen = false, layoutLocked = false, isEditMode = false) {}
        assertNull(session.editingComponent)
        assertNull(session.editingComponentPageId)

        // NewPageTypeModal commit keeps dialog open on lock or write failure, closes only on success
        var dismissed = 0
        assertEquals(
            NewPageCommitOutcome.LOCKED,
            tryCommitNewPanelPage(allowLayoutEdit = { false }, createPage = { 1 }, onDismissSuccess = { dismissed++ })
        )
        assertEquals(0, dismissed)
        assertEquals(
            NewPageCommitOutcome.WRITE_FAILED,
            tryCommitNewPanelPage(allowLayoutEdit = { true }, createPage = { -1 }, onDismissSuccess = { dismissed++ })
        )
        assertEquals(0, dismissed)
        assertEquals(
            NewPageCommitOutcome.CREATED,
            tryCommitNewPanelPage(allowLayoutEdit = { true }, createPage = { 2 }, onDismissSuccess = { dismissed++ })
        )
        assertEquals(1, dismissed)
    }

    @Test
    fun containerAnchors_nestedFolderExit_andLiveLockAddGuard_workEndToEnd() {
        // Non-finite portal origins & anchor rects are rejected cleanly
        assertNull(sanitizePortalOrigin(Float.NaN, 10f))
        assertNull(sanitizePortalOrigin(10f, Float.POSITIVE_INFINITY))
        assertNotNull(sanitizePortalOrigin(12.4f, 34.6f))
        assertNull(sanitizeWindowAnchorRect(Float.NaN, 0f, 100f, 100f))
        assertNull(sanitizeWindowAnchorRect(10f, 10f, 10f, 50f))
        assertNotNull(sanitizeWindowAnchorRect(10f, 20f, 110f, 120f))

        // Nested container inside folder resolves enclosing folder ID to exit folder editing
        val folderReturn = FolderReturnState()
        var outerFolderEditing = true
        folderReturn.registerFolderEditSetter("folder-root") { outerFolderEditing = it }
        val targetId = resolveEnclosingFolderIdForEditToggle(popupFolderId = "folder-root", containerId = "nested-box")
        assertEquals("folder-root", targetId)
        assertTrue(folderReturn.setFolderEditing(targetId, false))
        assertFalse(outerFolderEditing)

        // dispatchContainerAddChild checks live layoutLocked and wires folderReturn + popup close
        val repo = MinusOneRepository(MemoryPreferences())
        assertTrue(repo.setEditMode(true))
        val pageId = repo.state.value.pages.first().id
        val box = ComponentItem(id = "nested-box", type = ComponentType.CONTAINER_BOX)
        repo.addComponentToPage(0, box)
        val actions = object : CardLayoutActions {
            override val current: CardLayoutSnapshot
                get() {
                    val st = repo.state.value
                    return CardLayoutSnapshot(
                        pages = st.pages,
                        editMode = st.editMode,
                        layoutLocked = st.advancedConfig.layoutLocked,
                        selectedComponentId = st.selectedComponentId,
                        gridColumns = 32,
                        heightUnitDp = 0,
                        animationDurationMs = 0
                    )
                }
            override val imageAccessRevisions: Map<String, Long> = emptyMap()
            @Composable override fun observe(): CardLayoutSnapshot = current
            override fun setEditMode(enabled: Boolean): Boolean = repo.setEditMode(enabled)
            override fun selectComponent(componentId: String?) = repo.selectComponent(componentId)
            override fun updateComponent(pageIndex: Int, componentId: String, transform: (ComponentItem) -> ComponentItem): Boolean = false
            override fun removeComponent(pageIndex: Int, componentId: String): Boolean = false
            override fun clearContainerActions(pageIndex: Int, containerId: String): Boolean = false
            override fun transferComponent(sourcePageId: String, componentId: String, targetPageId: String, targetContainerId: String?, copy: Boolean): Boolean = false
            override fun placeChildInContainerGrid(
                pageIndex: Int, containerId: String, movedId: String, targetCol: Int, targetRow: Int,
                widthDp: Float, stepYDp: Float, iconColumns: Int, fontScale: Float
            ): Boolean = false
            override fun placeActionInContainerGrid(
                pageIndex: Int, containerId: String, movedId: String, targetCol: Int, targetRow: Int, iconColumns: Int
            ): Boolean = false
            override fun compactContainerGridPlacements(
                pageIndex: Int, containerId: String, widthDp: Float, stepYDp: Float, iconColumns: Int
            ): Boolean = false
        }
        var addedTo: String? = null
        var closedPopup = false
        assertTrue(
            dispatchContainerAddChild(
                containerId = "nested-box",
                panelAdd = { addedTo = it },
                layoutActions = actions,
                sourcePageId = pageId,
                effectivePageIndex = 0,
                enclosingFolderId = "folder-root",
                folderEditing = true,
                folderReturn = folderReturn,
                closeEnclosingPopup = { closedPopup = true }
            )
        )
        assertEquals("nested-box", addedTo)
        assertTrue(closedPopup)
        folderReturn.triggerPendingReopen()
        assertEquals(true, folderReturn.consumeRestoreEditing("folder-root"))

        // Locking layout at click time blocks dispatchContainerAddChild immediately
        assertTrue(repo.finishPanelEdit(save = true))
        assertTrue(repo.setLayoutLocked(true))
        addedTo = null
        assertFalse(
            dispatchContainerAddChild(
                containerId = "nested-box",
                panelAdd = { addedTo = it },
                layoutActions = actions,
                sourcePageId = pageId,
                effectivePageIndex = 0,
                enclosingFolderId = "folder-root",
                folderEditing = false,
                folderReturn = folderReturn,
                closeEnclosingPopup = {}
            )
        )
        assertNull(addedTo)
    }

    @Test
    fun componentLayoutEditRollback_animDraftIsolation_rollbackFailure_analyzerPrune_aiBack_andCardStatus() {
        // 1) ComponentEditLayoutBlocks rollback on failed syncLive
        val initial = ComponentItem(id = "card-1", type = ComponentType.NOTE_CARD, x = 2, y = 4, w = 8, h = 6, gridSpanX = 1)
        val draft = ComponentEditDraft(initial)
        assertFalse(commitComponentLayoutEdit(draft, syncLive = { false }) {
            x = 10
            w = 16
            gridSpanX = 2
        })
        assertEquals(2, draft.x)
        assertEquals(8, draft.w)
        assertEquals(1, draft.gridSpanX)
        assertEquals(initial, draft.applyTo(initial))

        assertTrue(commitComponentLayoutEdit(draft, syncLive = { true }) { w = 12 })
        assertEquals(12, draft.w)

        // 2) AnimationDurationDraftController suppresses dispose writeback on revert and isolates scopes
        val commitsA = mutableListOf<Int>()
        val commitsB = mutableListOf<Int>()
        val ctrlA = AnimationDurationDraftController(initialPersistedMs = 200, initialCommit = { commitsA += it })
        val ctrlB = AnimationDurationDraftController(initialPersistedMs = 300, initialCommit = { commitsB += it })
        ctrlA.updateDraft(450)
        // Reverting suppresses dispose commit so dirty value is never written back
        assertFalse(ctrlA.flushOnDispose(suppressed = true))
        assertTrue(commitsA.isEmpty())
        // Normal scope switch flushes outgoing scope to its own callback without touching B
        ctrlA.updateDraft(380)
        ctrlB.updateDraft(120)
        assertTrue(ctrlA.flushOnDispose(suppressed = false))
        assertEquals(listOf(380), commitsA)
        assertTrue(commitsB.isEmpty())
        assertEquals(120, ctrlB.draftMs)

        // 3) SubPanelLibraryModal reports rollback delete failure via callback when deleteSubPanel fails
        val repo = MinusOneRepository(MemoryPreferences())
        assertTrue(repo.setEditMode(true))
        var rollbackFailedName: String? = null
        val placed = createSubPanelAndPlaceEntry(
            repository = repo,
            create = { repo.createSubPanel("锁死孤儿") },
            successMessage = { "ok" },
            onAddEntry = { _, _ ->
                // Simulate edit exit + layout lock engaging before rollback runs so deleteSubPanel returns false
                assertTrue(repo.finishPanelEdit(save = true))
                assertTrue(repo.setLayoutLocked(true))
                false
            },
            onRollbackFailed = { rollbackFailedName = it.name }
        )
        assertFalse(placed)
        assertEquals("锁死孤儿", rollbackFailedName)

        // 4) FileManagementAnalyzerOverlays prunes deleted empty dirs from statistics/results/selection
        val dir1 = BrowserLocation(title = "empty1", path = "/tmp/empty1")
        val dir2 = BrowserLocation(title = "empty2", path = "/tmp/empty2")
        val analyzer = FileManagementAnalyzerState()
        analyzer.statistics.value = FileScanResult(
            groups = emptyMap(),
            directories = 2L,
            completedAt = 1000L,
            emptyDirectories = listOf(dir1, dir2)
        )
        analyzer.results.value = FileSearchResult(
            entries = listOf(
                BrowserEntry(dir1, name = "empty1", isDirectory = true, mimeType = "", size = null, modified = 0L),
                BrowserEntry(dir2, name = "empty2", isDirectory = true, mimeType = "", size = null, modified = 0L)
            ),
            continuation = null,
            skippedDirectories = 0
        )
        analyzer.selecting.value = true
        analyzer.selected.value = setOf(dir1.key)
        pruneEmptyDirsFromAnalyzerState(analyzer, listOf(dir1))
        assertEquals(listOf(dir2), analyzer.statistics.value?.emptyDirectories)
        assertEquals(listOf(dir2.key), analyzer.results.value?.entries?.map { it.location.key })
        assertTrue(analyzer.selected.value.isEmpty())
        assertFalse(analyzer.selecting.value)

        // 5) SelfAgentChatPanel internal back handler is disabled when floating window hostVisible == false
        assertEquals(false to false, resolveAgentInternalBackEnabled(hostVisible = false, panelOpen = true, hasOverlay = true, hasMoreMenu = true))
        assertEquals(false to false, resolveAgentInternalBackEnabled(hostVisible = false, panelOpen = false, hasOverlay = true, hasMoreMenu = false))
        assertEquals(true to false, resolveAgentInternalBackEnabled(hostVisible = true, panelOpen = true, hasOverlay = true, hasMoreMenu = false))
        assertEquals(false to true, resolveAgentInternalBackEnabled(hostVisible = true, panelOpen = false, hasOverlay = false, hasMoreMenu = true))

        // 6) CustomCardManagerEntry unified status prevents red/blue pollution & built-in install status reflects failures
        val cardUiState = CustomCardManagerUiState()
        cardUiState.reportError("导入失败")
        assertEquals(true, cardUiState.status?.isError)
        cardUiState.reportSuccess("已删除")
        assertEquals(false, cardUiState.status?.isError)
        val failStatus = buildBuiltInTemplatesInstallStatus(BuiltInTemplatesInstallResult(0, 3, "IO error"))
        assertTrue(failStatus.isError)
        val partialStatus = buildBuiltInTemplatesInstallStatus(BuiltInTemplatesInstallResult(2, 1, "IO error"))
        assertTrue(partialStatus.isError)
        val okStatus = buildBuiltInTemplatesInstallStatus(BuiltInTemplatesInstallResult(5, 0, null))
        assertFalse(okStatus.isError)

        // 7) ConfigSettingsScreen snapshot cache key stays stable and changes when snapshot changes
        val p1 = ConfigProfile(id = "p1", name = "A", updatedAt = 100L, stateJson = "{\"a\":1}")
        val p2 = p1.copy(stateJson = "{\"a\":2}")
        assertEquals(buildConfigProfileSnapshotCacheKey(p1), buildConfigProfileSnapshotCacheKey(p1.copy()))
        assertTrue(buildConfigProfileSnapshotCacheKey(p1) != buildConfigProfileSnapshotCacheKey(p2))
    }

    @Test
    fun componentEditDraft_restoreSnapshot_restoresAll38FieldsAndTouchedState() {
        val baseline = ComponentItem(
            id = "comp-all-38",
            type = ComponentType.CONTAINER_BOX,
            title = "初始标题",
            iconUri = "content://icon/init",
            textContent = "初始正文",
            intentUri = "intent://init",
            markdownUri = "content://md/init.md",
            markdownFileTemplate = "init-{date}.md",
            markdownEntryTemplate = "- {text}",
            subPanelId = "sp-init",
            customCardId = "cc-init",
            customCardPropsJson = "{\"k\":\"init\"}",
            appLaunchMode = AppLaunchMode.NORMAL,
            orientation = ComponentOrientation.HORIZONTAL,
            bgColorHex = 0xFF112233L,
            bgAlphaPercent = 80,
            textColorHex = 0xFFAABBCCL,
            textAlphaPercent = 90,
            x = 1,
            y = 2,
            w = 10,
            h = 8,
            gridSpanX = 2,
            gridSpanY = 1,
            cornerRadiusDp = 12,
            rotationDeg = 0,
            showTitle = true,
            containerCompact = false,
            autoHeight = true,
            containerLayout = ContainerLayoutType.GRID,
            containerColumns = 4,
            containerPopupWidthDp = 280,
            containerPopupHeightDp = 320,
            containerItemSizeDp = 56,
            containerIconSizeDp = 40,
            containerItemGapDp = 6,
            containerRowGapDp = -1,
            containerItemPaddingVerticalDp = 4,
            containerIconLabelGapDp = 3,
            paddingTopDp = 1,
            paddingBottomDp = 2,
            paddingLeftDp = 3,
            paddingRightDp = 4,
            marginTopDp = 5,
            marginBottomDp = 6,
            marginLeftDp = 7,
            marginRightDp = 8
        )
        val draft = ComponentEditDraft(baseline)
        // Touch a small subset before snapshot to ensure partial touchedKeys are preserved on restore
        draft.titleText = "快照前标题"
        draft.x = 3
        val beforeSnapshot = draft.captureSnapshot()
        val expectedRowGapBefore = draft.rowGap

        // Mutate ALL 38 mutable var fields on ComponentEditDraft
        draft.spacing = listOf(11, 12, 13, 14, 15, 16, 17, 18)
        draft.containerLayout = ContainerLayoutType.FREE
        draft.containerColumns = 7
        draft.popupWidth = 360
        draft.popupHeight = 440
        draft.itemSize = 72
        draft.iconSize = 52
        draft.itemGap = 14
        draft.rowGap = 18
        draft.itemPaddingVertical = 9
        draft.iconLabelGap = 8
        draft.x = 12
        draft.y = 14
        draft.w = 24
        draft.h = 19
        draft.gridSpanX = 4
        draft.gridSpanY = 3
        draft.cornerRadius = 26
        draft.rotation = 90
        draft.showTitle = false
        draft.containerCompact = true
        draft.autoHeight = false
        draft.titleText = "脏标题"
        draft.iconUri = "content://icon/dirty"
        draft.textContent = "脏正文"
        draft.intentUri = "intent://dirty"
        draft.markdownUri = "content://md/dirty.md"
        draft.markdownFileTemplate = "dirty-{date}.md"
        draft.markdownEntryTemplate = "* {text}"
        draft.subPanelId = "sp-dirty"
        draft.customCardId = "cc-dirty"
        draft.customCardPropsJson = "{\"k\":\"dirty\"}"
        draft.appLaunchMode = AppLaunchMode.FLOATING
        draft.orientation = ComponentOrientation.VERTICAL
        draft.selectedBgColor = 0xFFFF0000L
        draft.bgAlphaPercent = 25
        draft.selectedTextColor = 0xFF00FF00L
        draft.textAlphaPercent = 35

        draft.restoreSnapshot(beforeSnapshot)

        // Exact snapshot and every single one of the 38 fields match pre-mutation values
        assertEquals(beforeSnapshot, draft.captureSnapshot())
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8), draft.spacing)
        assertEquals(ContainerLayoutType.GRID, draft.containerLayout)
        assertEquals(4, draft.containerColumns)
        assertEquals(280, draft.popupWidth)
        assertEquals(320, draft.popupHeight)
        assertEquals(56, draft.itemSize)
        assertEquals(40, draft.iconSize)
        assertEquals(6, draft.itemGap)
        assertEquals(expectedRowGapBefore, draft.rowGap)
        assertEquals(4, draft.itemPaddingVertical)
        assertEquals(3, draft.iconLabelGap)
        assertEquals(3, draft.x)
        assertEquals(2, draft.y)
        assertEquals(10, draft.w)
        assertEquals(8, draft.h)
        assertEquals(2, draft.gridSpanX)
        assertEquals(1, draft.gridSpanY)
        assertEquals(12, draft.cornerRadius)
        assertEquals(0, draft.rotation)
        assertEquals(true, draft.showTitle)
        assertEquals(false, draft.containerCompact)
        assertEquals(true, draft.autoHeight)
        assertEquals("快照前标题", draft.titleText)
        assertEquals("content://icon/init", draft.iconUri)
        assertEquals("初始正文", draft.textContent)
        assertEquals("intent://init", draft.intentUri)
        assertEquals("content://md/init.md", draft.markdownUri)
        assertEquals("init-{date}.md", draft.markdownFileTemplate)
        assertEquals("- {text}", draft.markdownEntryTemplate)
        assertEquals("sp-init", draft.subPanelId)
        assertEquals("cc-init", draft.customCardId)
        assertEquals("{\"k\":\"init\"}", draft.customCardPropsJson)
        assertEquals(AppLaunchMode.NORMAL, draft.appLaunchMode)
        assertEquals(ComponentOrientation.HORIZONTAL, draft.orientation)
        assertEquals(0xFF112233L, draft.selectedBgColor)
        assertEquals(80, draft.bgAlphaPercent)
        assertEquals(0xFFAABBCCL, draft.selectedTextColor)
        assertEquals(90, draft.textAlphaPercent)

        // Touched state was also restored: applying to a concurrently modified item only overwrites titleText & x
        val concurrentTarget = baseline.copy(
            title = "外部标题",
            x = 9,
            cornerRadiusDp = 30,
            bgColorHex = 0xFF445566L,
            subPanelId = "sp-external",
            paddingTopDp = 9
        )
        val merged = draft.applyTo(concurrentTarget)
        assertEquals("快照前标题", merged.title)
        assertEquals(3, merged.x)
        assertEquals(30, merged.cornerRadiusDp)
        assertEquals(0xFF445566L, merged.bgColorHex)
        assertEquals("sp-external", merged.subPanelId)
        assertEquals(9, merged.paddingTopDp)

        // commitComponentLayoutEdit rollback restores non-geometry fields too when syncLive fails
        assertFalse(commitComponentLayoutEdit(draft, syncLive = { false }) {
            titleText = "临时失败标题"
            selectedBgColor = 0xFF999999L
            cornerRadius = 99
        })
        assertEquals("快照前标题", draft.titleText)
        assertEquals(0xFF112233L, draft.selectedBgColor)
        assertEquals(12, draft.cornerRadius)
        assertEquals(beforeSnapshot.touchedKeys, draft.captureSnapshot().touchedKeys)
    }

    @Test
    fun containerQuickLayout_reactsToDynamicLockToggle_andBlocksLockedOpenOrSubmit() {
        val repo = MinusOneRepository(MemoryPreferences())
        assertTrue(repo.setEditMode(true))
        val pageId = repo.state.value.pages.first().id
        val box = ComponentItem(
            id = "quick-box",
            type = ComponentType.CONTAINER_BOX,
            containerLayout = ContainerLayoutType.GRID,
            containerColumns = 3
        )
        repo.addComponentToPage(0, box)
        val actions = object : CardLayoutActions {
            override val current: CardLayoutSnapshot
                get() {
                    val st = repo.state.value
                    return CardLayoutSnapshot(
                        pages = st.pages,
                        editMode = st.editMode,
                        layoutLocked = st.advancedConfig.layoutLocked,
                        selectedComponentId = st.selectedComponentId,
                        gridColumns = 32,
                        heightUnitDp = 0,
                        animationDurationMs = 0
                    )
                }
            override val imageAccessRevisions: Map<String, Long> = emptyMap()
            @Composable override fun observe(): CardLayoutSnapshot = current
            override fun setEditMode(enabled: Boolean): Boolean = repo.setEditMode(enabled)
            override fun selectComponent(componentId: String?) = repo.selectComponent(componentId)
            override fun updateComponent(pageIndex: Int, componentId: String, transform: (ComponentItem) -> ComponentItem): Boolean =
                repo.updateComponent(pageIndex, componentId, transform)
            override fun removeComponent(pageIndex: Int, componentId: String): Boolean = false
            override fun clearContainerActions(pageIndex: Int, containerId: String): Boolean = false
            override fun transferComponent(sourcePageId: String, componentId: String, targetPageId: String, targetContainerId: String?, copy: Boolean): Boolean = false
            override fun placeChildInContainerGrid(
                pageIndex: Int, containerId: String, movedId: String, targetCol: Int, targetRow: Int,
                widthDp: Float, stepYDp: Float, iconColumns: Int, fontScale: Float
            ): Boolean = false
            override fun placeActionInContainerGrid(
                pageIndex: Int, containerId: String, movedId: String, targetCol: Int, targetRow: Int, iconColumns: Int
            ): Boolean = false
            override fun compactContainerGridPlacements(
                pageIndex: Int, containerId: String, widthDp: Float, stepYDp: Float, iconColumns: Int
            ): Boolean = false
        }

        val uiState = ContainerQuickLayoutUiState()
        // Unlocked: can open sheet, portal stays active, and mutations succeed
        assertTrue(uiState.openSheet(actions, pageId, 0, box.id))
        assertTrue(uiState.expanded)
        assertTrue(isQuickLayoutSheetActive(actions.current, 0))
        assertTrue(uiState.requestDimensionInput(0, actions, pageId, 0, box.id))
        assertFalse(uiState.expanded)
        assertEquals(0, uiState.requestedInput)
        assertTrue(
            updateQuickLayoutContainerIfUnlocked(actions, pageId, 0, box.id) { it.copy(containerColumns = 5) }
        )
        assertEquals(5, repo.state.value.pages.first().components.first { it.id == box.id }.containerColumns)

        // Open sheet again, then dynamically engage layout lock
        assertTrue(uiState.openSheet(actions, pageId, 0, box.id))
        assertTrue(repo.finishPanelEdit(save = true))
        assertTrue(repo.setLayoutLocked(true))

        // Portal and reconcile immediately close sheet & dimension input when lock flips on
        assertFalse(isQuickLayoutSheetActive(actions.current, 0))
        assertFalse(uiState.reconcile(layoutLocked = actions.current.layoutLocked, containerAccessible = true))
        assertFalse(uiState.expanded)
        assertNull(uiState.requestedInput)

        // Clicks and submissions re-verify live layoutLocked and fail closed
        assertFalse(uiState.openSheet(actions, pageId, 0, box.id))
        assertFalse(uiState.expanded)
        assertFalse(uiState.requestDimensionInput(1, actions, pageId, 0, box.id))
        assertNull(uiState.requestedInput)
        assertFalse(
            updateQuickLayoutContainerIfUnlocked(actions, pageId, 0, box.id) { it.copy(containerColumns = 2) }
        )
        assertEquals(5, repo.state.value.pages.first().components.first { it.id == box.id }.containerColumns)

        // Unlock dynamically: interaction resumes cleanly
        assertTrue(repo.setLayoutLocked(false))
        assertTrue(isQuickLayoutSheetActive(actions.current, 0))
        assertTrue(uiState.openSheet(actions, pageId, 0, box.id))
        assertTrue(uiState.expanded)
    }

    @Test
    fun configProfileSnapshotCacheKey_usesCollisionResistantDigest_andIsolatesFallbackDarkMode() {
        // Equal-length strings with identical 32-bit JVM String.hashCode() ("Aa" == "BB" == 2112)
        val jsonA = """{"k":"Aa"}"""
        val jsonB = """{"k":"BB"}"""
        assertEquals(jsonA.length, jsonB.length)
        assertEquals(jsonA.hashCode(), jsonB.hashCode())

        val pA = ConfigProfile(id = "same-id", name = "A", updatedAt = 999L, stateJson = jsonA)
        val pB = ConfigProfile(id = "same-id", name = "A", updatedAt = 999L, stateJson = jsonB)
        val keyA = buildConfigProfileSnapshotCacheKey(pA)
        val keyB = buildConfigProfileSnapshotCacheKey(pB)
        assertTrue("SHA-256 cache key must isolate hashCode-colliding equal-length payloads", keyA != keyB)
        assertEquals(64, keyA.substringAfterLast('|').length)
        assertEquals(64, keyB.substringAfterLast('|').length)

        // fallbackDarkMode is part of both cache entry key and O(1) IdentityProfileRef key
        val lightEntryKey = buildConfigProfileSummaryCacheEntryKey(pA, fallbackDarkMode = false)
        val darkEntryKey = buildConfigProfileSummaryCacheEntryKey(pA, fallbackDarkMode = true)
        assertTrue(lightEntryKey != darkEntryKey)

        val refLight1 = IdentityProfileRef(pA.id, pA.updatedAt, jsonA, fallbackDarkMode = false)
        val refLight2 = IdentityProfileRef(pA.id, pA.updatedAt, jsonA, fallbackDarkMode = false)
        val refDark = IdentityProfileRef(pA.id, pA.updatedAt, jsonA, fallbackDarkMode = true)
        val refCopiedString = IdentityProfileRef(pA.id, pA.updatedAt, String(jsonA.toCharArray()), fallbackDarkMode = false)
        assertEquals(refLight1, refLight2)
        assertTrue(refLight1 != refDark)
        assertTrue(refLight1 != refCopiedString)

        val cache = ConfigProfileSummaryCache()
        val emptyProfile = ConfigProfile(id = "empty", name = "空", updatedAt = 1L, stateJson = "")
        val lightSummary = buildConfigProfilePreviewSummary(emptyProfile, isActive = false, emptyList(), 0, liveDarkMode = false)
        val darkSummary = buildConfigProfilePreviewSummary(emptyProfile, isActive = false, emptyList(), 0, liveDarkMode = true)
        val emptyLightKey = buildConfigProfileSummaryCacheEntryKey(emptyProfile, fallbackDarkMode = false)
        val emptyDarkKey = buildConfigProfileSummaryCacheEntryKey(emptyProfile, fallbackDarkMode = true)
        cache.put(emptyLightKey, lightSummary)
        cache.put(emptyDarkKey, darkSummary)
        assertFalse(cache.get(emptyLightKey)!!.isDarkTheme)
        assertTrue(cache.get(emptyDarkKey)!!.isDarkTheme)
    }

    @Test
    fun nestedFolder3LayerPlus_exitsAllEnclosingFolderEditingStates() {
        val chain1 = appendContainerPopupChain(emptyList(), "F1")
        val chain2 = appendContainerPopupChain(chain1, "F2")
        val chain3 = appendContainerPopupChain(chain2, "F3")
        assertEquals(listOf("F1", "F2", "F3"), chain3)
        // Re-appending existing ID does not duplicate
        assertEquals(chain3, appendContainerPopupChain(chain3, "F2"))

        val folderReturn = FolderReturnState()
        var f1Editing = true
        var f2Editing = true
        var f3Editing = true
        folderReturn.registerFolderEditSetter("F1") { f1Editing = it }
        folderReturn.registerFolderEditSetter("F2") { f2Editing = it }
        folderReturn.registerFolderEditSetter("F3") { f3Editing = it }

        val targetIds = resolveEnclosingFolderIdsForEditToggle(
            popupFolderChain = chain3,
            popupFolderId = "F3",
            containerId = "box-in-F3"
        )
        assertEquals(listOf("F3", "F2", "F1"), targetIds)
        assertEquals(3, folderReturn.setFoldersEditing(targetIds, false))
        assertFalse(f1Editing)
        assertFalse(f2Editing)
        assertFalse(f3Editing)

        // Fallback when chain is empty preserves single-popup and container-self behavior
        assertEquals(
            listOf("F1"),
            resolveEnclosingFolderIdsForEditToggle(emptyList(), popupFolderId = "F1", containerId = "box-1")
        )
        assertEquals(
            listOf("box-1"),
            resolveEnclosingFolderIdsForEditToggle(emptyList(), popupFolderId = null, containerId = "box-1")
        )
    }

    @Test
    fun overlayServicePendingPodToken_ignoresTokenlessFailures_andClearsMatchingInFlightToken() {
        ScreenCaptureAiBridge.clearAll()
        val liveToken = ScreenCaptureAiBridge.requestOpenPanelPod("stash_pod", nowMs = 1_000L)
        assertTrue(liveToken > 0L)

        // Tokenless open-panel failure must NOT wipe a concurrent valid pending pod token
        assertFalse(clearPendingPanelPodForToken(0L))
        assertEquals(liveToken, ScreenCaptureAiBridge.pendingPanelPod.value?.token)

        // Mismatched stale token must NOT wipe a newer concurrent token
        assertTrue(clearPendingPanelPodForToken(liveToken + 10L))
        assertEquals(liveToken, ScreenCaptureAiBridge.pendingPanelPod.value?.token)

        // Matching in-flight token (e.g. onDestroy or matching open failure) clears cleanly
        assertTrue(clearPendingPanelPodForToken(liveToken))
        assertNull(ScreenCaptureAiBridge.pendingPanelPod.value)
        ScreenCaptureAiBridge.clearAll()
    }
}
