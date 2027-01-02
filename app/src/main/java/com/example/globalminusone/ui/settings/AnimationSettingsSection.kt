package com.example.globalminusone.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.CardReorderMotionStyle
import com.example.globalminusone.data.FOLLOW_GLOBAL_ANIMATION_MS
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ModuleAnimationConfig
import com.example.globalminusone.data.PageTransition
import com.example.globalminusone.data.SubPanelTransitionStyle
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.formatModuleAnimationSummary
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.shared.GmoCompactSwitch
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.GmoSegmentOption
import com.example.globalminusone.ui.shared.GmoSegmentedControl
import com.example.globalminusone.ui.shared.WorkspaceConfirmDialog
import kotlin.math.roundToInt

private val GLOBAL_DURATION_PRESETS = listOf(
    GmoSegmentOption(0, "0ms"),
    GmoSegmentOption(120, "120ms"),
    GmoSegmentOption(260, "260ms"),
    GmoSegmentOption(400, "400ms")
)

private fun subPanelTransitionHint(style: SubPanelTransitionStyle): String = when (style) {
    SubPanelTransitionStyle.PORTAL_EXPAND -> "卡片展开：从被点击的子面板入口卡片位置原地放大展开"
    SubPanelTransitionStyle.FADE_SCALE -> "轻柔缩放：居中轻微缩放并淡入淡出，动感克制"
    SubPanelTransitionStyle.SLIDE -> "侧向滑动：像页面层级一样横向平移切入与返回"
    SubPanelTransitionStyle.NONE -> "无转场：零等待瞬间切入子面板"
}

private fun cardReorderMotionHint(style: CardReorderMotionStyle): String = when (style) {
    CardReorderMotionStyle.SMOOTH -> "顺滑：无回弹阻尼弹簧，排布平稳顺眼"
    CardReorderMotionStyle.SNAPPY -> "利落：更高刚度快速落位，适合高频整理卡片"
    CardReorderMotionStyle.BOUNCY -> "轻弹：落位时带轻微物理弹性反馈"
    CardReorderMotionStyle.NONE -> "关闭：卡片瞬间换位，零动画延迟"
}

private fun formatDurationLabel(ms: Int): String = if (ms <= 0) "关闭" else "${ms}ms"

@Composable
internal fun AnimationSettingsSection(
    themeConfig: ThemeConfig,
    repository: MinusOneRepository,
    writeFeedback: SettingsWriteFeedback = rememberSettingsWriteFeedback(repository)
) {
    val colors = GmoTheme.colors
    var showPageTransitionDialog by remember { mutableStateOf(false) }
    val modules = themeConfig.moduleAnimations
    val updateModules: (Boolean, (ModuleAnimationConfig) -> ModuleAnimationConfig) -> Unit = { throttled, transform ->
        writeFeedback.reportIfFailed(
            repository.updateThemeConfig { cfg -> cfg.copy(moduleAnimations = transform(cfg.moduleAnimations)) },
            throttled = throttled
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "未单独设定的模块默认跟随全局时长（${formatDurationLabel(themeConfig.animationDurationMs)}）",
            fontSize = 11.5.sp,
            color = colors.textSecondary
        )
        GmoSegmentedControl(
            options = GLOBAL_DURATION_PRESETS,
            selected = themeConfig.animationDurationMs,
            onSelect = { ms ->
                writeFeedback.reportIfFailed(repository.updateThemeConfig { it.copy(animationDurationMs = ms) })
            },
            colors = colors
        )
        WorkspaceSliderRow(
            title = "全局默认动画时长",
            value = themeConfig.animationDurationMs.coerceIn(0, 800).toFloat(),
            range = 0f..800f,
            valueText = formatDurationLabel(themeConfig.animationDurationMs),
            onValueChange = { v ->
                writeFeedback.reportIfFailed(
                    repository.updateThemeConfig { it.copy(animationDurationMs = v.roundToInt()) },
                    throttled = true
                )
            }
        )

        if (modules.hasCustomOverrides()) {
            ResetAllModuleAnimationsControl(
                colors = colors,
                onResetAll = { updateModules(false) { ModuleAnimationConfig() } }
            )
        }

        GmoHairlineDivider(colors = colors)

        SettingsModuleDurationBlock(
            title = "1. 面板呼出与收起",
            subtitle = "边缘滑动与悬浮球拉出/收起速度",
            overrideMs = modules.panelOpenCloseDurationMs,
            globalMs = themeConfig.animationDurationMs,
            onChange = { ms, throttled -> updateModules(throttled) { it.copy(panelOpenCloseDurationMs = ms) } }
        )

        SettingsModuleDurationBlock(
            title = "2. 页面切换与翻页转场",
            subtitle = "转场效果：${themeConfig.pageTransition.label}",
            overrideMs = modules.pageSwitchDurationMs,
            globalMs = themeConfig.animationDurationMs,
            onChange = { ms, throttled -> updateModules(throttled) { it.copy(pageSwitchDurationMs = ms) } },
            extraHeaderAction = {
                TextButton(onClick = { showPageTransitionDialog = true }) {
                    Text("选择转场", color = colors.accentText)
                }
            }
        )

        SettingsModuleDurationBlock(
            title = "3. 子面板切换",
            subtitle = "进入与退出子面板的动画风格",
            overrideMs = modules.subPanelDurationMs,
            globalMs = themeConfig.animationDurationMs,
            onChange = { ms, throttled -> updateModules(throttled) { it.copy(subPanelDurationMs = ms) } }
        ) {
            val subStyles = SubPanelTransitionStyle.entries
            WorkspaceOptionStrip(
                title = "",
                options = subStyles.map { it.label },
                selectedIndex = subStyles.indexOf(modules.subPanelTransitionStyle).coerceAtLeast(0),
                onSelect = { idx -> updateModules(false) { it.copy(subPanelTransitionStyle = subStyles[idx]) } },
                optionHints = subStyles.map(::subPanelTransitionHint)
            )
        }

        SettingsModuleDurationBlock(
            title = "4. 卡片移动与换位",
            subtitle = "拖拽拾起、让位与归位手感",
            overrideMs = modules.cardReorderDurationMs,
            globalMs = themeConfig.animationDurationMs,
            onChange = { ms, throttled -> updateModules(throttled) { it.copy(cardReorderDurationMs = ms) } }
        ) {
            val reorderStyles = CardReorderMotionStyle.entries
            WorkspaceOptionStrip(
                title = "",
                options = reorderStyles.map { it.label },
                selectedIndex = reorderStyles.indexOf(modules.cardReorderStyle).coerceAtLeast(0),
                onSelect = { idx -> updateModules(false) { it.copy(cardReorderStyle = reorderStyles[idx]) } },
                optionHints = reorderStyles.map(::cardReorderMotionHint)
            )
        }

        SettingsModuleDurationBlock(
            title = "5. 文件夹、容器与浮窗",
            subtitle = "文件夹展开、气泡弹窗与内置浮窗",
            overrideMs = modules.containerPopupDurationMs,
            globalMs = themeConfig.animationDurationMs,
            onChange = { ms, throttled -> updateModules(throttled) { it.copy(containerPopupDurationMs = ms) } }
        )

        SettingsModuleDurationBlock(
            title = "6. 弹窗、菜单与设置页切换",
            subtitle = "菜单、属性弹窗与设置页转场",
            overrideMs = modules.modalMenuDurationMs,
            globalMs = themeConfig.animationDurationMs,
            onChange = { ms, throttled -> updateModules(throttled) { it.copy(modalMenuDurationMs = ms) } }
        )
    }

    if (showPageTransitionDialog) {
        val transitions = PageTransition.values()
        SingleChoiceDialog(
            title = "页面切换转场",
            options = transitions.map { it.label },
            selectedIndex = transitions.indexOf(themeConfig.pageTransition),
            onSelect = { idx ->
                val saved = repository.updateThemeConfig { it.copy(pageTransition = transitions[idx]) }
                if (writeFeedback.reportIfFailed(saved)) {
                    showPageTransitionDialog = false
                }
            },
            onDismiss = { showPageTransitionDialog = false }
        )
    }
}

