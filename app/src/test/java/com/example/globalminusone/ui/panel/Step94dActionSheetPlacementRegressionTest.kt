package com.example.globalminusone.ui.panel

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.IntSize
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.ui.panel.cards.ActionSheetAnchorTracker
import com.example.globalminusone.ui.panel.cards.ActionSheetPlacementEdge
import com.example.globalminusone.ui.panel.cards.computeActionSheetPlacement
import com.example.globalminusone.ui.panel.cards.translateAnchorToSafeArea
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Real phone pixel-scale regression tests for `Step 9.4d` context menu placement:
 * verifies realistic portrait sizes (e.g. 1080x2400 @ 3x / 1264x2780 @ 3.5x with real 360-450dp
 * context sheets) never fling mid-screen, lower-screen, tall-card, bottom-panel, or container-child
 * menus to the top edge (`minY`) or bottom-left corner.
 */
class Step94dActionSheetPlacementRegressionTest {

    @Test
    fun portraitPhone_realisticTallMenu_neverSlamsMidOrLowerCardsToTopEdge() {
        // 1080x2400 @ 3x density minus status/nav insets -> 1080x2160 safe viewport;
        // real card context menu: 288dp x 384dp = 864x1152 px, margin=30px, gap=24px.
        val viewport = IntSize(1080, 2160)
        val sheet = IntSize(864, 1152)
        val margin = 30
        val gap = 24
        val minY = margin
        val maxY = viewport.height - sheet.height - margin

        // 1. Upper-screen card opens cleanly BELOW anchor.
        val topCard = computeActionSheetPlacement(Rect(48f, 90f, 340f, 270f), sheet, viewport, margin, gap)
        assertEquals(ActionSheetPlacementEdge.BELOW, topCard.edge)
        assertEquals(270 + gap, topCard.offset.y)

        // 2. Center card (just below midpoint where old code slammed minY=30!):
        //    must stay centered near anchor, never slammed to minY.
        val midCard = computeActionSheetPlacement(Rect(580f, 1050f, 1020f, 1230f), sheet, viewport, margin, gap)
        assertEquals(ActionSheetPlacementEdge.NEAR_ANCHOR, midCard.edge)
        assertTrue("midCard y=${midCard.offset.y} must not be slammed to top edge", midCard.offset.y >= 400)
        assertTrue("midCard x=${midCard.offset.x} must stay near right anchor", midCard.offset.x >= viewport.width - sheet.width - margin - 40)

        // 3. Lower-middle card (primary thumb zone where old ABOVE shoved top to y=74px!):
        //    must remain near the card in the lower/middle viewport.
        val lowerMidCard = computeActionSheetPlacement(Rect(580f, 1300f, 1020f, 1480f), sheet, viewport, margin, gap)
        assertEquals(ActionSheetPlacementEdge.NEAR_ANCHOR, lowerMidCard.edge)
        assertTrue("lowerMidCard y=${lowerMidCard.offset.y} must stay in lower/mid zone", lowerMidCard.offset.y >= 700)
        assertTrue("lowerMidCard must stay inside safe bottom", lowerMidCard.offset.y <= maxY)

        // 4. Bottom-row card: bottom edge sits cleanly above card and top stays well below top quarter.
        val bottomCard = computeActionSheetPlacement(Rect(580f, 1860f, 1020f, 2040f), sheet, viewport, margin, gap)
        assertTrue(
            "bottomCard y=${bottomCard.offset.y} must never jump to top quarter",
            bottomCard.offset.y >= 600 && bottomCard.offset.y <= maxY
        )
        assertTrue("bottomCard must not pin to left edge for right card", bottomCard.offset.x == viewport.width - sheet.width - margin)

        // Sweep every 100px vertical band from middle to bottom: no card in y >= 1000 may ever be
        // shoved into the top quarter of the viewport (< 400px).
        for (cardTop in 1000..1900 step 100) {
            val anchor = Rect(420f, cardTop.toFloat(), 660f, (cardTop + 180).toFloat())
            val placed = computeActionSheetPlacement(anchor, sheet, viewport, margin, gap)
            assertTrue(
                "cardTop=$cardTop placed at y=${placed.offset.y} (${placed.edge}) should never be flung near top edge ($minY)",
                placed.offset.y >= 400
            )
            assertTrue(placed.offset.y in minY..maxY)
        }
    }

