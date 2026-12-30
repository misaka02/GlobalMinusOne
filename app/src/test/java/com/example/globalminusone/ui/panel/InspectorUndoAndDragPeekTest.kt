package com.example.globalminusone.ui.panel

import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.ui.panel.editor.DEFAULT_SESSION_UNDO_LIMIT
import com.example.globalminusone.ui.panel.editor.SessionUndoStack
import com.example.globalminusone.ui.panel.shell.resolveInspectorRowPeekChromeMetrics
import com.example.globalminusone.ui.shared.GMO_DRAG_PEEK_DIM_ALPHA
import com.example.globalminusone.ui.shared.GmoDragPeekState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InspectorUndoAndDragPeekTest {

    @Test
    fun sessionUndoStack_emptyBoundariesAndLifoRestoreWithDeduplication() {
        val stack = SessionUndoStack<ThemeConfig>()
        assertEquals(DEFAULT_SESSION_UNDO_LIMIT, stack.maxSteps)
        assertFalse(stack.canUndo)
        assertEquals(0, stack.size)
        assertNull(stack.peekOrNull())
        assertNull(stack.undo())

        val t70 = ThemeConfig(panelWidthPercent = 70)
        val t80 = ThemeConfig(panelWidthPercent = 80)
        val t90 = ThemeConfig(panelWidthPercent = 90)

        assertTrue(stack.push(t70))
        assertFalse("Consecutive identical snapshot should be ignored", stack.push(t70))
        assertEquals(1, stack.size)

        assertTrue(stack.push(t80))
        assertTrue(stack.push(t90))
        assertTrue(stack.canUndo)
        assertEquals(3, stack.size)
        assertEquals(t90, stack.peekOrNull())

        assertEquals(t90, stack.undo())
        assertEquals(t80, stack.undo())
        assertEquals(t70, stack.undo())
        assertFalse(stack.canUndo)
        assertEquals(0, stack.size)
        assertNull(stack.undo())
    }

    @Test
    fun sessionUndoStack_evictsOldestSnapshotsBeyond20StepCap() {
        val stack = SessionUndoStack<Int>()
        for (step in 1..25) {
            assertTrue(stack.push(step))
        }
        assertEquals(20, stack.size)

        val popped = mutableListOf<Int>()
        while (stack.canUndo) {
            popped += stack.undo()!!
        }
        assertEquals((25 downTo 6).toList(), popped)
        assertNull(stack.undo())
    }

    @Test
    fun sessionUndoStack_coalescesContinuousSliderGestureAndDropsNoOpReturn() {
        val stack = SessionUndoStack<ThemeConfig>()
        val base = ThemeConfig(panelWidthPercent = 70)
        val mid = ThemeConfig(panelWidthPercent = 76)
        val end = ThemeConfig(panelWidthPercent = 84)

        assertFalse(stack.recordMutation(base, base))

        // Continuous slider drag from 70 -> 76 -> 84 should record a single undo step at 70.
        stack.beginGesture(base)
        assertTrue(stack.recordMutation(base, mid))
        assertFalse(stack.recordMutation(mid, end))
        stack.endGesture(end)
        assertEquals(1, stack.size)
        assertEquals(base, stack.peekOrNull())

        // Dragging away and returning to the exact starting value should not leave a no-op step.
        stack.beginGesture(end)
        assertTrue(stack.recordMutation(end, mid))
        assertFalse(stack.recordMutation(mid, end))
        stack.endGesture(end)
        assertEquals(1, stack.size)
        assertEquals(base, stack.undo())
        assertFalse(stack.canUndo)

        // Clear drops all remaining snapshots.
        stack.push(base)
        stack.push(mid)
        stack.clear()
        assertFalse(stack.canUndo)
        assertEquals(0, stack.size)
    }

    @Test
    fun dragPeekState_isolatesActiveSliderAndRestoresAllRowsOnEnd() {
        val events = mutableListOf<String?>()
        val peek = GmoDragPeekState(onActiveSliderChanged = { events += it })

        assertFalse(peek.isPeeking)
        assertNull(peek.activeSliderId)
        assertEquals(1f, peek.alphaFor("mask_alpha"), 0.0001f)
        assertEquals(1f, peek.alphaFor(null), 0.0001f)

        // Blank IDs are ignored.
        peek.beginDrag("   ")
        assertFalse(peek.isPeeking)

        // Active slider stays at 1.0f while inactive sliders and chrome fade to 6%.
        peek.beginDrag("mask_alpha")
        assertTrue(peek.isPeeking)
        assertEquals("mask_alpha", peek.activeSliderId)
        assertEquals(1f, peek.alphaFor("mask_alpha"), 0.0001f)
        assertEquals(GMO_DRAG_PEEK_DIM_ALPHA, peek.alphaFor("blur_radius"), 0.0001f)
        assertEquals(GMO_DRAG_PEEK_DIM_ALPHA, peek.alphaFor(null), 0.0001f)

        // Ending an unrelated slider ID must not disturb the active drag.
        peek.endDrag("blur_radius")
        assertTrue(peek.isPeeking)
        assertEquals("mask_alpha", peek.activeSliderId)

        // Ending the active slider restores everything to 1.0f.
        peek.endDrag("mask_alpha")
        assertFalse(peek.isPeeking)
        assertNull(peek.activeSliderId)
        assertEquals(1f, peek.alphaFor("blur_radius"), 0.0001f)
        assertEquals(1f, peek.alphaFor(null), 0.0001f)

        // Switching sliders and clearing works cleanly.
        peek.beginDrag("width")
        peek.beginDrag("height")
        assertEquals("height", peek.activeSliderId)
        assertEquals(GMO_DRAG_PEEK_DIM_ALPHA, peek.alphaFor("width"), 0.0001f)
        assertEquals(1f, peek.alphaFor("height"), 0.0001f)
        peek.clear()
        assertFalse(peek.isPeeking)
        assertEquals(listOf("mask_alpha", null, "width", "height", null), events)
    }

    @Test
    fun inspectorRowPeekChromeMetrics_keepsContainerOpaqueForActiveRowWhileDimmingChromeTo6Pct() {
        val idle = resolveInspectorRowPeekChromeMetrics(
            manualPeek = false,
            legacyAutoPeeking = false,
            rowDragPeeking = false
        )
        assertEquals(0.04f, idle.scrimAlpha, 0.001f)
        assertEquals(0.98f, idle.sheetContainerAlpha, 0.001f)
        assertEquals(1f, idle.sheetBackgroundAlpha, 0.001f)
        assertEquals(1f, idle.chromeAlpha, 0.001f)

        val rowPeek = resolveInspectorRowPeekChromeMetrics(
            manualPeek = false,
            legacyAutoPeeking = false,
            rowDragPeeking = true
        )
        assertEquals(0f, rowPeek.scrimAlpha, 0.001f)
        assertEquals(1f, rowPeek.sheetContainerAlpha, 0.001f)
        assertEquals(GMO_DRAG_PEEK_DIM_ALPHA, rowPeek.sheetBackgroundAlpha, 0.001f)
        assertEquals(GMO_DRAG_PEEK_DIM_ALPHA, rowPeek.chromeAlpha, 0.001f)

        val legacyPeek = resolveInspectorRowPeekChromeMetrics(
            manualPeek = false,
            legacyAutoPeeking = true,
            rowDragPeeking = false
        )
        assertEquals(0f, legacyPeek.scrimAlpha, 0.001f)
        assertEquals(0.20f, legacyPeek.sheetContainerAlpha, 0.001f)
        assertEquals(1f, legacyPeek.sheetBackgroundAlpha, 0.001f)

        val manual = resolveInspectorRowPeekChromeMetrics(
            manualPeek = true,
            legacyAutoPeeking = false,
            rowDragPeeking = true
        )
        assertEquals(0f, manual.scrimAlpha, 0.001f)
        assertEquals(0f, manual.sheetContainerAlpha, 0.001f)
    }
}
