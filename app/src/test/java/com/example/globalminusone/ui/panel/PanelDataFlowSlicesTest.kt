package com.example.globalminusone.ui.panel

import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.AppAppearanceOverride
import com.example.globalminusone.data.AppearanceConfig
import com.example.globalminusone.data.BoundWidgetInfo
import com.example.globalminusone.data.ClipboardRecord
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ConfigProfile
import com.example.globalminusone.data.FileBrowserConfig
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TodoItem
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelTemplate
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.policy.TriggerSpotConfig
import com.example.globalminusone.data.state.PanelCommandSheetSlice
import com.example.globalminusone.data.state.PanelComponentEditSlice
import com.example.globalminusone.data.state.PanelPageLayoutState
import com.example.globalminusone.data.state.PanelStructureSlice
import com.example.globalminusone.data.state.PanelThemeModalSlice
import com.example.globalminusone.data.state.panelPageLayoutStateFlow
import com.example.globalminusone.data.state.panelStructureFlow
import com.example.globalminusone.data.state.selectDistinctSlice
import com.example.globalminusone.data.state.selectSlice
import com.example.globalminusone.data.state.toPanelCommandSheetSlice
import com.example.globalminusone.data.state.toPanelComponentEditSlice
import com.example.globalminusone.data.state.toPanelStructureSlice
import com.example.globalminusone.data.state.toPanelThemeModalSlice
import com.example.globalminusone.data.state.toPanelTriggerZoneSlice
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PanelDataFlowSlicesTest {

    private fun baseState(): GlobalMinusOneState = GlobalMinusOneState(
        pages = listOf(PageConfig(id = "p1", name = "Main")),
        subPanels = listOf(SubPanelConfig(id = "sp1", name = "Sub"))
    )

    @Test
    fun highFrequencyContentAndUnrelatedDomainUpdatesNeverEmitStructureOrLayoutSlices() = runTest {
        val source = MutableStateFlow(baseState())
        val structures = mutableListOf<PanelStructureSlice>()
        val layouts = mutableListOf<PanelPageLayoutState>()
        val sJob = backgroundScope.launch { source.panelStructureFlow().collect { structures.add(it) } }
        val lJob = backgroundScope.launch { source.panelPageLayoutStateFlow().collect { layouts.add(it) } }
        runCurrent()
        assertEquals(1, structures.size)
        assertEquals(1, layouts.size)

        // Rapid burst of high-frequency non-layout mutations.
        val mutations: List<(GlobalMinusOneState) -> GlobalMinusOneState> = listOf(
            { it.copy(todos = listOf(TodoItem(id = "t1", content = "buy milk"))) },
            { it.copy(clipboardHistory = listOf(ClipboardRecord(text = "copied text"))) },
            { it.copy(noteText = "live note draft 1") },
            { it.copy(noteText = "live note draft 2") },
            { it.copy(appearanceConfig = AppearanceConfig(customMotto = "new motto")) },
            { it.copy(currentPageIndex = 3) },
            { it.copy(profiles = listOf(ConfigProfile(id = "prof1", name = "Work")), activeProfileId = "prof1") },
            { it.copy(fileBrowserConfig = FileBrowserConfig(showHidden = true)) },
            { it.copy(subPanelLibrary = listOf(SubPanelTemplate(id = "tpl", name = "T"))) },
            { it.copy(boundWidgets = listOf(BoundWidgetInfo(appWidgetId = 42, providerPackage = "pkg", providerClass = "cls", label = "Widget"))) },
            { it.copy(triggerConfig = TriggerConfig(touchWidthPercent = 30)) },
            { it.copy(suspensionBallConfig = SuspensionBallConfig(radiusDp = 28)) },
            { it.copy(triggerSpots = listOf(TriggerSpotConfig(id = "spot1", name = "Edge"))) },
            {
                it.copy(
                    advancedConfig = it.advancedConfig.copy(
                        eyeProtectionEnabled = !it.advancedConfig.eyeProtectionEnabled,
                        autoCloseOnWidgetClick = !it.advancedConfig.autoCloseOnWidgetClick,
                        widgetSafeMode = !it.advancedConfig.widgetSafeMode,
                        blacklistPackages = setOf("com.example.game"),
                        panelOpenPageMode = PanelOpenPageMode.LOCKED_PAGE,
                        lockedOpenPageId = "p1",
                        scenarioModes = listOf(ScenarioModeItem("com.pkg", "App", enabled = true, targetPageId = "p1"))
                    )
                )
            }
        )
        mutations.forEach { mutate ->
            source.value = mutate(source.value)
            runCurrent()
        }

        assertEquals(1, structures.size)
        assertEquals(1, layouts.size)
        sJob.cancel()
        lJob.cancel()
    }

    @Test
    fun editModeAndLayoutLockTransitionsMaintainStrictInvariant() = runTest {
        val source = MutableStateFlow(baseState())
        val layouts = mutableListOf<PanelPageLayoutState>()
        val job = backgroundScope.launch { source.panelPageLayoutStateFlow().collect { layouts.add(it) } }
        runCurrent()
        assertFalse(layouts.last().isEditMode)

        source.value = source.value.copy(editMode = true, selectedComponentId = "c1")
        runCurrent()
        assertTrue(layouts.last().isEditMode)
        assertEquals("c1", layouts.last().selectedComponentId)

        // Concurrent lock overrides editMode cleanly.
        source.value = source.value.copy(advancedConfig = source.value.advancedConfig.copy(layoutLocked = true))
        runCurrent()
        assertFalse(layouts.last().isEditMode)
        assertTrue(layouts.last().layoutLocked)

        // Unlocking while editMode still true restores editing; exiting clears it.
        source.value = source.value.copy(advancedConfig = source.value.advancedConfig.copy(layoutLocked = false))
        runCurrent()
        assertTrue(layouts.last().isEditMode)

        source.value = source.value.copy(editMode = false, selectedComponentId = null)
        runCurrent()
        assertFalse(layouts.last().isEditMode)
        job.cancel()
    }

    private class CountingList<T>(private val items: List<T>) : AbstractList<T>() {
        var equalsCalls = 0
        override val size: Int get() = items.size
        override fun get(index: Int): T = items[index]
        override fun equals(other: Any?): Boolean {
            equalsCalls++
            return super.equals(other)
        }
    }

    @Test
    fun structureSliceUsesReferentialEqualityOnPagesAndDeliversRealStructuralChanges() = runTest {
        val pagesA = CountingList(listOf(PageConfig(id = "p1", name = "One", components = listOf(ComponentItem(id = "c1", type = ComponentType.NOTE_CARD)))))
        val pagesB = CountingList(pagesA.toList())
        val initial = baseState().copy(pages = pagesA)
        val sameRefSlice = initial.toPanelStructureSlice()
        val copyNoteSlice = initial.copy(noteText = "changed").toPanelStructureSlice()
        pagesA.equalsCalls = 0

        assertTrue(sameRefSlice.hasSameInputs(copyNoteSlice))
        assertEquals(0, pagesA.equalsCalls)

        val newRefSlice = initial.copy(pages = pagesB).toPanelStructureSlice()
        assertFalse(sameRefSlice.hasSameInputs(newRefSlice))
        assertEquals(0, pagesA.equalsCalls)

        val source = MutableStateFlow(initial)
        val seen = mutableListOf<PanelStructureSlice>()
        val job = backgroundScope.launch { source.panelStructureFlow().collect { seen.add(it) } }
        runCurrent()
        source.value = source.value.copy(pages = pagesB, noteText = "bump")
        runCurrent()
        assertEquals(2, seen.size)
        assertSame(pagesB, seen.last().pages)

        source.value = source.value.copy(themeConfig = ThemeConfig(cardCornerRadiusDp = 22))
        runCurrent()
        assertEquals(3, seen.size)

        source.value = source.value.copy(appAppearanceOverrides = mapOf("com.a" to AppAppearanceOverride(displayName = "A")))
        runCurrent()
        assertEquals(4, seen.size)
        job.cancel()
    }

    @Test
    fun onDemandModalSlicesIsolateTheirOwnDomains() = runTest {
        val source = MutableStateFlow(baseState())
        val triggerSlices = mutableListOf<Any>()
        val sheetSlices = mutableListOf<PanelCommandSheetSlice>()
        val editSlices = mutableListOf<PanelComponentEditSlice>()
        val themeSlices = mutableListOf<PanelThemeModalSlice>()

        val j1 = backgroundScope.launch { source.selectSlice { it.toPanelTriggerZoneSlice() }.collect { triggerSlices.add(it) } }
        val j2 = backgroundScope.launch { source.selectDistinctSlice(PanelCommandSheetSlice::hasSameInputs) { it.toPanelCommandSheetSlice() }.collect { sheetSlices.add(it) } }
        val j3 = backgroundScope.launch { source.selectDistinctSlice(PanelComponentEditSlice::hasSameInputs) { it.toPanelComponentEditSlice() }.collect { editSlices.add(it) } }
        val j4 = backgroundScope.launch { source.selectDistinctSlice(PanelThemeModalSlice::hasSameInputs) { it.toPanelThemeModalSlice() }.collect { themeSlices.add(it) } }
        runCurrent()

        source.value = source.value.copy(
            todos = listOf(TodoItem(id = "x", content = "y")),
            clipboardHistory = listOf(ClipboardRecord(text = "z")),
            noteText = "draft"
        )
        runCurrent()
        assertEquals(1, triggerSlices.size)
        assertEquals(1, sheetSlices.size)
        assertEquals(1, editSlices.size)
        assertEquals(1, themeSlices.size)

        source.value = source.value.copy(triggerConfig = TriggerConfig(touchHeightPercent = 55))
        runCurrent()
        assertEquals(2, triggerSlices.size)
        assertEquals(1, sheetSlices.size)
        assertEquals(1, editSlices.size)
        assertEquals(1, themeSlices.size)

        source.value = source.value.copy(
            advancedConfig = source.value.advancedConfig.copy(gridColumns = source.value.advancedConfig.gridColumns + 4)
        )
        runCurrent()
        assertEquals(2, editSlices.size)
        assertEquals(2, themeSlices.size)
        assertEquals(1, sheetSlices.size)

        // editMode transition must update PanelThemeModalSlice directly consumed by ThemeAppearanceModal.
        assertFalse(themeSlices.last().editMode)
        source.value = source.value.copy(editMode = true)
        runCurrent()
        assertEquals(3, themeSlices.size)
        assertTrue(themeSlices.last().editMode)
        source.value = source.value.copy(editMode = false)
        runCurrent()
        assertEquals(4, themeSlices.size)
        assertFalse(themeSlices.last().editMode)

        // PanelCommandSheetSlice must emit positively when command-sheet-relevant state changes (e.g. panelOpenPageMode / lockedOpenPageId).
        val beforeSheet = sheetSlices.size
        source.value = source.value.copy(
            advancedConfig = source.value.advancedConfig.copy(
                panelOpenPageMode = PanelOpenPageMode.LOCKED_PAGE,
                lockedOpenPageId = "p1"
            )
        )
        runCurrent()
        assertEquals(beforeSheet + 1, sheetSlices.size)
        assertEquals(PanelOpenPageMode.LOCKED_PAGE, sheetSlices.last().panelOpenPageMode)
        assertEquals("p1", sheetSlices.last().lockedOpenPageId)

        j1.cancel(); j2.cancel(); j3.cancel(); j4.cancel()
    }
}