    @Test
    fun bottomPanelAndExtraTallCard_keepMenuReachableNearAnchor() {
        // ColorOS 1.5K screen (1264x2780 @ 3.5x) minus insets -> 1264x2500 safe viewport.
        // Extra-tall app/container menu: 1008x1500 px.
        val viewport = IntSize(1264, 2500)
        val extraTallSheet = IntSize(1008, 1500)
        val margin = 35
        val gap = 28
        val maxY = viewport.height - extraTallSheet.height - margin

        // Bottom-anchored half-screen panel (y=1300..2460): top row of bottom panel must stay near panel.
        val bottomPanelTopRow = computeActionSheetPlacement(
            Rect(80f, 1360f, 360f, 1560f),
            extraTallSheet,
            viewport,
            margin,
            gap
        )
        assertEquals(ActionSheetPlacementEdge.NEAR_ANCHOR, bottomPanelTopRow.edge)
        assertTrue("bottom panel card y=${bottomPanelTopRow.offset.y} must stay near bottom half", bottomPanelTopRow.offset.y >= 650)
        assertEquals(margin, bottomPanelTopRow.offset.x)

        // Tall widget/note card spanning middle-to-lower screen (y=960..1760).
        val tallCard = computeActionSheetPlacement(
            Rect(700f, 960f, 1200f, 1760f),
            extraTallSheet,
            viewport,
            margin,
            gap
        )
        assertEquals(ActionSheetPlacementEdge.NEAR_ANCHOR, tallCard.edge)
        assertTrue("tall card y=${tallCard.offset.y} must be centered near card", tallCard.offset.y >= 550)
        assertTrue(tallCard.offset.y <= maxY)
    }

    @Test
    fun compactMenuInsideFolderOrContainer_stillPlacesCleanlyAboveBottomChildAndCentersNullFallback() {
        // Compact menu (e.g. PhotoCubeCard / FolderToolbar): 864x520 px on 1080x2160 viewport.
        val viewport = IntSize(1080, 2160)
        val compactSheet = IntSize(864, 520)
        val margin = 30
        val gap = 24

        // Container child near bottom -> opens cleanly directly ABOVE the child without overlapping.
        val host = Rect(0f, 108f, 1080f, 2268f)
        val childInRoot = Rect(640f, 1960f, 920f, 2140f)
        val safeAnchor = translateAnchorToSafeArea(childInRoot, host)!!
        val placed = computeActionSheetPlacement(safeAnchor, compactSheet, viewport, margin, gap)
        assertEquals(ActionSheetPlacementEdge.ABOVE, placed.edge)
        assertEquals(safeAnchor.top.toInt() - gap - compactSheet.height, placed.offset.y)
        assertTrue("compact menu above bottom child must stay in lower half", placed.offset.y >= 1200)

        // No anchor / offscreen anchor still centers cleanly (never pinned to top or corner).
        val fallback = computeActionSheetPlacement(null, compactSheet, viewport, margin, gap)
        assertEquals(ActionSheetPlacementEdge.CENTER_FALLBACK, fallback.edge)
        assertEquals((viewport.width - compactSheet.width) / 2, fallback.offset.x)
        assertEquals((viewport.height - compactSheet.height) / 2, fallback.offset.y)
    }

