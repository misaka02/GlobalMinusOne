package com.example.globalminusone.ui.panel

import androidx.compose.ui.geometry.Rect
import com.example.globalminusone.core.ports.ActionPickerKind
import com.example.globalminusone.core.ports.ActionPickerRequest
import com.example.globalminusone.core.ports.FileAccessRequest
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.policy.WidgetBindingPolicy
import com.example.globalminusone.ui.panel.cards.CardLayoutActions
import com.example.globalminusone.ui.panel.cards.buildCardOptionsSheetModel
import com.example.globalminusone.ui.panel.cards.translateAnchorToSafeArea
import java.lang.reflect.Proxy
import com.example.globalminusone.ui.panel.editor.HeldDragIntent
import com.example.globalminusone.ui.panel.editor.parseExactInteger
import com.example.globalminusone.ui.panel.editor.resolveHoldDriftPx
import com.example.globalminusone.ui.panel.editor.sanitizeExactIntegerInput
import com.example.globalminusone.ui.panel.editor.scaleFiniteDistancePx
import com.example.globalminusone.ui.settings.sanitizeSliderValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorModalsAndPortsContractTest {

    @Test
    fun exactIntegerInputHandlesDirtyStringsOverflowAndInvertedBounds() {
        assertNull(parseExactInteger("", 0, 100))
        assertNull(parseExactInteger("   ", 0, 100))
        assertNull(parseExactInteger("-", -24, 48))
        assertNull(parseExactInteger("99999999999999999999", -100, 100))
        assertNull(parseExactInteger("12.5", 0, 100))
        assertNull(parseExactInteger("abc", 0, 100))
        assertNull(parseExactInteger("50", 100, 10)) // inverted range
        assertNull(parseExactInteger("-25", -24, 48))
        assertNull(parseExactInteger("49", -24, 48))

        assertEquals(0, parseExactInteger(" -0 ", -24, 48))
        assertEquals(-24, parseExactInteger("-24", -24, 48))
        assertEquals(48, parseExactInteger("48", -24, 48))

        assertEquals("1234", sanitizeExactIntegerInput("-12a3.4", allowNegative = false))
        assertEquals("-1234", sanitizeExactIntegerInput("--12-3a4", allowNegative = true))
        assertEquals("123456789012", sanitizeExactIntegerInput("1234567890123456", allowNegative = false))
    }

    @Test
    fun sliderSanitizerClampsNaNInfinityAndInvertedRanges() {
        assertEquals(8f, sanitizeSliderValue(Float.NaN, 8f..64f), 0f)
        assertEquals(8f, sanitizeSliderValue(Float.POSITIVE_INFINITY, 8f..64f), 0f)
        assertEquals(8f, sanitizeSliderValue(Float.NEGATIVE_INFINITY, 8f..64f), 0f)
        assertEquals(8f, sanitizeSliderValue(-10f, 8f..64f), 0f)
        assertEquals(64f, sanitizeSliderValue(200f, 8f..64f), 0f)
        assertEquals(32f, sanitizeSliderValue(32f, 64f..8f), 0f)
        assertEquals(0f, sanitizeSliderValue(Float.NaN, Float.NaN..Float.POSITIVE_INFINITY), 0f)
    }

    @Test
    fun editLongPressHoldDriftAndIntentNeverOverflowToInfinity() {
        val hugeDrift = resolveHoldDriftPx(Float.MAX_VALUE, Float.MAX_VALUE)
        assertTrue("Drift must stay finite", hugeDrift.isFinite())
        assertEquals(Float.MAX_VALUE, hugeDrift, 0f)

        assertEquals(6f, resolveHoldDriftPx(Float.NaN, Float.NEGATIVE_INFINITY), 0f)
        assertEquals(6f, resolveHoldDriftPx(-2f, -10f), 0f)

        assertEquals(Float.MAX_VALUE, scaleFiniteDistancePx(Float.MAX_VALUE, 2.5), 0f)
        assertEquals(Float.MAX_VALUE, scaleFiniteDistancePx(Float.MAX_VALUE, 2.0), 0f)
        assertEquals(0f, scaleFiniteDistancePx(Float.NaN, 2.5), 0f)
        assertEquals(0f, scaleFiniteDistancePx(-5f, 2.0), 0f)
        assertEquals(25f, scaleFiniteDistancePx(10f, 2.5), 0.001f)

        assertNull(translateAnchorToSafeArea(Rect(0f, Float.NaN, 20f, 40f), Rect(0f, 0f, 100f, 200f)))
        assertNull(translateAnchorToSafeArea(Rect(0f, 10f, 20f, Float.POSITIVE_INFINITY), Rect.Zero))
        assertEquals(Rect(0f, 40f, 20f, 60f), translateAnchorToSafeArea(Rect(0f, 40f, 20f, 60f), Rect(0f, 0f, 100f, 200f)))

        val intent = HeldDragIntent(slop = 10f)
        assertFalse(intent.move(Float.NaN, Float.POSITIVE_INFINITY))
        assertEquals(0f, intent.x, 0f)
        assertEquals(0f, intent.y, 0f)

        assertTrue(intent.move(Float.MAX_VALUE, Float.MAX_VALUE))
        assertTrue(intent.x.isFinite())
        assertTrue(intent.y.isFinite())
        assertEquals(Float.MAX_VALUE, intent.x, 0f)
        assertEquals(Float.MAX_VALUE, intent.y, 0f)

        // Second MAX_VALUE increment must remain clamped finite, not Infinity
        assertTrue(intent.move(Float.MAX_VALUE, 0f))
        assertTrue(intent.x.isFinite())
        assertEquals(Float.MAX_VALUE, intent.x, 0f)
    }

    @Test
    fun cardContextActionSheetDisablesAllMutatingActionsAndShowsNoteWhenLayoutLocked() {
        val container = ComponentItem(
            id = "box_1",
            type = ComponentType.CONTAINER_BOX,
            title = "常用容器",
            containerLayout = ContainerLayoutType.GRID,
            containerColumns = 4
        )
        val dummyLayoutActions = Proxy.newProxyInstance(
            CardLayoutActions::class.java.classLoader,
            arrayOf(CardLayoutActions::class.java)
        ) { _, method, _ ->
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                else -> null
            }
        } as CardLayoutActions

        val lockedModel = buildCardOptionsSheetModel(
            item = container,
            pageIndex = 0,
            pageLayoutType = PageLayoutType.LINEAR,
            inFolderEdit = false,
            layoutLocked = true,
            layoutActions = dummyLayoutActions,
            canAddChild = true,
            canAddAbove = true,
            onDismiss = {},
            onAddChild = {},
            onAddAbove = {},
            onOpenProperties = {},
            onRequestDestructive = {},
            isEditMode = false,
            onEnterEdit = {},
            onTransfer = {},
            onMoveLinearOrder = { true },
            onRename = {}
        )
        assertNotNull(lockedModel.statusNote)
        assertTrue(lockedModel.statusNote!!.contains("锁定"))
        assertTrue(lockedModel.primaryTiles.first { it.label == "属性" }.enabled)
        assertFalse(lockedModel.primaryTiles.first { it.label == "编辑布局" }.enabled)
        assertFalse(lockedModel.primaryTiles.first { it.label == "加子卡" }.enabled)
        assertTrue(lockedModel.segmentedGroups.isNotEmpty())
        assertTrue(lockedModel.segmentedGroups.first().options.all { !it.enabled })
        assertTrue(lockedModel.secondaryActions.all { !it.enabled })
        assertTrue(lockedModel.destructiveActions.all { !it.enabled })

        val unlockedModel = buildCardOptionsSheetModel(
            item = container,
            pageIndex = 0,
            pageLayoutType = PageLayoutType.LINEAR,
            inFolderEdit = false,
            layoutLocked = false,
            layoutActions = dummyLayoutActions,
            canAddChild = true,
            canAddAbove = true,
            onDismiss = {},
            onAddChild = {},
            onAddAbove = {},
            onOpenProperties = {},
            onRequestDestructive = {},
            isEditMode = false,
            onEnterEdit = {},
            onTransfer = {},
            onMoveLinearOrder = { true },
            onRename = {}
        )
        assertNull(unlockedModel.statusNote)
        assertTrue(unlockedModel.segmentedGroups.first().options.all { it.enabled })
        assertTrue(unlockedModel.secondaryActions.all { it.enabled })
        assertTrue(unlockedModel.destructiveActions.all { it.enabled })
    }

    @Test
    fun movedPortsContractsAndWidgetBindingPolicyPreserveBoundaries() {
        assertNull(ActionPickerRequest.fromLegacy("ACTIVITY", "", null, null))
        assertNull(ActionPickerRequest.fromLegacy("CONTACT", "   ", "c1", null))

        val req = requireNotNull(
            ActionPickerRequest.fromLegacy(
                kind = ActionPickerKind.CREATE_SHORTCUT.name,
                pageId = "page_1",
                containerId = "folder_2",
                beforeId = "card_3",
                shortcutComponent = "   ",
                targetGridCol = 2,
                targetGridRow = 4
            )
        )
        assertEquals(ActionPickerKind.CREATE_SHORTCUT, req.kind)
        assertNull(req.shortcutComponent)
        assertEquals(2 to 4, req.targetGridCell)

        val noCell = requireNotNull(ActionPickerRequest.fromLegacy("UNKNOWN", "page_1", null, null, null, -1, 3))
        assertEquals(ActionPickerKind.ACTIVITY, noCell.kind)
        assertNull(noCell.targetGridCell)

        val addDir: FileAccessRequest = FileAccessRequest.AddDirectory(returnToSettings = false)
        assertFalse((addDir as FileAccessRequest.AddDirectory).returnToSettings)
        val pickMd: FileAccessRequest = FileAccessRequest.PickNoteMarkdown("p1", "c1", pickDirectory = true)
        assertTrue((pickMd as FileAccessRequest.PickNoteMarkdown).pickDirectory)

        assertTrue(WidgetBindingPolicy.canReconfigureWidget(12, true))
        assertFalse(WidgetBindingPolicy.canReconfigureWidget(0, true))
        assertFalse(WidgetBindingPolicy.canReconfigureWidget(12, false))
        assertEquals(emptySet<Int>(), WidgetBindingPolicy.idsToReleaseOnCancel(listOf(5, 6), emptySet(), isReconfigureMode = true))
        assertEquals(setOf(6), WidgetBindingPolicy.idsToReleaseOnCancel(listOf(5, 6, -1), setOf(5), isReconfigureMode = false))
    }
}
