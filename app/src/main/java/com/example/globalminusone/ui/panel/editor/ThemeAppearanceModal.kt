package com.example.globalminusone.ui.panel.editor

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.core.color.isDarkSurfaceRgb
import com.example.globalminusone.data.LayoutMutationResult
import com.example.globalminusone.data.MAX_CARD_SPACING_DP
import com.example.globalminusone.data.MIN_CARD_SPACING_DP
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.ThemeConfig
import com.example.globalminusone.data.operations.RepositoryStateOperations
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.resolveSubPanelTheme
import com.example.globalminusone.data.policy.applyGlobalCardBgAlpha
import com.example.globalminusone.data.policy.applyGlobalCardBgColor
import com.example.globalminusone.data.policy.derivePageGridMetrics
import com.example.globalminusone.data.state.PanelThemeModalSlice
import com.example.globalminusone.data.style.DarkOverlayChromeTokens
import com.example.globalminusone.data.style.GmoAccentPreset
import com.example.globalminusone.data.style.LightOverlayChromeTokens
import com.example.globalminusone.data.style.resolveGmoAccentTokens
import com.example.globalminusone.data.updateSubPanelTheme
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.CardBgColorPicker
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.currentPanelOverlayTokens
import com.example.globalminusone.ui.panel.shell.InspectorSheetConfig
import com.example.globalminusone.ui.panel.shell.InspectorSheetContainer
import com.example.globalminusone.ui.panel.shell.LocalInspectorHintHandler
import com.example.globalminusone.ui.shared.GmoCollapsibleSummaryCard
import com.example.globalminusone.ui.shared.GmoCompactSwitch
import com.example.globalminusone.ui.shared.GmoFooterBar
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.GmoHorizontalPresetRail
import com.example.globalminusone.ui.shared.GmoPresetChipItem
import com.example.globalminusone.ui.shared.GmoSectionCaption
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.GmoSegmentOption
import com.example.globalminusone.ui.shared.GmoSegmentedControl
import com.example.globalminusone.ui.shared.GmoSlimSliderRow
import com.example.globalminusone.ui.shared.GmoTabItem
import com.example.globalminusone.ui.shared.GmoUnderlineTabBar
import com.example.globalminusone.ui.shared.clickableWithHint
import com.example.globalminusone.ui.shared.gmoDragPeekChromeFade
import kotlin.math.roundToInt

private val THEME_MODAL_TABS = listOf(
    GmoTabItem("面板", "调整当前页面排版、网格参数与面板位置大小"),
    GmoTabItem("背景", "快速切换亮暗/半透预设、背景遮罩与底框透明度"),
    GmoTabItem("卡片", "调节卡片底色、圆角、间距与全局文字透明度"),
    GmoTabItem("动效", "按模块微调展开、翻页与弹窗转场动画时长")
)

private enum class AppearanceQuickPreset(
    val label: String,
    val dark: Boolean,
    val cardAlpha: Int,
    val panelAlpha: Int,
    val swatchColor: Color,
    val hint: String
) {
    PURE_LIGHT("亮色卡片", false, 100, 0, Color(0xFFFFFFFF), "纯白亮色实底卡片，无面板底框"),
    PURE_DARK("暗色卡片", true, 100, 0, Color(0xFF26262A), "暖炭哑光实底卡片，护眼低反光"),
    GLASS_LIGHT("半透亮色", false, 75, 0, Color(0xFFDCE3EE), "半透明轻雾亮色卡片，通透感更强"),
    GLASS_DARK("半透暗色", true, 72, 0, Color(0xFF3E3E44), "半透明暖炭卡片，兼顾壁纸透视"),
    ZERO_BG("全透明无底", true, 0, 0, Color(0xFF76767F), "彻底隐藏卡片与面板底色，仅保留内容")
}

private enum class MaskShadeMode { DARK, LIGHT }
private enum class PanelFrameMode { TRANSPARENT, LIGHT, DARK }
private enum class DockFrameMode { FOLLOW, TRANSPARENT, LIGHT, DARK }

@Immutable
private data class ThemeExactNumericTarget(
    val label: String,
    val value: Int,
    val minimum: Int,
    val maximum: Int,
    val onApply: (Int) -> Unit
)

@Immutable
internal data class ThemeAppearanceUndoSnapshot(
    val theme: ThemeConfig,
    val pageSnapshot: PageConfig? = null
)

internal sealed interface ThemeAppearanceScope {
    data object Root : ThemeAppearanceScope
    data class SubPanel(val config: SubPanelConfig) : ThemeAppearanceScope
    data class MissingSubPanel(val requestedId: String) : ThemeAppearanceScope
}

/**
 * Resolves the active appearance scope strictly fail-closed:
 * when [activeSubPanelId] is non-null and missing from [subPanels], returns [ThemeAppearanceScope.MissingSubPanel]
 * rather than falling back to [ThemeAppearanceScope.Root].
 */
internal fun resolveThemeAppearanceScope(
    activeSubPanelId: String?,
    subPanels: List<SubPanelConfig>
): ThemeAppearanceScope {
    if (activeSubPanelId == null) return ThemeAppearanceScope.Root
    val found = subPanels.firstOrNull { it.id == activeSubPanelId }
    return if (found != null) ThemeAppearanceScope.SubPanel(found)
    else ThemeAppearanceScope.MissingSubPanel(activeSubPanelId)
}

/**
 * Resolves the only page ID allowed to be edited inside [ThemeAppearanceModal].
 * When editing an isolated sub-panel (`targetSubPanelId != null`), never falls back to a root main-panel page.
 */
internal fun resolveThemeAppearanceTargetPageId(
    pages: List<PageConfig>,
    currentPageIndex: Int,
    targetSubPanelId: String?,
    lockedTargetPageId: String? = null
): String {
    val expectedScope = targetSubPanelId.orEmpty()
    if (!lockedTargetPageId.isNullOrBlank()) {
        return pages.firstOrNull { it.id == lockedTargetPageId && it.subPanelId == expectedScope }?.id.orEmpty()
    }
    val candidate = pages.getOrNull(currentPageIndex)
    if (candidate != null && candidate.subPanelId == expectedScope) return candidate.id
    return pages.firstOrNull { it.subPanelId == expectedScope }?.id.orEmpty()
}

