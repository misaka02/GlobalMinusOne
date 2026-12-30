package com.example.globalminusone.ui.panel

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntSize
import com.example.globalminusone.data.SuspensionBallConfig
import com.example.globalminusone.data.TriggerConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.core.color.wcagContrastRatio
import com.example.globalminusone.service.screenassistant.clampPositiveBitmapRect
import com.example.globalminusone.system.customcard.CustomCardImageLoader
import com.example.globalminusone.ui.panel.cards.updateComponentByPageId
import com.example.globalminusone.ui.panel.editor.TriggerZonePreviewGeometry
import com.example.globalminusone.ui.panel.editor.computeSuspensionBallPreviewPlacement
import com.example.globalminusone.ui.panel.editor.computeTriggerHandlePillOffset
import com.example.globalminusone.ui.panel.editor.computeTriggerStripPlacement
import com.example.globalminusone.ui.panel.editor.computeTriggerZonePreviewGeometry
import com.example.globalminusone.ui.panel.editor.draggedTriggerHeightPercent
import com.example.globalminusone.ui.panel.editor.draggedTriggerOffsetPercent
import com.example.globalminusone.ui.panel.editor.resolveTriggerHudWarningColor
import com.example.globalminusone.ui.panel.layout.MAX_FREE_GRID_DOT_POINTS
import com.example.globalminusone.ui.panel.layout.PageViewportStore
import com.example.globalminusone.ui.panel.layout.buildFreeGridDotPoints
import com.example.globalminusone.ui.panel.layout.resolveNextActiveInteractingIds
import com.example.globalminusone.ui.panel.layout.shouldCommitLinearRestoreRevision
import com.example.globalminusone.ui.settings.MainWorkspaceTab
import com.example.globalminusone.ui.settings.WorkspaceRouteController
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream

class Step83ImageCanvasLayoutUiHardeningTest {

