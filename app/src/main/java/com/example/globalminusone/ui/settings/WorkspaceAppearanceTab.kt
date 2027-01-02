package com.example.globalminusone.ui.settings

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MAX_CARD_SPACING_DP
import com.example.globalminusone.data.MIN_CARD_SPACING_DP
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ShowSideMode
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.TriggerPosition
import com.example.globalminusone.data.policy.resolvePreviewPanelOnRight
import com.example.globalminusone.data.state.SettingsThemeSlice
import com.example.globalminusone.data.storage.UiAppearanceStore
import com.example.globalminusone.data.style.GmoAccentPreset
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.data.style.resolveGmoAccentTokens
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.GmoHorizontalPresetRail
import com.example.globalminusone.ui.shared.GmoPresetChipItem
import com.example.globalminusone.ui.shared.SettingsMicroHintBanner
import com.example.globalminusone.ui.shared.WorkspaceConfirmDialog
import com.example.globalminusone.ui.shared.rememberLongPressHintState
import kotlinx.coroutines.flow.first

private data class AppearanceTabSlice(
    val themeConfig: ThemeConfig,
    val triggerPosition: TriggerPosition,
    val defaultShowSide: ShowSideMode,
    val settingsTheme: SettingsThemeSlice
)

private data class AppearancePendingScroll(
    val section: AppearanceStudioSection,
    val index: Int,
    val nonce: Long
)

internal fun resolveAppearanceStudioSection(group: String): AppearanceStudioSection = when (group) {
    "面板尺寸与位置" -> AppearanceStudioSection.CANVAS
    "设置页面配色", "动画与其它" -> AppearanceStudioSection.MOTION
    else -> AppearanceStudioSection.STYLE
}

internal fun resolveAppearanceSectionItemCount(section: AppearanceStudioSection): Int = when (section) {
    AppearanceStudioSection.STYLE -> 6
    AppearanceStudioSection.CANVAS -> 3
    AppearanceStudioSection.MOTION -> 4
}

internal fun resolveAppearanceScrollIndex(group: String): Int? = when (group) {
    "亮色 / 暗色模式与一键预设", "面板尺寸与位置", "设置页面配色" -> 2
    "背景遮罩", "面板底框", "动画与其它" -> 3
    "底部工具栏底框", "工具栏底框" -> 4
    "卡片外观与透明度 (长按单个卡片可独立微调)", "文字与标题颜色及不透明度" -> 5
    else -> null
}

internal fun buildAccentPresetHint(preset: GmoAccentPreset): String = when (preset) {
    GmoAccentPreset.MIST_BLUE -> "默认雾蓝：克制冷静，暗/亮色全场景清晰不刺眼"
    GmoAccentPreset.SAGE -> "鼠尾草绿：低饱和自然青绿，长时间阅读更柔和"
    GmoAccentPreset.AMBER -> "琥珀暖金：温和暖光强调，夜间使用零蓝光刺激"
}