@Composable
fun ThemeAppearanceModal(
    currentPageIndex: Int,
    slice: PanelThemeModalSlice,
    repository: MinusOneRepository,
    initialSection: String = "",
    activeSubPanelId: String? = null,
    lockedTargetPageId: String? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = resolveThemeAppearanceScope(activeSubPanelId, slice.subPanels)
    if (scope is ThemeAppearanceScope.MissingSubPanel) {
        val latestDismiss by rememberUpdatedState(onDismiss)
        LaunchedEffect(scope.requestedId) {
            Toast.makeText(context, "目标子面板已不存在，已关闭外观设置", Toast.LENGTH_SHORT).show()
            latestDismiss()
        }
        return
    }
    val targetSubPanel = (scope as? ThemeAppearanceScope.SubPanel)?.config
    val expectedScopeId = activeSubPanelId
    val originalPageId = remember(repository, expectedScopeId, lockedTargetPageId) {
        resolveThemeAppearanceTargetPageId(
            pages = repository.state.value.pages,
            currentPageIndex = currentPageIndex,
            targetSubPanelId = expectedScopeId,
            lockedTargetPageId = lockedTargetPageId
        )
    }
    if (!lockedTargetPageId.isNullOrBlank() && originalPageId.isEmpty()) {
        val latestDismiss by rememberUpdatedState(onDismiss)
        LaunchedEffect(lockedTargetPageId, expectedScopeId) {
            Toast.makeText(context, "目标页面已不存在，已关闭外观设置", Toast.LENGTH_SHORT).show()
            latestDismiss()
        }
        return
    }
    val resolvedPageIndex = if (originalPageId.isEmpty()) -1 else slice.pages.indexOfFirst {
        it.id == originalPageId && it.subPanelId == expectedScopeId.orEmpty()
    }
    val currentPage = slice.pages.getOrNull(resolvedPageIndex)
    fun reportLayoutResult(result: LayoutMutationResult) {
        if (result != LayoutMutationResult.APPLIED) {
            Toast.makeText(
                context,
                if (result == LayoutMutationResult.TARGET_CHANGED) "页面已变化或布局已锁定" else "更改未应用，请重试",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    val palette = LocalPanelPalette.current
    val tokens = currentPanelOverlayTokens(palette)
    val defaultSection = remember(initialSection) { normalizeThemeAppearanceTab(initialSection) }
    var section by remember(initialSection) { mutableStateOf(defaultSection) }
    val scopeKey = activeSubPanelId ?: "root"
    var exactTarget by remember(scopeKey) { mutableStateOf<ThemeExactNumericTarget?>(null) }

    val theme = targetSubPanel?.let { resolveSubPanelTheme(slice.themeConfig, it) } ?: slice.themeConfig
    val latestTheme by rememberUpdatedState(theme)
    val latestPage by rememberUpdatedState(currentPage)
    val undoStack = rememberSessionUndoStack<ThemeAppearanceUndoSnapshot>(key = scopeKey)

    PropertyModalBack {
        if (exactTarget != null) exactTarget = null else onDismiss()
    }

    val lastWriteFailToastMs = remember(scopeKey) { LongArray(1) }
    fun reportThemeWriteFailure(label: String) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastWriteFailToastMs[0] >= 1200L) {
            lastWriteFailToastMs[0] = now
            Toast.makeText(context, "${label}失败，请检查布局锁定状态后重试", Toast.LENGTH_SHORT).show()
        }
    }
    val rawUpdateTheme: ((ThemeConfig) -> ThemeConfig) -> Boolean = { fn ->
        if (activeSubPanelId != null) repository.updateSubPanelTheme(activeSubPanelId, fn)
        else repository.updateThemeConfig(fn)
    }
    val currentSnapshot: () -> ThemeAppearanceUndoSnapshot = {
        ThemeAppearanceUndoSnapshot(theme = latestTheme, pageSnapshot = latestPage)
    }
    val commitTheme: ((ThemeConfig) -> ThemeConfig) -> Unit = { fn ->
        val before = currentSnapshot()
        val nextTheme = fn(before.theme)
        if (nextTheme != before.theme) {
            if (rawUpdateTheme(fn)) {
                undoStack.recordMutation(before, before.copy(theme = nextTheme))
            } else {
                reportThemeWriteFailure("保存外观设置")
            }
        }
    }
    val runPageMutationWithUndo: (() -> Boolean) -> Unit = { mutate ->
        val before = currentSnapshot()
        if (mutate()) {
            val afterPage = repository.state.value.pages.firstOrNull {
                it.id == originalPageId && it.subPanelId == expectedScopeId.orEmpty()
            }
            if (afterPage != before.pageSnapshot) {
                undoStack.recordDiscreteMutation(before, before.copy(pageSnapshot = afterPage))
            }
        }
    }
    val applyPreset: (AppearanceQuickPreset) -> Unit = { preset ->
        val before = currentSnapshot()
        val nextTheme = RepositoryStateOperations.lightDarkPresetTheme(before.theme, preset.dark, preset.cardAlpha, preset.panelAlpha)
        if (nextTheme != before.theme) {
            val applied = rawUpdateTheme {
                RepositoryStateOperations.lightDarkPresetTheme(it, preset.dark, preset.cardAlpha, preset.panelAlpha)
            }
            if (applied) {
                undoStack.recordDiscreteMutation(before, before.copy(theme = nextTheme))
            } else {
                reportThemeWriteFailure("应用外观预设")
            }
        }
    }
    val onSliderDragActive: (Boolean) -> Unit = { active ->
        if (active) undoStack.beginGesture(currentSnapshot()) else undoStack.endGesture(currentSnapshot())
    }
    val applyRestoredSnapshot: (ThemeAppearanceUndoSnapshot) -> Boolean = { restored ->
        val needTheme = restored.theme != latestTheme
        val snapPage = restored.pageSnapshot?.takeIf {
            it != latestPage && it.subPanelId == expectedScopeId.orEmpty()
        }
        if (!needTheme && snapPage == null) {
            true
        } else {
            repository.restoreThemeAndPageSnapshot(
                subPanelId = activeSubPanelId,
                theme = if (needTheme) restored.theme else null,
                pageSnapshot = snapPage
            )
        }
    }
    val onUndo: () -> Unit = {
        if (!undoStack.undoIfApplied(currentSnapshot(), applyRestoredSnapshot) && undoStack.canUndo) {
            Toast.makeText(context, "撤销更改失败，请检查布局锁定状态", Toast.LENGTH_SHORT).show()
        }
    }
    val onRedo: () -> Unit = {
        if (!undoStack.redoIfApplied(currentSnapshot(), applyRestoredSnapshot) && undoStack.canRedo) {
            Toast.makeText(context, "重做更改失败，请检查布局锁定状态", Toast.LENGTH_SHORT).show()
        }
    }

    InspectorSheetContainer(
        config = InspectorSheetConfig(
            title = if (targetSubPanel != null) "独立面板外观 · ${targetSubPanel.name}" else "全局外观与面板",
            subtitle = if (targetSubPanel != null) "独立面板外观，互不干扰" else "拖动滑条实时透视画布",
            peekLabel = "正在预览面板外观 · 点击恢复编辑"
        ),
        accent = tokens.accent,
        tokens = tokens,
        onDismiss = onDismiss
    ) {
        val onShowHint = LocalInspectorHintHandler.current
        val selectedIndex = THEME_MODAL_TABS.indexOfFirst { it.label == section }.coerceAtLeast(0)
        Column(modifier = Modifier.weight(1f, fill = false)) {
            GmoUnderlineTabBar(
                tabs = THEME_MODAL_TABS,
                selectedIndex = selectedIndex,
                onSelect = { idx -> section = THEME_MODAL_TABS[idx].label },
                onShowHint = onShowHint
            )
            Spacer(modifier = Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(key(section) { rememberScrollState() }),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ThemeAppearanceTabContent(
                    section = section,
                    initialSection = initialSection,
                    scopeKey = scopeKey,
                    currentPage = currentPage,
                    originalPageId = originalPageId,
                    resolvedPageIndex = resolvedPageIndex,
                    theme = theme,
                    repository = repository,
                    onUpdateTheme = commitTheme,
                    onRunPageMutation = runPageMutationWithUndo,
                    onApplyPreset = applyPreset,
                    onSliderDragActive = onSliderDragActive,
                    onRequestExactInput = { exactTarget = it },
                    onReportLayoutResult = ::reportLayoutResult,
                    onShowHint = onShowHint
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            if (slice.editMode) {
                Text(
                    text = "预览中 · 退出编辑时统一保存或放弃",
                    color = GmoTheme.colors.textMuted,
                    style = GmoTypography.hint,
                    modifier = Modifier
                        .gmoDragPeekChromeFade()
                        .padding(start = 4.dp, bottom = 6.dp)
                )
            }
            GmoFooterBar(
                primaryLabel = if (slice.editMode) "返回编辑" else "完成",
                onPrimaryClick = onDismiss,
                secondaryLabel = "撤销",
                onSecondaryClick = onUndo,
                secondaryEnabled = undoStack.canUndo,
                secondaryHint = "撤销最近一步外观、布局或网格修改（最多保留 20 步）",
                onShowHint = onShowHint,
                leadingExtra = if (undoStack.canRedo) ({
                    val redoClickMod = if (onShowHint != null) {
                        Modifier.clickableWithHint(
                            hint = "恢复刚才撤销的外观或布局修改",
                            onShowHint = onShowHint,
                            onClick = onRedo
                        )
                    } else {
                        Modifier.clickable(onClick = onRedo)
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(GmoTheme.colors.surfaceControl)
                            .then(redoClickMod)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("重做", style = GmoTypography.ctaLabel, color = GmoTheme.colors.textPrimary, maxLines = 1)
                    }
                }) else null
            )
        }
    }

    exactTarget?.let { target ->
        ExactNumberInput(
            label = target.label,
            value = target.value,
            minimum = target.minimum,
            maximum = target.maximum,
            onCommit = { entered -> target.onApply(entered) },
            onDismiss = { exactTarget = null }
        )
    }
}

@Composable
private fun ThemeAppearanceTabContent(
    section: String,
    initialSection: String,
    scopeKey: String,
    currentPage: PageConfig?,
    originalPageId: String,
    resolvedPageIndex: Int,
    theme: ThemeConfig,
    repository: MinusOneRepository,
    onUpdateTheme: ((ThemeConfig) -> ThemeConfig) -> Unit,
    onRunPageMutation: (() -> Boolean) -> Unit,
    onApplyPreset: (AppearanceQuickPreset) -> Unit,
    onSliderDragActive: (Boolean) -> Unit,
    onRequestExactInput: (ThemeExactNumericTarget) -> Unit,
    onReportLayoutResult: (LayoutMutationResult) -> Unit,
    onShowHint: ((String) -> Unit)?
) {
    when (section) {
        "面板" -> ThemePanelLayoutSection(
            currentPage = currentPage,
            originalPageId = originalPageId,
            resolvedPageIndex = resolvedPageIndex,
            theme = theme,
            repository = repository,
            expandGeometryInitially = shouldExpandThemeGeometryInitially(initialSection),
            onUpdateTheme = onUpdateTheme,
            onRunPageMutation = onRunPageMutation,
            onSliderDragActive = onSliderDragActive,
            onRequestExactInput = onRequestExactInput,
            onReportLayoutResult = onReportLayoutResult,
            onShowHint = onShowHint
        )
        "背景" -> {
            ThemeBackgroundSection(
                theme = theme,
                onUpdateTheme = onUpdateTheme,
                onApplyPreset = onApplyPreset,
                onSliderDragActive = onSliderDragActive,
                onRequestExactInput = onRequestExactInput,
                onShowHint = onShowHint
            )
            ThemeDockAppearanceSection(
                theme = theme,
                onUpdateTheme = onUpdateTheme,
                onSliderDragActive = onSliderDragActive,
                onRequestExactInput = onRequestExactInput,
                onShowHint = onShowHint
            )
        }
        "卡片" -> {
            ThemeCardAppearanceSection(
                theme = theme,
                onUpdateTheme = onUpdateTheme,
                onSliderDragActive = onSliderDragActive,
                onRequestExactInput = onRequestExactInput,
                onShowHint = onShowHint
            )
            ThemeTypographySection(
                theme = theme,
                onUpdateTheme = onUpdateTheme,
                onSliderDragActive = onSliderDragActive,
                onRequestExactInput = onRequestExactInput,
                onShowHint = onShowHint
            )
        }
        "动效" -> ThemeTransitionSection(theme, repository, scopeKey, onUpdateTheme)
    }
}

@Composable
private fun ThemePanelLayoutSection(
    currentPage: PageConfig?,
    originalPageId: String,
    resolvedPageIndex: Int,
    theme: ThemeConfig,
    repository: MinusOneRepository,
    expandGeometryInitially: Boolean = false,
    onUpdateTheme: ((ThemeConfig) -> ThemeConfig) -> Unit,
    onRunPageMutation: (() -> Boolean) -> Unit,
    onSliderDragActive: (Boolean) -> Unit,
    onRequestExactInput: (ThemeExactNumericTarget) -> Unit,
    onReportLayoutResult: (LayoutMutationResult) -> Unit,
    onShowHint: ((String) -> Unit)?
) {
    val colors = GmoTheme.colors
    val currentLayout = currentPage?.layoutType ?: PageLayoutType.FREE
    var geometryExpanded by remember(expandGeometryInitially) { mutableStateOf(expandGeometryInitially) }

    if (currentPage != null && resolvedPageIndex >= 0 && originalPageId.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GmoSectionCaption(title = "当前页面排版")
            GmoSectionCard(contentSpacing = 8.dp) {
                GmoSegmentedControl(
                    options = listOf(
                        GmoSegmentOption(PageLayoutType.LINEAR, "线性布局", "单列纵向排布，适合大卡片与信息流"),
                        GmoSegmentOption(PageLayoutType.GRID, "网格布局", "按固定列数自动整齐排布图标与卡片"),
                        GmoSegmentOption(PageLayoutType.FREE, "自由布局", "任意拖放卡片位置并独立调整宽高")
                    ),
                    selected = currentLayout,
                    onSelect = { mode ->
                        if (currentLayout != mode) {
                            onRunPageMutation {
                                val res = repository.trySetPageLayoutType(originalPageId, mode)
                                onReportLayoutResult(res)
                                res == LayoutMutationResult.APPLIED
                            }
                        }
                    },
                    onShowHint = onShowHint
                )
            }
        }
    }

    if (currentLayout == PageLayoutType.GRID && currentPage != null && resolvedPageIndex >= 0) {
        ThemePageGridSection(
            currentPage = currentPage,
            originalPageId = originalPageId,
            repository = repository,
            onRunPageMutation = onRunPageMutation,
            onReportLayoutResult = onReportLayoutResult,
            onShowHint = onShowHint
        )
    } else if (currentLayout == PageLayoutType.LINEAR && currentPage != null) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GmoSectionCaption(title = "线性间距")
            GmoSectionCard {
                GmoSlimSliderRow(
                    label = "线性卡片间距",
                    sliderId = "theme_linear_card_spacing",
                    value = theme.cardSpacingDp.coerceIn(MIN_CARD_SPACING_DP, MAX_CARD_SPACING_DP).toFloat(),
                    valueRange = MIN_CARD_SPACING_DP.toFloat()..MAX_CARD_SPACING_DP.toFloat(),
                    valueText = "${theme.cardSpacingDp}dp",
                    onValueChange = { v -> onUpdateTheme { it.copy(cardSpacingDp = v.roundToInt()) } },
                    onValueClick = {
                        onRequestExactInput(
                            ThemeExactNumericTarget(
                                label = "线性卡片间距 (dp)",
                                value = theme.cardSpacingDp,
                                minimum = MIN_CARD_SPACING_DP,
                                maximum = MAX_CARD_SPACING_DP,
                                onApply = { v -> onUpdateTheme { it.copy(cardSpacingDp = v) } }
                            )
                        )
                    },
                    onDragActiveChange = onSliderDragActive,
                    onShowHint = onShowHint
                )
            }
        }
    }

    val geomSummary = "宽 ${theme.panelWidthPercent}% · 高 ${theme.panelHeightPercent}% · " +
        "离边 ${theme.panelHorizontalOffsetPercent}% · 纵向 ${theme.panelVerticalPositionPercent}%"
    GmoCollapsibleSummaryCard(
        title = "位置与大小",
        summary = geomSummary,
        expanded = geometryExpanded,
        onToggleExpanded = { geometryExpanded = !geometryExpanded },
        hint = "展开精确调整负一屏宽高、离边距离、纵向位置与状态栏覆盖",
        onShowHint = onShowHint
    ) {
        ThemeCollapsibleGeometryBody(
            theme = theme,
            onUpdateTheme = onUpdateTheme,
            onSliderDragActive = onSliderDragActive,
            onRequestExactInput = onRequestExactInput,
            onShowHint = onShowHint
        )
    }

    Text(
        text = "触发距离、振动与自动收起可在「应用设置 → 触发」中调整",
        color = colors.textMuted,
        style = GmoTypography.hint,
        modifier = Modifier
            .gmoDragPeekChromeFade()
            .padding(horizontal = 4.dp)
    )
}

