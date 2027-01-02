package com.example.globalminusone.ui.panel

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import com.example.globalminusone.ui.panel.cards.ActionSheetPlacementEdge
import com.example.globalminusone.ui.panel.cards.computeActionSheetPlacement
import com.example.globalminusone.ui.panel.cards.translateAnchorToSafeArea
import org.junit.Assert.assertEquals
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
}