    @Test
    fun halfScreenRightAndLeftBottomPanels_topRowIconStaysInsidePanelSideAndLowerZone() {
        // Reproduces v3.0.3 real-device bug: right-side half-screen bottom panel (y ≈ 61%–96%,
        // x ≈ 48%–100%) on a 1264x2500 (3.0x-3.5x) portrait screen; long-pressing the top-row
        // leftmost icon (Alipay, y ≈ 61%–66%, x ≈ 50%–63%) with a sheet taller than spaceBelow
        // previously tripped ABOVE to y ≈ 26%–28% and centered horizontally out to x ≈ 23%–84%.
        val viewport = IntSize(1264, 2500)
        val margin = 35
        val gap = 28
        val sheet = IntSize(780, 860) // ~260dp x 287dp realistic app icon context menu (> spaceBelow=777)
        val rightHalfPanel = Rect(600f, 1525f, 1264f, 2400f) // x=47.5%..100%, y=61%..96%
        val alipayTopLeftInRightPanel = Rect(632f, 1530f, 796f, 1660f) // y=61.2%..66.4%
        val expectedRightEdgeX = viewport.width - sheet.width - margin

        val placedRight = computeActionSheetPlacement(
            anchorInSafeArea = alipayTopLeftInRightPanel,
            sheetSize = sheet,
            viewportSize = viewport,
            marginPx = margin,
            gapPx = gap,
            panelBoundsInSafeArea = rightHalfPanel,
            activeSide = TriggerSide.RIGHT
        )
        assertEquals(ActionSheetPlacementEdge.NEAR_ANCHOR, placedRight.edge)
        assertEquals("Right half-screen panel menu must hug right edge, never drift left", expectedRightEdgeX, placedRight.offset.x)
        assertTrue(
            "Top-row icon in bottom half-panel must never jump to upper screen (got y=${placedRight.offset.y})",
            placedRight.offset.y >= 1500
        )
        assertTrue(placedRight.offset.y + sheet.height <= viewport.height - margin)

        // Smaller menu that DOES fit below the top-row icon opens cleanly BELOW while still hugging right panel edge.
        val fitsBelowSheet = IntSize(780, 740)
        val placedBelow = computeActionSheetPlacement(
            anchorInSafeArea = alipayTopLeftInRightPanel,
            sheetSize = fitsBelowSheet,
            viewportSize = viewport,
            marginPx = margin,
            gapPx = gap,
            panelBoundsInSafeArea = rightHalfPanel,
            activeSide = TriggerSide.RIGHT
        )
        assertEquals(ActionSheetPlacementEdge.BELOW, placedBelow.edge)
        assertEquals(viewport.width - fitsBelowSheet.width - margin, placedBelow.offset.x)
        assertEquals(1660 + gap, placedBelow.offset.y)

        // Even without panelBounds (standalone call), a 61%-height icon must not jump into y ≈ 28%.
        val placedWithoutPanel = computeActionSheetPlacement(
            anchorInSafeArea = alipayTopLeftInRightPanel,
            sheetSize = sheet,
            viewportSize = viewport,
            marginPx = margin,
            gapPx = gap
        )
        assertEquals(ActionSheetPlacementEdge.NEAR_ANCHOR, placedWithoutPanel.edge)
        assertTrue("y=${placedWithoutPanel.offset.y} must stay near anchor", placedWithoutPanel.offset.y >= 1500)

        // Symmetric left-side half-screen bottom panel (x=0%..52.5%, y=61%..96%), top-row rightmost icon.
        val leftHalfPanel = Rect(0f, 1525f, 664f, 2400f)
        val topRightInLeftPanel = Rect(468f, 1530f, 632f, 1660f)
        val placedLeft = computeActionSheetPlacement(
            anchorInSafeArea = topRightInLeftPanel,
            sheetSize = sheet,
            viewportSize = viewport,
            marginPx = margin,
            gapPx = gap,
            panelBoundsInSafeArea = leftHalfPanel,
            activeSide = TriggerSide.LEFT
        )
        assertEquals(ActionSheetPlacementEdge.NEAR_ANCHOR, placedLeft.edge)
        assertEquals("Left half-screen panel menu must hug left edge", margin, placedLeft.offset.x)
        assertTrue("Left bottom panel menu y=${placedLeft.offset.y} must stay inside lower panel", placedLeft.offset.y >= 1500)

        // Compact menu on bottom row inside the same right half-panel can still open cleanly ABOVE
        // because it remains strictly inside panelBounds.top.
        val compactSheet = IntSize(760, 520)
        val bottomRowIcon = Rect(640f, 2180f, 800f, 2320f)
        val placedCompact = computeActionSheetPlacement(
            anchorInSafeArea = bottomRowIcon,
            sheetSize = compactSheet,
            viewportSize = viewport,
            marginPx = margin,
            gapPx = gap,
            panelBoundsInSafeArea = rightHalfPanel,
            activeSide = TriggerSide.RIGHT
        )
        assertEquals(ActionSheetPlacementEdge.ABOVE, placedCompact.edge)
        assertEquals(viewport.width - compactSheet.width - margin, placedCompact.offset.x)
        assertTrue("Compact ABOVE must stay inside panel top", placedCompact.offset.y >= rightHalfPanel.top.toInt() - margin)

        // Detached floating folder dragged to the left side while main panel is on the right
        // anchors to the detached folder instead of pulling back to the right panel.
        val detachedFolderChild = Rect(80f, 420f, 240f, 540f)
        val placedDetached = computeActionSheetPlacement(
            anchorInSafeArea = detachedFolderChild,
            sheetSize = compactSheet,
            viewportSize = viewport,
            marginPx = margin,
            gapPx = gap,
            panelBoundsInSafeArea = rightHalfPanel,
            activeSide = TriggerSide.RIGHT
        )
        assertEquals(ActionSheetPlacementEdge.BELOW, placedDetached.edge)
        assertEquals(margin, placedDetached.offset.x)
    }

