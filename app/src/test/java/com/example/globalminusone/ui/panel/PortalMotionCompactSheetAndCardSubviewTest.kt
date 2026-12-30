package com.example.globalminusone.ui.panel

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

class PortalMotionCompactSheetAndCardSubviewTest {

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
}
