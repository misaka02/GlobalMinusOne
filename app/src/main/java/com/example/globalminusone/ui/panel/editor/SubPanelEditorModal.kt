package com.example.globalminusone.ui.panel.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelKind
import com.example.globalminusone.data.policy.formatRgbHexColor
import com.example.globalminusone.data.policy.parseRgbHexColor
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelAlertDialog
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.panelOverlayTokens
import com.example.globalminusone.ui.panel.shell.InspectorSheetConfig
import com.example.globalminusone.ui.panel.shell.InspectorSheetContainer
import kotlin.math.roundToInt

/** Configures an isolated sub-panel inside a peekable UI 3.0 inspector sheet. */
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
    val tokens = panelOverlayTokens(palette)
    var name by remember(subPanel.id) { mutableStateOf(subPanel.name) }
    var confirmDelete by remember(subPanel.id) { mutableStateOf(false) }
    var showSaveTemplateDialog by remember(subPanel.id) { mutableStateOf(false) }
    var templateNameDraft by remember(subPanel.id) { mutableStateOf(subPanel.name) }
    var showLibraryManager by remember(subPanel.id) { mutableStateOf(false) }
    val subPanelLibrarySize by repository.collectStateSlice { it.subPanelLibrary.size }
    val context = LocalContext.current

    val handleDismiss: () -> Unit = {
        if (name.trim().isEmpty()) {
            repository.updateSubPanel(subPanel.id) { cur -> cur.copy(name = "子面板") }
        }
        onDismiss()
    }
    PropertyModalBack { handleDismiss() }

    InspectorSheetContainer(
        config = InspectorSheetConfig(
            title = "子面板配置",
            subtitle = "拖动滑条自动透视画布",
            peekLabel = "正在预览子面板 · 点击恢复编辑",
            allowAutoPeek = true
        ),
        accent = palette.accent,
        tokens = tokens,
        onDismiss = handleDismiss
    ) {
        Column(
            Modifier.weight(1f, fill = false).padding(top = 10.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = { nextName ->
                    name = nextName
                    val trimmed = nextName.trim()
                    if (trimmed.isNotEmpty()) repository.updateSubPanel(subPanel.id) { it.copy(name = trimmed) }
                },
                label = { Text("子面板名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            SubPanelKindSelector(subPanel = subPanel, repository = repository, tokens = tokens, accent = palette.accent)
            SubPanelGeometrySection(subPanel, repository, palette.accent, tokens)
            SubPanelAppearanceSection(subPanel, repository, palette, tokens)
            SubPanelStartupAndThemeOverrideSection(subPanel, ownedPages, repository, palette.accent, tokens)
            HorizontalDivider(color = tokens.divider, thickness = 0.6.dp)
            if (subPanel.kind == SubPanelKind.CARDS) {
                SubPanelPagesSection(subPanel, ownedPages, currentTruePageIndex, repository, palette.accent, tokens, onSelectPage)
            } else {
                Text(
                    "当前为${subPanel.kind.label}模式：打开该子面板时将直接全幅展示内容；既有的卡片页数据已保留。",
                    fontSize = 11.5.sp,
                    color = tokens.textSecondary
                )
            }
            SubPanelTemplateActionsRow(subPanelLibrarySize, tokens, {
                templateNameDraft = name.trim().ifBlank { subPanel.name }
                showSaveTemplateDialog = true
            }, { showLibraryManager = true }, { confirmDelete = true })
        }
    }

    if (showLibraryManager) {
        SubPanelLibraryModal(repository = repository, pickerMode = false, onDismiss = { showLibraryManager = false })
    }
    if (showSaveTemplateDialog) {
        SubPanelSaveTemplateDialog(templateNameDraft, { templateNameDraft = it }, {
            val saved = repository.saveSubPanelToLibrary(subPanel.id, templateNameDraft)
            showSaveTemplateDialog = false
            android.widget.Toast.makeText(
                context,
                if (saved != null) "已保存模板「${saved.name}」至子面板仓库" else "仓库已满或保存失败",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }) { showSaveTemplateDialog = false }
    }
    if (confirmDelete) {
        SubPanelDeleteConfirmDialog(subPanel.name, { confirmDelete = false; onDeleteSubPanel() }) { confirmDelete = false }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelKindSelector(
    subPanel: SubPanelConfig,
    repository: MinusOneRepository,
    tokens: PanelOverlayTokens,
    accent: Color
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("子面板内容模式", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            SubPanelKind.entries.forEach { kind ->
                FilterChip(
                    selected = subPanel.kind == kind,
                    onClick = { repository.updateSubPanel(subPanel.id) { it.copy(kind = kind) } },
                    label = { Text(kind.label, fontSize = 11.sp, color = if (subPanel.kind == kind) accent else tokens.textPrimary) }
                )
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelGeometrySection(
    subPanel: SubPanelConfig,
    repository: MinusOneRepository,
    accent: Color,
    tokens: PanelOverlayTokens
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("继承主面板尺寸与位置", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
            Text("关闭后可独立调节本子面板宽高和对齐位置", fontSize = 11.sp, color = tokens.textSecondary)
        }
        Switch(checked = subPanel.inheritGeometry, onCheckedChange = { inherit ->
            repository.updateSubPanel(subPanel.id) { it.copy(inheritGeometry = inherit) }
        })
    }
    if (!subPanel.inheritGeometry) {
        SubPanelPercentSlider("面板宽度 (%)", subPanel.panelWidthPercent, 10..100, accent, tokens.textPrimary) { v ->
            repository.updateSubPanel(subPanel.id) { it.copy(panelWidthPercent = v) }
        }
        SubPanelPercentSlider("面板高度 (%)", subPanel.panelHeightPercent, 15..100, accent, tokens.textPrimary) { v ->
            repository.updateSubPanel(subPanel.id) { it.copy(panelHeightPercent = v) }
        }
        SubPanelPercentSlider("垂直位置 (%)", subPanel.panelVerticalPositionPercent, 0..100, accent, tokens.textPrimary) { v ->
            repository.updateSubPanel(subPanel.id) { it.copy(panelVerticalPositionPercent = v) }
        }
        SubPanelPercentSlider("侧边偏移 (%)", subPanel.panelHorizontalOffsetPercent, 0..80, accent, tokens.textPrimary) { v ->
            repository.updateSubPanel(subPanel.id) { it.copy(panelHorizontalOffsetPercent = v) }
        }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelAppearanceSection(
    subPanel: SubPanelConfig,
    repository: MinusOneRepository,
    palette: PanelPalette,
    tokens: PanelOverlayTokens
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("继承主面板外观主题", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
                Text("关闭后可单独设定明暗模式、背景颜色、透明度与卡片圆角", fontSize = 11.sp, color = tokens.textSecondary)
            }
            Switch(checked = subPanel.inheritAppearance, onCheckedChange = { inherit ->
                repository.updateSubPanel(subPanel.id) { it.copy(inheritAppearance = inherit) }
            })
        }
        if (!subPanel.inheritAppearance) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("深色模式", fontSize = 12.sp, color = tokens.textPrimary)
                Switch(checked = subPanel.isDarkMode, onCheckedChange = { dark ->
                    repository.updateSubPanel(subPanel.id) { it.copy(isDarkMode = dark) }
                })
            }
            SubPanelBackgroundColorPicker(subPanel, repository, palette.accent, tokens)
            SubPanelPercentSlider("背景透明度 (%)", subPanel.panelBgAlphaPercent, 0..100, palette.accent, tokens.textPrimary) { v ->
                repository.updateSubPanel(subPanel.id) { cur ->
                    val defaultBg = if (cur.panelBgColorHex == 0L && v > 0) {
                        if (cur.isDarkMode) 0xFF14171DL else 0xFFF2F3F5L
                    } else cur.panelBgColorHex
                    cur.copy(panelBgColorHex = defaultBg, panelBgAlphaPercent = v)
                }
            }
            SubPanelPercentSlider("卡片圆角 (dp)", subPanel.cardCornerRadiusDp, 0..32, palette.accent, tokens.textPrimary) { v ->
                repository.updateSubPanel(subPanel.id) { it.copy(cardCornerRadiusDp = v) }
            }
        }
        SubPanelAnimationSyncBlock(palette.themeConfig, repository, palette)
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelPagesSection(
    subPanel: SubPanelConfig,
    ownedPages: List<Pair<Int, PageConfig>>,
    currentTruePageIndex: Int,
    repository: MinusOneRepository,
    accent: Color,
    tokens: PanelOverlayTokens,
    onSelectPage: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("子面板分页（${ownedPages.size}）", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = tokens.textPrimary)
            TextButton(onClick = {
                val addedIdx = repository.addPage(PageLayoutType.GRID, "${subPanel.name} ${ownedPages.size + 1}", subPanel.id)
                if (addedIdx >= 0) onSelectPage(addedIdx)
            }) { Text("＋新增页") }
        }
        ownedPages.forEach { (trueIdx, page) ->
            SubPanelOwnedPageRow(
                page = page,
                active = trueIdx == currentTruePageIndex,
                canDelete = ownedPages.size > 1,
                accent = accent,
                tokens = tokens,
                onSelect = { onSelectPage(trueIdx) },
                onDelete = { repository.deletePage(trueIdx) }
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelOwnedPageRow(
    page: PageConfig,
    active: Boolean,
    canDelete: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    onSelect: () -> Unit,
    onDelete: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(if (active) accent.copy(alpha = 0.14f) else tokens.cardBg)
            .border(0.8.dp, if (active) accent else tokens.border, shape).clickable(onClick = onSelect)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            "${page.name} (${page.layoutType.label} · ${page.components.size}项)",
            fontSize = 12.sp,
            color = if (active) accent else tokens.textPrimary,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
        )
        if (canDelete) {
            Text(
                "删页",
                fontSize = 11.sp,
                color = tokens.danger,
                modifier = Modifier.clickable(onClick = onDelete).padding(horizontal = 6.dp)
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelTemplateActionsRow(
    libraryCount: Int, tokens: PanelOverlayTokens,
    onSaveTemplate: () -> Unit, onOpenLibrary: () -> Unit, onDeleteSubPanel: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = onSaveTemplate, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp)) {
                Text("存入子面板仓库", fontSize = 12.sp)
            }
            OutlinedButton(onClick = onOpenLibrary, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp)) {
                Text("管理仓库 ($libraryCount)", fontSize = 12.sp)
            }
        }
        OutlinedButton(
            onClick = onDeleteSubPanel, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = tokens.danger)
        ) { Text("删除此子面板及其所有分页") }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelSaveTemplateDialog(draft: String, onDraftChange: (String) -> Unit, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    PanelAlertDialog(
        onDismissRequest = onDismiss, title = { Text("存入子面板仓库") },
        text = {
            OutlinedTextField(
                value = draft, onValueChange = onDraftChange, label = { Text("模板名称") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@NonRestartableComposable
@Composable
private fun SubPanelDeleteConfirmDialog(subPanelName: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    PanelAlertDialog(
        onDismissRequest = onDismiss, title = { Text("删除子面板？") },
        text = { Text("将删除「$subPanelName」的全部页面以及指向它的子面板入口卡片，主面板不受影响。") },
        confirmButton = { TextButton(onClick = onConfirm) { Text("删除", color = Color(0xFFE53935)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@NonRestartableComposable
@Composable
private fun SubPanelBackgroundColorPicker(
    subPanel: SubPanelConfig,
    repository: MinusOneRepository,
    accent: Color,
    tokens: PanelOverlayTokens
) {
    val swatches = listOf(
        0xFFFFFFFFL, 0xFFF2F3F5L, 0xFFF7F3EAL, 0xFFE8F0FAL, 0xFF14171DL, 0xFF1E222BL, 0xFF162436L, 0xFF000000L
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
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("子面板背景色", fontSize = 12.sp, color = tokens.textPrimary)
        SubPanelBgQuickRow(
            subPanel = subPanel, accent = accent, tokens = tokens,
            onClear = { repository.updateSubPanel(subPanel.id) { it.copy(panelBgAlphaPercent = 0) } },
            onApplyHex = ::applyBgHex
        )
        SubPanelBgSwatchRow(swatches, subPanel.panelBgAlphaPercent == 0, subPanel.panelBgColorHex, accent, tokens, ::applyBgHex)
        SubPanelBgHexField(hexInput, accent, tokens) { raw ->
            hexInput = raw.take(7)
            parseRgbHexColor(raw)?.let(::applyBgHex)
        }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelBgQuickRow(
    subPanel: SubPanelConfig,
    accent: Color,
    tokens: PanelOverlayTokens,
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
    val chipShape = RoundedCornerShape(8.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(Triple("透明无底", null, 0), Triple("亮色底", 0xFFF2F3F5L, 1), Triple("暗色底", 0xFF14171DL, 2)).forEach { (label, hex, tag) ->
            val active = activeTag == tag
            Box(
                modifier = Modifier.weight(1f).height(32.dp).clip(chipShape)
                    .background(if (active) accent else tokens.chipBg)
                    .clickable { if (hex == null) onClear() else onApplyHex(hex) },
                contentAlignment = Alignment.Center
            ) { Text(label, fontSize = 11.sp, color = if (active) Color.White else tokens.textPrimary) }
        }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelBgSwatchRow(
    swatches: List<Long>,
    isTrans: Boolean,
    currentColorHex: Long,
    accent: Color,
    tokens: PanelOverlayTokens,
    onApplyHex: (Long) -> Unit
) {
    val rgb = currentColorHex and 0x00FFFFFFL
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        swatches.forEach { hex ->
            val isSelected = !isTrans && currentColorHex != 0L && (hex and 0x00FFFFFFL) == rgb
            val colorDesc = "背景色 ${formatRgbHexColor(hex)}"
            Box(
                Modifier.size(24.dp).clip(CircleShape).background(Color(hex or 0xFF000000L))
                    .border(if (isSelected) 2.dp else 0.8.dp, if (isSelected) accent else tokens.border, CircleShape)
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
    accent: Color,
    tokens: PanelOverlayTokens,
    onValueChange: (String) -> Unit
) {
    val boxShape = RoundedCornerShape(8.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("HEX:", fontSize = 11.sp, color = tokens.textSecondary)
        Box(
            Modifier.weight(1f).clip(boxShape).background(tokens.chipBg).border(0.6.dp, tokens.border, boxShape)
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            if (hexInput.isEmpty()) Text("#14171D", fontSize = 11.5.sp, color = tokens.textDisabled)
            BasicTextField(
                value = hexInput, singleLine = true, onValueChange = onValueChange,
                textStyle = TextStyle(color = tokens.textPrimary, fontSize = 11.5.sp),
                cursorBrush = SolidColor(accent), modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun SubPanelPercentSlider(
    label: String,
    value: Int,
    range: IntRange,
    accent: Color,
    textColor: Color,
    onChange: (Int) -> Unit
) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontSize = 12.sp, color = textColor)
            Text("$value", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = accent)
        }
        Slider(
            value = value.coerceIn(range.first, range.last).toFloat(),
            onValueChange = { onChange(it.roundToInt().coerceIn(range.first, range.last)) },
            valueRange = range.first.toFloat()..range.last.toFloat()
        )
    }
}