@Composable
private fun ThemePageGridSection(
    currentPage: PageConfig,
    originalPageId: String,
    repository: MinusOneRepository,
    onRunPageMutation: (() -> Boolean) -> Unit,
    onReportLayoutResult: (LayoutMutationResult) -> Unit,
    onShowHint: ((String) -> Unit)?
) {
    val colors = GmoTheme.colors
    val derivedRowGap = derivePageGridMetrics(
        repository.estimatedPageGridWidthDp(),
        currentPage.gridItemSizeDp,
        currentPage.gridItemGapDp,
        columnCount = currentPage.gridColumnCount,
        iconSizeDp = currentPage.gridIconSizeDp,
        rowGapDp = currentPage.gridRowGapDp
    ).rowGapDp
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(
            title = "网格参数",
            trailing = {
                val onCompact = {
                    onRunPageMutation {
                        val res = repository.tryCompactPageGridPlacements(originalPageId)
                        onReportLayoutResult(res)
                        res == LayoutMutationResult.APPLIED
                    }
                }
                val clickMod = if (onShowHint != null) {
                    Modifier.clickableWithHint(
                        hint = "清除空白格，按当前列数重新紧凑排齐全部组件",
                        onShowHint = onShowHint,
                        onClick = onCompact
                    )
                } else {
                    Modifier.clickable(onClick = onCompact)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.accentSoft)
                        .then(clickMod)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "紧凑对齐",
                        color = colors.accentText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        )
        GmoSectionCard {
            GridDimensionControls(
                columnCount = currentPage.gridColumnCount,
                iconSizeDp = currentPage.gridIconSizeDp,
                gapDp = currentPage.gridItemGapDp,
                onColumns = {
                    onRunPageMutation {
                        val res = repository.tryFitPageGridColumnCount(originalPageId, it, repository.estimatedPageGridWidthDp())
                        onReportLayoutResult(res)
                        res == LayoutMutationResult.APPLIED
                    }
                },
                onIconSize = {
                    onRunPageMutation {
                        val res = repository.tryUpdatePageGridStyle(originalPageId, iconSizeDp = it)
                        onReportLayoutResult(res)
                        res == LayoutMutationResult.APPLIED
                    }
                },
                onGap = {
                    onRunPageMutation {
                        val res = repository.tryUpdatePageGridStyle(originalPageId, itemGapDp = it)
                        onReportLayoutResult(res)
                        res == LayoutMutationResult.APPLIED
                    }
                },
                rowGapDp = derivedRowGap,
                onRowGap = {
                    onRunPageMutation {
                        val res = repository.tryUpdatePageGridStyle(originalPageId, rowGapDp = it)
                        onReportLayoutResult(res)
                        res == LayoutMutationResult.APPLIED
                    }
                },
                rowCount = currentPage.gridRowCount,
                autoRows = currentPage.gridAutoRows,
                onRowCount = { count ->
                    onRunPageMutation {
                        val res = repository.tryUpdatePageGridStyle(originalPageId, rowCount = count, autoRows = count <= 0)
                        onReportLayoutResult(res)
                        res == LayoutMutationResult.APPLIED
                    }
                },
                onAutoRows = { auto ->
                    onRunPageMutation {
                        val res = repository.tryUpdatePageGridStyle(originalPageId, rowCount = if (auto) 0 else 4, autoRows = auto)
                        onReportLayoutResult(res)
                        res == LayoutMutationResult.APPLIED
                    }
                }
            )
        }
    }
}

