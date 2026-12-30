package com.example.globalminusone.ui.panel.editor

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelKind
import com.example.globalminusone.data.reconcileSubPanelPageRefs
import com.example.globalminusone.data.policy.formatRgbHexColor
import com.example.globalminusone.data.policy.parseRgbHexColor
import com.example.globalminusone.data.style.DarkOverlayChromeTokens
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.data.style.LightOverlayChromeTokens
import com.example.globalminusone.theme.GmoColors
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelAlertDialog
import com.example.globalminusone.ui.panel.PanelConfirmDialog
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.currentPanelOverlayTokens
import com.example.globalminusone.ui.panel.shell.InspectorSheetConfig
import com.example.globalminusone.ui.panel.shell.InspectorSheetContainer
import com.example.globalminusone.ui.panel.shell.LocalInspectorHintHandler
import com.example.globalminusone.ui.shared.GmoCompactSwitch
import com.example.globalminusone.ui.shared.GmoConfirmSpec
import com.example.globalminusone.ui.shared.GmoDestructivePill
import com.example.globalminusone.ui.shared.GmoFooterBar
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.GmoSectionCaption
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.GmoSegmentOption
import com.example.globalminusone.ui.shared.GmoSegmentedControl
import com.example.globalminusone.ui.shared.GmoSlimSliderRow
import com.example.globalminusone.ui.shared.gmoDragPeekChromeFade
import kotlin.math.roundToInt

@Immutable
private data class SubPanelExactInputTarget(
    val label: String,
    val value: Int,
    val minimum: Int,
    val maximum: Int,
    val onApply: (Int) -> Unit
)

internal data class SubPanelGlobalAnimationSnapshot(
    val subPanelDurationMs: Int,
    val subPanelTransitionStyle: com.example.globalminusone.data.SubPanelTransitionStyle
)

internal fun captureSubPanelGlobalAnimation(
    theme: com.example.globalminusone.data.ThemeConfig
): SubPanelGlobalAnimationSnapshot = SubPanelGlobalAnimationSnapshot(
    subPanelDurationMs = theme.moduleAnimations.subPanelDurationMs,
    subPanelTransitionStyle = theme.moduleAnimations.subPanelTransitionStyle
)

internal fun revertSubPanelEditorState(
    repository: MinusOneRepository,
    subPanelId: String,
    initialSubPanelSnapshot: SubPanelConfig,
    initialAnimSnapshot: SubPanelGlobalAnimationSnapshot
): Boolean {
    val subReverted = repository.revertSubPanelSnapshot(subPanelId, initialSubPanelSnapshot)
    val currentAnim = captureSubPanelGlobalAnimation(repository.state.value.themeConfig)
    val animReverted = if (currentAnim != initialAnimSnapshot) {
        repository.updateThemeConfig { cfg ->
            cfg.copy(
                moduleAnimations = cfg.moduleAnimations.copy(
                    subPanelDurationMs = initialAnimSnapshot.subPanelDurationMs,
                    subPanelTransitionStyle = initialAnimSnapshot.subPanelTransitionStyle
                )
            )
        }
    } else {
        true
    }
    return subReverted && animReverted
}

