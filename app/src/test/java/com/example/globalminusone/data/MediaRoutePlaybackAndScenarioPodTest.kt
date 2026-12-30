package com.example.globalminusone.data

import com.example.globalminusone.data.AdvancedConfig
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.policy.MediaOutputRoute
import com.example.globalminusone.data.policy.buildScenarioPodChoices
import com.example.globalminusone.data.policy.formatMediaPlaybackStatus
import com.example.globalminusone.data.policy.resolvePanelOpenTarget
import com.example.globalminusone.data.policy.resolvePrimaryMediaOutputRoute
import com.example.globalminusone.data.policy.resolveScenarioAutoOpenPodId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaRoutePlaybackAndScenarioPodTest {

    @Test
    fun `media output route prioritizes bluetooth over usb, wired, and speaker`() {
        assertEquals(MediaOutputRoute.SPEAKER, resolvePrimaryMediaOutputRoute(emptyList()))
        assertEquals(MediaOutputRoute.SPEAKER, resolvePrimaryMediaOutputRoute(listOf(2)))
        assertEquals(MediaOutputRoute.WIRED, resolvePrimaryMediaOutputRoute(listOf(2, 3)))
        assertEquals(MediaOutputRoute.USB, resolvePrimaryMediaOutputRoute(listOf(2, 3, 22)))
        assertEquals(MediaOutputRoute.BLUETOOTH, resolvePrimaryMediaOutputRoute(listOf(2, 3, 22, 8)))
        assertEquals(MediaOutputRoute.OTHER, resolvePrimaryMediaOutputRoute(listOf(99)))
    }

    @Test
    fun `media playback status formats active state and clamps volume`() {
        assertEquals(
            "播放中 · 蓝牙音频 · 音量 100%",
            formatMediaPlaybackStatus(true, 130, MediaOutputRoute.BLUETOOTH)
        )
        assertEquals(
            "已暂停 · 扬声器 · 音量 0%",
            formatMediaPlaybackStatus(false, -10, MediaOutputRoute.SPEAKER)
        )
    }

    @Test
    fun `scenario pod choices collect pop-out cards including nested ones and resolve auto-open pod`() {
        val nestedMedia = ComponentItem(id = "pod_media_1", type = ComponentType.MEDIA_CONTROL_CARD, title = "媒体播控")
        val box = ComponentItem(
            id = "box_1",
            type = ComponentType.CONTAINER_BOX,
            containerComponents = listOf(nestedMedia)
        )
        val appTile = ComponentItem(id = "app_1", type = ComponentType.APP_ICON, title = "微信")
        val state = GlobalMinusOneState(
            pages = listOf(
                PageConfig(id = "p0", name = "主页", components = listOf(appTile)),
                PageConfig(id = "p1", name = "工具页", components = listOf(box))
            ),
            advancedConfig = AdvancedConfig(
                scenarioModes = listOf(
                    ScenarioModeItem(
                        packageName = "com.netease.cloudmusic",
                        appLabel = "网易云音乐",
                        targetPodComponentId = "pod_media_1"
                    ),
                    ScenarioModeItem(
                        packageName = "com.disabled.app",
                        appLabel = "禁用App",
                        enabled = false,
                        targetPodComponentId = "pod_media_1"
                    ),
                    ScenarioModeItem(
                        packageName = "com.missing.pod",
                        appLabel = "已删卡片",
                        targetPodComponentId = "non_existent"
                    )
                )
            )
        )

        val choices = buildScenarioPodChoices(state)
        assertEquals(1, choices.size)
        assertEquals("pod_media_1", choices.first().componentId)
        assertTrue(choices.first().label.contains("媒体播控"))

        assertEquals("pod_media_1", resolveScenarioAutoOpenPodId(state, "com.netease.cloudmusic"))
        assertNull(resolveScenarioAutoOpenPodId(state, "com.disabled.app"))
        assertNull(resolveScenarioAutoOpenPodId(state, "com.missing.pod"))

        val openTarget = resolvePanelOpenTarget(state, "com.netease.cloudmusic")
        assertEquals(1, openTarget?.pageIndex)
    }
}