@Composable
private fun ThemeCollapsibleGeometryBody(
    theme: ThemeConfig,
    onUpdateTheme: ((ThemeConfig) -> ThemeConfig) -> Unit,
    onSliderDragActive: (Boolean) -> Unit,
    onRequestExactInput: (ThemeExactNumericTarget) -> Unit,
    onShowHint: ((String) -> Unit)?
) {
    GmoSlimSliderRow(
        label = "负一屏宽度",
        sliderId = "theme_geom_width",
        value = theme.panelWidthPercent.toFloat(),
        valueRange = 30f..100f,
        valueText = "${theme.panelWidthPercent}%",
        onValueChange = { v -> onUpdateTheme { it.copy(panelWidthPercent = v.roundToInt()) } },
        onValueClick = {
            onRequestExactInput(
                ThemeExactNumericTarget("负一屏宽度 (%)", theme.panelWidthPercent, 30, 100) { v ->
                    onUpdateTheme { it.copy(panelWidthPercent = v) }
                }
            )
        },
        onDragActiveChange = onSliderDragActive,
        onShowHint = onShowHint
    )
    GmoSlimSliderRow(
        label = "负一屏高度",
        sliderId = "theme_geom_height",
        value = theme.panelHeightPercent.toFloat(),
        valueRange = 30f..100f,
        valueText = "${theme.panelHeightPercent}%",
        onValueChange = { v -> onUpdateTheme { it.copy(panelHeightPercent = v.roundToInt()) } },
        onValueClick = {
            onRequestExactInput(
                ThemeExactNumericTarget("负一屏高度 (%)", theme.panelHeightPercent, 30, 100) { v ->
                    onUpdateTheme { it.copy(panelHeightPercent = v) }
                }
            )
        },
        onDragActiveChange = onSliderDragActive,
        onShowHint = onShowHint
    )
    GmoSlimSliderRow(
        label = "离边缘位置",
        sliderId = "theme_geom_offset",
        value = theme.panelHorizontalOffsetPercent.toFloat(),
        valueRange = 0f..100f,
        valueText = "${theme.panelHorizontalOffsetPercent}%",
        onValueChange = { v -> onUpdateTheme { it.copy(panelHorizontalOffsetPercent = v.roundToInt()) } },
        onValueClick = {
            onRequestExactInput(
                ThemeExactNumericTarget("离边缘位置 (%)", theme.panelHorizontalOffsetPercent, 0, 100) { v ->
                    onUpdateTheme { it.copy(panelHorizontalOffsetPercent = v) }
                }
            )
        },
        onDragActiveChange = onSliderDragActive,
        onShowHint = onShowHint
    )
    GmoSlimSliderRow(
        label = "垂直位置",
        sliderId = "theme_geom_vertical",
        value = theme.panelVerticalPositionPercent.toFloat(),
        valueRange = 0f..100f,
        valueText = "${theme.panelVerticalPositionPercent}%",
        onValueChange = { v -> onUpdateTheme { it.copy(panelVerticalPositionPercent = v.roundToInt()) } },
        onValueClick = {
            onRequestExactInput(
                ThemeExactNumericTarget("垂直位置 (%)", theme.panelVerticalPositionPercent, 0, 100) { v ->
                    onUpdateTheme { it.copy(panelVerticalPositionPercent = v) }
                }
            )
        },
        onDragActiveChange = onSliderDragActive,
        onShowHint = onShowHint
    )
    GmoHairlineDivider()
    ThemeSwitchRow(
        label = "覆盖状态栏区域",
        checked = theme.coverStatusBar,
        hint = "开启后面板可延伸至顶部状态栏区域",
        onCheckedChange = { value -> onUpdateTheme { it.copy(coverStatusBar = value) } },
        onShowHint = onShowHint
    )
}

