package com.example.globalminusone.ui.panel.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.operations.SubPanelConfig
import com.example.globalminusone.data.operations.SubPanelKind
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
                Text("关闭后可单独设定明暗模式、背景透明度与卡片圆角", fontSize = 11.sp, color = tokens.textSecondary)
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
            SubPanelPercentSlider("背景透明度 (%)", subPanel.panelBgAlphaPercent, 0..100, palette.accent, tokens.textPrimary) { v ->
                repository.updateSubPanel(subPanel.id) { it.copy(panelBgAlphaPercent = v) }
            }
            SubPanelPercentSlider("卡片圆角 (dp)", subPanel.cardCornerRadiusDp, 0..32, palette.accent, tokens.textPrimary) { v ->
                repository.updateSubPanel(subPanel.id) { it.copy(cardCornerRadiusDp = v) }
            }
        }
        SubPanelAnimationSyncBlock(palette.themeConfig, repository, palette)
    }
}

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
    Surface(
        onClick = onSelect,
        shape = RoundedCornerShape(12.dp),
        color = if (active) accent.copy(alpha = 0.14f) else tokens.cardBg,
        border = BorderStroke(0.8.dp, if (active) accent else tokens.border)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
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
}

@Composable
private fun SubPanelTemplateActionsRow(
    libraryCount: Int,
    tokens: PanelOverlayTokens,
    onSaveTemplate: () -> Unit,
    onOpenLibrary: () -> Unit,
    onDeleteSubPanel: () -> Unit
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
            onClick = onDeleteSubPanel,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = tokens.danger)
        ) { Text("删除此子面板及其所有分页") }
    }
}

@Composable
private fun SubPanelSaveTemplateDialog(
    draft: String,
    onDraftChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    PanelAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("存入子面板仓库") },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = onDraftChange,
                label = { Text("模板名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun SubPanelDeleteConfirmDialog(
    subPanelName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    PanelAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除子面板？") },
        text = { Text("将删除「$subPanelName」的全部页面以及指向它的子面板入口卡片，主面板不受影响。") },
        confirmButton = { TextButton(onClick = onConfirm) { Text("删除", color = Color(0xFFE53935)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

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