@Composable
internal fun WorkspaceAppearanceTab(
    repository: MinusOneRepository,
    initialGroup: String = "",
    jumpNonce: Long = 0L,
    onConsumePendingGroup: (Long) -> Unit = {}
) {
    val colors = GmoTheme.colors
    val writeFeedback = rememberSettingsWriteFeedback(repository)
    val latestConsume by rememberUpdatedState(onConsumePendingGroup)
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
    var sectionName by rememberSaveable { mutableStateOf(resolveAppearanceStudioSection(initialGroup).name) }
    val section = remember(sectionName) {
        AppearanceStudioSection.entries.firstOrNull { it.name == sectionName } ?: AppearanceStudioSection.STYLE
    }
    var pendingScroll by remember { mutableStateOf<AppearancePendingScroll?>(null) }
    val listState = rememberLazyListState()
    LaunchedEffect(initialGroup, jumpNonce) {
        if (initialGroup.isNotBlank()) {
            val targetSection = resolveAppearanceStudioSection(initialGroup)
            sectionName = targetSection.name
            val scrollIdx = resolveAppearanceScrollIndex(initialGroup)
            if (scrollIdx != null) {
                pendingScroll = AppearancePendingScroll(targetSection, scrollIdx, jumpNonce)
            } else {
                latestConsume(jumpNonce)
            }
        }
    }
    LaunchedEffect(section, pendingScroll) {
        val target = pendingScroll ?: return@LaunchedEffect
        if (target.section != section) return@LaunchedEffect
        val expectedCount = resolveAppearanceSectionItemCount(section)
        try {
            snapshotFlow { listState.layoutInfo.totalItemsCount }
                .first { it == expectedCount && target.index < it }
            listState.animateScrollToItem(target.index)
        } finally {
            if (pendingScroll == target) {
                pendingScroll = null
                latestConsume(target.nonce)
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().background(colors.sheetBg),
        contentPadding = PaddingValues(horizontal = GmoMetricsDp.SHEET_HORIZONTAL_PADDING.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(GmoMetricsDp.SECTION_GAP.dp)
    ) {
        item(key = "preview") { AppearanceLivePreviewCard(themeConfig = theme, panelOnRight = panelOnRight) }
        item(key = "section_strip") {
            WorkspaceOptionStrip(
                title = "",
                options = AppearanceStudioSection.entries.map { it.label },
                selectedIndex = AppearanceStudioSection.entries.indexOf(section),
                onSelect = { idx ->
                    pendingScroll = null
                    sectionName = AppearanceStudioSection.entries[idx].name
                }
            )
        }
        when (section) {
            AppearanceStudioSection.STYLE -> {
                item(key = "style_theme_preset") { AppearanceThemePresetSection(theme, repository, writeFeedback) }
                item(key = "style_backdrop") { AppearanceBackdropSection(theme, repository, writeFeedback) }
                item(key = "style_dock") { AppearanceDockSection(theme, repository, writeFeedback) }
                item(key = "style_card_typography") { AppearanceCardTypographySection(theme, repository, writeFeedback) }
            }
            AppearanceStudioSection.CANVAS -> item(key = "canvas_geometry") { AppearanceCanvasSection(theme, repository, writeFeedback) }
            AppearanceStudioSection.MOTION -> {
                item(key = "motion_app_theme") {
                    AppearanceAppThemeSection(
                        followSystem = slice.settingsTheme.followSystemTheme,
                        darkMode = slice.settingsTheme.darkMode,
                        dynamicColor = slice.settingsTheme.useDynamicColor,
                        repository = repository,
                        writeFeedback = writeFeedback
                    )
                }
                item(key = "motion_animation") {
                    WorkspaceSectionCard(title = "页面与弹窗动效") {
                        AnimationSettingsSection(themeConfig = theme, repository = repository, writeFeedback = writeFeedback)
                    }
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun AppearanceThemePresetSection(
    theme: ThemeConfig,
    repository: MinusOneRepository,
    writeFeedback: SettingsWriteFeedback
) {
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
                val ok = when (idx) {
                    0 -> repository.updateThemeConfig { it.copy(followSystemDark = true) }
                    1 -> repository.applyLightDarkPreset(false, theme.cardBgAlphaPercent, theme.panelBgAlphaPercent)
                    else -> repository.applyLightDarkPreset(true, theme.cardBgAlphaPercent, theme.panelBgAlphaPercent)
                }
                writeFeedback.reportIfFailed(ok)
            },
            optionHints = listOf(
                "跟随系统深浅色切换，自动切换面板亮/暗配色",
                "固定亮色卡片底色与深炭文字，适合日间阅读",
                "固定暖哑光暗色卡片与柔白文字，夜间不刺眼"
            )
        )
        AppearancePresetStrip(themeConfig = theme, repository = repository, writeFeedback = writeFeedback)
    }
}

@NonRestartableComposable
@Composable
private fun AppearanceBackdropSection(
    theme: ThemeConfig,
    repository: MinusOneRepository,
    writeFeedback: SettingsWriteFeedback
) {
    val isDarkMask = com.example.globalminusone.core.color.isDarkSurfaceRgb(theme.maskColorHex)
    WorkspaceSectionCard(title = "底框与遮罩") {
        AppearanceDrawerBgControls(theme, repository, writeFeedback)
        WorkspaceOptionStrip(
            title = "遮罩风格",
            options = listOf("暗色遮罩", "亮色雾化"),
            selectedIndex = if (isDarkMask) 0 else 1,
            onSelect = { idx ->
                writeFeedback.reportIfFailed(
                    repository.updateThemeConfig { it.copy(maskColorHex = if (idx == 0) 0xFF000000L else 0xFFF2F3F6L) }
                )
            },
            optionHints = listOf(
                "压暗背景内容，突出半透明卡片与文字可读性",
                "浅灰白柔雾背景，适合亮色轻透风格"
            )
        )
        WorkspaceSliderRow("遮罩不透明度", theme.maskAlphaPercent.toFloat(), 0f..95f, "${theme.maskAlphaPercent}%", { a ->
            writeFeedback.reportIfFailed(
                repository.updateThemeConfig { it.copy(maskAlphaPercent = a.toInt()) },
                throttled = true
            )
        })
        WorkspaceSliderRow("背景模糊 (Android 12+)", theme.backgroundBlurRadius.toFloat(), 0f..80f, "${theme.backgroundBlurRadius}px", { b ->
            writeFeedback.reportIfFailed(
                repository.updateThemeConfig { it.copy(backgroundBlurRadius = b.toInt()) },
                throttled = true
            )
        })
    }
}

@NonRestartableComposable
@Composable
private fun AppearanceDrawerBgControls(
    theme: ThemeConfig,
    repository: MinusOneRepository,
    writeFeedback: SettingsWriteFeedback
) {
    val drawerIdx = when {
        theme.panelBgAlphaPercent == 0 -> 0
        !com.example.globalminusone.core.color.isDarkSurfaceRgb(theme.panelBgColorHex) -> 1
        else -> 2
    }
    WorkspaceOptionStrip(
        title = "面板底框",
        options = listOf("透明无底", "亮色底框", "暗色底框"),
        selectedIndex = drawerIdx,
        onSelect = { idx -> writeFeedback.reportIfFailed(applyDrawerPreset(repository, idx)) },
        optionHints = listOf(
            "隐藏面板底板，仅保留卡片悬浮在桌面之上",
            "为整个面板增加浅色毛玻璃底板",
            "为整个面板增加暖炭深色底板"
        )
    )
    WorkspaceSliderRow("底框不透明度", theme.panelBgAlphaPercent.toFloat(), 0f..100f, "${theme.panelBgAlphaPercent}%", { alpha ->
        writeFeedback.reportIfFailed(
            repository.updateThemeConfig {
                val defaultHex = if (it.isDarkMode) 0xFF18181BL else 0xFFF2F3F6L
                val hex = if (it.panelBgColorHex == 0L) defaultHex else it.panelBgColorHex
                it.copy(panelBgColorHex = hex, panelBgAlphaPercent = alpha.toInt())
            },
            throttled = true
        )
    })
}

private fun applyDrawerPreset(repository: MinusOneRepository, idx: Int): Boolean = when (idx) {
    0 -> repository.updateThemeConfig { it.copy(panelBgAlphaPercent = 0) }
    1 -> repository.updateThemeConfig {
        val a = if (it.panelBgAlphaPercent == 0) 85 else it.panelBgAlphaPercent
        it.copy(panelBgColorHex = 0xFFF2F3F6L, panelBgAlphaPercent = a)
    }
    else -> repository.updateThemeConfig {
        val a = if (it.panelBgAlphaPercent == 0) 85 else it.panelBgAlphaPercent
        it.copy(panelBgColorHex = 0xFF18181BL, panelBgAlphaPercent = a)
    }
}

@NonRestartableComposable
@Composable
private fun AppearanceDockSection(
    theme: ThemeConfig,
    repository: MinusOneRepository,
    writeFeedback: SettingsWriteFeedback
) {
    val dockColors = listOf(
        "跟随" to -1L,
        "纯白" to 0xFFFFFFFFL,
        "柔雾灰" to 0xFFF2F3F6L,
        "暖炭暗" to 0xFF18181BL,
        "纯黑" to 0xFF000000L
    )
    val dockModeIdx = when {
        theme.dockBgAlphaPercent == 0 -> 1
        theme.dockBgColorHex == null -> 0
        !com.example.globalminusone.core.color.isDarkSurfaceRgb(theme.dockBgColorHex) -> 2
        else -> 3
    }
    val dockVisible = theme.dockBgAlphaPercent > 0
    WorkspaceSectionCard(
        title = "底部工具栏底框",
        badge = if (dockVisible) "" else "透明无底"
    ) {
        WorkspaceOptionStrip(
            title = "底框模式",
            options = listOf("跟随主题", "透明无底", "亮色底框", "暗色底框"),
            selectedIndex = dockModeIdx,
            onSelect = { idx -> writeFeedback.reportIfFailed(applyDockPreset(repository, idx)) },
            optionHints = listOf(
                "底部工具栏自动匹配当前面板的亮/暗极性",
                "隐藏工具栏底板，图标与页码胶囊轻盈悬浮",
                "工具栏固定浅色底板与深色图标",
                "工具栏固定深色底板与柔白图标"
            )
        )
        WorkspaceColorSwatchStrip(
            title = if (dockVisible) "底框底色" else "底框底色（不透明度 > 0% 后可调）",
            choices = dockColors,
            selectedHex = theme.dockBgColorHex ?: -1L,
            enabled = dockVisible,
            onSelect = { hex ->
                writeFeedback.reportIfFailed(
                    repository.updateThemeConfig {
                        val chosen = if (hex < 0L) null else hex
                        it.copy(dockBgColorHex = chosen)
                    }
                )
            }
        )
        WorkspaceSliderRow("工具栏不透明度", theme.dockBgAlphaPercent.toFloat(), 0f..100f, "${theme.dockBgAlphaPercent}%", { a ->
            writeFeedback.reportIfFailed(
                repository.updateThemeConfig { it.copy(dockBgAlphaPercent = a.toInt()) },
                throttled = true
            )
        }, valueTextFormatter = { "${it.toInt()}%" })
        WorkspaceSliderRow("工具栏圆角", theme.dockCornerRadiusDp.toFloat(), 0f..28f, "${theme.dockCornerRadiusDp}dp", { r ->
            writeFeedback.reportIfFailed(
                repository.updateThemeConfig { it.copy(dockCornerRadiusDp = r.toInt()) },
                throttled = true
            )
        }, enabled = dockVisible, valueTextFormatter = { "${it.toInt()}dp" })
    }
}

private fun applyDockPreset(repository: MinusOneRepository, idx: Int): Boolean =
    repository.updateThemeConfig { cur ->
        val restoreAlpha = if (cur.dockBgAlphaPercent == 0) 94 else cur.dockBgAlphaPercent
        when (idx) {
            0 -> cur.copy(dockBgColorHex = null, dockBgAlphaPercent = restoreAlpha)
            1 -> cur.copy(dockBgAlphaPercent = 0)
            2 -> cur.copy(dockBgColorHex = 0xFFF2F3F6L, dockBgAlphaPercent = restoreAlpha)
            else -> cur.copy(dockBgColorHex = 0xFF18181BL, dockBgAlphaPercent = restoreAlpha)
        }
    }

@NonRestartableComposable
@Composable
private fun AppearanceCardTypographySection(
    theme: ThemeConfig,
    repository: MinusOneRepository,
    writeFeedback: SettingsWriteFeedback
) {
    val colors = GmoTheme.colors
    val mistBlueHex = resolveGmoAccentTokens(GmoAccentPreset.MIST_BLUE, isDark = true).accentArgb
    val textColors = listOf("深炭黑" to 0xFF1D2026L, "纯白" to 0xFFFFFFFFL, "柔灰白" to 0xFFEAEAEFL, "雾蓝" to mistBlueHex)
    val effectiveCardAlpha = if (theme.cardBackground) theme.cardBgAlphaPercent else 0
    WorkspaceSectionCard(title = "卡片与文字", badge = "长按卡片可单独改") {
        com.example.globalminusone.ui.CardBgColorPicker(
            title = "卡片底色",
            selectedHex = theme.defaultCardBgColorHex,
            accent = colors.accent,
            trackColor = colors.surfaceWell,
            textPrimary = colors.textPrimary,
            textSecondary = colors.textSecondary,
            onSelect = { hex ->
                hex?.let { chosen ->
                    writeFeedback.reportIfFailed(
                        repository.updateThemeConfig {
                            com.example.globalminusone.data.policy.applyGlobalCardBgColor(it, chosen)
                        }
                    )
                }
            }
        )
        WorkspaceSliderRow("卡片不透明度", effectiveCardAlpha.toFloat(), 0f..100f, "${effectiveCardAlpha}%", { a ->
            writeFeedback.reportIfFailed(
                repository.updateThemeConfig {
                    com.example.globalminusone.data.policy.applyGlobalCardBgAlpha(it, a.toInt())
                },
                throttled = true
            )
        })
        WorkspaceSliderRow("卡片圆角", theme.cardCornerRadiusDp.toFloat(), 0f..50f, "${theme.cardCornerRadiusDp}dp", { r ->
            writeFeedback.reportIfFailed(
                repository.updateThemeConfig { it.copy(cardCornerRadiusDp = r.toInt()) },
                throttled = true
            )
        })
        WorkspaceSliderRow(
            "卡片间距",
            theme.cardSpacingDp.coerceIn(MIN_CARD_SPACING_DP, MAX_CARD_SPACING_DP).toFloat(),
            MIN_CARD_SPACING_DP.toFloat()..MAX_CARD_SPACING_DP.toFloat(),
            "${theme.cardSpacingDp}dp",
            { s ->
                writeFeedback.reportIfFailed(
                    repository.updateThemeConfig { it.copy(cardSpacingDp = s.toInt()) },
                    throttled = true
                )
            }
        )
        WorkspaceColorSwatchStrip("文字与标题颜色", textColors, theme.defaultTextColorHex) { hex ->
            writeFeedback.reportIfFailed(
                repository.updateThemeConfig { it.copy(defaultTextColorHex = hex, titleColorHex = hex) }
            )
        }
        WorkspaceSliderRow("正文不透明度", theme.textAlphaPercent.toFloat(), 10f..100f, "${theme.textAlphaPercent}%", { a ->
            writeFeedback.reportIfFailed(
                repository.updateThemeConfig { it.copy(textAlphaPercent = a.toInt()) },
                throttled = true
            )
        })
        WorkspaceSliderRow("标题不透明度", theme.titleAlphaPercent.toFloat(), 10f..100f, "${theme.titleAlphaPercent}%", { a ->
            writeFeedback.reportIfFailed(
                repository.updateThemeConfig { it.copy(titleAlphaPercent = a.toInt()) },
                throttled = true
            )
        })
    }
}

@NonRestartableComposable
@Composable
private fun AppearanceCanvasSection(
    theme: ThemeConfig,
    repository: MinusOneRepository,
    writeFeedback: SettingsWriteFeedback
) {
    WorkspaceSectionCard(title = "面板尺寸与位置") {
        WorkspaceSliderRow("宽度", theme.panelWidthPercent.toFloat(), 30f..100f, "${theme.panelWidthPercent}%", { w ->
            writeFeedback.reportIfFailed(
                repository.updateThemeConfig { it.copy(panelWidthPercent = w.toInt()) },
                throttled = true
            )
        })
        WorkspaceSliderRow("高度", theme.panelHeightPercent.toFloat(), 30f..100f, "${theme.panelHeightPercent}%", { h ->
            writeFeedback.reportIfFailed(
                repository.updateThemeConfig { it.copy(panelHeightPercent = h.toInt()) },
                throttled = true
            )
        })
        WorkspaceSliderRow("屏幕边缘留白", theme.edgeMarginPercent.toFloat(), 0f..15f, "${theme.edgeMarginPercent}%", { m ->
            writeFeedback.reportIfFailed(
                repository.updateThemeConfig { it.copy(edgeMarginPercent = m.toInt()) },
                throttled = true
            )
        })
        val horizPct = theme.panelHorizontalOffsetPercent
        WorkspaceSliderRow("横向位置 (0%贴边)", horizPct.toFloat(), 0f..100f, "$horizPct%", { x ->
            writeFeedback.reportIfFailed(
                repository.updateThemeConfig { it.copy(panelHorizontalOffsetPercent = x.toInt()) },
                throttled = true
            )
        })
        val vertPct = theme.panelVerticalPositionPercent
        WorkspaceSliderRow("纵向位置", vertPct.toFloat(), 0f..100f, "$vertPct%", { y ->
            writeFeedback.reportIfFailed(
                repository.updateThemeConfig { it.copy(panelVerticalPositionPercent = y.toInt()) },
                throttled = true
            )
        })
        WorkspaceSwitchRow(
            "覆盖状态栏 / 异形屏",
            theme.coverStatusBar,
            { checked -> writeFeedback.reportIfFailed(repository.updateThemeConfig { it.copy(coverStatusBar = checked) }) },
            subtitle = "非异形屏开启可能遮挡顶部内容"
        )
        WorkspaceSwitchRow(
            "横屏自适应面板尺寸",
            theme.adaptLandscapeGeometry,
            { checked -> writeFeedback.reportIfFailed(repository.updateThemeConfig { it.copy(adaptLandscapeGeometry = checked) }) },
            subtitle = "手机横屏时自动限宽并释放高度"
        )
        WorkspaceSwitchRow(
            "大屏允许超宽面板",
            theme.ignoreLargeScreenWidthCap,
            { checked -> writeFeedback.reportIfFailed(repository.updateThemeConfig { it.copy(ignoreLargeScreenWidthCap = checked) }) },
            subtitle = "关闭时平板/折叠屏自动限制最大物理宽度"
        )
        if (theme.landscapeGeometryOverride != null) {
            var confirmResetLandscape by remember { mutableStateOf(false) }
            WorkspaceActionRow(
                title = "重置横屏独立尺寸",
                subtitle = "恢复横屏自动自适应布局",
                onClick = { confirmResetLandscape = true },
                trailing = "重置"
            )
            if (confirmResetLandscape) {
                WorkspaceConfirmDialog(
                    spec = GmoConfirmSpec(
                        title = "重置横屏独立尺寸？",
                        message = "将清除已保存的横屏独立面板位置与宽高，恢复横屏自动自适应布局。",
                        confirmLabel = "确认重置",
                        destructive = true,
                        onConfirm = {
                            writeFeedback.reportIfFailed(
                                repository.updateThemeConfig { it.copy(landscapeGeometryOverride = null) }
                            )
                        }
                    ),
                    onDismiss = { confirmResetLandscape = false }
                )
            }
        }
    }
}

@Composable
private fun AppearanceAppThemeSection(
    followSystem: Boolean,
    darkMode: Boolean,
    dynamicColor: Boolean,
    repository: MinusOneRepository,
    writeFeedback: SettingsWriteFeedback
) {
    val context = LocalContext.current
    val colors = GmoTheme.colors
    val activeAccent by UiAppearanceStore.accentPreset.collectAsState()
    val selectedIdx = when {
        followSystem -> 0
        darkMode -> 2
        else -> 1
    }
    val accentItems = remember(colors.isDark) {
        GmoAccentPreset.entries.map { preset ->
            val swatch = Color(resolveGmoAccentTokens(preset, isDark = colors.isDark).accentArgb)
            GmoPresetChipItem(
                value = preset,
                label = preset.displayName,
                swatchColor = swatch,
                hint = buildAccentPresetHint(preset)
            )
        }
    }
    val dynamicColorActive = dynamicColor && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
    WorkspaceSectionCard(title = "设置界面配色") {
        WorkspaceOptionStrip("深浅色模式", listOf("跟随系统", "亮色", "暗色"), selectedIdx, { idx ->
            val ok = when (idx) {
                0 -> repository.updateAdvancedConfig { it.copy(settingsFollowSystemTheme = true) }
                1 -> repository.updateAdvancedConfig { it.copy(settingsFollowSystemTheme = false, settingsDarkMode = false) }
                else -> repository.updateAdvancedConfig { it.copy(settingsFollowSystemTheme = false, settingsDarkMode = true) }
            }
            writeFeedback.reportIfFailed(ok)
        })
        AppearanceAccentPresetBlock(
            accentItems = accentItems,
            activeAccent = activeAccent,
            dynamicColorActive = dynamicColorActive,
            onSelectAccent = { preset ->
                UiAppearanceStore.enqueueAccentPreset(context, preset) { saved ->
                    if (!saved) {
                        Toast.makeText(context, "强调色保存失败，请重试", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            WorkspaceSwitchRow(
                title = "Material You 壁纸动态取色",
                checked = dynamicColor,
                onCheckedChange = { enabled ->
                    writeFeedback.reportIfFailed(
                        repository.updateAppearanceConfig { it.copy(useDynamicColor = enabled) }
                    )
                },
                subtitle = "Android 12+ 跟随壁纸统一调整全局强调色与系统控件色（开启后覆盖上方固定强调色）"
            )
        }
    }
}

@Composable
private fun AppearanceAccentPresetBlock(
    accentItems: List<GmoPresetChipItem<GmoAccentPreset>>,
    activeAccent: GmoAccentPreset,
    dynamicColorActive: Boolean,
    onSelectAccent: (GmoAccentPreset) -> Unit
) {
    val colors = GmoTheme.colors
    val hintState = rememberLongPressHintState()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (dynamicColorActive) "全局护眼强调色（已被 Material You 动态取色接管）" else "全局护眼强调色",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = if (dynamicColorActive) colors.textMuted else colors.textSecondary,
                modifier = Modifier.weight(1f)
            )
            if (!dynamicColorActive) {
                Text(text = "长按看说明", fontSize = 10.sp, color = colors.textMuted)
            }
        }
        GmoHorizontalPresetRail(
            items = accentItems,
            selected = activeAccent,
            enabled = !dynamicColorActive,
            onSelect = onSelectAccent,
            onShowHint = hintState::show,
            colors = colors
        )
        SettingsMicroHintBanner(hintState = hintState)
        if (dynamicColorActive) {
            Text(
                text = "关闭下方「Material You 壁纸动态取色」后可手动选择固定护眼强调色。",
                fontSize = 11.sp,
                color = colors.textMuted
            )
        }
    }
}
