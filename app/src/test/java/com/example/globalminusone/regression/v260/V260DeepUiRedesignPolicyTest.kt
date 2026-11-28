package com.example.globalminusone.regression.v260

import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.cards.AppContextSheetAction
import com.example.globalminusone.ui.panel.cards.AppContextSheetModel
import com.example.globalminusone.ui.settings.AppearanceStudioSection
import com.example.globalminusone.ui.settings.resolveAppearanceStudioSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class V260DeepUiRedesignPolicyTest {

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
    fun contextActionSheetModelSeparatesPrimarySecondaryAndDestructiveGroups() {
        val openAction = AppContextSheetAction("打开", Icons.Rounded.OpenInNew) {}
        val renameAction = AppContextSheetAction("重命名", Icons.Rounded.EditNote) {}
        val removeAction = AppContextSheetAction("移除卡片", Icons.Rounded.DeleteOutline, destructive = true) {}
        val model = AppContextSheetModel(
            title = "示例应用",
            subtitle = "com.example.demo",
            primaryTiles = listOf(openAction),
            secondaryActions = listOf(renameAction),
            destructiveActions = listOf(removeAction)
        )
        assertEquals(1, model.primaryTiles.size)
        assertEquals(1, model.secondaryActions.size)
        assertEquals(1, model.destructiveActions.size)
        assertTrue(model.destructiveActions.first().destructive)
    }
}