@Composable
private fun ThemeBackgroundSection(
    theme: ThemeConfig,
    onUpdateTheme: ((ThemeConfig) -> ThemeConfig) -> Unit,
    onApplyPreset: (AppearanceQuickPreset) -> Unit,
    onSliderDragActive: (Boolean) -> Unit,
    onRequestExactInput: (ThemeExactNumericTarget) -> Unit,
    onShowHint: ((String) -> Unit)?
) {
    val selectedPreset = resolveActiveAppearancePreset(theme)
    val presetItems = remember {
        AppearanceQuickPreset.entries.map {
            GmoPresetChipItem(value = it, label = it.label, swatchColor = it.swatchColor, hint = it.hint)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "外观预设")
        GmoSectionCard {
            ThemeSwitchRow(
                label = "面板跟随系统深色模式",
                checked = theme.followSystemDark,
                hint = "开启后随系统深浅色自动切换面板明暗",
                onCheckedChange = { value -> onUpdateTheme { it.copy(followSystemDark = value) } },
                onShowHint = onShowHint
            )
            GmoHairlineDivider()
            GmoHorizontalPresetRail(
                items = presetItems,
                selected = selectedPreset,
                onSelect = onApplyPreset,
                onShowHint = onShowHint
            )
        }
    }

    val maskMode = if (isDarkSurfaceRgb(theme.maskColorHex)) MaskShadeMode.DARK else MaskShadeMode.LIGHT
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "背景遮罩与模糊")
        GmoSectionCard {
            GmoSegmentedControl(
                options = listOf(
                    GmoSegmentOption(MaskShadeMode.DARK, "暗色遮罩", "呼出时压暗下层桌面内容"),
                    GmoSegmentOption(MaskShadeMode.LIGHT, "亮色雾化", "呼出时叠加浅色轻雾背景")
                ),
                selected = maskMode,
                onSelect = { mode ->
                    val hex = if (mode == MaskShadeMode.DARK) 0xFF000000L else LightOverlayChromeTokens.sheetBgArgb
                    onUpdateTheme { it.copy(maskColorHex = hex) }
                },
                onShowHint = onShowHint
            )
            GmoSlimSliderRow(
                label = "遮罩不透明度",
                sliderId = "theme_mask_alpha",
                value = theme.maskAlphaPercent.toFloat(),
                valueRange = 0f..95f,
                valueText = "${theme.maskAlphaPercent}%",
                onValueChange = { v -> onUpdateTheme { it.copy(maskAlphaPercent = v.roundToInt()) } },
                onValueClick = {
                    onRequestExactInput(
                        ThemeExactNumericTarget("遮罩不透明度 (%)", theme.maskAlphaPercent, 0, 95) { v ->
                            onUpdateTheme { it.copy(maskAlphaPercent = v) }
                        }
                    )
                },
                onDragActiveChange = onSliderDragActive,
                onShowHint = onShowHint
            )
            GmoSlimSliderRow(
                label = "高斯模糊半径",
                sliderId = "theme_blur_radius",
                value = theme.backgroundBlurRadius.coerceIn(0, 50).toFloat(),
                valueRange = 0f..50f,
                valueText = "${theme.backgroundBlurRadius}dp",
                onValueChange = { v -> onUpdateTheme { it.copy(backgroundBlurRadius = v.roundToInt()) } },
                onValueClick = {
                    onRequestExactInput(
                        ThemeExactNumericTarget("高斯模糊半径 (dp)", theme.backgroundBlurRadius, 0, 50) { v ->
                            onUpdateTheme { it.copy(backgroundBlurRadius = v) }
                        }
                    )
                },
                onDragActiveChange = onSliderDragActive,
                onShowHint = onShowHint
            )
        }
    }

    val panelFrameMode = when {
        theme.panelBgAlphaPercent == 0 -> PanelFrameMode.TRANSPARENT
        isDarkSurfaceRgb(theme.panelBgColorHex) -> PanelFrameMode.DARK
        else -> PanelFrameMode.LIGHT
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "面板底框")
        GmoSectionCard {
            GmoSegmentedControl(
                options = listOf(
                    GmoSegmentOption(PanelFrameMode.TRANSPARENT, "透明无底", "完全隐去面板整体底框"),
                    GmoSegmentOption(PanelFrameMode.LIGHT, "亮色底框", "为整块负一屏添加浅色底框"),
                    GmoSegmentOption(PanelFrameMode.DARK, "暗色底框", "为整块负一屏添加深炭色底框")
                ),
                selected = panelFrameMode,
                onSelect = { mode ->
                    onUpdateTheme { cur ->
                        val fallbackAlpha = if (cur.panelBgAlphaPercent == 0) 85 else cur.panelBgAlphaPercent
                        when (mode) {
                            PanelFrameMode.TRANSPARENT -> cur.copy(panelBgAlphaPercent = 0)
                            PanelFrameMode.LIGHT -> cur.copy(panelBgColorHex = LightOverlayChromeTokens.sheetBgArgb, panelBgAlphaPercent = fallbackAlpha)
                            PanelFrameMode.DARK -> cur.copy(panelBgColorHex = DarkOverlayChromeTokens.sheetBgArgb, panelBgAlphaPercent = fallbackAlpha)
                        }
                    }
                },
                onShowHint = onShowHint
            )
            GmoSlimSliderRow(
                label = "底框不透明度",
                sliderId = "theme_panel_bg_alpha",
                value = theme.panelBgAlphaPercent.toFloat(),
                valueRange = 0f..100f,
                valueText = "${theme.panelBgAlphaPercent}%",
                onValueChange = { v ->
                    onUpdateTheme {
                        val defaultHex = if ((it.panelBgColorHex and 0x00FFFFFFL) == 0L) {
                            if (it.isDarkMode) DarkOverlayChromeTokens.sheetBgArgb else LightOverlayChromeTokens.sheetBgArgb
                        } else it.panelBgColorHex
                        it.copy(panelBgColorHex = defaultHex, panelBgAlphaPercent = v.roundToInt())
                    }
                },
                onValueClick = {
                    onRequestExactInput(
                        ThemeExactNumericTarget("底框不透明度 (%)", theme.panelBgAlphaPercent, 0, 100) { v ->
                            onUpdateTheme {
                                val defaultHex = if ((it.panelBgColorHex and 0x00FFFFFFL) == 0L) {
                                    if (it.isDarkMode) DarkOverlayChromeTokens.sheetBgArgb else LightOverlayChromeTokens.sheetBgArgb
                                } else it.panelBgColorHex
                                it.copy(panelBgColorHex = defaultHex, panelBgAlphaPercent = v)
                            }
                        }
                    )
                },
                onDragActiveChange = onSliderDragActive,
                onShowHint = onShowHint
            )
        }
    }
}

