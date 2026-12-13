package com.example.globalminusone

import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.ui.panel.PanelOverlayPortalState
import com.example.globalminusone.ui.panel.cards.CardInlineSubViewRequest
import com.example.globalminusone.ui.panel.cards.buildCardInlineSubViewModel
import com.example.globalminusone.ui.panel.shell.resolveInspectorMaxHeightDp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class V2390EditMenuPropertyMotionOverhaulTest {

    private fun resolveRepoFile(relativePath: String): File {
        val candidates = listOf(File(relativePath), File("..", relativePath))
        return candidates.firstOrNull { it.exists() }
            ?: error("Cannot locate repo file: $relativePath")
    }

    private fun readSource(relativePath: String): String =
        resolveRepoFile("app/src/main/java/com/example/globalminusone/$relativePath").readText()

    @Test
    fun `portal overlay state supports animated dismiss and rapid reopen reversal`() {
        val portal = PanelOverlayPortalState()
        val key = Any()

        portal.upsert(key, animated = true) { }
        assertTrue(portal.contains(key))
        assertTrue(portal.entries.single().visible)

        portal.dismiss(key)
        assertTrue(portal.contains(key))
        assertFalse(portal.entries.single().visible)

        // Rapid re-open before exit animation finishes reverses cleanly without removing entry.
        portal.upsert(key, animated = true) { }
        assertTrue(portal.entries.single().visible)
        portal.removeIfHidden(key)
        assertTrue(portal.contains(key))

        // Real dismiss removes once exit animation ends.
        portal.dismiss(key)
        portal.removeIfHidden(key)
        assertFalse(portal.contains(key))
    }

    @Test
    fun `compactFit caps card property sheet height tightly without half-screen bloat`() {
        val compact = resolveInspectorMaxHeightDp(screenHeightDp = 800f, compactFit = true, fallbackMaxDp = 656f)
        val regular = resolveInspectorMaxHeightDp(screenHeightDp = 800f, compactFit = false, fallbackMaxDp = 656f)
        assertEquals(496f, compact.value, 0.1f)
        assertEquals(656f, regular.value, 0.1f)
        assertTrue(compact.value < regular.value)
    }

    @Test
    fun `card inline subview builder handles rename, copy, move, clear, and delete uniformly`() {
        val box = ComponentItem(id = "c1", type = ComponentType.CONTAINER_BOX, title = "工具")
        val pages = listOf(PageConfig(id = "p1", name = "首页", layoutType = PageLayoutType.GRID))
        val subViews = listOf("rename", "copy", "move", "clear", "delete")
        subViews.forEach { key ->
            val model = buildCardInlineSubViewModel(
                CardInlineSubViewRequest(
                    subView = key,
                    item = box,
                    pages = pages,
                    layoutLocked = false,
                    onSaveRename = {},
                    onConfirmTransfer = { _, _ -> },
                    onConfirmDelete = {},
                    onConfirmClearChildren = {},
                    onBack = {}
                )
            )
            assertNotNull("Expected inline subView for $key", model)
            assertNotNull("Inline subView $key must include back button", model!!.onBack)
            assertNotNull("Inline subView $key must render customBody", model.customBody)
        }
        assertNull(
            buildCardInlineSubViewModel(
                CardInlineSubViewRequest(
                    subView = "",
                    item = box,
                    pages = pages,
                    layoutLocked = false,
                    onSaveRename = {},
                    onConfirmTransfer = { _, _ -> },
                    onConfirmDelete = {},
                    onConfirmClearChildren = {},
                    onBack = {}
                )
            )
        )
    }

    @Test
    fun `wave1_wave2_wave3 structural contracts eliminate clutter and restore unified motion`() {
        // Wave 1: Dead code & cramped selected bars removed, unified dock selection pill active.
        val deadAnchorPath = "app/src/main/java/com/example/globalminusone/ui/panel/editor/EditToolsAnchor.kt"
        assertFalse(File(deadAnchorPath).exists())
        assertFalse(File("..", deadAnchorPath).exists())
        val gridPage = readSource("ui/panel/layout/GridLayoutPage.kt")
        assertFalse(gridPage.contains("PageGridSelectedCardBar("))
        assertFalse(gridPage.contains("GridQuickChip("))

        val linearPage = readSource("ui/panel/layout/EditableLinearPage.kt")
        assertFalse(linearPage.contains("AppContextActionSheetHost("))
        assertTrue(linearPage.contains("rememberCardSlotMotionController("))

        val gridControls = readSource("ui/panel/editor/GridDimensionControls.kt")
        assertFalse(gridControls.contains("收起快捷微调"))
        assertFalse(gridControls.contains("quickExpanded"))

        // Wave 2: Unified inline subviews, flattened container tabs, debounced text save, header-only peek.
        val panelCards = readSource("ui/panel/cards/PanelCards.kt")
        assertTrue(panelCards.contains("buildCardInlineSubViewModel("))
        assertFalse(panelCards.contains("CardDestructiveConfirmationContent("))

        val nested = readSource("ui/panel/container/NestedContainerComponents.kt")
        assertTrue(nested.contains("buildCardInlineSubViewModel("))
        assertFalse(nested.contains("CardDestructiveConfirmationContent("))

        val folderToolbar = readSource("ui/panel/container/FolderWindowToolbar.kt")
        assertTrue(folderToolbar.contains("anchorBoundsInRoot = menuAnchorBounds"))
        assertFalse(folderToolbar.contains("ContainerPopupAnimationSyncRow"))

        val propModals = readSource("ui/panel/editor/PanelPropertyModals.kt")
        assertTrue(propModals.contains("compactFit = true"))
        assertTrue(propModals.contains("delay(220L)"))
        assertFalse(propModals.contains("ContainerSubSectionTabs("))

        val editSections = readSource("ui/panel/editor/ComponentEditSections.kt")
        assertFalse(editSections.contains("切换网格布局"))
        assertTrue(editSections.contains("InspectorCompactSlider("))

        // Wave 3: Portal animated lifecycle, anchored menu bloom, directional sheets, animMs trash/dock, deduped transitions.
        val portal = readSource("ui/panel/PanelOverlayPortal.kt")
        assertTrue(portal.contains("AnimatedOverlayPresence("))
        assertTrue(portal.contains("onExitComplete = { state.removeIfHidden(layer.key) }"))

        val sheet = readSource("ui/panel/cards/AppContextActionSheet.kt")
        assertTrue(sheet.contains("portal.upsert(portalKey, animated = true)"))
        assertTrue(sheet.contains("portal.dismiss(portalKey)"))
        assertTrue(sheet.contains("overlayAnchoredMenuMotion("))
        assertTrue(sheet.contains("animateContentSize("))

        val inspector = readSource("ui/panel/shell/PanelInspectorChrome.kt")
        assertTrue(inspector.contains("portal.upsert(portalKey, animated = true)"))
        assertTrue(inspector.contains("overlaySheetMotion(fromTop = dockTop)"))
        assertTrue(inspector.contains("InspectorCompactSlider("))

        val trash = readSource("ui/panel/editor/CardDragTrashBin.kt")
        assertTrue(trash.contains("resolvedModalMenuMs()"))
        assertTrue(trash.contains("MotionTokens.overlayEnterSpring"))

        val pageTransitions = readSource("ui/panel/layout/PageTransitionAnimations.kt")
        assertTrue(pageTransitions.contains("val spec = computePageTransitionSpec("))
    }
}