/** Configures an isolated sub-panel inside a peekable inspector sheet. */
@Composable
internal fun SubPanelEditorModal(
    subPanel: SubPanelConfig,
    ownedPages: List<Pair<Int, PageConfig>>,
    currentTruePageIndex: Int,
    repository: MinusOneRepository,
    onSelectPage: (Int) -> Unit,
    onDeleteSubPanel: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalPanelPalette.current
    val tokens = currentPanelOverlayTokens(palette)
    val colors = GmoTheme.colors
    val initialSnapshot = remember(subPanel.id) { subPanel }
    val initialAnimSnapshot = remember(subPanel.id) {
        captureSubPanelGlobalAnimation(repository.state.value.themeConfig)
    }
    val currentAnimSnapshot by repository.collectStateSlice("subpanel_anim_${subPanel.id}") {
        captureSubPanelGlobalAnimation(it.themeConfig)
    }
    val reconciledInitial = remember(initialSnapshot, ownedPages) {
        reconcileSubPanelPageRefs(initialSnapshot, ownedPages.map { it.second })
    }
    val hasChanges = subPanel != reconciledInitial || currentAnimSnapshot != initialAnimSnapshot
    var name by remember(subPanel.id) { mutableStateOf(subPanel.name) }
    var confirmDelete by remember(subPanel.id) { mutableStateOf(false) }
    var pendingDeletePageId by remember(subPanel.id) { mutableStateOf<String?>(null) }
    val pendingDeletePage = pendingDeletePageId?.let { id -> ownedPages.firstOrNull { it.second.id == id }?.second }
    var showSaveTemplateDialog by remember(subPanel.id) { mutableStateOf(false) }
    var templateNameDraft by remember(subPanel.id) { mutableStateOf(subPanel.name) }
    var showLibraryManager by remember(subPanel.id) { mutableStateOf(false) }
    var exactTarget by remember(subPanel.id) { mutableStateOf<SubPanelExactInputTarget?>(null) }
    val suppressAnimDisposeCommit = remember(subPanel.id) { BooleanArray(1) }
    val subPanelLibrarySize by repository.collectStateSlice { it.subPanelLibrary.size }
    val context = LocalContext.current

    ClearStaleDeletePageTargetEffect(pendingDeletePageId, pendingDeletePage) { pendingDeletePageId = null }

    val handleDismiss: () -> Unit = {
        ensureSubPanelNonEmptyName(repository, subPanel.id, name)
        onDismiss()
    }
    val handleRevertAndDismiss: () -> Unit = {
        suppressAnimDisposeCommit[0] = true
        val ok = revertSubPanelEditorState(repository, subPanel.id, initialSnapshot, initialAnimSnapshot)
        if (!ok) {
            Toast.makeText(context, "还原部分改动失败，请检查布局锁定状态", Toast.LENGTH_SHORT).show()
        }
        name = initialSnapshot.name
        onDismiss()
    }
    PropertyModalBack {
        when {
            exactTarget != null -> exactTarget = null
            pendingDeletePage != null -> pendingDeletePageId = null
            else -> handleDismiss()
        }
    }

    InspectorSheetContainer(
        config = InspectorSheetConfig(
            title = "子面板配置",
            subtitle = "拖动滑条实时透视画布",
            peekLabel = "正在预览子面板 · 点击恢复编辑",
            allowAutoPeek = true
        ),
        accent = tokens.accent,
        tokens = tokens,
        onDismiss = handleDismiss
    ) {
        val onShowHint = LocalInspectorHintHandler.current
        Column(modifier = Modifier.weight(1f, fill = false)) {
            SubPanelEditorScrollBody(
                subPanel = subPanel,
                name = name,
                ownedPages = ownedPages,
                currentTruePageIndex = currentTruePageIndex,
                subPanelLibrarySize = subPanelLibrarySize,
                repository = repository,
                palette = palette,
                colors = colors,
                onShowHint = onShowHint,
                onNameChange = { nextName ->
                    name = nextName
                    val trimmed = nextName.trim()
                    if (trimmed.isNotEmpty()) repository.updateSubPanel(subPanel.id) { it.copy(name = trimmed) }
                },
                onRequestExactInput = { exactTarget = it },
                onSelectPage = onSelectPage,
                onRequestDeletePage = { pageId -> pendingDeletePageId = pageId },
                onSaveTemplate = {
                    templateNameDraft = name.trim().ifBlank { subPanel.name }
                    showSaveTemplateDialog = true
                },
                onOpenLibrary = { showLibraryManager = true },
                onRequestDelete = { confirmDelete = true },
                suppressAnimDisposeCommit = { suppressAnimDisposeCommit[0] },
                modifier = Modifier.weight(1f, fill = false)
            )
            Spacer(Modifier.height(10.dp))
            GmoFooterBar(
                primaryLabel = "完成",
                onPrimaryClick = handleDismiss,
                secondaryLabel = if (hasChanges) "还原改动" else null,
                onSecondaryClick = if (hasChanges) handleRevertAndDismiss else null,
                secondaryHint = "撤销本次在子面板配置中的所有参数改动并关闭",
                onShowHint = onShowHint,
                colors = colors
            )
        }
    }

    SubPanelDeletePageConfirmDialog(
        page = pendingDeletePage,
        subPanelId = subPanel.id,
        repository = repository,
        onDismiss = { pendingDeletePageId = null }
    )

    SubPanelEditorModalsHost(
        subPanel = subPanel,
        exactTarget = exactTarget,
        showLibraryManager = showLibraryManager,
        showSaveTemplateDialog = showSaveTemplateDialog,
        templateNameDraft = templateNameDraft,
        confirmDelete = confirmDelete,
        repository = repository,
        colors = colors,
        onDismissExact = { exactTarget = null },
        onDismissLibrary = { showLibraryManager = false },
        onTemplateNameChange = { templateNameDraft = it },
        onConfirmSaveTemplate = {
            showSaveTemplateDialog = false
            saveSubPanelTemplateWithToast(context, repository, subPanel.id, templateNameDraft)
        },
        onDismissSaveTemplate = { showSaveTemplateDialog = false },
        onConfirmDelete = { confirmDelete = false; onDeleteSubPanel() },
        onDismissDelete = { confirmDelete = false }
    )
}

