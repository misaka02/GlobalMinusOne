package com.example.globalminusone.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.MAX_CARD_SPACING_DP
import com.example.globalminusone.data.MIN_CARD_SPACING_DP
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.policy.resolvePreviewPanelOnRight
import com.example.globalminusone.data.state.SettingsThemeSlice
import com.example.globalminusone.ui.collectStateSlice

private data class AppearanceTabSlice(
    val themeConfig: ThemeConfig,
    val triggerPosition: TriggerPosition,
    val defaultShowSide: ShowSideMode,
    val settingsTheme: SettingsThemeSlice
)

internal fun resolveAppearanceStudioSection(group: String): AppearanceStudioSection = when (group) {
    "面板尺寸与位置" -> AppearanceStudioSection.CANVAS
    "设置页面配色", "动画与其它" -> AppearanceStudioSection.MOTION
    else -> AppearanceStudioSection.STYLE
}

@Composable
internal fun WorkspaceAppearanceTab(
    repository: MinusOneRepository,
    initialGroup: String = "",
    jumpNonce: Long = 0L
) {
    val slice by repository.collectStateSlice {
        AppearanceTabSlice(
            themeConfig = it.themeConfig,
            triggerPosition = it.triggerConfig.triggerPosition,
            defaultShowSide = it.triggerConfig.defaultShowSide,
            settingsTheme = SettingsThemeSlice(
                followSystemTheme = it.advancedConfig.settingsFollowSystemTheme,
                darkMode = it.advancedConfig.settingsDarkMode,
                useDynamicColor = it.appearanceConfig.useDynamicColor
            )
        )
    }
    val theme = slice.themeConfig
    val panelOnRight = resolvePreviewPanelOnRight(slice.triggerPosition, slice.defaultShowSide)
    var section by remember { mutableStateOf(resolveAppearanceStudioSection(initialGroup)) }
    LaunchedEffect(initialGroup, jumpNonce) {
        if (initialGroup.isNotBlank()) section = resolveAppearanceStudioSection(initialGroup)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { AppearanceLivePreviewCard(themeConfig = theme, panelOnRight = panelOnRight) }
        item {
            WorkspaceOptionStrip(
                title = "",
                options = AppearanceStudioSection.entries.map { it.label },
                selectedIndex = AppearanceStudioSection.entries.indexOf(section),
                onSelect = { idx -> section = AppearanceStudioSection.entries[idx] }
            )
        }
        when (section) {
            AppearanceStudioSection.STYLE -> {
                item { AppearanceThemePresetSection(theme, repository) }
                item { AppearanceBackdropSection(theme, repository) }
                item { AppearanceDockSection(theme, repository) }
                item { AppearanceCardTypographySection(theme, repository) }
            }
            AppearanceStudioSection.CANVAS -> item { AppearanceCanvasSection(theme, repository) }
            AppearanceStudioSection.MOTION -> {
                item {
                    AppearanceAppThemeSection(
                        followSystem = slice.settingsTheme.followSystemTheme,
                        darkMode = slice.settingsTheme.darkMode,
                        dynamicColor = slice.settingsTheme.useDynamicColor,
                        repository = repository
                    )
                }
                item {
                    WorkspaceSectionCard(title = "页面与弹窗动效") {
                        AnimationSettingsSection(themeConfig = theme, repository = repository)
                    }
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun AppearanceThemePresetSection(theme: ThemeConfig, repository: MinusOneRepository) {
    val themeIdx = when {
        theme.followSystemDark -> 0
        theme.isDarkMode -> 2
        else -> 1
    }
    WorkspaceSectionCard(title = "面板配色") {
        WorkspaceOptionStrip(
            title = "主题模式",
            options = listOf("跟随系统", "亮色卡片", "暗色卡片"),
            selectedIndex = themeIdx,
            onSelect = { idx ->
                when (idx) {
                    0 -> repository.updateThemeConfig { it.copy(followSystemDark = true) }
                    1 -> {
                        repository.updateThemeConfig { it.copy(followSystemDark = false) }
                        repository.applyLightDarkPreset(false, theme.cardBgAlphaPercent, theme.panelBgAlphaPercent)
                    }
                    else -> {
                        repository.updateThemeConfig { it.copy(followSystemDark = false) }
                        repository.applyLightDarkPreset(true, theme.cardBgAlphaPercent, theme.panelBgAlphaPercent)
                    }
                }
            }
        )
        AppearancePresetStrip(themeConfig = theme, repository = repository)
    }
}

@NonRestartableComposable
@Composable
private fun AppearanceBackdropSection(theme: ThemeConfig, repository: MinusOneRepository) {
    val isDarkMask = (theme.maskColorHex and 0x00FFFFFFL) < 0x808080L
    WorkspaceSectionCard(title = "底框与遮罩") {
        AppearanceDrawerBgControls(theme, repository)
        WorkspaceOptionStrip("遮罩风格", listOf("暗色遮罩", "亮色雾化"), if (isDarkMask) 0 else 1, { idx ->
            repository.updateThemeConfig { it.copy(maskColorHex = if (idx == 0) 0xFF000000L else 0xFFF2F4F8L) }
        })
        WorkspaceSliderRow("遮罩不透明度", theme.maskAlphaPercent.toFloat(), 0f..95f, "${theme.maskAlphaPercent}%", { a ->
            repository.updateThemeConfig { it.copy(maskAlphaPercent = a.toInt()) }
        })
        WorkspaceSliderRow("背景模糊 (Android 12+)", theme.backgroundBlurRadius.toFloat(), 0f..80f, "${theme.backgroundBlurRadius}px", { b ->
            repository.updateThemeConfig { it.copy(backgroundBlurRadius = b.toInt()) }
        })
    }
}

@NonRestartableComposable
@Composable
private fun AppearanceDrawerBgControls(theme: ThemeConfig, repository: MinusOneRepository) {
    val drawerIdx = when {
        theme.panelBgAlphaPercent == 0 -> 0
        (theme.panelBgColorHex and 0x00FFFFFFL) >= 0x808080L -> 1
        else -> 2
    }
    WorkspaceOptionStrip("面板底框", listOf("透明无底框", "亮色底框", "暗色底框"), drawerIdx, { idx ->
        applyDrawerPreset(repository, idx)
    })
    WorkspaceSliderRow("底框不透明度", theme.panelBgAlphaPercent.toFloat(), 0f..100f, "${theme.panelBgAlphaPercent}%", { alpha ->
        repository.updateThemeConfig {
            val defaultHex = if (it.isDarkMode) 0xFF14171DL else 0xFFF2F3F5L
            val hex = if ((it.panelBgColorHex and 0x00FFFFFFL) == 0L) defaultHex else it.panelBgColorHex
            it.copy(panelBgColorHex = hex, panelBgAlphaPercent = alpha.toInt())
        }
    })
}

private fun applyDrawerPreset(repository: MinusOneRepository, idx: Int) {
    when (idx) {
        0 -> repository.updateThemeConfig { it.copy(panelBgAlphaPercent = 0) }
        1 -> repository.updateThemeConfig {
            val a = if (it.panelBgAlphaPercent == 0) 85 else it.panelBgAlphaPercent
            it.copy(panelBgColorHex = 0xFFF2F3F5L, panelBgAlphaPercent = a)
        }
        else -> repository.updateThemeConfig {
            val a = if (it.panelBgAlphaPercent == 0) 85 else it.panelBgAlphaPercent
            it.copy(panelBgColorHex = 0xFF14171DL, panelBgAlphaPercent = a)
        }
    }
}

@NonRestartableComposable
@Composable
private fun AppearanceDockSection(theme: ThemeConfig, repository: MinusOneRepository) {
    val dockColors = listOf(
        "跟随" to -1L,
        "纯白" to 0xFFFFFFFFL,
        "浅灰" to 0xFFF2F4F7L,
        "石墨暗" to 0xFF181E27L,
        "纯黑" to 0xFF000000L
    )
    val dockModeIdx = when {
        theme.dockBgAlphaPercent == 0 -> 1
        theme.dockBgColorHex == null -> 0
        (theme.dockBgColorHex and 0x00FFFFFFL) >= 0x808080L -> 2
        else -> 3
    }
    WorkspaceSectionCard(title = "底部工具栏底框") {
        WorkspaceOptionStrip("底框模式", listOf("跟随主题", "透明无底", "亮色底框", "暗色底框"), dockModeIdx, { idx ->
            applyDockPreset(repository, idx)
        })
        WorkspaceColorSwatchStrip("底框底色", dockColors, theme.dockBgColorHex ?: -1L) { hex ->
            repository.updateThemeConfig {
                val chosen = if (hex < 0L) null else hex
                val nextAlpha = if (it.dockBgAlphaPercent == 0 && chosen != null) 94 else it.dockBgAlphaPercent
                it.copy(dockBgColorHex = chosen, dockBgAlphaPercent = nextAlpha)
            }
        }
        WorkspaceSliderRow("工具栏不透明度", theme.dockBgAlphaPercent.toFloat(), 0f..100f, "${theme.dockBgAlphaPercent}%", { a ->
            repository.updateThemeConfig { it.copy(dockBgAlphaPercent = a.toInt()) }
        })
        WorkspaceSliderRow("工具栏圆角", theme.dockCornerRadiusDp.toFloat(), 0f..28f, "${theme.dockCornerRadiusDp}dp", { r ->
            repository.updateThemeConfig { it.copy(dockCornerRadiusDp = r.toInt()) }
        })
    }
}

private fun applyDockPreset(repository: MinusOneRepository, idx: Int) {
    repository.updateThemeConfig { cur ->
        val restoreAlpha = if (cur.dockBgAlphaPercent == 0) 94 else cur.dockBgAlphaPercent
        when (idx) {
            0 -> cur.copy(dockBgColorHex = null, dockBgAlphaPercent = restoreAlpha)
            1 -> cur.copy(dockBgAlphaPercent = 0)
            2 -> cur.copy(dockBgColorHex = 0xFFF6F7F5L, dockBgAlphaPercent = restoreAlpha)
            else -> cur.copy(dockBgColorHex = 0xFF181E27L, dockBgAlphaPercent = restoreAlpha)
        }
    }
}

@NonRestartableComposable
@Composable
private fun AppearanceCardTypographySection(theme: ThemeConfig, repository: MinusOneRepository) {
    val textColors = listOf("深炭黑" to 0xFF1F2329L, "纯白" to 0xFFFFFFFFL, "柔灰白" to 0xFFD0D5DDL, "科技蓝" to 0xFF2196F3L)
    val effectiveCardAlpha = if (theme.cardBackground) theme.cardBgAlphaPercent else 0
    WorkspaceSectionCard(title = "卡片与文字", badge = "长按卡片可单独改") {
        com.example.globalminusone.ui.CardBgColorPicker(
            title = "卡片底色",
            selectedHex = theme.defaultCardBgColorHex,
            accent = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceContainer,
            textPrimary = MaterialTheme.colorScheme.onSurface,
            textSecondary = MaterialTheme.colorScheme.onSurfaceVariant,
            onSelect = { hex ->
                hex?.let { chosen ->
                    repository.updateThemeConfig {
                        com.example.globalminusone.data.policy.applyGlobalCardBgColor(it, chosen)
                    }
                }
            }
        )
        WorkspaceSliderRow("卡片不透明度", effectiveCardAlpha.toFloat(), 0f..100f, "${effectiveCardAlpha}%", { a ->
            repository.updateThemeConfig {
                com.example.globalminusone.data.policy.applyGlobalCardBgAlpha(it, a.toInt())
            }
        })
        WorkspaceSliderRow("卡片圆角", theme.cardCornerRadiusDp.toFloat(), 0f..50f, "${theme.cardCornerRadiusDp}dp", { r ->
            repository.updateThemeConfig { it.copy(cardCornerRadiusDp = r.toInt()) }
        })
        WorkspaceSliderRow("卡片间距", theme.cardSpacingDp.coerceIn(MIN_CARD_SPACING_DP, MAX_CARD_SPACING_DP).toFloat(),
            MIN_CARD_SPACING_DP.toFloat()..MAX_CARD_SPACING_DP.toFloat(), "${theme.cardSpacingDp}dp", { s ->
                repository.updateThemeConfig { it.copy(cardSpacingDp = s.toInt()) }
            })
        WorkspaceColorSwatchStrip("文字与标题颜色", textColors, theme.defaultTextColorHex) { hex ->
            repository.updateThemeConfig { it.copy(defaultTextColorHex = hex, titleColorHex = hex) }
        }
        WorkspaceSliderRow("正文不透明度", theme.textAlphaPercent.toFloat(), 10f..100f, "${theme.textAlphaPercent}%", { a ->
            repository.updateThemeConfig { it.copy(textAlphaPercent = a.toInt()) }
        })
        WorkspaceSliderRow("标题不透明度", theme.titleAlphaPercent.toFloat(), 10f..100f, "${theme.titleAlphaPercent}%", { a ->
            repository.updateThemeConfig { it.copy(titleAlphaPercent = a.toInt()) }
        })
    }
}

@NonRestartableComposable
@Composable
private fun AppearanceCanvasSection(theme: ThemeConfig, repository: MinusOneRepository) {
    WorkspaceSectionCard(title = "面板尺寸与位置") {
        WorkspaceSliderRow("宽度", theme.panelWidthPercent.toFloat(), 30f..100f, "${theme.panelWidthPercent}%", { w ->
            repository.updateThemeConfig { it.copy(panelWidthPercent = w.toInt()) }
        })
        WorkspaceSliderRow("高度", theme.panelHeightPercent.toFloat(), 30f..100f, "${theme.panelHeightPercent}%", { h ->
            repository.updateThemeConfig { it.copy(panelHeightPercent = h.toInt()) }
        })
        WorkspaceSliderRow("屏幕边缘留白", theme.edgeMarginPercent.toFloat(), 0f..15f, "${theme.edgeMarginPercent}%", { m ->
            repository.updateThemeConfig { it.copy(edgeMarginPercent = m.toInt()) }
        })
        val horizPct = theme.panelHorizontalOffsetPercent
        WorkspaceSliderRow("横向位置 (0%贴边)", horizPct.toFloat(), 0f..100f, "$horizPct%", { x ->
            repository.updateThemeConfig { it.copy(panelHorizontalOffsetPercent = x.toInt()) }
        })
        val vertPct = theme.panelVerticalPositionPercent
        WorkspaceSliderRow("纵向位置", vertPct.toFloat(), 0f..100f, "$vertPct%", { y ->
            repository.updateThemeConfig { it.copy(panelVerticalPositionPercent = y.toInt()) }
        })
        WorkspaceSwitchRow("覆盖状态栏 / 异形屏", theme.coverStatusBar, { checked ->
            repository.updateThemeConfig { it.copy(coverStatusBar = checked) }
        }, subtitle = "非异形屏开启可能导致顶部内容遮挡")
        WorkspaceSwitchRow("横屏自适应面板尺寸", theme.adaptLandscapeGeometry, { checked ->
            repository.updateThemeConfig { it.copy(adaptLandscapeGeometry = checked) }
        }, subtitle = "手机横屏时自动限宽并释放高度，底部抽屉居中限宽")
        WorkspaceSwitchRow("大屏允许超宽面板", theme.ignoreLargeScreenWidthCap, { checked ->
            repository.updateThemeConfig { it.copy(ignoreLargeScreenWidthCap = checked) }
        }, subtitle = "关闭时平板/折叠屏自动限制面板最大物理宽度，防止超宽失真")
        if (theme.landscapeGeometryOverride != null) {
            WorkspaceActionRow(
                title = "重置横屏独立尺寸",
                subtitle = "当前已保存手机横屏独立位置与大小；点击恢复自动自适应",
                onClick = { repository.updateThemeConfig { it.copy(landscapeGeometryOverride = null) } },
                trailing = "重置"
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun AppearanceAppThemeSection(
    followSystem: Boolean,
    darkMode: Boolean,
    dynamicColor: Boolean,
    repository: MinusOneRepository
) {
    val selectedIdx = when {
        followSystem -> 0
        darkMode -> 2
        else -> 1
    }
    WorkspaceSectionCard(title = "设置界面配色") {
        WorkspaceOptionStrip("仅影响主 App 设置页面", listOf("跟随系统", "亮色", "暗色"), selectedIdx, { idx ->
            when (idx) {
                0 -> repository.updateAdvancedConfig { it.copy(settingsFollowSystemTheme = true) }
                1 -> repository.updateAdvancedConfig { it.copy(settingsFollowSystemTheme = false, settingsDarkMode = false) }
                else -> repository.updateAdvancedConfig { it.copy(settingsFollowSystemTheme = false, settingsDarkMode = true) }
            }
        })
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            WorkspaceSwitchRow(
                title = "Material You 壁纸动态取色",
                checked = dynamicColor,
                onCheckedChange = { enabled -> repository.updateAppearanceConfig { it.copy(useDynamicColor = enabled) } },
                subtitle = "Android 12+ 可跟随壁纸提取设置界面主色调"
            )
        }
    }
}