    @Test
    fun customCardImageLoaderSoftTrimPreservesSingleEntryAndHandlesZeroByteShortReads() {
        // Single entry must NOT be trimmed to half (which would evict it completely).
        assertEquals(2048, CustomCardImageLoader.computeSoftTrimTargetKb(currentKb = 2048, entryCount = 1))
        assertEquals(1024, CustomCardImageLoader.computeSoftTrimTargetKb(currentKb = 2048, entryCount = 2))
        assertEquals(1, CustomCardImageLoader.computeSoftTrimTargetKb(currentKb = 1, entryCount = 2))

        // Short-read returning 0 bytes must NOT prematurely truncate the payload.
        val chunks = listOf(byteArrayOf(1, 2), ByteArray(0), ByteArray(0), byteArrayOf(3, 4, 5))
        var idx = 0
        val shortReadStream = object : InputStream() {
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (idx >= chunks.size) return -1
                val cur = chunks[idx++]
                cur.copyInto(b, off)
                return cur.size
            }
        }
        val bytes = CustomCardImageLoader.readCappedBytes(shortReadStream, maxBytes = 64)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5), bytes)

        // Infinite 0-byte reads must fail closed instead of spinning forever.
        val stuckZeroStream = object : InputStream() {
            override fun read(): Int = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int = 0
        }
        assertThrows(IllegalArgumentException::class.java) {
            CustomCardImageLoader.readCappedBytes(stuckZeroStream, maxBytes = 64)
        }
    }

    @Test
    fun clampPositiveBitmapRectRejectsCompletelyOutOfBoundsRectsWithoutEdgeArtifacts() {
        val out = IntArray(4)
        // Completely outside left, right, top, bottom -> must return false!
        assertFalse(clampPositiveBitmapRect(-50, 10, 0, 40, 100, 100, out))
        assertFalse(clampPositiveBitmapRect(100, 10, 150, 40, 100, 100, out))
        assertFalse(clampPositiveBitmapRect(10, -40, 40, 0, 100, 100, out))
        assertFalse(clampPositiveBitmapRect(10, 100, 40, 140, 100, 100, out))
        // Zero bitmap dimensions -> false
        assertFalse(clampPositiveBitmapRect(0, 0, 10, 10, 0, 100, out))
        assertFalse(clampPositiveBitmapRect(0, 0, 10, 10, 100, 0, out))

        // Partially overlapping rect clamps cleanly to valid positive interior
        assertTrue(clampPositiveBitmapRect(-10, 20, 30, 150, 100, 100, out))
        assertArrayEquals(intArrayOf(0, 20, 30, 100), out)
    }

    @Test
    fun freeLayoutGridDotsCapAndMultiCardConcurrentInteractionsWorkCleanly() {
        val capped = buildFreeGridDotPoints(gridCols = 64, maxRow = 500, stepX = 10f, stepY = 10f)
        assertTrue("Grid dots must stay bounded <= MAX_FREE_GRID_DOT_POINTS", capped.size in 1..MAX_FREE_GRID_DOT_POINTS)
        assertTrue(buildFreeGridDotPoints(gridCols = 32, maxRow = 50, stepX = Float.NaN, stepY = 10f).isEmpty())
        assertTrue(buildFreeGridDotPoints(gridCols = 32, maxRow = 50, stepX = 10f, stepY = 0f).isEmpty())

        // Concurrent multi-card interaction: finishing card A must keep scroll locked while card B is still interacting.
        var active = emptySet<String>()
        active = resolveNextActiveInteractingIds(active, "card-a", true)
        active = resolveNextActiveInteractingIds(active, "card-b", true)
        assertEquals(setOf("card-a", "card-b"), active)
        active = resolveNextActiveInteractingIds(active, "card-a", false)
        assertEquals(setOf("card-b"), active)
        assertTrue(active.isNotEmpty())
        active = resolveNextActiveInteractingIds(active, "card-b", false)
        assertTrue(active.isEmpty())
    }

    @Test
    fun pageViewportStoreRetainPreservesEditRollbackCheckpointAndLinearRestoreGuardsEmptyList() {
        val store = PageViewportStore()
        val p1 = store.page("p1")
        val p2 = store.page("p2")
        p1.recordFreeScroll(120, p1.restoreRevision)
        p2.recordFreeScroll(340, p2.restoreRevision)

        // Saving edit mode clears editingCheckpoint so deleted page p2 is not revived afterward.
        store.beginEditing()
        store.retain(setOf("p1"))
        store.finishEditing(save = true)
        assertEquals(120, store.page("p1").freeScrollPx)
        assertEquals(0, store.page("p2").freeScrollPx)

        // Linear observer must not burn restoreRevision when list is temporarily empty with a pending anchor.
        assertFalse(shouldCommitLinearRestoreRevision(componentCount = 0, hasAnchor = true))
        assertTrue(shouldCommitLinearRestoreRevision(componentCount = 0, hasAnchor = false))
        assertTrue(shouldCommitLinearRestoreRevision(componentCount = 3, hasAnchor = true))
    }

    @Test
    fun workspaceRouteControllerSaverSafelyRestoresTruncatedOrCorruptBundles() {
        val restoredEmpty = WorkspaceRouteController.Saver.restore(emptyList<Any>())
        assertNotNull(restoredEmpty)
        assertEquals(MainWorkspaceTab.OVERVIEW, restoredEmpty!!.activeTab)
        assertFalse(restoredEmpty.showAbout)
        assertEquals("", restoredEmpty.searchQuery)
        assertEquals(0L, restoredEmpty.lastNonce)

        // Corrupt/wrong types at indices 3..12 must fall back to defaults instead of throwing ClassCastException.
        val corruptList = listOf<Any>(
            "TOOLS", "BALL", "AI",
            "not-a-bool", 999, 12345, "bad", 42,
            "not-a-long", "bad", "bad", 777, "bad"
        )
        val restoredCorrupt = WorkspaceRouteController.Saver.restore(corruptList)
        assertNotNull(restoredCorrupt)
        assertEquals(MainWorkspaceTab.TOOLS, restoredCorrupt!!.activeTab)
        assertFalse(restoredCorrupt.showAbout)
        assertFalse(restoredCorrupt.searchOpen)
        assertEquals("", restoredCorrupt.searchQuery)
        assertEquals(0L, restoredCorrupt.lastNonce)
        assertEquals("", restoredCorrupt.pendingGroup)
        assertEquals(0L, restoredCorrupt.pendingJumpNonce)
    }

    @Test
    fun triggerZoneDragOverlaySanitizesNaNAndMeetsHudWarningContrast() {
        val cfg = TriggerConfig(touchOffsetPercent = 50, touchHeightPercent = 30)
        val geom = computeTriggerZonePreviewGeometry(
            position = TriggerPosition.LEFT,
            screenWidthPx = Float.NaN,
            screenHeightPx = Float.POSITIVE_INFINITY,
            density = Float.NaN,
            config = cfg
        )
        assertTrue(geom.xPx.isFinite() && geom.yPx.isFinite() && geom.widthPx.isFinite() && geom.heightPx.isFinite())
        assertEquals(50, draggedTriggerOffsetPercent(50, Float.NaN, 400f))
        assertEquals(50, draggedTriggerOffsetPercent(50, 20f, Float.NaN))
        assertEquals(30, draggedTriggerHeightPercent(30, Float.NaN, 800f))
        assertEquals(30, draggedTriggerHeightPercent(30, 20f, Float.POSITIVE_INFINITY))

        // Warning color must meet WCAG AA >= 4.5:1 on both dark (#1E222B) and light (#FFFFFF) HUDs.
        val darkWarnArgb = resolveTriggerHudWarningColor(isDark = true).toArgb().toLong() and 0xFFFFFFFFL
        val lightWarnArgb = resolveTriggerHudWarningColor(isDark = false).toArgb().toLong() and 0xFFFFFFFFL
        assertTrue(
            "Dark HUD warning contrast >= 4.5",
            wcagContrastRatio(darkWarnArgb, 0xFF1E222BL) >= 4.5f
        )
        assertTrue(
            "Light HUD warning contrast >= 4.5",
            wcagContrastRatio(lightWarnArgb, 0xFFFFFFFFL) >= 4.5f
        )

        // Edge strip, handle pill, and suspension ball must never throw on NaN/Infinity/non-positive metrics.
        val badValues = listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0f, -120f)
        val positions = listOf(TriggerPosition.LEFT, TriggerPosition.RIGHT, TriggerPosition.TOP, TriggerPosition.BOTTOM)
        for (pos in positions) {
            for (bad in badValues) {
                val g = computeTriggerZonePreviewGeometry(pos, bad, bad, bad, cfg)
                val strip = computeTriggerStripPlacement(g, bad, bad, bad)
                assertTrue("strip width finite > 0 for $pos/$bad", strip.widthPx.isFinite() && strip.widthPx > 0f)
                assertTrue("strip height finite > 0 for $pos/$bad", strip.heightPx.isFinite() && strip.heightPx > 0f)
                assertTrue("strip offset >= 0 for $pos/$bad", strip.offset.x >= 0 && strip.offset.y >= 0)

                val pillZero = computeTriggerHandlePillOffset(g, IntSize.Zero, bad, bad, bad)
                assertTrue("pill(0) offset >= 0 for $pos/$bad", pillZero.x >= 0 && pillZero.y >= 0)

                val pillSized = computeTriggerHandlePillOffset(g, IntSize(280, 96), bad, bad, bad)
                assertTrue("pill(sized) offset >= 0 for $pos/$bad", pillSized.x >= 0 && pillSized.y >= 0)

                // Even directly poisoned geometry fields must remain crash-free and bounded.
                val poisonedGeom = TriggerZonePreviewGeometry(
                    position = pos,
                    xPx = Float.NaN,
                    yPx = Float.POSITIVE_INFINITY,
                    widthPx = Float.NaN,
                    heightPx = Float.NEGATIVE_INFINITY,
                    movableSpanPx = Float.NaN,
                    isHorizontalEdge = pos == TriggerPosition.TOP || pos == TriggerPosition.BOTTOM
                )
                val poisonedStrip = computeTriggerStripPlacement(poisonedGeom, bad, bad, bad)
                val poisonedPill = computeTriggerHandlePillOffset(poisonedGeom, IntSize.Zero, bad, bad, bad)
                assertTrue(poisonedStrip.offset.x >= 0 && poisonedStrip.offset.y >= 0)
                assertTrue(poisonedPill.x >= 0 && poisonedPill.y >= 0)
            }

            // Normal screen metrics keep edge strip and handle pill within screen bounds.
            val normalGeom = computeTriggerZonePreviewGeometry(pos, 1080f, 2400f, 3f, cfg)
            val normalStrip = computeTriggerStripPlacement(normalGeom, 1080f, 2400f, 3f)
            val normalPill = computeTriggerHandlePillOffset(normalGeom, IntSize(300, 120), 1080f, 2400f, 3f)
            assertTrue("normal strip x in bounds for $pos", normalStrip.offset.x in 0..1080)
            assertTrue("normal strip y in bounds for $pos", normalStrip.offset.y in 0..2400)
            assertTrue("normal pill x in bounds for $pos", normalPill.x in 0..1080)
            assertTrue("normal pill y in bounds for $pos", normalPill.y in 0..2400)
        }

        val poisonedBall = SuspensionBallConfig(
            radiusDp = 24,
            posXPercent = Float.NaN,
            posYPercent = Float.POSITIVE_INFINITY
        )
        for (bad in badValues) {
            val ballPlacement = computeSuspensionBallPreviewPlacement(poisonedBall, bad, bad, bad)
            assertTrue(ballPlacement.offset.x >= 0 && ballPlacement.offset.y >= 0)
            assertTrue(ballPlacement.spanX.isFinite() && ballPlacement.spanX >= 1f)
            assertTrue(ballPlacement.spanY.isFinite() && ballPlacement.spanY >= 1f)
            assertTrue(ballPlacement.safePosYPercent in 0..100)
        }
    }

    @Test
    fun updateComponentByPageIdRejectsStaleFallbackIndexWhenComponentNotPresent() {
        val pageA = com.example.globalminusone.data.PageConfig(
            id = "p-a",
            name = "A",
            components = listOf(com.example.globalminusone.data.ComponentItem(id = "c-a", type = com.example.globalminusone.data.ComponentType.NOTE_CARD))
        )
        val pageB = com.example.globalminusone.data.PageConfig(
            id = "p-b",
            name = "B",
            components = listOf(com.example.globalminusone.data.ComponentItem(id = "c-b", type = com.example.globalminusone.data.ComponentType.NOTE_CARD))
        )
        var updatedIndex = -1
        val fakeActions = object : com.example.globalminusone.ui.panel.cards.CardLayoutActions {
            override val current = com.example.globalminusone.ui.panel.cards.CardLayoutSnapshot(
                pages = listOf(pageA, pageB),
                editMode = true,
                layoutLocked = false,
                selectedComponentId = null,
                gridColumns = 32,
                heightUnitDp = 0,
                animationDurationMs = 0
            )
            override val imageAccessRevisions: Map<String, Long> = emptyMap()
            @androidx.compose.runtime.Composable override fun observe() = current
            override fun setEditMode(enabled: Boolean) = true
            override fun selectComponent(componentId: String?) = Unit
            override fun updateComponent(
                pageIndex: Int,
                componentId: String,
                transform: (com.example.globalminusone.data.ComponentItem) -> com.example.globalminusone.data.ComponentItem
            ): Boolean {
                updatedIndex = pageIndex
                return true
            }
            override fun removeComponent(pageIndex: Int, componentId: String) = false
            override fun clearContainerActions(pageIndex: Int, containerId: String) = false
            override fun transferComponent(sourcePageId: String, componentId: String, targetPageId: String, targetContainerId: String?, copy: Boolean) = false
            override fun placeChildInContainerGrid(pageIndex: Int, containerId: String, movedId: String, targetCol: Int, targetRow: Int, widthDp: Float, stepYDp: Float, iconColumns: Int, fontScale: Float) = false
            override fun placeActionInContainerGrid(pageIndex: Int, containerId: String, movedId: String, targetCol: Int, targetRow: Int, iconColumns: Int) = false
            override fun compactContainerGridPlacements(pageIndex: Int, containerId: String, widthDp: Float, stepYDp: Float, iconColumns: Int) = false
        }

        // When sourcePageId is null and component "c-b" moved from stale fallbackPageIndex 0 to page 1,
        // updateComponentByPageId locates page 1 instead of blindly writing to stale index 0.
        assertTrue(fakeActions.updateComponentByPageId(sourcePageId = null, fallbackPageIndex = 0, componentId = "c-b") { it })
        assertEquals(1, updatedIndex)

        // When component does not exist on any page, returns false instead of calling updateComponent on stale index 0.
        updatedIndex = -1
        assertFalse(fakeActions.updateComponentByPageId(sourcePageId = null, fallbackPageIndex = 0, componentId = "missing") { it })
        assertEquals(-1, updatedIndex)
    }
}