private fun ensureSubPanelNonEmptyName(repository: MinusOneRepository, subPanelId: String, name: String) {
    if (name.trim().isEmpty()) {
        repository.updateSubPanel(subPanelId) { cur -> cur.copy(name = "子面板") }
    }
}

@Composable
private fun ClearStaleDeletePageTargetEffect(
    pendingDeletePageId: String?,
    pendingDeletePage: PageConfig?,
    onClear: () -> Unit
) {
    val latestClear by rememberUpdatedState(onClear)
    LaunchedEffect(pendingDeletePageId, pendingDeletePage) {
        if (pendingDeletePageId != null && pendingDeletePage == null) latestClear()
    }
}

private fun saveSubPanelTemplateWithToast(
    context: android.content.Context,
    repository: MinusOneRepository,
    subPanelId: String,
    templateNameDraft: String
) {
    val saved = repository.saveSubPanelToLibrary(subPanelId, templateNameDraft)
    Toast.makeText(
        context,
        if (saved != null) "已保存模板「${saved.name}」至子面板仓库" else "仓库已满或保存失败",
        Toast.LENGTH_SHORT
    ).show()
}

@Composable
private fun SubPanelDeletePageConfirmDialog(
    page: PageConfig?,
    subPanelId: String,
    repository: MinusOneRepository,
    onDismiss: () -> Unit
) {
    if (page == null) return
    val context = LocalContext.current
    PanelConfirmDialog(
        spec = GmoConfirmSpec(
            title = "删除子面板分页？",
            message = "确定要删除「${page.name}」（含 ${page.components.size} 个组件）吗？",
            confirmLabel = "确认删页",
            destructive = true,
            onConfirm = {
                if (!repository.deletePageById(page.id, expectedSubPanelId = subPanelId)) {
                    Toast.makeText(context, "分页状态已变化，未能删除", Toast.LENGTH_SHORT).show()
                }
            }
        ),
        onDismiss = onDismiss
    )
}

@Composable
private fun SubPanelEditorScrollBody(
    subPanel: SubPanelConfig,
    name: String,
    ownedPages: List<Pair<Int, PageConfig>>,
    currentTruePageIndex: Int,
    subPanelLibrarySize: Int,
    repository: MinusOneRepository,
    palette: PanelPalette,
    colors: GmoColors,
    onShowHint: ((String) -> Unit)?,
    onNameChange: (String) -> Unit,
    onRequestExactInput: (SubPanelExactInputTarget) -> Unit,
    onSelectPage: (Int) -> Unit,
    onRequestDeletePage: (String) -> Unit,
    onSaveTemplate: () -> Unit,
    onOpenLibrary: () -> Unit,
    onRequestDelete: () -> Unit,
    suppressAnimDisposeCommit: () -> Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SubPanelBasicAndKindSection(subPanel, name, repository, colors, onNameChange)
        SubPanelGeometrySection(subPanel, repository, colors, onShowHint, onRequestExactInput)
        SubPanelAppearanceSection(
            subPanel = subPanel,
            repository = repository,
            palette = palette,
            colors = colors,
            onShowHint = onShowHint,
            onRequestExactInput = onRequestExactInput,
            suppressAnimDisposeCommit = suppressAnimDisposeCommit
        )
        SubPanelStartupAndThemeOverrideSection(subPanel, ownedPages, repository)
        if (subPanel.kind == SubPanelKind.CARDS) {
            SubPanelPagesSection(subPanel, ownedPages, currentTruePageIndex, repository, colors, onSelectPage, onRequestDeletePage)
        } else {
            GmoSectionCard(colors = colors) {
                Text(
                    text = "当前为${subPanel.kind.label}模式：打开该子面板时直接全幅展示内容，既有卡片页数据已保留。",
                    style = GmoTypography.hint,
                    color = colors.textSecondary
                )
            }
        }
        SubPanelTemplateActionsRow(subPanelLibrarySize, colors, onSaveTemplate, onOpenLibrary, onRequestDelete)
    }
}