private fun resolveActiveAppearancePreset(theme: ThemeConfig): AppearanceQuickPreset? = when {
    theme.cardBgAlphaPercent < 10 -> AppearanceQuickPreset.ZERO_BG
    !theme.isDarkMode && theme.cardBgAlphaPercent >= 95 -> AppearanceQuickPreset.PURE_LIGHT
    theme.isDarkMode && theme.cardBgAlphaPercent >= 95 -> AppearanceQuickPreset.PURE_DARK
    !theme.isDarkMode -> AppearanceQuickPreset.GLASS_LIGHT
    else -> AppearanceQuickPreset.GLASS_DARK
}

@Composable
private fun ThemeDockAppearanceSection(
    theme: ThemeConfig,
    onUpdateTheme: ((ThemeConfig) -> ThemeConfig) -> Unit,
    onSliderDragActive: (Boolean) -> Unit,
    onRequestExactInput: (ThemeExactNumericTarget) -> Unit,
    onShowHint: ((String) -> Unit)?
) {
    val dockMode = when {
        theme.dockBgAlphaPercent == 0 -> DockFrameMode.TRANSPARENT
        theme.dockBgColorHex == null -> DockFrameMode.FOLLOW
        !isDarkSurfaceRgb(theme.dockBgColorHex) -> DockFrameMode.LIGHT
        else -> DockFrameMode.DARK
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "底部工具栏底框")
        GmoSectionCard {
            GmoSegmentedControl(
                options = listOf(
                    GmoSegmentOption(DockFrameMode.FOLLOW, "跟随主题", "底部工具栏自动匹配当前面板亮暗极性"),
                    GmoSegmentOption(DockFrameMode.TRANSPARENT, "透明无底", "隐藏底部工具栏底板，仅悬浮页码与图标"),
                    GmoSegmentOption(DockFrameMode.LIGHT, "亮色", "固定雾白亮色工具栏底板"),
                    GmoSegmentOption(DockFrameMode.DARK, "暗色", "固定暖炭暗色工具栏底板")
                ),
                selected = dockMode,
                onSelect = { mode ->
                    onUpdateTheme { cur ->
                        val alpha = if (cur.dockBgAlphaPercent == 0) 94 else cur.dockBgAlphaPercent
                        when (mode) {
                            DockFrameMode.FOLLOW -> cur.copy(dockBgColorHex = null, dockBgAlphaPercent = alpha)
                            DockFrameMode.TRANSPARENT -> cur.copy(dockBgAlphaPercent = 0)
                            DockFrameMode.LIGHT -> cur.copy(dockBgColorHex = LightOverlayChromeTokens.sheetBgArgb, dockBgAlphaPercent = alpha)
                            DockFrameMode.DARK -> cur.copy(dockBgColorHex = DarkOverlayChromeTokens.sheetBgArgb, dockBgAlphaPercent = alpha)
                        }
                    }
                },
                onShowHint = onShowHint
            )
            GmoSlimSliderRow(
                label = "工具栏不透明度",
                sliderId = "theme_dock_alpha",
                value = theme.dockBgAlphaPercent.toFloat(),
                valueRange = 0f..100f,
                valueText = "${theme.dockBgAlphaPercent}%",
                onValueChange = { v -> onUpdateTheme { it.copy(dockBgAlphaPercent = v.roundToInt()) } },
                onValueClick = {
                    onRequestExactInput(
                        ThemeExactNumericTarget("工具栏不透明度 (%)", theme.dockBgAlphaPercent, 0, 100) { v ->
                            onUpdateTheme { it.copy(dockBgAlphaPercent = v) }
                        }
                    )
                },
                onDragActiveChange = onSliderDragActive,
                onShowHint = onShowHint
            )
            GmoSlimSliderRow(
                label = "工具栏圆角",
                sliderId = "theme_dock_radius",
                value = theme.dockCornerRadiusDp.toFloat(),
                valueRange = 0f..28f,
                valueText = "${theme.dockCornerRadiusDp}dp",
                onValueChange = { v -> onUpdateTheme { it.copy(dockCornerRadiusDp = v.roundToInt()) } },
                onValueClick = {
                    onRequestExactInput(
                        ThemeExactNumericTarget("工具栏圆角 (dp)", theme.dockCornerRadiusDp, 0, 28) { v ->
                            onUpdateTheme { it.copy(dockCornerRadiusDp = v) }
                        }
                    )
                },
                onDragActiveChange = onSliderDragActive,
                onShowHint = onShowHint
            )
        }
    }
}

