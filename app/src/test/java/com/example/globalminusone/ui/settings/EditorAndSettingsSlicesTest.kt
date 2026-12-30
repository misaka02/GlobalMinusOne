package com.example.globalminusone.ui.settings

import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.BatteryCurrentUnitMode
import com.example.globalminusone.data.ClipboardRecord
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TodoItem
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.backup.BackupHostDimensions
import com.example.globalminusone.data.backup.analyzeBackupCompatibility
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.MAX_TRIGGER_SPOTS
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.policy.buildPanelOpenPageChoices
import com.example.globalminusone.data.policy.buildScenarioPodChoices
import com.example.globalminusone.data.policy.describePanelOpenPageSetting
import com.example.globalminusone.data.policy.resolveEffectiveTriggerSpots
import com.example.globalminusone.data.state.BackupExportPagesSlice
import com.example.globalminusone.data.state.WorkspaceGestureSlice
import com.example.globalminusone.data.state.selectDistinctSlice
import com.example.globalminusone.data.state.selectSlice
import com.example.globalminusone.data.state.toBackupExportPagesSlice
import com.example.globalminusone.data.state.toBackupHostDimensions
import com.example.globalminusone.data.state.toWorkspaceBehaviorSlice
import com.example.globalminusone.data.state.toWorkspaceExtendSlice
import com.example.globalminusone.data.state.toWorkspaceGestureSlice
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EditorAndSettingsSlicesTest {

    @Test
    fun settingsSlicesIgnoreUnrelatedHighFrequencyMutations() = runTest {
        val source = MutableStateFlow(GlobalMinusOneState())
        val gestureSlices = mutableListOf<WorkspaceGestureSlice>()
        val behaviorSlices = mutableListOf<com.example.globalminusone.data.state.WorkspaceBehaviorSlice>()
        val extendSlices = mutableListOf<com.example.globalminusone.data.state.WorkspaceExtendSlice>()
        val exportSlices = mutableListOf<BackupExportPagesSlice>()
        val hostDims = mutableListOf<BackupHostDimensions>()

        val d = UnconfinedTestDispatcher(testScheduler)
        val j1 = launch(d) {
            source.selectDistinctSlice(WorkspaceGestureSlice::hasSameInputs) { it.toWorkspaceGestureSlice() }
                .collect { gestureSlices += it }
        }
        val j2 = launch(d) {
            source.selectSlice { it.toWorkspaceBehaviorSlice() }.collect { behaviorSlices += it }
        }
        val j3 = launch(d) {
            source.selectSlice { it.toWorkspaceExtendSlice() }.collect { extendSlices += it }
        }
        val j4 = launch(d) {
            source.selectDistinctSlice(BackupExportPagesSlice::hasSameInputs) { it.toBackupExportPagesSlice() }
                .collect { exportSlices += it }
        }
        val j5 = launch(d) {
            source.selectSlice { it.toBackupHostDimensions() }.collect { hostDims += it }
        }
        runCurrent()

        assertEquals(1, gestureSlices.size)
        assertEquals(1, behaviorSlices.size)
        assertEquals(1, extendSlices.size)
        assertEquals(1, exportSlices.size)
        assertEquals(1, hostDims.size)

        // Mutate high-frequency unrelated domains (todos, clipboard, noteText, editMode, screenAssistantConfig)
        source.value = source.value.copy(
            todos = listOf(TodoItem(id = "t1", content = "buy milk")),
            clipboardHistory = listOf(ClipboardRecord(id = "c1", text = "copied")),
            noteText = "updated note",
            editMode = true,
            advancedConfig = source.value.advancedConfig.copy(
                screenAssistantConfig = source.value.advancedConfig.screenAssistantConfig.copy(targetLanguage = "ja")
            )
        )
        runCurrent()

        assertEquals(1, gestureSlices.size)
        assertEquals(1, behaviorSlices.size)
        assertEquals(1, extendSlices.size)
        assertEquals(1, exportSlices.size)
        assertEquals(1, hostDims.size)

        // Targeted mutation: batteryCurrentUnitMode updates ONLY behaviorSlices
        source.value = source.value.copy(
            advancedConfig = source.value.advancedConfig.copy(batteryCurrentUnitMode = BatteryCurrentUnitMode.MICRO_AMP)
        )
        runCurrent()
        assertEquals(2, behaviorSlices.size)
        assertEquals(BatteryCurrentUnitMode.MICRO_AMP, behaviorSlices.last().batteryCurrentUnitMode)
        assertEquals(1, gestureSlices.size)
        assertEquals(1, extendSlices.size)
        assertEquals(1, hostDims.size)

        // Targeted mutation: eyeProtectionEnabled updates ONLY extendSlices
        source.value = source.value.copy(
            advancedConfig = source.value.advancedConfig.copy(eyeProtectionEnabled = true)
        )
        runCurrent()
        assertEquals(2, extendSlices.size)
        assertTrue(extendSlices.last().eyeProtectionEnabled)
        assertEquals(2, behaviorSlices.size)
        assertEquals(1, gestureSlices.size)

        // Targeted mutation: triggerConfig updates ONLY gestureSlices
        source.value = source.value.copy(
            triggerConfig = source.value.triggerConfig.copy(touchWidthPercent = 12)
        )
        runCurrent()
        assertEquals(2, gestureSlices.size)
        assertEquals(12, gestureSlices.last().triggerConfig.touchWidthPercent)
        assertEquals(2, behaviorSlices.size)
        assertEquals(2, extendSlices.size)

        // Targeted mutation: panelWidthPercent updates ONLY hostDims
        source.value = source.value.copy(
            themeConfig = source.value.themeConfig.copy(panelWidthPercent = 85)
        )
        runCurrent()
        assertEquals(2, hostDims.size)
        assertEquals(85, hostDims.last().panelWidthPercent)
        assertEquals(2, gestureSlices.size)
        assertEquals(1, exportSlices.size)

        // Positive page mutation updates exportSlices (and hostDims.pageCount) without touching unrelated slices
        val addedPage = PageConfig(id = "p_export_added", name = "导出测试页")
        source.value = source.value.copy(pages = source.value.pages + addedPage)
        runCurrent()
        assertEquals(2, exportSlices.size)
        assertEquals("p_export_added", exportSlices.last().pages.last().id)
        assertEquals(3, hostDims.size)
        assertEquals(source.value.pages.size, hostDims.last().pageCount)
        assertEquals(2, gestureSlices.size)
        assertEquals(2, behaviorSlices.size)
        assertEquals(2, extendSlices.size)

        // Positive currentPageIndex mutation updates ONLY exportSlices
        source.value = source.value.copy(currentPageIndex = 1)
        runCurrent()
        assertEquals(3, exportSlices.size)
        assertEquals(1, exportSlices.last().currentPageIndex)
        assertEquals(3, hostDims.size)

        j1.cancel(); j2.cancel(); j3.cancel(); j4.cancel(); j5.cancel()
    }

    @Test
    fun backupCompatibilityHostDimensionsOverloadMatchesFullStateAndDetectsAllConflicts() {
        val incoming = GlobalMinusOneState(
            pages = listOf(
                PageConfig(id = "p_dense", name = "高密网格", layoutType = PageLayoutType.GRID, gridColumnCount = 6)
            ),
            themeConfig = ThemeConfig(panelWidthPercent = 80, panelHeightPercent = 90),
            advancedConfig = AdvancedConfig(gridColumns = 32)
        )
        val current = GlobalMinusOneState(
            pages = listOf(PageConfig(id = "p1", name = "主页")),
            themeConfig = ThemeConfig(panelWidthPercent = 50, panelHeightPercent = 70),
            advancedConfig = AdvancedConfig(gridColumns = 24)
        )

        val fromFull = analyzeBackupCompatibility(incoming, current, setOf("p_dense"))
        val fromDims = analyzeBackupCompatibility(incoming, current.toBackupHostDimensions(), setOf("p_dense"))
        assertEquals(fromFull, fromDims)
        assertEquals(4, fromDims.size)
        assertTrue(fromDims.any { it.title.contains("宽度") })
        assertTrue(fromDims.any { it.title.contains("高度") })
        assertTrue(fromDims.any { it.title.contains("网格列基数") })
        assertTrue(fromDims.any { it.title.contains("窄面板") })
    }

    @Test
    fun slicePolicyOverloadsHandleDirtyEmptyPagesMissingLockedIdAndSpotOverflow() {
        // Empty pages and blank names must never throw
        assertTrue(buildPanelOpenPageChoices(emptyList(), emptyList()).isEmpty())
        assertTrue(buildScenarioPodChoices(emptyList()).isEmpty())
        assertEquals(
            "固定打开：第 1 页（默认主页）",
            describePanelOpenPageSetting(emptyList(), emptyList(), PanelOpenPageMode.LOCKED_PAGE, "deleted-page")
        )

        val sub = SubPanelConfig(id = "sp1", name = "   ")
        val pages = listOf(
            PageConfig(
                id = "p1", name = " ",
                components = listOf(
                    ComponentItem(id = "pod1", type = ComponentType.CALCULATOR_CARD, title = ""),
                    ComponentItem(id = "pod1", type = ComponentType.CALCULATOR_CARD, title = "dup")
                )
            ),
            PageConfig(id = "p2", name = "子页", subPanelId = "sp1")
        )
        val choices = buildPanelOpenPageChoices(pages, listOf(sub))
        assertEquals(2, choices.size)
        assertEquals("第 1 页", choices[0].label)
        assertTrue(choices[1].label.contains("未命名子面板"))
        assertEquals(
            "固定打开：${choices[1].label}",
            describePanelOpenPageSetting(pages, listOf(sub), PanelOpenPageMode.LOCKED_PAGE, "p2")
        )

        val pods = buildScenarioPodChoices(pages)
        assertEquals(1, pods.size)
        assertEquals("pod1", pods[0].componentId)
        assertTrue(pods[0].label.startsWith("页面 · "))

        val overflowSpots = (1..(MAX_TRIGGER_SPOTS + 4)).map { idx ->
            TriggerSpotConfig(id = "spot_$idx", name = "热区$idx")
        }
        val resolved = resolveEffectiveTriggerSpots(TriggerConfig(), SuspensionBallConfig(), overflowSpots)
        assertEquals(MAX_TRIGGER_SPOTS, resolved.size)
        assertEquals("spot_1", resolved.first().id)

        // Ensure ScenarioModeItem list change updates WorkspaceExtendSlice count
        val s1 = GlobalMinusOneState(
            advancedConfig = AdvancedConfig(
                scenarioModes = listOf(ScenarioModeItem(packageName = "pkg.a", appLabel = "A"))
            )
        ).toWorkspaceExtendSlice()
        assertEquals(1, s1.scenarioModeCount)
    }
}