@Composable
private fun SettingsModuleDurationBlock(
    title: String,
    subtitle: String,
    overrideMs: Int,
    globalMs: Int,
    onChange: (Int, Boolean) -> Unit,
    extraHeaderAction: (@Composable () -> Unit)? = null,
    extraContent: (@Composable () -> Unit)? = null
) {
    val colors = GmoTheme.colors
    val followGlobal = overrideMs < 0
    val effectiveMs = if (followGlobal) globalMs.coerceIn(0, 800) else overrideMs.coerceIn(0, 800)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = colors.surfaceWell
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SettingsModuleDurationHeader(
                title = title,
                subtitle = subtitle,
                summaryText = formatModuleAnimationSummary(overrideMs, globalMs),
                followGlobal = followGlobal,
                extraHeaderAction = extraHeaderAction,
                onToggleFollow = { follow ->
                    onChange(if (follow) FOLLOW_GLOBAL_ANIMATION_MS else globalMs.coerceIn(0, 800), false)
                }
            )
            extraContent?.invoke()
            if (!followGlobal) {
                WorkspaceSliderRow(
                    title = "独立时长",
                    value = effectiveMs.toFloat(),
                    range = 0f..800f,
                    valueText = if (effectiveMs <= 0) "关闭" else "${effectiveMs}ms",
                    onValueChange = { onChange(it.roundToInt().coerceIn(0, 800), true) }
                )
            }
        }
    }
}

@Composable
private fun SettingsModuleDurationHeader(
    title: String,
    subtitle: String,
    summaryText: String,
    followGlobal: Boolean,
    extraHeaderAction: (@Composable () -> Unit)?,
    onToggleFollow: (Boolean) -> Unit
) {
    val colors = GmoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
            Text(subtitle, fontSize = 11.sp, lineHeight = 14.5.sp, color = colors.textSecondary)
            Text(
                text = summaryText,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = colors.accentText
            )
        }
        extraHeaderAction?.invoke()
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("跟随", fontSize = 11.sp, color = colors.textMuted)
            GmoCompactSwitch(checked = followGlobal, onCheckedChange = onToggleFollow, colors = colors)
        }
    }
}

@Composable
private fun ResetAllModuleAnimationsControl(
    colors: com.example.globalminusone.theme.GmoColors,
    onResetAll: () -> Unit
) {
    var confirmResetModules by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
            .background(colors.surfaceControl)
            .clickable { confirmResetModules = true }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text("全部模块恢复跟随全局默认", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary)
    }
    if (confirmResetModules) {
        WorkspaceConfirmDialog(
            spec = GmoConfirmSpec(
                title = "重置全部模块动画？",
                message = "将清除所有模块的独立动画时长与风格覆盖，全部恢复跟随全局默认。",
                confirmLabel = "确认重置",
                destructive = true,
                onConfirm = onResetAll
            ),
            onDismiss = { confirmResetModules = false }
        )
    }
}
