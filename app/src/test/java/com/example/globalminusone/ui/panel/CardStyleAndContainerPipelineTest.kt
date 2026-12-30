package com.example.globalminusone.ui.panel

import androidx.compose.ui.graphics.Color
import com.example.globalminusone.core.color.wcagContrastRatio
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.QuickActionItem
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.policy.ContainerGridChildBounds
import com.example.globalminusone.data.policy.GRID_SPAN_FULL_ROW
import com.example.globalminusone.data.style.ThemeStyleResolver
import com.example.globalminusone.theme.resolveGmoColors
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.cards.getQuickActionIcon
import com.example.globalminusone.ui.panel.cards.resolveCardPalette
import com.example.globalminusone.ui.panel.cards.resolveSourcePageId
import com.example.globalminusone.ui.panel.cards.resolveTargetPageIndex
import com.example.globalminusone.ui.panel.cards.shouldDismissCardMenuOnEditModeTransition
import com.example.globalminusone.ui.panel.cards.shouldOpenCardMenuForExternalTrigger
import com.example.globalminusone.ui.panel.cards.toCardColorPalette
import com.example.globalminusone.ui.panel.container.canCommitContainerChildLayout
import com.example.globalminusone.ui.panel.container.canCommitContainerChildMutation
import com.example.globalminusone.ui.panel.container.canCommitLegacyActionMutation
import com.example.globalminusone.ui.panel.container.computeContainerGridDropCell
import com.example.globalminusone.ui.panel.container.computeLegacyActionGridDropCell
import com.example.globalminusone.ui.panel.container.resolveContainerChildrenGapDp
import com.example.globalminusone.ui.panel.container.snapContainerGridRow
import com.example.globalminusone.ui.panel.editor.resolveSafeGridColumnBounds
import com.example.globalminusone.ui.panel.layout.commitGridResizeSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardStyleAndContainerPipelineTest {

    @Test
    fun resolveCardPalette_matchesThemeStyleResolverAndHandlesCyanMaskByLuminance() {
        val brightCyanMaskTheme = ThemeConfig(
            isDarkMode = false,
            cardBackground = false,
            panelBgAlphaPercent = 0,
            maskColorHex = 0xFF00FFFFL, // luminance ~= 0.701 (light), previously misclassified by < 0x808080L
            defaultTextColorHex = 0xFF1F2329L
        )
        val transparentCard = ComponentItem(id = "c-trans", type = ComponentType.NOTE_CARD, bgAlphaPercent = 0)
        val palette = resolveCardPalette(transparentCard, brightCyanMaskTheme)
        val panelStyle = ThemeStyleResolver.resolvePanelStyle(brightCyanMaskTheme)
        val pageStyle = ThemeStyleResolver.resolvePageStyle(panelStyle, null)
        val expected = ThemeStyleResolver.resolveCardStyle(transparentCard, pageStyle).toCardColorPalette()

        assertEquals(expected, palette)
        assertFalse("Bright cyan mask must resolve light icon background", palette.iconBackground == Color.White.copy(alpha = 0.14f))
    }

    @Test
    fun getQuickActionIcon_resolvesAliasesCustomPrefixAndUnknownFallback() {
        assertEquals(Icons.Rounded.QrCodeScanner, getQuickActionIcon("QR_CODE_SCANNER"))
        assertEquals(Icons.Rounded.QrCodeScanner, getQuickActionIcon("custom:scan"))
        assertEquals(Icons.Rounded.CenterFocusStrong, getQuickActionIcon("wechat_scan"))
        assertEquals(Icons.Rounded.Explore, getQuickActionIcon("CUSTOM:COOLAPK"))
        assertEquals(Icons.Rounded.TouchApp, getQuickActionIcon("unknown_nonexistent_icon"))
        assertEquals(Icons.Rounded.TouchApp, getQuickActionIcon(""))
    }

    @Test
    fun overlayChromeTokens_maintainWcagReadabilityForBothPolarities() {
        listOf(false, true).forEach { isDark ->
            val tokens = resolveGmoColors(isDark = isDark).toPanelOverlayTokens()
            assertEquals(isDark, tokens.isDark)
            assertEquals(1f, tokens.sheetBg.alpha, 0f)
            assertEquals(1f, tokens.elevatedSurface.alpha, 0f)
            assertEquals(1f, tokens.cardBg.alpha, 0f)
            val sheetArgb = tokens.sheetBg.value.toLong() ushr 32
            val cardArgb = tokens.cardBg.value.toLong() ushr 32
            val textPrimaryArgb = tokens.textPrimary.value.toLong() ushr 32
            val textSecondaryArgb = tokens.textSecondary.value.toLong() ushr 32
            assertTrue(wcagContrastRatio(textPrimaryArgb, sheetArgb) >= 7f)
            assertTrue(wcagContrastRatio(textSecondaryArgb, cardArgb) >= 4.5f)
        }
    }

    @Test
    fun containerGridDropCellAndRowSnapping_handleValidRowsGapsAndDirtyNonFiniteInputs() {
        val itemA = ComponentItem(id = "a", type = ComponentType.APP_ICON)
        val itemB = ComponentItem(id = "b", type = ComponentType.APP_ICON)
        val bounds = mapOf(
            "a" to ContainerGridChildBounds(itemA, x = 0f, y = 0f, width = 80f, height = 74f, col = 0, row = 0, spanCols = 1, spanRows = 1),
            "b" to ContainerGridChildBounds(itemB, x = 0f, y = 240f, width = 80f, height = 74f, col = 0, row = 3, spanCols = 1, spanRows = 1)
        )
        // Gap insertion between row 0 and row 3
        val gapRow = snapContainerGridRow(yPx = 120f * 2f, gridBounds = bounds, density = 2f, rowGapPx = 16f)
        assertTrue("Expected row inside gap (1..2), got $gapRow", gapRow in 1..2)

        // Trailing beyond last row
        val trailingRow = snapContainerGridRow(yPx = 420f * 2f, gridBounds = bounds, density = 2f, rowGapPx = 16f)
        assertTrue("Expected row > 3, got $trailingRow", trailingRow > 3)

        // Normal 2D cell snap
        val cell = computeContainerGridDropCell(
            xPx = 220f,
            yPx = 0f,
            iconColumns = 4,
            spanCols = 1,
            pageWidthPx = 400f,
            gapPx = 8f,
            rowGapPx = 8f,
            density = 2f,
            gridBounds = bounds
        )
        assertEquals(2, cell.first)
        assertEquals(0, cell.second)

        // Dirty NaN / Infinity / zero density / malformed bounds must never throw
        val dirtyBounds = mapOf(
            "nan" to ContainerGridChildBounds(itemA, x = Float.NaN, y = Float.NaN, width = Float.POSITIVE_INFINITY, height = Float.NEGATIVE_INFINITY, col = 0, row = 0, spanCols = 1, spanRows = 1)
        )
        assertEquals(0, snapContainerGridRow(Float.NaN, bounds, 2f, 8f))
        assertEquals(0, snapContainerGridRow(Float.POSITIVE_INFINITY, bounds, 2f, 8f))
        assertEquals(0, snapContainerGridRow(100f, bounds, 0f, 8f))
        assertEquals(0, snapContainerGridRow(100f, dirtyBounds, 2f, Float.NaN))
        assertEquals(0 to 0, computeContainerGridDropCell(Float.NaN, 10f, 4, 1, 400f, 8f, 8f, 2f, bounds))
        assertEquals(0 to 0, computeContainerGridDropCell(10f, Float.NEGATIVE_INFINITY, 0, 99, 0f, Float.NaN, Float.NaN, -1f, dirtyBounds))
        assertEquals(0 to 0, computeLegacyActionGridDropCell(Float.NaN, 50f, 4, 60f, 60f, 8, 8, 2f))
        assertEquals(0 to 0, computeLegacyActionGridDropCell(50f, Float.POSITIVE_INFINITY, 0, -10f, Float.NaN, 8, 8, 0f))
    }

    @Test
    fun containerMutationTargetValidation_rejectsLockedMissingNonContainerAndOrphanedChildren() {
        val childCard = ComponentItem(id = "child-1", type = ComponentType.NOTE_CARD)
        val actionA = QuickActionItem(id = "act-1", title = "扫一扫", iconName = "scan", intentUri = "")
        val nestedFolder = ComponentItem(
            id = "folder-nested",
            type = ComponentType.FOLDER,
            containerComponents = listOf(childCard),
            containerActions = listOf(actionA)
        )
        val outerBox = ComponentItem(
            id = "box-outer",
            type = ComponentType.CONTAINER_BOX,
            containerComponents = listOf(nestedFolder)
        )
        val plainNote = ComponentItem(id = "plain-note", type = ComponentType.NOTE_CARD)
        val pages = listOf(PageConfig(id = "page-1", name = "主页", components = listOf(outerBox, plainNote)))

        // Valid arbitrary-depth nested container targets
        assertTrue(canCommitContainerChildMutation(pages, "page-1", "folder-nested", "child-1", layoutLocked = false))
        assertTrue(canCommitLegacyActionMutation(pages, "page-1", "folder-nested", "act-1", layoutLocked = false))

        // Locked layout rejected
        assertFalse(canCommitContainerChildMutation(pages, "page-1", "folder-nested", "child-1", layoutLocked = true))
        assertFalse(canCommitLegacyActionMutation(pages, "page-1", "folder-nested", "act-1", layoutLocked = true))

        // Missing/blank page or missing container rejected
        assertFalse(canCommitContainerChildMutation(pages, null, "folder-nested", "child-1", layoutLocked = false))
        assertFalse(canCommitContainerChildMutation(pages, "page-missing", "folder-nested", "child-1", layoutLocked = false))
        assertFalse(canCommitContainerChildMutation(pages, "page-1", "folder-missing", "child-1", layoutLocked = false))

        // Non-container target rejected
        assertFalse(canCommitContainerChildMutation(pages, "page-1", "plain-note", "child-1", layoutLocked = false))
        assertFalse(canCommitLegacyActionMutation(pages, "page-1", "plain-note", "act-1", layoutLocked = false))

        // Orphaned / wrong-parent child rejected (child-1 belongs to folder-nested, not box-outer)
        assertFalse(canCommitContainerChildMutation(pages, "page-1", "box-outer", "child-1", layoutLocked = false))
        assertFalse(canCommitContainerChildMutation(pages, "page-1", "folder-nested", "deleted-child", layoutLocked = false))
        assertFalse(canCommitLegacyActionMutation(pages, "page-1", "folder-nested", "deleted-act", layoutLocked = false))
    }

    @Test
    fun resolveContainerChildrenGapDp_clampsNegativeGridRowGapAndHonorsFreeFallback() {
        val negGrid = ComponentItem(
            id = "g-neg",
            type = ComponentType.CONTAINER_BOX,
            containerLayout = ContainerLayoutType.GRID,
            containerRowGapDp = -12
        )
        val posGrid = negGrid.copy(id = "g-pos", containerRowGapDp = 14)
        val freeBox = negGrid.copy(id = "f-box", containerLayout = ContainerLayoutType.FREE)

        assertEquals(0, resolveContainerChildrenGapDp(negGrid))
        assertEquals(14, resolveContainerChildrenGapDp(posGrid))
        assertEquals(6, resolveContainerChildrenGapDp(freeBox, fallbackFreeGapDp = 6))
    }

    @Test
    fun commitGridResizeSpan_disablesAutoHeightOnlyWhenHeightChangesFromBaseSpan() {
        val autoCard = ComponentItem(
            id = "grid-card",
            type = ComponentType.CONTAINER_BOX,
            gridSpanX = 2,
            gridSpanY = 4,
            autoHeight = true
        )
        // Height changed from baseSpanY (4 -> 6): autoHeight must be turned off!
        val heightResized = commitGridResizeSpan(autoCard, baseSpanY = 4, newSpanX = 2, newSpanY = 6, gridColumns = 4)
        assertEquals(2, heightResized.gridSpanX)
        assertEquals(6, heightResized.gridSpanY)
        assertFalse("Manual height resize must disable autoHeight", heightResized.autoHeight)

        // Width-only resize (spanY unchanged 4 == baseSpanY): autoHeight preserved!
        val widthOnlyResized = commitGridResizeSpan(autoCard, baseSpanY = 4, newSpanX = 3, newSpanY = 4, gridColumns = 4)
        assertEquals(3, widthOnlyResized.gridSpanX)
        assertEquals(4, widthOnlyResized.gridSpanY)
        assertTrue("Width-only resize must preserve autoHeight", widthOnlyResized.autoHeight)

        // Full-row span sentinel preserved when staying full width, cleared when narrowed
        val fullRowCard = autoCard.copy(gridSpanX = GRID_SPAN_FULL_ROW)
        val stayedFull = commitGridResizeSpan(fullRowCard, baseSpanY = 4, newSpanX = 4, newSpanY = 4, gridColumns = 4)
        assertEquals(GRID_SPAN_FULL_ROW, stayedFull.gridSpanX)
        val narrowed = commitGridResizeSpan(fullRowCard, baseSpanY = 4, newSpanX = 2, newSpanY = 4, gridColumns = 4)
        assertEquals(2, narrowed.gridSpanX)

        // Mutation guard: comp.gridSpanY (6) differs from rendered baseSpanY (4)
        val divergedAutoCard = autoCard.copy(gridSpanY = 6, autoHeight = true)
        val heightMatchesStoredButChangedFromBase = commitGridResizeSpan(
            divergedAutoCard,
            baseSpanY = 4,
            newSpanX = 2,
            newSpanY = 6,
            gridColumns = 4
        )
        assertEquals(6, heightMatchesStoredButChangedFromBase.gridSpanY)
        assertFalse(
            "Height changed from baseSpanY (4 -> 6) must disable autoHeight even when newSpanY == comp.gridSpanY",
            heightMatchesStoredButChangedFromBase.autoHeight
        )
        val widthOnlyWithDivergedStoredSpan = commitGridResizeSpan(
            divergedAutoCard,
            baseSpanY = 4,
            newSpanX = 3,
            newSpanY = 4,
            gridColumns = 4
        )
        assertEquals(3, widthOnlyWithDivergedStoredSpan.gridSpanX)
        assertEquals(4, widthOnlyWithDivergedStoredSpan.gridSpanY)
        assertTrue(
            "Width-only resize keeping newSpanY == baseSpanY must preserve autoHeight even when comp.gridSpanY != baseSpanY",
            widthOnlyWithDivergedStoredSpan.autoHeight
        )

        // Dirty/extreme spans clamped safely (both lower bound and upper bound > gridColumns)
        val clamped = commitGridResizeSpan(autoCard, baseSpanY = 4, newSpanX = -10, newSpanY = -5, gridColumns = 0)
        assertEquals(1, clamped.gridSpanX)
        assertEquals(1, clamped.gridSpanY)

        val upperClamped = commitGridResizeSpan(autoCard, baseSpanY = 4, newSpanX = 99, newSpanY = 4, gridColumns = 6)
        assertEquals(6, upperClamped.gridSpanX)
        assertEquals(4, upperClamped.gridSpanY)
        assertTrue(upperClamped.autoHeight)

        // When autoHeight is already false, width-only resize must keep autoHeight = false
        val fixedHeightCard = autoCard.copy(autoHeight = false)
        val fixedWidthResized = commitGridResizeSpan(fixedHeightCard, baseSpanY = 4, newSpanX = 3, newSpanY = 4, gridColumns = 4)
        assertEquals(3, fixedWidthResized.gridSpanX)
        assertFalse("Width-only resize must not re-enable autoHeight when already false", fixedWidthResized.autoHeight)
    }

    @Test
    fun cardMenuLifecycleHelpers_consumeExternalTriggerOnceAndDismissOnEditModeTransition() {
        // New external trigger opens menu only when unlocked and outside edit mode
        assertTrue(shouldOpenCardMenuForExternalTrigger(currentTrigger = 1, lastConsumedTrigger = 0, isEditMode = false, layoutLocked = false))
        // Already consumed trigger must NEVER re-open on edit/lock toggles
        assertFalse(shouldOpenCardMenuForExternalTrigger(currentTrigger = 1, lastConsumedTrigger = 1, isEditMode = false, layoutLocked = false))
        assertFalse(shouldOpenCardMenuForExternalTrigger(currentTrigger = 0, lastConsumedTrigger = 0, isEditMode = false, layoutLocked = false))
        // Edit mode or locked layout suppresses external trigger popup
        assertFalse(shouldOpenCardMenuForExternalTrigger(currentTrigger = 2, lastConsumedTrigger = 1, isEditMode = true, layoutLocked = false))
        assertFalse(shouldOpenCardMenuForExternalTrigger(currentTrigger = 2, lastConsumedTrigger = 1, isEditMode = false, layoutLocked = true))

        // Transitioning into/out of edit mode resets stale open menus without blocking menus opened while staying in edit mode
        assertTrue(shouldDismissCardMenuOnEditModeTransition(previousEditMode = false, currentEditMode = true))
        assertTrue(shouldDismissCardMenuOnEditModeTransition(previousEditMode = true, currentEditMode = false))
        assertFalse(shouldDismissCardMenuOnEditModeTransition(previousEditMode = true, currentEditMode = true))
        assertFalse(shouldDismissCardMenuOnEditModeTransition(previousEditMode = false, currentEditMode = false))
    }

    @Test
    fun canCommitContainerChildLayout_permitsFolderOrganizingDragAndResizeOutsideGlobalEditMode() {
        // Folder organizing mode (folderEditing = true, globalEditMode = false) permits dragging AND resizing non-app children
        assertTrue(
            canCommitContainerChildLayout(
                globalEditMode = false,
                folderEditing = true,
                layoutLocked = false,
                isDirectDragEligible = false,
                resizeWidth = false,
                resizeHeight = false
            )
        )
        assertTrue(
            canCommitContainerChildLayout(
                globalEditMode = false,
                folderEditing = true,
                layoutLocked = false,
                isDirectDragEligible = false,
                resizeWidth = true,
                resizeHeight = true
            )
        )
        // Locked layout always rejects even in folder organizing or global edit mode
        assertFalse(
            canCommitContainerChildLayout(
                globalEditMode = true,
                folderEditing = true,
                layoutLocked = true,
                isDirectDragEligible = true,
                resizeWidth = false,
                resizeHeight = false
            )
        )
        // Outside edit mode and outside folder organizing: only direct-drag eligible items without resize
        assertTrue(
            canCommitContainerChildLayout(
                globalEditMode = false,
                folderEditing = false,
                layoutLocked = false,
                isDirectDragEligible = true,
                resizeWidth = false,
                resizeHeight = false
            )
        )
        assertFalse(
            canCommitContainerChildLayout(
                globalEditMode = false,
                folderEditing = false,
                layoutLocked = false,
                isDirectDragEligible = true,
                resizeWidth = true,
                resizeHeight = false
            )
        )
        // Global edit mode with unlocked layout in a regular container (folderEditing = null) permits drag & resize
        assertTrue(
            canCommitContainerChildLayout(
                globalEditMode = true,
                folderEditing = null,
                layoutLocked = false,
                isDirectDragEligible = false,
                resizeWidth = true,
                resizeHeight = true
            )
        )
        // Inside a folder popup explicitly not organizing (folderEditing = false), resize is rejected even if globalEditMode = true
        assertFalse(
            canCommitContainerChildLayout(
                globalEditMode = true,
                folderEditing = false,
                layoutLocked = false,
                isDirectDragEligible = false,
                resizeWidth = true,
                resizeHeight = true
            )
        )
        // Height-only resize outside edit/folder mode must also be rejected even for direct-drag eligible items
        assertFalse(
            canCommitContainerChildLayout(
                globalEditMode = false,
                folderEditing = false,
                layoutLocked = false,
                isDirectDragEligible = true,
                resizeWidth = false,
                resizeHeight = true
            )
        )
        assertFalse(
            canCommitContainerChildLayout(
                globalEditMode = false,
                folderEditing = null,
                layoutLocked = false,
                isDirectDragEligible = false,
                resizeWidth = false,
                resizeHeight = false
            )
        )
    }

    @Test
    fun pageIdResolution_tracksReorderedAndDeletedPagesInsteadOfStaleIndex() {
        val nestedChild = ComponentItem(id = "child-note", type = ComponentType.NOTE_CARD)
        val folder = ComponentItem(id = "folder-a", type = ComponentType.FOLDER, containerComponents = listOf(nestedChild))
        val pageA = PageConfig(id = "page-a", name = "A", components = listOf(folder))
        val pageB = PageConfig(id = "page-b", name = "B", components = listOf(ComponentItem(id = "other", type = ComponentType.NOTE_CARD)))

        val initialPages = listOf(pageA, pageB)
        val capturedPageId = resolveSourcePageId(initialPages, pageIndex = 0, componentId = "child-note")
        assertEquals("page-a", capturedPageId)

        // Page inserted/reordered: stale index 0 now points to page-b, but target resolution finds page-a at index 1
        val reorderedPages = listOf(pageB, pageA)
        assertEquals(1, resolveTargetPageIndex(reorderedPages, capturedPageId))
        // Even if stale pageIndex = 0 is passed into resolveSourcePageId, tree scan locates actual owner page-a
        assertEquals("page-a", resolveSourcePageId(reorderedPages, pageIndex = 0, componentId = "child-note"))

        // Deleted page resolves to -1 instead of mutating a neighboring page
        assertEquals(-1, resolveTargetPageIndex(listOf(pageB), capturedPageId))
        assertEquals(-1, resolveTargetPageIndex(reorderedPages, null))
        assertEquals(-1, resolveTargetPageIndex(reorderedPages, ""))
    }

    @Test
    fun resolveSafeGridColumnBounds_clampsMaxColumnsToPreventCoerceInException() {
        val (minFixed, maxFixed) = resolveSafeGridColumnBounds(allowAutoColumns = false, maxColumns = 0)
        assertEquals(1, minFixed)
        assertEquals(1, maxFixed)
        assertEquals(1, 5.coerceIn(minFixed, maxFixed))

        val (minAuto, maxAuto) = resolveSafeGridColumnBounds(allowAutoColumns = true, maxColumns = -4)
        assertEquals(0, minAuto)
        assertEquals(0, maxAuto)
        assertEquals(0, 3.coerceIn(minAuto, maxAuto))

        val (minNormal, maxNormal) = resolveSafeGridColumnBounds(allowAutoColumns = false, maxColumns = 8)
        assertEquals(1, minNormal)
        assertEquals(8, maxNormal)
    }
}
