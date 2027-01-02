package com.example.globalminusone.ui.settings

import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.style.GmoAccentPreset
import com.example.globalminusone.ui.panel.cards.buildCardOptionsSheetModel
import com.example.globalminusone.ui.panel.editor.CardDestructiveAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceSearchAndActionSheetPolicyTest {

    @Test
    fun appearanceSearchGroupsMapToExactStudioSections() {
        assertEquals(AppearanceStudioSection.CANVAS, resolveAppearanceStudioSection("面板尺寸与位置"))
        assertEquals(AppearanceStudioSection.MOTION, resolveAppearanceStudioSection("设置页面配色"))
        assertEquals(AppearanceStudioSection.MOTION, resolveAppearanceStudioSection("动画与其它"))
        assertEquals(AppearanceStudioSection.STYLE, resolveAppearanceStudioSection("背景遮罩"))
        assertEquals(AppearanceStudioSection.STYLE, resolveAppearanceStudioSection("卡片外观与透明度 (长按单个卡片可独立微调)"))
        assertEquals(AppearanceStudioSection.STYLE, resolveAppearanceStudioSection(""))
    }

    @Test
    fun buildCardOptionsSheetModel_populatesContainerGroupsAndRoutesRealCallbacks() {
        var dismissed = 0
        var openedProps = 0
        var addedChild = 0
        var renamed = 0
        val destructiveEvents = mutableListOf<CardDestructiveAction>()
        val container = ComponentItem(
            id = "box-1",
            type = ComponentType.CONTAINER_BOX,
            title = "常用工具箱",
            containerLayout = ContainerLayoutType.GRID,
            containerColumns = 4,
            containerCompact = false
        )

        val model = buildCardOptionsSheetModel(
            item = container,
            pageIndex = 0,
            pageLayoutType = PageLayoutType.LINEAR,
            inFolderEdit = false,
            layoutLocked = false,
            layoutActions = null,
            canAddChild = true,
            canAddAbove = true,
            onDismiss = { dismissed++ },
            onAddChild = { addedChild++ },
            onAddAbove = {},
            onOpenProperties = { openedProps++ },
            onRequestDestructive = { destructiveEvents += it },
            isEditMode = false,
            onEnterEdit = {},
            onTransfer = {},
            onMoveLinearOrder = { true },
            onRename = { renamed++ },
            dismissOnInlineSubView = true
        )

        assertEquals("常用工具箱", model.title)
        assertNull(model.statusNote)
        assertEquals(listOf("编辑布局", "属性", "加子卡"), model.primaryTiles.map { it.label })
        assertEquals(1, model.segmentedGroups.size)
        val colGroup = model.segmentedGroups.single()
        assertEquals("内部列数", colGroup.title)
        assertEquals(listOf("2列", "3列", "4列", "5列", "6列"), colGroup.options.map { it.label })
        assertEquals("4列", colGroup.options.single { it.selected }.label)

        val secondaryLabels = model.secondaryActions.map { it.label }
        assertTrue(secondaryLabels.containsAll(listOf("重命名", "切换为紧凑气泡", "内部：自由布局", "上移", "下移", "复制到", "移动到", "上方添加")))

        assertEquals(listOf("清空子项", "删除卡片"), model.destructiveActions.map { it.label })
        assertTrue(model.destructiveActions.all { it.destructive && it.enabled })

        model.primaryTiles.first { it.label == "属性" }.onClick()
        model.secondaryActions.first { it.label == "重命名" }.onClick()
        model.destructiveActions.first { it.label == "删除卡片" }.onClick()
        assertEquals(1, openedProps)
        assertEquals(1, renamed)
        assertEquals(listOf(CardDestructiveAction.DELETE), destructiveEvents)
        assertEquals(3, dismissed)
        assertEquals(0, addedChild)
    }

    @Test
    fun buildCardOptionsSheetModel_respectsLayoutLockAndOmitsContainerOnlyControls() {
        val shortcut = ComponentItem(
            id = "wifi-1",
            type = ComponentType.SWITCH_WIFI,
            title = "WiFi"
        )

        val lockedModel = buildCardOptionsSheetModel(
            item = shortcut,
            pageIndex = 0,
            pageLayoutType = PageLayoutType.GRID,
            inFolderEdit = false,
            layoutLocked = true,
            layoutActions = null,
            canAddChild = false,
            canAddAbove = true,
            onDismiss = {},
            onAddChild = {},
            onAddAbove = {},
            onOpenProperties = {},
            onRequestDestructive = {},
            isEditMode = false,
            onEnterEdit = {},
            onRename = {}
        )

        assertNotNull(lockedModel.statusNote)
        assertTrue(lockedModel.segmentedGroups.isEmpty())
        assertTrue(lockedModel.primaryTiles.first { it.label == "属性" }.enabled)
        assertFalse(lockedModel.primaryTiles.first { it.label == "编辑布局" }.enabled)
        assertFalse(lockedModel.secondaryActions.first { it.label == "重命名" }.enabled)
        assertEquals(listOf("删除卡片"), lockedModel.destructiveActions.map { it.label })
        assertFalse(lockedModel.destructiveActions.single().enabled)
    }

    @Test
    fun workspaceOptionStripAndSliderStepPoliciesMatchCompactRules() {
        assertFalse(shouldUseSegmentedControlForOptionCount(0))
        assertFalse(shouldUseSegmentedControlForOptionCount(1))
        assertTrue(shouldUseSegmentedControlForOptionCount(2))
        assertTrue(shouldUseSegmentedControlForOptionCount(3))
        assertTrue(shouldUseSegmentedControlForOptionCount(4))
        assertFalse(shouldUseSegmentedControlForOptionCount(5))

        assertEquals(0.01f, resolveWorkspaceSliderStep(0.05f..1.0f), 0.0001f)
        assertEquals(0.05f, resolveWorkspaceSliderNudgeStep(0.05f..1.0f), 0.0001f)
        assertEquals(1f, resolveWorkspaceSliderStep(0f..100f), 0.0001f)
        assertEquals(1f, resolveWorkspaceSliderNudgeStep(0f..100f), 0.0001f)
        assertEquals(1f, resolveWorkspaceSliderStep(0f..800f), 0.0001f)
        assertEquals(10f, resolveWorkspaceSliderNudgeStep(0f..800f), 0.0001f)
        assertEquals(50f, resolveWorkspaceSliderStep(400f..3000f), 0.0001f)
        assertEquals(50f, resolveWorkspaceSliderNudgeStep(400f..3000f), 0.0001f)
    }

    @Test
    fun appearancePresetMatchingAndAccentPresetHintsCoverAllModes() {
        val lightPreset = APPEARANCE_PRESETS.first { !it.darkMode && it.cardAlpha == 100 }
        val matchedLight = findActiveAppearancePreset(
            ThemeConfig(
                followSystemDark = false,
                isDarkMode = false,
                cardBgAlphaPercent = 100,
                panelBgAlphaPercent = 0
            )
        )
        assertNotNull(matchedLight)
        assertEquals(lightPreset.label, matchedLight!!.label)

        // Following system disables fixed preset highlight
        assertNull(
            findActiveAppearancePreset(
                ThemeConfig(
                    followSystemDark = true,
                    isDarkMode = false,
                    cardBgAlphaPercent = 100,
                    panelBgAlphaPercent = 0
                )
            )
        )

        // Custom panel alpha does not falsely highlight a preset
        assertNull(
            findActiveAppearancePreset(
                ThemeConfig(
                    followSystemDark = false,
                    isDarkMode = true,
                    cardBgAlphaPercent = 100,
                    panelBgAlphaPercent = 45
                )
            )
        )

        GmoAccentPreset.entries.forEach { preset ->
            assertTrue(preset.displayName.isNotBlank())
            assertTrue(buildAccentPresetHint(preset).isNotBlank())
        }
    }
}