@Composable
private fun ThemeCardAppearanceSection(
    theme: ThemeConfig,
    onUpdateTheme: ((ThemeConfig) -> ThemeConfig) -> Unit,
    onSliderDragActive: (Boolean) -> Unit,
    onRequestExactInput: (ThemeExactNumericTarget) -> Unit,
    onShowHint: ((String) -> Unit)?
) {
    val colors = GmoTheme.colors
    val effectiveCardAlpha = if (theme.cardBackground) theme.cardBgAlphaPercent else 0
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "全局卡片底色与形状")
        GmoSectionCard {
            Box(modifier = Modifier.fillMaxWidth().gmoDragPeekChromeFade()) {
                CardBgColorPicker(
                    selectedHex = theme.defaultCardBgColorHex,
                    accent = colors.accent,
                    trackColor = colors.surfaceWell,
                    textPrimary = colors.textPrimary,
                    textSecondary = colors.textSecondary,
                    onSelect = { hex ->
                        hex?.let { chosen ->
                            onUpdateTheme { applyGlobalCardBgColor(it, chosen) }
                        }
                    }
                )
            }
            GmoHairlineDivider()
            GmoSlimSliderRow(
                label = "卡片不透明度",
                sliderId = "theme_card_alpha",
                value = effectiveCardAlpha.toFloat(),
                valueRange = 0f..100f,
                valueText = "$effectiveCardAlpha%",
                onValueChange = { v -> onUpdateTheme { applyGlobalCardBgAlpha(it, v.roundToInt()) } },
                onValueClick = {
                    onRequestExactInput(
                        ThemeExactNumericTarget("卡片不透明度 (%)", effectiveCardAlpha, 0, 100) { v ->
                            onUpdateTheme { applyGlobalCardBgAlpha(it, v) }
                        }
                    )
                },
                onDragActiveChange = onSliderDragActive,
                onShowHint = onShowHint
            )
            GmoSlimSliderRow(
                label = "卡片圆角",
                sliderId = "theme_card_radius",
                value = theme.cardCornerRadiusDp.toFloat(),
                valueRange = 0f..36f,
                valueText = "${theme.cardCornerRadiusDp}dp",
                onValueChange = { v -> onUpdateTheme { it.copy(cardCornerRadiusDp = v.roundToInt()) } },
                onValueClick = {
                    onRequestExactInput(
                        ThemeExactNumericTarget("卡片圆角 (dp)", theme.cardCornerRadiusDp, 0, 36) { v ->
                            onUpdateTheme { it.copy(cardCornerRadiusDp = v) }
                        }
                    )
                },
                onDragActiveChange = onSliderDragActive,
                onShowHint = onShowHint
            )
            GmoSlimSliderRow(
                label = "线性卡片间距",
                sliderId = "theme_card_spacing",
                value = theme.cardSpacingDp.coerceIn(MIN_CARD_SPACING_DP, MAX_CARD_SPACING_DP).toFloat(),
                valueRange = MIN_CARD_SPACING_DP.toFloat()..MAX_CARD_SPACING_DP.toFloat(),
                valueText = "${theme.cardSpacingDp}dp",
                onValueChange = { v -> onUpdateTheme { it.copy(cardSpacingDp = v.roundToInt()) } },
                onValueClick = {
                    onRequestExactInput(
                        ThemeExactNumericTarget(
                            label = "线性卡片间距 (dp)",
                            value = theme.cardSpacingDp,
                            minimum = MIN_CARD_SPACING_DP,
                            maximum = MAX_CARD_SPACING_DP,
                            onApply = { v -> onUpdateTheme { it.copy(cardSpacingDp = v) } }
                        )
                    )
                },
                onDragActiveChange = onSliderDragActive,
                onShowHint = onShowHint
            )
        }
    }
}