@Composable
private fun SubPanelEditorModalsHost(
    subPanel: SubPanelConfig,
    exactTarget: SubPanelExactInputTarget?,
    showLibraryManager: Boolean,
    showSaveTemplateDialog: Boolean,
    templateNameDraft: String,
    confirmDelete: Boolean,
    repository: MinusOneRepository,
    colors: GmoColors,
    onDismissExact: () -> Unit,
    onDismissLibrary: () -> Unit,
    onTemplateNameChange: (String) -> Unit,
    onConfirmSaveTemplate: () -> Unit,
    onDismissSaveTemplate: () -> Unit,
    onConfirmDelete: () -> Unit,
    onDismissDelete: () -> Unit
) {
    exactTarget?.let { target ->
        ExactNumberInput(target.label, target.value, target.minimum, target.maximum, target.onApply, onDismissExact)
    }
    if (showLibraryManager) {
        SubPanelLibraryModal(repository = repository, pickerMode = false, onDismiss = onDismissLibrary)
    }
    if (showSaveTemplateDialog) {
        SubPanelSaveTemplateDialog(templateNameDraft, colors, onTemplateNameChange, onConfirmSaveTemplate, onDismissSaveTemplate)
    }
    if (confirmDelete) {
        SubPanelDeleteConfirmDialog(subPanel.name, colors, onConfirmDelete, onDismissDelete)
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelBasicAndKindSection(
    subPanel: SubPanelConfig,
    name: String,
    repository: MinusOneRepository,
    colors: GmoColors,
    onNameChange: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "名称与内容模式")
        GmoSectionCard(colors = colors) {
            SubPanelNameInputWell(name = name, colors = colors, onNameChange = onNameChange)
            GmoHairlineDivider(colors = colors)
            SubPanelKindGrid(
                selectedKind = subPanel.kind,
                colors = colors,
                onSelectKind = { kind -> repository.updateSubPanel(subPanel.id) { it.copy(kind = kind) } }
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelNameInputWell(
    name: String,
    colors: GmoColors,
    onNameChange: (String) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .gmoDragPeekChromeFade()
            .heightIn(min = 38.dp)
            .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
            .background(colors.surfaceWell)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (name.isEmpty()) {
            Text("输入子面板名称", color = colors.textMuted, fontSize = 12.5.sp)
        }
        BasicTextField(
            value = name,
            onValueChange = onNameChange,
            singleLine = true,
            textStyle = TextStyle(color = colors.textPrimary, fontSize = 13.sp),
            cursorBrush = SolidColor(colors.accent),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelKindGrid(
    selectedKind: SubPanelKind,
    colors: GmoColors,
    onSelectKind: (SubPanelKind) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().gmoDragPeekChromeFade(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        SubPanelKind.entries.chunked(3).forEach { rowKinds ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowKinds.forEach { kind ->
                    SubPanelKindChip(
                        label = kind.label,
                        active = selectedKind == kind,
                        colors = colors,
                        modifier = Modifier.weight(1f),
                        onClick = { onSelectKind(kind) }
                    )
                }
                repeat(3 - rowKinds.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelKindChip(
    label: String,
    active: Boolean,
    colors: GmoColors,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    val ringMod = if (active) Modifier.border(1.dp, colors.accentRing, shape) else Modifier
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = 34.dp)
            .clip(shape)
            .background(if (active) colors.accentSoft else colors.surfaceWell)
            .then(ringMod)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            color = if (active) colors.accentText else colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelGeometrySection(
    subPanel: SubPanelConfig,
    repository: MinusOneRepository,
    colors: GmoColors,
    onShowHint: ((String) -> Unit)?,
    onRequestExactInput: (SubPanelExactInputTarget) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "尺寸与位置")
        GmoSectionCard(colors = colors) {
            Row(
                modifier = Modifier.fillMaxWidth().gmoDragPeekChromeFade(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("继承主面板尺寸与位置", style = GmoTypography.rowLabel, color = colors.textPrimary)
                    Text("关闭后可独立调节本子面板宽高与对齐位置", style = GmoTypography.hint, color = colors.textMuted)
                }
                GmoCompactSwitch(
                    checked = subPanel.inheritGeometry,
                    onCheckedChange = { inherit ->
                        repository.updateSubPanel(subPanel.id) { it.copy(inheritGeometry = inherit) }
                    },
                    onShowHint = onShowHint,
                    colors = colors
                )
            }
            if (!subPanel.inheritGeometry) {
                GmoHairlineDivider(colors = colors)
                GmoSlimSliderRow(
                    label = "面板宽度",
                    sliderId = "subpanel_width_pct",
                    value = subPanel.panelWidthPercent.coerceIn(10, 100).toFloat(),
                    valueRange = 10f..100f,
                    valueText = "${subPanel.panelWidthPercent}%",
                    onValueChange = { v ->
                        repository.updateSubPanel(subPanel.id) { it.copy(panelWidthPercent = v.roundToInt().coerceIn(10, 100)) }
                    },
                    onValueClick = {
                        onRequestExactInput(
                            SubPanelExactInputTarget("面板宽度 (%)", subPanel.panelWidthPercent, 10, 100) { v ->
                                repository.updateSubPanel(subPanel.id) { it.copy(panelWidthPercent = v) }
                            }
                        )
                    },
                    onShowHint = onShowHint,
                    colors = colors
                )
                GmoSlimSliderRow(
                    label = "面板高度",
                    sliderId = "subpanel_height_pct",
                    value = subPanel.panelHeightPercent.coerceIn(15, 100).toFloat(),
                    valueRange = 15f..100f,
                    valueText = "${subPanel.panelHeightPercent}%",
                    onValueChange = { v ->
                        repository.updateSubPanel(subPanel.id) { it.copy(panelHeightPercent = v.roundToInt().coerceIn(15, 100)) }
                    },
                    onValueClick = {
                        onRequestExactInput(
                            SubPanelExactInputTarget("面板高度 (%)", subPanel.panelHeightPercent, 15, 100) { v ->
                                repository.updateSubPanel(subPanel.id) { it.copy(panelHeightPercent = v) }
                            }
                        )
                    },
                    onShowHint = onShowHint,
                    colors = colors
                )
                GmoSlimSliderRow(
                    label = "垂直位置",
                    sliderId = "subpanel_vertical_pct",
                    value = subPanel.panelVerticalPositionPercent.coerceIn(0, 100).toFloat(),
                    valueRange = 0f..100f,
                    valueText = "${subPanel.panelVerticalPositionPercent}%",
                    onValueChange = { v ->
                        repository.updateSubPanel(subPanel.id) { it.copy(panelVerticalPositionPercent = v.roundToInt().coerceIn(0, 100)) }
                    },
                    onValueClick = {
                        onRequestExactInput(
                            SubPanelExactInputTarget("垂直位置 (%)", subPanel.panelVerticalPositionPercent, 0, 100) { v ->
                                repository.updateSubPanel(subPanel.id) { it.copy(panelVerticalPositionPercent = v) }
                            }
                        )
                    },
                    onShowHint = onShowHint,
                    colors = colors
                )
                GmoSlimSliderRow(
                    label = "侧边偏移",
                    sliderId = "subpanel_offset_pct",
                    value = subPanel.panelHorizontalOffsetPercent.coerceIn(0, 80).toFloat(),
                    valueRange = 0f..80f,
                    valueText = "${subPanel.panelHorizontalOffsetPercent}%",
                    onValueChange = { v ->
                        repository.updateSubPanel(subPanel.id) { it.copy(panelHorizontalOffsetPercent = v.roundToInt().coerceIn(0, 80)) }
                    },
                    onValueClick = {
                        onRequestExactInput(
                            SubPanelExactInputTarget("侧边偏移 (%)", subPanel.panelHorizontalOffsetPercent, 0, 80) { v ->
                                repository.updateSubPanel(subPanel.id) { it.copy(panelHorizontalOffsetPercent = v) }
                            }
                        )
                    },
                    onShowHint = onShowHint,
                    colors = colors
                )
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelAppearanceSection(
    subPanel: SubPanelConfig,
    repository: MinusOneRepository,
    palette: PanelPalette,
    colors: GmoColors,
    onShowHint: ((String) -> Unit)?,
    onRequestExactInput: (SubPanelExactInputTarget) -> Unit,
    suppressAnimDisposeCommit: () -> Boolean
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GmoSectionCaption(title = "外观主题")
            GmoSectionCard(colors = colors) {
                Row(
                    modifier = Modifier.fillMaxWidth().gmoDragPeekChromeFade(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("继承主面板外观主题", style = GmoTypography.rowLabel, color = colors.textPrimary)
                        Text("关闭后可独立设定明暗、背景色、透明度与圆角", style = GmoTypography.hint, color = colors.textMuted)
                    }
                    GmoCompactSwitch(
                        checked = subPanel.inheritAppearance,
                        onCheckedChange = { inherit ->
                            repository.updateSubPanel(subPanel.id) { it.copy(inheritAppearance = inherit) }
                        },
                        onShowHint = onShowHint,
                        colors = colors
                    )
                }
                if (!subPanel.inheritAppearance) {
                    SubPanelCustomAppearanceControls(subPanel, repository, colors, onShowHint, onRequestExactInput)
                }
            }
        }
        SubPanelAnimationSyncBlock(
            theme = palette.themeConfig,
            repository = repository,
            scopeKey = subPanel.id,
            onRequestExact = { cur, apply ->
                onRequestExactInput(SubPanelExactInputTarget("子面板切换动画 (ms)", cur, 0, 800, apply))
            },
            suppressDisposeCommit = suppressAnimDisposeCommit
        )
    }
}

private fun applySubPanelBgAlpha(repository: MinusOneRepository, subPanelId: String, alpha: Int) {
    val clamped = alpha.coerceIn(0, 100)
    repository.updateSubPanel(subPanelId) { cur ->
        val defaultBg = if (cur.panelBgColorHex == 0L && clamped > 0) {
            if (cur.isDarkMode) DarkOverlayChromeTokens.sheetBgArgb else LightOverlayChromeTokens.sheetBgArgb
        } else cur.panelBgColorHex
        cur.copy(panelBgColorHex = defaultBg, panelBgAlphaPercent = clamped)
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelCustomAppearanceControls(
    subPanel: SubPanelConfig,
    repository: MinusOneRepository,
    colors: GmoColors,
    onShowHint: ((String) -> Unit)?,
    onRequestExactInput: (SubPanelExactInputTarget) -> Unit
) {
    GmoHairlineDivider(colors = colors)
    InlinePropertySwitchRow(
        label = "深色模式",
        checked = subPanel.isDarkMode,
        onChange = { dark -> repository.updateSubPanel(subPanel.id) { it.copy(isDarkMode = dark) } }
    )
    SubPanelBackgroundColorPicker(subPanel, repository, colors)
    GmoHairlineDivider(colors = colors)
    GmoSlimSliderRow(
        label = "背景透明度",
        sliderId = "subpanel_bg_alpha",
        value = subPanel.panelBgAlphaPercent.coerceIn(0, 100).toFloat(),
        valueRange = 0f..100f,
        valueText = "${subPanel.panelBgAlphaPercent}%",
        onValueChange = { raw -> applySubPanelBgAlpha(repository, subPanel.id, raw.roundToInt()) },
        onValueClick = {
            onRequestExactInput(
                SubPanelExactInputTarget("背景透明度 (%)", subPanel.panelBgAlphaPercent, 0, 100) { v ->
                    applySubPanelBgAlpha(repository, subPanel.id, v)
                }
            )
        },
        onShowHint = onShowHint,
        colors = colors
    )
    GmoSlimSliderRow(
        label = "卡片圆角",
        sliderId = "subpanel_card_corner",
        value = subPanel.cardCornerRadiusDp.coerceIn(0, 32).toFloat(),
        valueRange = 0f..32f,
        valueText = "${subPanel.cardCornerRadiusDp}dp",
        onValueChange = { v ->
            repository.updateSubPanel(subPanel.id) { it.copy(cardCornerRadiusDp = v.roundToInt().coerceIn(0, 32)) }
        },
        onValueClick = {
            onRequestExactInput(
                SubPanelExactInputTarget("卡片圆角 (dp)", subPanel.cardCornerRadiusDp, 0, 32) { v ->
                    repository.updateSubPanel(subPanel.id) { it.copy(cardCornerRadiusDp = v) }
                }
            )
        },
        onShowHint = onShowHint,
        colors = colors
    )
}

@NonRestartableComposable
@Composable
private fun SubPanelPagesSection(
    subPanel: SubPanelConfig,
    ownedPages: List<Pair<Int, PageConfig>>,
    currentTruePageIndex: Int,
    repository: MinusOneRepository,
    colors: GmoColors,
    onSelectPage: (Int) -> Unit,
    onRequestDeletePage: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(
            title = "子面板分页（${ownedPages.size}）",
            trailing = {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
                        .background(colors.accentSoft)
                        .clickable {
                            val addedIdx = repository.addPage(PageLayoutType.GRID, "${subPanel.name} ${ownedPages.size + 1}", subPanel.id)
                            if (addedIdx >= 0) onSelectPage(addedIdx)
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("＋新增页", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = colors.accentText)
                }
            }
        )
        GmoSectionCard(colors = colors, contentSpacing = 6.dp) {
            ownedPages.forEach { (trueIdx, page) ->
                SubPanelOwnedPageRow(
                    page = page,
                    active = trueIdx == currentTruePageIndex,
                    canDelete = ownedPages.size > 1,
                    colors = colors,
                    onSelect = { onSelectPage(trueIdx) },
                    onDelete = { onRequestDeletePage(page.id) }
                )
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelOwnedPageRow(
    page: PageConfig,
    active: Boolean,
    canDelete: Boolean,
    colors: GmoColors,
    onSelect: () -> Unit,
    onDelete: () -> Unit
) {
    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    val ringMod = if (active) Modifier.border(1.dp, colors.accentRing, shape) else Modifier
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .gmoDragPeekChromeFade()
            .clip(shape)
            .background(if (active) colors.accentSoft else colors.surfaceWell)
            .then(ringMod)
            .clickable(onClick = onSelect)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "${page.name} (${page.layoutType.label} · ${page.components.size}项)",
            modifier = Modifier.weight(1f),
            style = GmoTypography.rowLabel,
            fontSize = 12.sp,
            color = if (active) colors.accentText else colors.textPrimary,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (canDelete) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
                    .background(colors.destructiveSoft)
                    .clickable(onClick = onDelete)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text("删页", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = colors.destructive, maxLines = 1, softWrap = false)
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelTemplateActionsRow(
    libraryCount: Int,
    colors: GmoColors,
    onSaveTemplate: () -> Unit,
    onOpenLibrary: () -> Unit,
    onDeleteSubPanel: () -> Unit
) {
    val btnShape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "模板与管理")
        GmoSectionCard(colors = colors, contentSpacing = 8.dp) {
            Row(Modifier.fillMaxWidth().gmoDragPeekChromeFade(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 38.dp)
                        .clip(btnShape)
                        .background(colors.accentSoft)
                        .clickable(onClick = onSaveTemplate)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Text("存入子面板仓库", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = colors.accentText, maxLines = 1)
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 38.dp)
                        .clip(btnShape)
                        .background(colors.surfaceControl)
                        .clickable(onClick = onOpenLibrary)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Text("管理仓库 ($libraryCount)", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary, maxLines = 1)
                }
            }
            GmoDestructivePill(
                label = "删除此子面板及其所有分页",
                onClick = onDeleteSubPanel,
                modifier = Modifier.fillMaxWidth(),
                colors = colors
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelSaveTemplateDialog(
    draft: String,
    colors: GmoColors,
    onDraftChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    PanelAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("存入子面板仓库") },
        text = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 40.dp)
                    .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
                    .background(colors.surfaceWell)
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (draft.isEmpty()) Text("输入模板名称", color = colors.textMuted, fontSize = 12.5.sp)
                BasicTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    singleLine = true,
                    textStyle = TextStyle(color = colors.textPrimary, fontSize = 13.sp),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("保存", color = colors.accentText) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = colors.textSecondary) } }
    )
}

@NonRestartableComposable
@Composable
private fun SubPanelDeleteConfirmDialog(
    subPanelName: String,
    colors: GmoColors,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    PanelAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除子面板？") },
        text = {
            Text(
                text = "将删除「$subPanelName」的全部页面以及指向它的子面板入口卡片，主面板不受影响。",
                color = colors.textSecondary
            )
        },
        confirmButton = { GmoDestructivePill(label = "删除", onClick = onConfirm, colors = colors) },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = colors.textSecondary) } }
    )
}

@NonRestartableComposable
@Composable
private fun SubPanelBackgroundColorPicker(
    subPanel: SubPanelConfig,
    repository: MinusOneRepository,
    colors: GmoColors
) {
    val swatches = listOf(
        0xFFFFFFFFL, LightOverlayChromeTokens.sheetBgArgb, 0xFFF7F3EAL, 0xFFE8F0FAL,
        DarkOverlayChromeTokens.sheetBgArgb, DarkOverlayChromeTokens.surfaceCardArgb, 0xFF263937L, 0xFF000000L
    )
    var hexInput by remember(subPanel.id, subPanel.panelBgColorHex) {
        mutableStateOf(if (subPanel.panelBgColorHex == 0L) "" else formatRgbHexColor(subPanel.panelBgColorHex))
    }
    fun applyBgHex(hex: Long) {
        repository.updateSubPanel(subPanel.id) { cur ->
            val nextAlpha = if (cur.panelBgAlphaPercent == 0) 85 else cur.panelBgAlphaPercent
            cur.copy(panelBgColorHex = hex, panelBgAlphaPercent = nextAlpha)
        }
    }
    Column(modifier = Modifier.gmoDragPeekChromeFade(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("子面板背景色", style = GmoTypography.hint, color = colors.textSecondary, fontWeight = FontWeight.Medium)
        SubPanelBgQuickRow(
            subPanel = subPanel,
            colors = colors,
            onClear = { repository.updateSubPanel(subPanel.id) { it.copy(panelBgAlphaPercent = 0) } },
            onApplyHex = ::applyBgHex
        )
        SubPanelBgSwatchRow(swatches, subPanel.panelBgAlphaPercent == 0, subPanel.panelBgColorHex, colors, ::applyBgHex)
        SubPanelBgHexField(hexInput, colors) { raw ->
            hexInput = raw.take(7)
            parseRgbHexColor(raw)?.let(::applyBgHex)
        }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelBgQuickRow(
    subPanel: SubPanelConfig,
    colors: GmoColors,
    onClear: () -> Unit,
    onApplyHex: (Long) -> Unit
) {
    val rgb = subPanel.panelBgColorHex and 0x00FFFFFFL
    val activeTag = when {
        subPanel.panelBgAlphaPercent == 0 -> 0
        subPanel.panelBgColorHex == 0L -> -1
        rgb > 0x808080L -> 1
        else -> 2
    }
    val options = remember {
        listOf(
            GmoSegmentOption(0, "透明无底"),
            GmoSegmentOption(1, "亮色底"),
            GmoSegmentOption(2, "暗色底")
        )
    }
    GmoSegmentedControl(
        options = options,
        selected = activeTag,
        onSelect = { tag ->
            when (tag) {
                0 -> onClear()
                1 -> onApplyHex(LightOverlayChromeTokens.sheetBgArgb)
                2 -> onApplyHex(DarkOverlayChromeTokens.sheetBgArgb)
            }
        },
        colors = colors
    )
}

@NonRestartableComposable
@Composable
private fun SubPanelBgSwatchRow(
    swatches: List<Long>,
    isTrans: Boolean,
    currentColorHex: Long,
    colors: GmoColors,
    onApplyHex: (Long) -> Unit
) {
    val rgb = currentColorHex and 0x00FFFFFFL
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        swatches.forEach { hex ->
            val isSelected = !isTrans && currentColorHex != 0L && (hex and 0x00FFFFFFL) == rgb
            val colorDesc = "背景色 ${formatRgbHexColor(hex)}"
            val ringMod = if (isSelected) {
                Modifier.border(2.dp, colors.accent, CircleShape)
            } else {
                Modifier.border(0.6.dp, colors.hairline, CircleShape)
            }
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(Color(hex or 0xFF000000L))
                    .then(ringMod)
                    .semantics { contentDescription = colorDesc; selected = isSelected }
                    .clickable { onApplyHex(hex) }
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelBgHexField(
    hexInput: String,
    colors: GmoColors,
    onValueChange: (String) -> Unit
) {
    val wellShape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("HEX", style = GmoTypography.hint, color = colors.textMuted, fontWeight = FontWeight.SemiBold)
        Box(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 34.dp)
                .clip(wellShape)
                .background(colors.surfaceWell)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (hexInput.isEmpty()) {
                Text(
                    text = if (colors.isDark) "#18181B" else "#F2F3F6",
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = colors.textMuted
                )
            }
            BasicTextField(
                value = hexInput,
                singleLine = true,
                onValueChange = onValueChange,
                textStyle = TextStyle(color = colors.textPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