    @Test
    fun anchorTracker_clearsStaleBoundsWhenDetachedOrEmpty() {
        val tracker = ActionSheetAnchorTracker()
        val coords = FakeLayoutCoordinates(
            attached = true,
            rootTopLeft = Offset(620f, 1520f),
            boxSize = IntSize(160, 140)
        )
        tracker.onPositioned(coords)
        assertEquals(Rect(620f, 1520f, 780f, 1660f), tracker.snapshotBoundsInRoot())

        // Live translation updates bounds immediately without re-calling onPositioned.
        coords.rootTopLeft = Offset(640f, 1540f)
        assertEquals(Rect(640f, 1540f, 800f, 1680f), tracker.snapshotBoundsInRoot())

        // Empty bounds must yield null (never fall back to previous non-empty bounds).
        coords.boxSize = IntSize(0, 0)
        assertNull(tracker.snapshotBoundsInRoot())

        // Detached coordinates clear internal reference and return null.
        coords.boxSize = IntSize(160, 140)
        coords.attached = false
        assertNull(tracker.snapshotBoundsInRoot())

        // Re-positioning with attached coords works, then onPositioned(detached) clears it.
        coords.attached = true
        tracker.onPositioned(coords)
        assertEquals(Rect(640f, 1540f, 800f, 1680f), tracker.snapshotBoundsInRoot())
        coords.attached = false
        tracker.onPositioned(coords)
        coords.attached = true
        assertNull("Detached onPositioned must clear cached coordinates reference", tracker.snapshotBoundsInRoot())
    }

    private class FakeLayoutCoordinates(
        var attached: Boolean,
        var rootTopLeft: Offset,
        var boxSize: IntSize
    ) : LayoutCoordinates {
        override val size: IntSize get() = boxSize
        override val providedAlignmentLines: Set<AlignmentLine> get() = emptySet()
        override val parentLayoutCoordinates: LayoutCoordinates? get() = null
        override val parentCoordinates: LayoutCoordinates? get() = null
        override val isAttached: Boolean get() = attached
        override fun windowToLocal(relativeToWindow: Offset): Offset = relativeToWindow - rootTopLeft
        override fun localToWindow(relativeToLocal: Offset): Offset = relativeToLocal + rootTopLeft
        override fun localToRoot(relativeToLocal: Offset): Offset = relativeToLocal + rootTopLeft
        override fun localPositionOf(sourceCoordinates: LayoutCoordinates, relativeToSource: Offset): Offset = relativeToSource
        override fun localBoundingBoxOf(sourceCoordinates: LayoutCoordinates, clipBounds: Boolean): Rect =
            Rect(rootTopLeft, androidx.compose.ui.geometry.Size(boxSize.width.toFloat(), boxSize.height.toFloat()))
        override fun get(alignmentLine: AlignmentLine): Int = AlignmentLine.Unspecified
    }
}
