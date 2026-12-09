package com.example.globalminusone

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class V2351HotfixRegressionTest {
    private fun sourceRoot(): File = listOf(
        File("src/main/java/com/example/globalminusone"),
        File("app/src/main/java/com/example/globalminusone")
    ).first { it.isDirectory }

    private fun readSource(relativePath: String): String =
        File(sourceRoot(), relativePath).readText()

    @Test
    fun editLongPressRequiresStandardStationaryHoldWithoutImmediateHorizontalPromotion() {
        val source = readSource("ui/panel/editor/EditLongPress.kt")
        assertFalse(source.contains("allowImmediateHorizontalDrag"))
        assertFalse(source.contains("isImmediateHorizontalDragIntent"))
        assertFalse(source.contains("awaitSecondaryClickOrLongPress"))
        assertFalse(source.contains("180L"))
        assertTrue(source.contains("withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis)"))
    }

    @Test
    fun pagerRemainsScrollableInEditModeAndDropsMiddleClickPointerInput() {
        val pager = readSource("ui/panel/layout/ResidentLoopPager.kt")
        assertFalse(pager.contains("pagerMouseWheelAndMiddleClick"))

        val panel = readSource("ui/panel/MinusOnePanel.kt")
        val pagerBlock = panel.substringAfter("ResidentLoopPager(").substringBefore(") { localPageIndex")
        assertFalse(pagerBlock.contains("!isEditMode"))
        assertTrue(pagerBlock.contains("!panelGeometryExpanded"))
        assertTrue(pagerBlock.contains("!triggerZoneExpanded"))
        assertTrue(pagerBlock.contains("!cardDragTrashState.isDragging"))
        assertTrue(pagerBlock.contains("!gestureOwnership.exclusiveHorizontalActive"))
    }

    @Test
    fun editModeBarsDoNotPushTopContentInGridOrLinearPages() {
        val grid = readSource("ui/panel/layout/GridLayoutPage.kt")
        val gridContentStart = grid.substringAfter("val selectedPlacement = selectedId?.let")
            .substringBefore("val showGridGuides")
        assertFalse(gridContentStart.contains("PageGridSelectedCardBar("))
        assertFalse(gridContentStart.contains("PageGridStyleControlCard("))
        assertFalse(grid.contains("PageGridStyleControlCard("))
        assertTrue(grid.contains("PageGridSelectedCardBar("))

        val gridStyleBar = readSource("ui/panel/shell/PanelEditGridStyleBar.kt")
        assertTrue(gridStyleBar.contains("PanelEditGridStyleCard("))

        val studioDock = readSource("ui/panel/shell/PanelEditStudioDock.kt")
        assertTrue(studioDock.contains("gridBar?.invoke"))

        val linear = readSource("ui/panel/layout/EditableLinearPage.kt")
        val linearBeforeCanvas = linear.substringAfter("DisposableEffect(page.id)")
            .substringBefore("BoxWithConstraints(Modifier.fillMaxSize())")
        assertFalse(linearBeforeCanvas.contains("AppContextActionSheetHost("))
        assertFalse(linearBeforeCanvas.contains("操作 ▾"))
    }

    @Test
    fun contextActionSheetAndInspectorUseDisposableEffectInsteadOfSideEffectPortalUpsert() {
        val sheet = readSource("ui/panel/cards/AppContextActionSheet.kt")
        assertFalse(sheet.contains("SideEffect"))
        assertTrue(sheet.contains("DisposableEffect(portal, portalKey, visible)"))

        val inspector = readSource("ui/panel/shell/PanelInspectorChrome.kt")
        assertFalse(inspector.contains("SideEffect"))
        assertTrue(inspector.contains("DisposableEffect(portal, portalKey, visible)"))
    }

    @Test
    fun wave12CAndWave9ComposeAndBridgeRegressionsAreRemoved() {
        val list = readSource("ui/panel/cards/IndexedSelectionList.kt")
        assertFalse(list.contains("movableContentOf"))

        val chrome = readSource("ui/settings/MainWorkspaceChrome.kt")
        assertFalse(chrome.contains("movableContentOf"))

        val floatingWindow = readSource("ui/panel/FloatingPanelWindow.kt")
        val effectLine = floatingWindow.lineSequence().first { it.contains("LaunchedEffect(") && it.contains("screenHeightDp") }
        assertFalse(effectLine.contains("userAdjusted"))

        val panel = readSource("ui/panel/MinusOnePanel.kt")
        val closeEffect = panel.substringAfter("LaunchedEffect(!isPanelOpen)").substringBefore("fun finishEditing")
        assertFalse(closeEffect.contains("CustomCardPanelImportBridge.clear()"))
    }
}
