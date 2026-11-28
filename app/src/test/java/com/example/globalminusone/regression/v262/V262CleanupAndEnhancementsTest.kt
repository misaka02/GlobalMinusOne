package com.example.globalminusone.regression.v262

import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.operations.RepositoryStateOperations
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.policy.AppKeyboardLauncherSpec
import com.example.globalminusone.data.policy.FloatingPodStyleSpec
import com.example.globalminusone.data.policy.KeyboardCandidateOrderMode
import com.example.globalminusone.data.policy.KeyboardCardLayout
import com.example.globalminusone.data.policy.PanelOpenPageMode
import com.example.globalminusone.data.policy.buildCandidateItemKey
import com.example.globalminusone.data.policy.parseFloatingPodStyle
import com.example.globalminusone.data.policy.resolveCandidateGridDirection
import com.example.globalminusone.data.policy.resolvePanelOpenTarget
import com.example.globalminusone.data.policy.withFloatingPodStyle
import com.example.globalminusone.ui.settings.collectBoundWidgets
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V262CleanupAndEnhancementsTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun keyboardOrderModePersistsEvenWhenLockedAndPreservesPodStyle() {
        val legacySpec = AppKeyboardLauncherSpec.fromIntentUri("gmo-kbd-v1:layout=T9&nums=1")
        assertEquals(KeyboardCandidateOrderMode.THUMB_FIRST, legacySpec.candidateOrderMode)

        val styled = withFloatingPodStyle(
            ComponentItem(
                id = "kbd_order",
                type = ComponentType.APP_KEYBOARD_LAUNCHER,
                intentUri = AppKeyboardLauncherSpec(layout = KeyboardCardLayout.QWERTY).encodeToIntentUri()
            ),
            FloatingPodStyleSpec(widthDp = 300, heightDp = 240, bgColorHex = 0x161922L, bgAlphaPercent = 92, cornerRadiusDp = 16)
        )
        val state = GlobalMinusOneState(
            advancedConfig = AdvancedConfig(layoutLocked = true),
            pages = listOf(PageConfig(id = "p0", name = "首页", components = listOf(styled)))
        )

        val updated = RepositoryStateOperations.updateKeyboardLauncherOrderModeState(
            state,
            "kbd_order",
            KeyboardCandidateOrderMode.READING_ORDER
        )
        assertNotNull(updated)
        val updatedCard = updated!!.pages[0].components.single()
        val decodedSpec = AppKeyboardLauncherSpec.fromComponent(updatedCard)
        assertEquals(KeyboardCandidateOrderMode.READING_ORDER, decodedSpec.candidateOrderMode)
        assertEquals(KeyboardCardLayout.QWERTY, decodedSpec.layout)
        val preserved = parseFloatingPodStyle(updatedCard.intentUri)
        assertEquals(300, preserved.widthDp)
        assertEquals(240, preserved.heightDp)
        assertEquals(92, preserved.bgAlphaPercent)
    }

    @Test
    fun candidateGridDirectionAdaptsAllFourCornersInThumbFirstAndFixedReadingOrder() {
        val bottomRight = resolveCandidateGridDirection(KeyboardCandidateOrderMode.THUMB_FIRST, placedAbove = true, activeSide = TriggerSide.RIGHT)
        assertTrue(bottomRight.reverseVertical)
        assertTrue(bottomRight.rtlHorizontal)
        assertTrue(bottomRight.headerOnTop)

        val bottomLeft = resolveCandidateGridDirection(KeyboardCandidateOrderMode.THUMB_FIRST, placedAbove = true, activeSide = TriggerSide.LEFT)
        assertTrue(bottomLeft.reverseVertical)
        assertFalse(bottomLeft.rtlHorizontal)
        assertTrue(bottomLeft.headerOnTop)

        val topRight = resolveCandidateGridDirection(KeyboardCandidateOrderMode.THUMB_FIRST, placedAbove = false, activeSide = TriggerSide.RIGHT)
        assertFalse(topRight.reverseVertical)
        assertTrue(topRight.rtlHorizontal)
        assertFalse(topRight.headerOnTop)

        val topLeft = resolveCandidateGridDirection(KeyboardCandidateOrderMode.THUMB_FIRST, placedAbove = false, activeSide = TriggerSide.LEFT)
        assertFalse(topLeft.reverseVertical)
        assertFalse(topLeft.rtlHorizontal)
        assertFalse(topLeft.headerOnTop)

        val reading = resolveCandidateGridDirection(KeyboardCandidateOrderMode.READING_ORDER, placedAbove = true, activeSide = TriggerSide.RIGHT)
        assertFalse(reading.reverseVertical)
        assertFalse(reading.rtlHorizontal)
        assertTrue(reading.headerOnTop)

        val thumbKey = buildCandidateItemKey("wx", KeyboardCardLayout.QWERTY, false, "com.tencent.mm", KeyboardCandidateOrderMode.THUMB_FIRST)
        val readingKey = buildCandidateItemKey("wx", KeyboardCardLayout.QWERTY, false, "com.tencent.mm", KeyboardCandidateOrderMode.READING_ORDER)
        assertFalse(thumbKey == readingKey)
    }

    @Test
    fun scenarioTargetPageOverridesOpenPolicyAndSafeModeDecodesCompatibly() {
        val legacyScenario = json.decodeFromString<ScenarioModeItem>("""{"packageName":"com.foo","appLabel":"Foo"}""")
        assertEquals("", legacyScenario.targetPageId)
        val legacyAdv = json.decodeFromString<AdvancedConfig>("{}")
        assertFalse(legacyAdv.widgetSafeMode)

        val rootEntry = ComponentItem(id = "sub_entry", type = ComponentType.SUB_PANEL_ENTRY, subPanelId = "sub_read")
        val state = GlobalMinusOneState(
            pages = listOf(
                PageConfig(id = "root_0", name = "首页", components = listOf(rootEntry)),
                PageConfig(id = "root_1", name = "工具页"),
                PageConfig(id = "sub_p1", name = "阅读页", subPanelId = "sub_read")
            ),
            subPanels = listOf(SubPanelConfig(id = "sub_read", name = "阅读舱")),
            advancedConfig = AdvancedConfig(
                panelOpenPageMode = PanelOpenPageMode.LOCKED_PAGE,
                lockedOpenPageId = "root_1",
                widgetSafeMode = true,
                scenarioModes = listOf(
                    ScenarioModeItem("com.browser", "浏览器", targetPageId = "sub_p1", enabled = true),
                    ScenarioModeItem("com.disabled", "已禁用", targetPageId = "root_0", enabled = false),
                    ScenarioModeItem("com.broken", "失效页", targetPageId = "missing_page", enabled = true)
                )
            )
        )

        val browserTarget = resolvePanelOpenTarget(state, "com.browser")
        assertNotNull(browserTarget)
        assertEquals(2, browserTarget!!.pageIndex)
        assertEquals(listOf("sub_read"), browserTarget.subPanelStack.stack)

        val disabledTarget = resolvePanelOpenTarget(state, "com.disabled")
        assertEquals(1, disabledTarget!!.pageIndex)

        val brokenTarget = resolvePanelOpenTarget(state, "com.broken")
        assertEquals(1, brokenTarget!!.pageIndex)

        val lastVisitedState = state.copy(advancedConfig = state.advancedConfig.copy(panelOpenPageMode = PanelOpenPageMode.LAST_VISITED))
        assertNull(resolvePanelOpenTarget(lastVisitedState, "com.other"))
        assertEquals(2, resolvePanelOpenTarget(lastVisitedState, "com.browser")!!.pageIndex)
    }

    @Test
    fun collectBoundWidgetsFindsRootNestedAndSubPanelWidgets() {
        val w1 = ComponentItem(id = "w1", type = ComponentType.APP_WIDGET, widgetId = 10, title = "时钟")
        val w2 = ComponentItem(id = "w2", type = ComponentType.APP_WIDGET, widgetId = 20, title = "天气")
        val folder = ComponentItem(id = "f1", type = ComponentType.FOLDER, containerComponents = listOf(w2))
        val state = GlobalMinusOneState(
            pages = listOf(
                PageConfig(id = "p0", name = "首页", components = listOf(w1)),
                PageConfig(id = "p1", name = "工具", subPanelId = "sub_1", components = listOf(folder))
            )
        )
        val collected = collectBoundWidgets(state)
        assertEquals(listOf("w1", "w2"), collected.map { it.component.id })
        assertTrue(collected[1].pageLabel.contains("子面板"))
    }
}
