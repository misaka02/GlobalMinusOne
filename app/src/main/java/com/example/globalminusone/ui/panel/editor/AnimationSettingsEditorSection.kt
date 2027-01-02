package com.example.globalminusone.ui.panel.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import com.example.globalminusone.theme.GmoColors
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.panel.PanelConfirmDialog
import com.example.globalminusone.ui.panel.shell.LocalInspectorHintHandler
import com.example.globalminusone.ui.shared.GmoCompactSwitch
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.GmoSectionCaption
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.GmoSegmentOption
import com.example.globalminusone.ui.shared.GmoSegmentedControl
import com.example.globalminusone.ui.shared.GmoSlimSliderRow
import com.example.globalminusone.ui.shared.gmoDragPeekChromeFade
import kotlin.math.roundToInt

@Immutable
private data class AnimationExactMsTarget(
    val label: String,
    val value: Int,
    val onApply: (Int) -> Unit
)

/** Unified per-module animation editor inside ThemeAppearanceModal; syncs bidirectionally with App Settings. */
@Composable
internal fun PanelAnimationSettingsSection(
    theme: ThemeConfig,
    repository: MinusOneRepository,
    scopeKey: Any = Unit,
    onUpdateTheme: ((ThemeConfig) -> ThemeConfig) -> Unit = { repository.updateThemeConfig(it) }
) {
    val colors = GmoTheme.colors
    val onShowHint = LocalInspectorHintHandler.current
    val modules = theme.moduleAnimations
    var exactTarget by remember(scopeKey) { mutableStateOf<AnimationExactMsTarget?>(null) }
    var confirmResetModules by remember(scopeKey) { mutableStateOf(false) }
    val updateModules: ((ModuleAnimationConfig) -> ModuleAnimationConfig) -> Unit = { transform ->
        onUpdateTheme { cfg -> cfg.copy(moduleAnimations = transform(cfg.moduleAnimations)) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GmoSectionCaption(title = "翻页转场效果")
            GmoSectionCard(colors = colors) {
                PanelChipGrid(
                    options = PageTransition.entries,
                    selected = theme.pageTransition,
                    columns = 3,
                    colors = colors,
                    labelOf = { it.label },
                    onSelect = { t -> onUpdateTheme { cfg -> cfg.copy(pageTransition = t) } }
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GmoSectionCaption(title = "全局默认动画时长", subtitle = "设为 0ms 即关闭全局动画")
            GmoSectionCard(colors = colors) {
                GlobalAnimationDurationBlock(
                    valueMs = theme.animationDurationMs,
                    scopeKey = scopeKey,
                    colors = colors,
                    onShowHint = onShowHint,
                    onRequestExact = {
                        exactTarget = AnimationExactMsTarget("默认动画时长 (ms)", theme.animationDurationMs) { v ->
                            onUpdateTheme { it.copy(animationDurationMs = v) }
                        }
                    },
                    onCommit = { ms -> onUpdateTheme { it.copy(animationDurationMs = ms) } }
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GmoSectionCaption(
                title = "各模块细分动画",
                subtitle = "与设置双向同步",
                trailing = if (modules.hasCustomOverrides()) {
                    {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
                                .background(colors.accentSoft)
                                .clickable { confirmResetModules = true }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text("全部跟随", color = colors.accentText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                } else null
            )
            PanelModuleDurationCard(
                title = "面板呼出与收起",
                sliderId = "anim_panel_open_close",
                overrideMs = modules.panelOpenCloseDurationMs,
                globalMs = theme.animationDurationMs,
                scopeKey = scopeKey,
                colors = colors,
                onShowHint = onShowHint,
                onRequestExact = { cur, apply -> exactTarget = AnimationExactMsTarget("面板呼出与收起 (ms)", cur, apply) },
                onChange = { ms -> updateModules { it.copy(panelOpenCloseDurationMs = ms) } }
            )
            PanelModuleDurationCard(
                title = "页面切换翻页",
                sliderId = "anim_page_switch",
                overrideMs = modules.pageSwitchDurationMs,
                globalMs = theme.animationDurationMs,
                scopeKey = scopeKey,
                colors = colors,
                onShowHint = onShowHint,
                onRequestExact = { cur, apply -> exactTarget = AnimationExactMsTarget("页面切换翻页 (ms)", cur, apply) },
                onChange = { ms -> updateModules { it.copy(pageSwitchDurationMs = ms) } }
            )
            SubPanelAnimationSyncBlock(
                theme = theme,
                repository = repository,
                scopeKey = scopeKey,
                onRequestExact = { cur, apply -> exactTarget = AnimationExactMsTarget("子面板切换动画 (ms)", cur, apply) },
                onUpdateTheme = onUpdateTheme
            )
            CardReorderAnimationSyncBlock(
                theme = theme,
                repository = repository,
                scopeKey = scopeKey,
                onRequestExact = { cur, apply -> exactTarget = AnimationExactMsTarget("卡片移动与换位 (ms)", cur, apply) },
                onUpdateTheme = onUpdateTheme
            )
            PanelModuleDurationCard(
                title = "文件夹、容器与浮窗",
                sliderId = "anim_container_popup",
                overrideMs = modules.containerPopupDurationMs,
                globalMs = theme.animationDurationMs,
                scopeKey = scopeKey,
                colors = colors,
                onShowHint = onShowHint,
                onRequestExact = { cur, apply -> exactTarget = AnimationExactMsTarget("文件夹、容器与浮窗 (ms)", cur, apply) },
                onChange = { ms -> updateModules { it.copy(containerPopupDurationMs = ms) } }
            )
            PanelModuleDurationCard(
                title = "弹窗、菜单与设置页",
                sliderId = "anim_modal_menu",
                overrideMs = modules.modalMenuDurationMs,
                globalMs = theme.animationDurationMs,
                scopeKey = scopeKey,
                colors = colors,
                onShowHint = onShowHint,
                onRequestExact = { cur, apply -> exactTarget = AnimationExactMsTarget("弹窗、菜单与设置页 (ms)", cur, apply) },
                onChange = { ms -> updateModules { it.copy(modalMenuDurationMs = ms) } }
            )
        }
    }

    exactTarget?.let { target ->
        ExactNumberInput(
            label = target.label,
            value = target.value,
            minimum = 0,
            maximum = 800,
            onCommit = target.onApply,
            onDismiss = { exactTarget = null }
        )
    }
    if (confirmResetModules) {
        PanelConfirmDialog(
            spec = GmoConfirmSpec(
                title = "重置细分动画时长？",
                message = "将清除所有模块的独立动画时长与风格配置，统一恢复跟随全局默认。",
                confirmLabel = "确认重置",
                destructive = true,
                onConfirm = { updateModules { ModuleAnimationConfig() } }
            ),
            onDismiss = { confirmResetModules = false }
        )
    }
}

/**
 * Scope-isolated draft controller for animation duration sliders.
 * Each `scopeKey` owns an independent instance so switching `scopeKey` never overwrites the
 * outgoing scope's draft or commit callback before its `DisposableEffect.onDispose` runs,
 * and explicit revert actions can suppress dispose-time writeback cleanly.
 */
@Stable
internal class AnimationDurationDraftController(
    initialPersistedMs: Int,
    initialCommit: (Int) -> Unit,
    initialSuppressDispose: () -> Boolean = { false }
) {
    var persistedMs: Int = initialPersistedMs
        private set
    private var commitCallback: (Int) -> Unit = initialCommit
    private var suppressDisposeCallback: () -> Boolean = initialSuppressDispose
    var draftMs by mutableStateOf<Int?>(null)
        private set
    var isDragging: Boolean = false
        private set

    fun syncPersisted(
        nextPersistedMs: Int,
        nextCommit: (Int) -> Unit,
        nextSuppressDispose: () -> Boolean = { false }
    ) {
        if (nextPersistedMs != persistedMs) {
            persistedMs = nextPersistedMs
            if (!isDragging) draftMs = null
        }
        commitCallback = nextCommit
        suppressDisposeCallback = nextSuppressDispose
    }

    fun setDragging(active: Boolean) {
        isDragging = active
    }

    fun updateDraft(ms: Int) {
        draftMs = ms.coerceIn(0, 800)
    }

    fun clearDraft() {
        isDragging = false
        draftMs = null
    }

    fun commitDraft(): Boolean {
        isDragging = false
        val pending = draftMs ?: return false
        draftMs = null
        if (pending == persistedMs) return false
        commitCallback(pending)
        return true
    }

    fun flushOnDispose(suppressed: Boolean = suppressDisposeCallback()): Boolean {
        isDragging = false
        if (suppressed) {
            draftMs = null
            return false
        }
        return commitDraft()
    }
}

@Composable
private fun GlobalAnimationDurationBlock(
    valueMs: Int,
    scopeKey: Any = Unit,
    colors: GmoColors,
    onShowHint: ((String) -> Unit)?,
    onRequestExact: () -> Unit,
    onCommit: (Int) -> Unit,
    suppressDisposeCommit: () -> Boolean = { false }
) {
    val controller = remember(scopeKey) {
        AnimationDurationDraftController(valueMs, onCommit, suppressDisposeCommit)
    }
    SideEffect { controller.syncPersisted(valueMs, onCommit, suppressDisposeCommit) }
    DisposableEffect(controller) {
        onDispose { controller.flushOnDispose() }
    }
    val displayMs = (controller.draftMs ?: valueMs).coerceIn(0, 800)
    GlobalAnimationPresetRow(displayMs = displayMs, colors = colors) { ms ->
        controller.clearDraft()
        onCommit(ms)
    }
    GmoSlimSliderRow(
        label = "默认时长",
        sliderId = "anim_global_ms",
        value = displayMs.toFloat(),
        valueRange = 0f..800f,
        step = 10f,
        nudgeStep = 10f,
        valueText = "${displayMs}ms",
        dragPeekEnabled = false,
        onValueChange = { raw -> controller.updateDraft(raw.roundToInt()) },
        onValueChangeFinished = { controller.commitDraft() },
        onValueChangeCancelled = { controller.clearDraft() },
        onDragActiveChange = { active -> controller.setDragging(active) },
        onValueClick = onRequestExact,
        onShowHint = onShowHint,
        colors = colors
    )
}

@Composable
private fun GlobalAnimationPresetRow(
    displayMs: Int,
    colors: GmoColors,
    onSelectMs: (Int) -> Unit
) {
    val presets = remember {
        listOf("关闭 0" to 0, "极速 50" to 50, "轻快 120" to 120, "流畅 260" to 260)
    }
    Row(
        modifier = Modifier.fillMaxWidth().gmoDragPeekChromeFade(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        presets.forEach { (label, ms) ->
            val selected = displayMs == ms
            val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
            val ringMod = if (selected) Modifier.border(1.dp, colors.accentRing, shape) else Modifier
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 32.dp)
                    .clip(shape)
                    .background(if (selected) colors.accentSoft else colors.surfaceWell)
                    .then(ringMod)
                    .clickable { onSelectMs(ms) }
                    .padding(horizontal = 4.dp, vertical = 6.dp)
            ) {
                Text(
                    text = label,
                    fontSize = 11.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) colors.accentText else colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
internal fun SubPanelAnimationSyncBlock(
    theme: ThemeConfig,
    repository: MinusOneRepository,
    scopeKey: Any = Unit,
    onRequestExact: ((Int, (Int) -> Unit) -> Unit)? = null,
    onUpdateTheme: ((ThemeConfig) -> ThemeConfig) -> Unit = { repository.updateThemeConfig(it) },
    suppressDisposeCommit: () -> Boolean = { false }
) {
    val colors = GmoTheme.colors
    val onShowHint = LocalInspectorHintHandler.current
    val modules = theme.moduleAnimations
    val styleOptions = remember {
        SubPanelTransitionStyle.entries.map { GmoSegmentOption(it, it.label) }
    }
    PanelModuleDurationCard(
        title = "子面板切换动画",
        sliderId = "anim_subpanel_ms",
        overrideMs = modules.subPanelDurationMs,
        globalMs = theme.animationDurationMs,
        scopeKey = scopeKey,
        colors = colors,
        onShowHint = onShowHint,
        onRequestExact = onRequestExact,
        suppressDisposeCommit = suppressDisposeCommit,
        onChange = { ms -> onUpdateTheme { it.copy(moduleAnimations = it.moduleAnimations.copy(subPanelDurationMs = ms)) } }
    ) {
        GmoSegmentedControl(
            options = styleOptions,
            selected = modules.subPanelTransitionStyle,
            onSelect = { style ->
                onUpdateTheme { it.copy(moduleAnimations = it.moduleAnimations.copy(subPanelTransitionStyle = style)) }
            },
            onShowHint = onShowHint,
            colors = colors
        )
    }
}

@Composable
internal fun CardReorderAnimationSyncBlock(
    theme: ThemeConfig,
    repository: MinusOneRepository,
    scopeKey: Any = Unit,
    onRequestExact: ((Int, (Int) -> Unit) -> Unit)? = null,
    onUpdateTheme: ((ThemeConfig) -> ThemeConfig) -> Unit = { repository.updateThemeConfig(it) }
) {
    val colors = GmoTheme.colors
    val onShowHint = LocalInspectorHintHandler.current
    val modules = theme.moduleAnimations
    val styleOptions = remember {
        CardReorderMotionStyle.entries.map { GmoSegmentOption(it, it.label) }
    }
    PanelModuleDurationCard(
        title = "卡片移动与换位手感",
        sliderId = "anim_card_reorder_ms",
        overrideMs = modules.cardReorderDurationMs,
        globalMs = theme.animationDurationMs,
        scopeKey = scopeKey,
        colors = colors,
        onShowHint = onShowHint,
        onRequestExact = onRequestExact,
        onChange = { ms -> onUpdateTheme { it.copy(moduleAnimations = it.moduleAnimations.copy(cardReorderDurationMs = ms)) } }
    ) {
        GmoSegmentedControl(
            options = styleOptions,
            selected = modules.cardReorderStyle,
            onSelect = { style ->
                onUpdateTheme { it.copy(moduleAnimations = it.moduleAnimations.copy(cardReorderStyle = style)) }
            },
            onShowHint = onShowHint,
            colors = colors
        )
    }
}

@Composable
private fun PanelModuleDurationCard(
    title: String,
    sliderId: String,
    overrideMs: Int,
    globalMs: Int,
    scopeKey: Any = Unit,
    colors: GmoColors,
    onShowHint: ((String) -> Unit)?,
    onRequestExact: ((Int, (Int) -> Unit) -> Unit)?,
    onChange: (Int) -> Unit,
    suppressDisposeCommit: () -> Boolean = { false },
    extraContent: (@Composable () -> Unit)? = null
) {
    val followGlobal = overrideMs < 0
    val effectiveMs = if (followGlobal) globalMs.coerceIn(0, 800) else overrideMs.coerceIn(0, 800)
    val controller = remember(scopeKey) {
        AnimationDurationDraftController(overrideMs, onChange, suppressDisposeCommit)
    }
    SideEffect { controller.syncPersisted(overrideMs, onChange, suppressDisposeCommit) }
    DisposableEffect(controller) {
        onDispose { controller.flushOnDispose() }
    }
    val displayMs = (controller.draftMs ?: effectiveMs).coerceIn(0, 800)

    GmoSectionCard(colors = colors, contentSpacing = 8.dp) {
        Row(
            modifier = Modifier.fillMaxWidth().gmoDragPeekChromeFade(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = GmoTypography.rowLabel, color = colors.textPrimary)
                Text(
                    text = formatModuleAnimationSummary(controller.draftMs ?: overrideMs, globalMs),
                    style = GmoTypography.numericValueCompact,
                    fontWeight = FontWeight.Medium,
                    color = colors.accentText
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("跟随全局", style = GmoTypography.hint, color = colors.textMuted)
                GmoCompactSwitch(
                    checked = followGlobal,
                    onCheckedChange = { follow ->
                        controller.clearDraft()
                        onChange(if (follow) FOLLOW_GLOBAL_ANIMATION_MS else globalMs.coerceIn(0, 800))
                    },
                    onShowHint = onShowHint,
                    colors = colors
                )
            }
        }
        if (extraContent != null) {
            extraContent()
        }
        if (!followGlobal) {
            GmoHairlineDivider(colors = colors)
            GmoSlimSliderRow(
                label = "自定义时长",
                sliderId = sliderId,
                value = displayMs.toFloat(),
                valueRange = 0f..800f,
                step = 10f,
                nudgeStep = 10f,
                valueText = "${displayMs}ms",
                dragPeekEnabled = false,
                onValueChange = { raw -> controller.updateDraft(raw.roundToInt()) },
                onValueChangeFinished = { controller.commitDraft() },
                onValueChangeCancelled = { controller.clearDraft() },
                onDragActiveChange = { active -> controller.setDragging(active) },
                onValueClick = onRequestExact?.let { req -> { req(displayMs, onChange) } },
                onShowHint = onShowHint,
                colors = colors
            )
        }
    }
}

@Composable
private fun <T> PanelChipGrid(
    options: List<T>,
    selected: T,
    columns: Int,
    colors: GmoColors,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().gmoDragPeekChromeFade(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        options.chunked(columns).forEach { rowItems ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowItems.forEach { item ->
                    val isSelected = item == selected
                    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
                    val ringMod = if (isSelected) Modifier.border(1.dp, colors.accentRing, shape) else Modifier
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 34.dp)
                            .clip(shape)
                            .background(if (isSelected) colors.accentSoft else colors.surfaceWell)
                            .then(ringMod)
                            .clickable { onSelect(item) }
                            .padding(horizontal = 6.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = labelOf(item),
                            fontSize = 11.5.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isSelected) colors.accentText else colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                repeat(columns - rowItems.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
