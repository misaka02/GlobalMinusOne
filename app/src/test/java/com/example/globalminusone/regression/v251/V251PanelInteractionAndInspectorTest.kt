package com.example.globalminusone.regression.v251

import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.policy.resolvePanelOpenTarget
import com.example.globalminusone.ui.panel.shell.resolveInspectorViewportMetrics
import com.example.globalminusone.ui.panel.shell.resolveSpatialPillAlpha
import com.example.globalminusone.ui.panel.shell.shouldAutoPeekOnDrag
import com.example.globalminusone.ui.panel.shell.shouldCollapseEditStudioForSpatialMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V251PanelInteractionAndInspectorTest {

    @Test
    fun lockedOpenPageTargetReconcilesPreOpenPageAndStack() {
        val pages = listOf(
            PageConfig(id = "root_0", name = "首页"),
            PageConfig(id = "root_1", name = "工具页"),
            PageConfig(id = "sub_page", name = "子页", subPanelId = "sp_tools")
        )
        val subPanels = listOf(SubPanelConfig(id = "sp_tools", name = "工具子面板"))

        val lockedRoot = GlobalMinusOneState(
            pages = pages,
            subPanels = subPanels,
            currentPageIndex = 2,
            advancedConfig = AdvancedConfig(
                panelOpenPageMode = PanelOpenPageMode.LOCKED_PAGE,
                lockedOpenPageId = "root_0"
            )
        )
        val target = resolvePanelOpenTarget(lockedRoot)
        assertNotNull(target)
        assertEquals(0, target!!.pageIndex)
        assertEquals(0, target.subPanelStack.depth)

        val lastVisited = lockedRoot.copy(
            advancedConfig = lockedRoot.advancedConfig.copy(panelOpenPageMode = PanelOpenPageMode.LAST_VISITED)
        )
        assertNull(resolvePanelOpenTarget(lastVisited))
    }

    @Test
    fun inspectorViewportMetricsStayCompactAndAutoPeekOnDrag() {
        val compact = resolveInspectorViewportMetrics(screenHeightDp = 800f, expanded = false, manualPeek = false, autoPeeking = false)
        assertTrue(compact.maxHeightDp <= 360f)
        assertEquals(0.04f, compact.scrimAlpha, 0.001f)
        assertEquals(0.97f, compact.sheetAlpha, 0.001f)

        val expanded = resolveInspectorViewportMetrics(screenHeightDp = 800f, expanded = true, manualPeek = false, autoPeeking = false)
        assertTrue(expanded.maxHeightDp > compact.maxHeightDp)

        val autoPeek = resolveInspectorViewportMetrics(screenHeightDp = 800f, expanded = false, manualPeek = false, autoPeeking = true)
        assertEquals(0f, autoPeek.scrimAlpha, 0.001f)
        assertEquals(0.20f, autoPeek.sheetAlpha, 0.001f)

        val manualPeek = resolveInspectorViewportMetrics(screenHeightDp = 800f, expanded = false, manualPeek = true, autoPeeking = false)
        assertEquals(0f, manualPeek.scrimAlpha, 0.001f)
    }

    @Test
    fun horizontalSliderDragTriggersAutoPeekWhileVerticalScrollDoesNot() {
        assertTrue(shouldAutoPeekOnDrag(dx = 40f, dy = 4f, touchSlop = 12f))
        assertTrue(shouldAutoPeekOnDrag(dx = -30f, dy = 5f, touchSlop = 12f))
        assertFalse(shouldAutoPeekOnDrag(dx = 6f, dy = 40f, touchSlop = 12f))
        assertFalse(shouldAutoPeekOnDrag(dx = 8f, dy = 1f, touchSlop = 12f))
    }

    @Test
    fun spatialModesCollapseEditStudioAndFadePillWhileDragging() {
        assertFalse(shouldCollapseEditStudioForSpatialMode(panelGeometryActive = false, triggerZoneActive = false))
        assertTrue(shouldCollapseEditStudioForSpatialMode(panelGeometryActive = true, triggerZoneActive = false))
        assertTrue(shouldCollapseEditStudioForSpatialMode(panelGeometryActive = false, triggerZoneActive = true))

        assertEquals(0.96f, resolveSpatialPillAlpha(isDragging = false), 0.001f)
        assertEquals(0.14f, resolveSpatialPillAlpha(isDragging = true), 0.001f)
    }
}
