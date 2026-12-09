package com.example.globalminusone

import androidx.compose.ui.Alignment
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.ui.panel.cards.buildCardOptionsSheetModel
import com.example.globalminusone.ui.panel.cards.isAppContextMenuCardType
import com.example.globalminusone.ui.panel.cards.resolveActionSheetAlignment
import com.example.globalminusone.ui.panel.editor.resolveCardResizeHandleSpec
import com.example.globalminusone.ui.panel.editor.resolveHoldDriftPx
import com.example.globalminusone.ui.panel.layout.ResidentLoopPagerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class V2357GestureAndCardMenuOverhaulTest {
    private fun sourceRoot(): File = listOf(
        File("src/main/java/com/example/globalminusone"),
        File("app/src/main/java/com/example/globalminusone")
    ).first { it.isDirectory }

    private fun readSource(relativePath: String): String = File(sourceRoot(), relativePath).readText()

    @Test
    fun `small cards hide four edge handles and cap corner grip so repeated drag always hits`() {
        val tinyIcon = resolveCardResizeHandleSpec(cardWidthDp = 64f, cardHeightDp = 64f)
        assertFalse(tinyIcon.showEdgeHandles)
        assertEquals(24f, tinyIcon.cornerSizeDp, 0.01f)
        assertEquals(4f, tinyIcon.cornerOutwardOffsetDp, 0.01f)

        val compactTile = resolveCardResizeHandleSpec(cardWidthDp = 90f, cardHeightDp = 67f)
        assertFalse(compactTile.showEdgeHandles)
        assertEquals(24f, compactTile.cornerSizeDp, 0.01f)

        val slimSlider = resolveCardResizeHandleSpec(cardWidthDp = 160f, cardHeightDp = 52f)
        assertFalse(slimSlider.showEdgeHandles)
        assertEquals(24f, slimSlider.cornerSizeDp, 0.01f)

        val mediumCard = resolveCardResizeHandleSpec(cardWidthDp = 120f, cardHeightDp = 110f)
        assertTrue(mediumCard.showEdgeHandles)
        assertEquals(30f, mediumCard.cornerSizeDp, 0.01f)
        assertEquals(36f, mediumCard.edgeLengthDp, 0.01f)
        assertEquals(20f, mediumCard.edgeThicknessDp, 0.01f)

        val largeCard = resolveCardResizeHandleSpec(cardWidthDp = 180f, cardHeightDp = 160f)
        assertTrue(largeCard.showEdgeHandles)
        assertEquals(36f, largeCard.cornerSizeDp, 0.01f)
    }

    @Test
    fun `hold drift tolerance prevents sensor jitter from dropping drags to pager`() {
        val driftAt3x = resolveHoldDriftPx(density = 3f, touchSlopPx = 24f)
        assertTrue(driftAt3x >= 18f)
        val highSlop = resolveHoldDriftPx(density = 2f, touchSlopPx = 30f)
        assertEquals(25.5f, highSlop, 0.01f)
    }

    @Test
    fun `pager state synchronously refuses scroll deltas when canScrollNow is false`() {
        val pager = ResidentLoopPagerState(initialRealPage = 0, pageCount = 3)
        pager.pageWidthPx = 400f
        var blocked = true
        pager.canScrollNow = { !blocked }

        val ignored = pager.scrollableState.dispatchRawDelta(120f)
        assertEquals(0f, ignored, 0.001f)
        assertFalse(pager.dragActive)
        assertFalse(pager.isAnimatingOrDragging)
        assertEquals(0f, pager.position, 0.001f)

        blocked = false
        val consumed = pager.scrollableState.dispatchRawDelta(120f)
        assertEquals(120f, consumed, 0.001f)
        assertTrue(pager.dragActive)
    }

    @Test
    fun `action sheet alignment hugs active one-handed trigger side`() {
        assertEquals(Alignment.BottomStart, resolveActionSheetAlignment(TriggerSide.LEFT))
        assertEquals(Alignment.BottomEnd, resolveActionSheetAlignment(TriggerSide.RIGHT))
    }

    @Test
    fun `card options sheet separates grid spans into segment bars and includes edit action`() {
        val container = ComponentItem(id = "c1", type = ComponentType.CONTAINER_BOX, title = "工具箱")
        val model = buildCardOptionsSheetModel(
            item = container,
            pageIndex = 0,
            pageLayoutType = PageLayoutType.GRID,
            inFolderEdit = false,
            layoutLocked = false,
            layoutActions = null,
            canAddChild = true,
            canAddAbove = true,
            onDismiss = {},
            onAddChild = {},
            onAddAbove = {},
            onOpenProperties = {},
            onRequestDestructive = {},
            isEditMode = false,
            onEnterEdit = {}
        )
        assertTrue(model.primaryTiles.any { it.label == "编辑布局" })
        assertTrue(model.primaryTiles.any { it.label == "属性" })
        assertFalse(model.primaryTiles.any { it.label.contains("占格") || it.label.contains("容器") })
        assertEquals(listOf("页面占格", "内部列数"), model.segmentedGroups.map { it.title })
        assertEquals(listOf("1×1", "2×1", "2×2", "整行×1", "整行×2"), model.segmentedGroups[0].options.map { it.label })
        assertEquals(listOf("2列", "3列", "4列", "5列", "6列"), model.segmentedGroups[1].options.map { it.label })
        assertTrue(model.secondaryActions.any { it.label == "切换为紧凑气泡" })
    }

    @Test
    fun `sub panel entry and shell command belong to app context menu card types`() {
        assertTrue(isAppContextMenuCardType(ComponentType.SUB_PANEL_ENTRY))
        assertTrue(isAppContextMenuCardType(ComponentType.SHELL_COMMAND))
    }

    @Test
    fun `source guard verifies unified menus, shell wrapper, folder drag target, and non-duplicate linear hold`() {
        val panelCards = readSource("ui/panel/cards/PanelCards.kt")
        val afterSurface = panelCards.substringAfter("surfaceCard()")
        assertTrue(afterSurface.contains("AppContextActionSheetHost("))
        assertTrue(panelCards.contains("externalMenuTrigger = widgetMenuTrigger"))

        val shellCard = readSource("ui/panel/cards/ShellCommandCard.kt")
        assertTrue(shellCard.contains("AppContextMenuTarget("))

        val dragTarget = readSource("ui/panel/editor/CardEditDragTarget.kt")
        assertTrue(dragTarget.contains("item.type == ComponentType.FOLDER -> Modifier.matchParentSize()"))
        assertFalse(dragTarget.contains("Text(\"⠿\""))

        val compactBubble = readSource("ui/panel/container/CompactContainerBubble.kt")
        assertFalse(compactBubble.contains("combinedClickable"))

        val linearPage = readSource("ui/panel/layout/LinearLayoutPage.kt")
        val itemsBlock = linearPage.substringAfter("items(page.components")
        assertFalse(itemsBlock.contains("cardLongPressToEdit("))
    }
}