@Composable
private fun ThemeTypographySection(
    theme: ThemeConfig,
    onUpdateTheme: ((ThemeConfig) -> ThemeConfig) -> Unit,
    onSliderDragActive: (Boolean) -> Unit,
    onRequestExactInput: (ThemeExactNumericTarget) -> Unit,
    onShowHint: ((String) -> Unit)?
) {
    val mistBlueHex = resolveGmoAccentTokens(GmoAccentPreset.MIST_BLUE, isDark = true).accentArgb
    val textColorItems = remember(mistBlueHex) {
        listOf(
            GmoPresetChipItem(LightOverlayChromeTokens.textPrimaryArgb, "深炭黑字", Color(LightOverlayChromeTokens.textPrimaryArgb)),
            GmoPresetChipItem(0xFFFFFFFFL, "纯白亮字", Color(0xFFFFFFFF)),
            GmoPresetChipItem(DarkOverlayChromeTokens.textPrimaryArgb, "柔和灰白", Color(DarkOverlayChromeTokens.textPrimaryArgb)),
            GmoPresetChipItem(mistBlueHex, "雾蓝强调", Color(mistBlueHex))
        )
    }
    val matchedHex = textColorItems.firstOrNull {
        (theme.defaultTextColorHex and 0x00FFFFFFL) == (it.value and 0x00FFFFFFL)
    }?.value
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "全局文字与标题")
        GmoSectionCard {
            GmoHorizontalPresetRail(
                items = textColorItems,
                selected = matchedHex,
                onSelect = { hex ->
                    onUpdateTheme { it.copy(defaultTextColorHex = hex, titleColorHex = hex) }
                },
                onShowHint = onShowHint
            )
            GmoHairlineDivider()
            GmoSlimSliderRow(
                label = "文字内容不透明度",
                sliderId = "theme_text_alpha",
                value = theme.textAlphaPercent.toFloat(),
                valueRange = 10f..100f,
                valueText = "${theme.textAlphaPercent}%",
                onValueChange = { v -> onUpdateTheme { it.copy(textAlphaPercent = v.roundToInt()) } },
                onValueClick = {
                    onRequestExactInput(
                        ThemeExactNumericTarget("文字内容不透明度 (%)", theme.textAlphaPercent, 10, 100) { v ->
                            onUpdateTheme { it.copy(textAlphaPercent = v) }
                        }
                    )
                },
                onDragActiveChange = onSliderDragActive,
                onShowHint = onShowHint
            )
            GmoSlimSliderRow(
                label = "卡片标题不透明度",
                sliderId = "theme_title_alpha",
                value = theme.titleAlphaPercent.toFloat(),
                valueRange = 10f..100f,
                valueText = "${theme.titleAlphaPercent}%",
                onValueChange = { v -> onUpdateTheme { it.copy(titleAlphaPercent = v.roundToInt()) } },
                onValueClick = {
                    onRequestExactInput(
                        ThemeExactNumericTarget("卡片标题不透明度 (%)", theme.titleAlphaPercent, 10, 100) { v ->
                            onUpdateTheme { it.copy(titleAlphaPercent = v) }
                        }
                    )
                },
                onDragActiveChange = onSliderDragActive,
                onShowHint = onShowHint
            )
        }
    }
}

@Composable
private fun ThemeSwitchRow(
    label: String,
    checked: Boolean,
    hint: String?,
    onCheckedChange: (Boolean) -> Unit,
    onShowHint: ((String) -> Unit)?
) {
    val colors = GmoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            style = GmoTypography.rowLabel,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f).gmoDragPeekChromeFade()
        )
        GmoCompactSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            hint = hint,
            onShowHint = onShowHint
        )
    }
}

@Composable
private fun ThemeTransitionSection(
    theme: ThemeConfig,
    repository: MinusOneRepository,
    scopeKey: String,
    onUpdateTheme: ((ThemeConfig) -> ThemeConfig) -> Unit
) {
    PanelAnimationSettingsSection(
        theme = theme,
        repository = repository,
        scopeKey = scopeKey,
        onUpdateTheme = onUpdateTheme
    )
}

internal fun normalizeThemeAppearanceTab(initialSection: String): String = when (initialSection) {
    "主题与背景", "背景" -> "背景"
    "卡片外观", "文字与标题", "卡片" -> "卡片"
    "转场动画", "动效" -> "动效"
    else -> "面板"
}

internal fun shouldExpandThemeGeometryInitially(initialSection: String): Boolean =
    initialSection == "面板尺寸与布局" || initialSection == "位置与大小"
