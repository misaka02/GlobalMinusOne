package com.example.globalminusone.ui.panel.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.*
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.data.policy.AppKeyboardLauncherSpec
import com.example.globalminusone.data.policy.KeyboardCandidateOrderMode
import com.example.globalminusone.data.AppLaunchMode
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentOrientation
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.policy.GRID_SPAN_FULL_ROW
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.policy.KeyboardCardLayout
import com.example.globalminusone.data.policy.LauncherCardPresentationMode
import com.example.globalminusone.data.LayoutMutationResult
import com.example.globalminusone.data.MAX_GRID_GAP_DP
import com.example.globalminusone.data.MAX_ICON_LABEL_GAP_DP
import com.example.globalminusone.data.MIN_GRID_GAP_DP
import com.example.globalminusone.data.MIN_ICON_LABEL_GAP_DP
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.policy.POPOUT_CAPABLE_CARD_TYPES
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.policy.SHELL_COMMAND_TEMPLATES
import com.example.globalminusone.data.policy.ShellCommandSpec
import com.example.globalminusone.data.policy.ShellExecutionMode
import com.example.globalminusone.data.policy.containerCompactTargetMetrics
import com.example.globalminusone.data.policy.containerGridSpanWidth
import com.example.globalminusone.data.policy.derivePageGridMetrics
import com.example.globalminusone.data.operations.findComponent
import com.example.globalminusone.data.policy.isContainerGridIconItem
import com.example.globalminusone.data.policy.isSingleIconLauncherItem
import com.example.globalminusone.data.policy.mergeFloatingPodStyleParams
import com.example.globalminusone.data.policy.panelBounds
import com.example.globalminusone.data.policy.parseCardPresentationMode
import com.example.globalminusone.data.policy.supportsVerticalOrientation
import com.example.globalminusone.data.policy.withFloatingPodStyle
import com.example.globalminusone.ui.panel.keyboard.FloatingPodStyleDialog
import com.example.globalminusone.ui.panel.container.LocalContainerPresentation
import com.example.globalminusone.ui.panel.PanelPalette

@Composable
internal fun OrientationSelectorRow(
    selected: ComponentOrientation,
    accent: Color,
    track: Color,
    textPrimary: Color,
    modifier: Modifier = Modifier,
    onSelect: (ComponentOrientation) -> Unit
) {
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ComponentOrientation.entries.forEach { opt ->
            val active = selected == opt
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(8.dp))
                    .background(if (active) accent else track).clickable { onSelect(opt) }
            ) {
                Text(opt.label, fontSize = 11.sp, color = if (active) Color.White else textPrimary,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
            }
        }
    }
}

@Composable
internal fun PresentationModeSelectorRow(
    selected: LauncherCardPresentationMode,
    accent: Color,
    track: Color,
    textPrimary: Color,
    modifier: Modifier = Modifier,
    onSelect: (LauncherCardPresentationMode) -> Unit
) {
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        LauncherCardPresentationMode.entries.forEach { mode ->
            val active = selected == mode
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(8.dp))
                    .background(if (active) accent else track).clickable { onSelect(mode) }
            ) {
                Text(mode.label, fontSize = 11.sp, color = if (active) Color.White else textPrimary,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
            }
        }
    }
}
private fun isIconTileCardType(type: ComponentType): Boolean = type in setOf(
    ComponentType.APP_ICON, ComponentType.CUSTOM_SHORTCUT, ComponentType.STATIC_SHORTCUT,
    ComponentType.WEBSITE_LINK, ComponentType.FILE_SHORTCUT, ComponentType.SUB_PANEL_ENTRY
)

@Suppress("LongParameterList")
@Composable
internal fun ComponentEditContentSection(
    item: ComponentItem,
    draft: ComponentEditDraft,
    originalPageId: String,
    pendingDraft: Boolean,
    repository: MinusOneRepository,
    palette: PanelPalette,
    modalTrack: Color,
    modalTextPrimary: Color,
    modalTextSecondary: Color,
    syncLive: () -> Boolean,
    onPickIcon: () -> Unit = {},
    onRestoreIcon: (() -> Unit)? = null,
    onPickFileOrImage: (isImage: Boolean) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ContentTitleAndIconBlock(
            item.type, draft, palette.accent, modalTrack, modalTextPrimary, modalTextSecondary,
            syncLive, onPickIcon, onRestoreIcon
        )
        if (item.type == ComponentType.NOTE_CARD || item.type == ComponentType.TEXT_LABEL) {
            ContentNoteAndMarkdownBlock(
                item, draft, originalPageId, pendingDraft, palette.accent,
                modalTrack, modalTextPrimary, modalTextSecondary, syncLive
            )
        }
        if (item.type == ComponentType.CUSTOM_CARD) {
            com.example.globalminusone.ui.panel.customcard.CustomCardPropertyEditorSection(
                draft = draft, accent = palette.accent, track = modalTrack,
                textPrimary = modalTextPrimary, textSecondary = modalTextSecondary, onSyncLive = { syncLive() }
            )
        }
        if (item.type == ComponentType.SHELL_COMMAND) {
            ContentShellCommandBlock(item, draft, palette.accent, modalTrack, modalTextPrimary, modalTextSecondary, syncLive)
        }
        ContentPopoutStyleBlock(item, draft, syncLive)
        ContentTargetSpecificBlock(
            item, draft, repository, palette, modalTrack, modalTextPrimary, modalTextSecondary, syncLive, onPickFileOrImage
        )
        if (item.type == ComponentType.APP_KEYBOARD_LAUNCHER) {
            ContentKeyboardLauncherBlock(item, draft, palette.accent, syncLive)
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun ColumnScope.ContentTitleAndIconBlock(
    type: ComponentType,
    draft: ComponentEditDraft,
    accent: Color,
    modalTrack: Color,
    modalTextPrimary: Color,
    modalTextSecondary: Color,
    syncLive: () -> Boolean,
    onPickIcon: () -> Unit,
    onRestoreIcon: (() -> Unit)?
) {
    val isIconTile = isIconTileCardType(type)
    if (!isIconTile) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = "显示卡片标题栏", color = modalTextPrimary, fontSize = 12.sp)
            Switch(
                checked = draft.showTitle,
                onCheckedChange = { draft.showTitle = it; syncLive() },
                colors = SwitchDefaults.colors(checkedThumbColor = accent)
            )
        }
    }
    Text(text = if (isIconTile) "显示名称" else "卡片标题", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp))
            .background(modalTrack).padding(horizontal = 10.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (draft.titleText.isEmpty()) Text("输入名称", color = modalTextSecondary, fontSize = 12.sp)
        BasicTextField(
            value = draft.titleText, onValueChange = { draft.titleText = it; syncLive() },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            textStyle = TextStyle(color = modalTextPrimary, fontSize = 12.sp), cursorBrush = SolidColor(accent)
        )
    }
    if (isIconTile) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(modalTrack)
                    .clickable(onClick = onPickIcon).padding(vertical = 8.dp)
            ) { Text("更换图标", color = modalTextPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium) }
            if (onRestoreIcon != null) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(modalTrack)
                        .clickable(onClick = onRestoreIcon).padding(vertical = 8.dp)
                ) { Text("恢复默认图标", color = accent, fontSize = 11.5.sp, fontWeight = FontWeight.Medium) }
            }
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun ColumnScope.ContentNoteAndMarkdownBlock(
    item: ComponentItem,
    draft: ComponentEditDraft,
    originalPageId: String,
    pendingDraft: Boolean,
    accent: Color,
    modalTrack: Color,
    modalTextPrimary: Color,
    modalTextSecondary: Color,
    syncLive: () -> Boolean
) {
    Text(text = "文本内容", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    Box(
        modifier = Modifier.fillMaxWidth().height(70.dp).clip(RoundedCornerShape(8.dp)).background(modalTrack)
    ) {
        BasicTextField(
            value = draft.textContent,
            onValueChange = { draft.textContent = it; syncLive() },
            modifier = Modifier.fillMaxSize().padding(8.dp),
            textStyle = TextStyle(color = modalTextPrimary, fontSize = 12.sp),
            cursorBrush = SolidColor(accent)
        )
    }
    if (item.type == ComponentType.NOTE_CARD) {
        val resolvedMdUri = com.example.globalminusone.data.policy.resolveNoteMarkdownUri(draft.markdownUri, draft.intentUri)
        com.example.globalminusone.ui.panel.tools.NoteMarkdownBindingSection(
            pageId = originalPageId, componentId = item.id, pendingDraft = pendingDraft,
            boundUri = resolvedMdUri, boundSubtitle = item.subtitle,
            fileTemplate = draft.markdownFileTemplate, entryTemplate = draft.markdownEntryTemplate,
            accent = accent, track = modalTrack, textPrimary = modalTextPrimary, textSecondary = modalTextSecondary,
            onFileTemplateChange = { draft.markdownFileTemplate = it; syncLive() },
            onEntryTemplateChange = { draft.markdownEntryTemplate = it; syncLive() },
            onClearBinding = {
                draft.markdownUri = ""
                if (com.example.globalminusone.data.policy.isValidMarkdownBindingUri(draft.intentUri)) draft.intentUri = ""
                syncLive()
            }
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun ColumnScope.ContentShellCommandBlock(
    item: ComponentItem,
    draft: ComponentEditDraft,
    accent: Color,
    modalTrack: Color,
    modalTextPrimary: Color,
    modalTextSecondary: Color,
    syncLive: () -> Boolean
) {
    val currentSpec = ShellCommandSpec.fromComponent(item.copy(textContent = draft.textContent, intentUri = draft.intentUri))
    val highRisk = ShellCommandSpec.isHighRiskCommand(draft.textContent)
    fun updateShellSpec(updated: ShellCommandSpec) {
        draft.textContent = updated.command
        draft.intentUri = updated.encodeToIntentUri()
        syncLive()
    }
    Text(text = "Shell 脚本与执行策略", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SHELL_COMMAND_TEMPLATES.forEach { tpl ->
            FilterChip(
                selected = draft.textContent.trim() == tpl.command.trim() && currentSpec.mode == tpl.mode,
                onClick = {
                    draft.titleText = tpl.title
                    updateShellSpec(currentSpec.copy(command = tpl.command, mode = tpl.mode,
                        requireConfirm = tpl.requireConfirm, preferCompactTile = tpl.preferCompactTile))
                },
                label = { Text(tpl.title, fontSize = 10.sp) }
            )
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ShellExecutionMode.entries.forEach { m ->
            FilterChip(selected = currentSpec.mode == m, onClick = { updateShellSpec(currentSpec.copy(mode = m)) },
                label = { Text(m.badge, fontSize = 11.sp) })
        }
    }
    Box(modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp, max = 140.dp).clip(RoundedCornerShape(8.dp)).background(modalTrack)) {
        BasicTextField(
            value = draft.textContent, onValueChange = { cmd -> updateShellSpec(currentSpec.copy(command = cmd.take(4096))) },
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            textStyle = TextStyle(color = modalTextPrimary, fontSize = 12.sp), cursorBrush = SolidColor(accent)
        )
    }
    if (highRisk) Text(text = "检测到敏感关键字：运行时将强制要求二次确认。", color = Color(0xFFD32F2F), fontSize = 10.sp)
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text("紧凑 1×1 图标卡展示", color = modalTextPrimary, fontSize = 11.sp)
        Switch(checked = currentSpec.preferCompactTile, onCheckedChange = { updateShellSpec(currentSpec.copy(preferCompactTile = it)) })
    }
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text("执行前确认弹窗", color = modalTextPrimary, fontSize = 11.sp)
        Switch(checked = currentSpec.requireConfirm || highRisk, enabled = !highRisk,
            onCheckedChange = { updateShellSpec(currentSpec.copy(requireConfirm = it)) })
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("超时:", color = modalTextSecondary, fontSize = 10.sp)
        listOf(5, 10, 20, 45).forEach { sec ->
            FilterChip(selected = currentSpec.timeoutSec == sec, onClick = { updateShellSpec(currentSpec.copy(timeoutSec = sec)) },
                label = { Text("${sec}s", fontSize = 10.sp) })
        }
    }
}

@Composable
private fun ColumnScope.ContentPopoutStyleBlock(
    item: ComponentItem,
    draft: ComponentEditDraft,
    syncLive: () -> Boolean
) {
    if (item.type !in POPOUT_CAPABLE_CARD_TYPES) return
    var showPodStyleDialog by remember(item.id) { mutableStateOf(false) }
    val draftPreviewItem = remember(
        item, draft.intentUri, draft.markdownUri, draft.gridSpanX, draft.gridSpanY,
        draft.w, draft.h, draft.selectedBgColor, draft.bgAlphaPercent, draft.selectedTextColor, draft.textAlphaPercent
    ) { draft.applyTo(item) }
    if (showPodStyleDialog) {
        FloatingPodStyleDialog(item = draftPreviewItem, onDismiss = { showPodStyleDialog = false }) { updatedStyle ->
            val mutated = withFloatingPodStyle(draftPreviewItem, updatedStyle)
            draft.intentUri = mutated.intentUri
            draft.markdownUri = mutated.markdownUri
            syncLive().also { if (it) showPodStyleDialog = false }
        }
    }
    OutlinedButton(onClick = { showPodStyleDialog = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)) {
        Text("自定义弹出舱尺寸与样式…", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Suppress("LongParameterList")
@Composable
private fun ColumnScope.ContentTargetSpecificBlock(
    item: ComponentItem,
    draft: ComponentEditDraft,
    repository: MinusOneRepository,
    palette: PanelPalette,
    modalTrack: Color,
    modalTextPrimary: Color,
    modalTextSecondary: Color,
    syncLive: () -> Boolean,
    onPickFileOrImage: (isImage: Boolean) -> Unit
) {
    when (item.type) {
        ComponentType.APP_ICON -> AppLaunchModeRow(draft, palette.accent, modalTrack, modalTextPrimary, syncLive)
        ComponentType.SINGLE_IMAGE, ComponentType.FILE_SHORTCUT -> {
            val isImage = item.type == ComponentType.SINGLE_IMAGE
            if (!isImage) Text("文件在面板内预览；权限失效时可重新选择。", color = modalTextSecondary, fontSize = 12.sp)
            OutlinedButton(onClick = { onPickFileOrImage(isImage) }, modifier = Modifier.fillMaxWidth()) {
                Text(if (isImage) "选择 / 更换图片" else "重新选择文件", color = palette.accent)
            }
        }
        ComponentType.WEBSITE_LINK, ComponentType.CUSTOM_SHORTCUT -> {
            Text(text = "目标地址 / Intent", color = palette.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Box(modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp))
                .background(modalTrack).padding(horizontal = 10.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                if (draft.intentUri.isEmpty()) Text("https:// 或 intent:#Intent;...", color = modalTextSecondary, fontSize = 12.sp)
                BasicTextField(value = draft.intentUri, onValueChange = { draft.intentUri = it; syncLive() },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    textStyle = TextStyle(color = modalTextPrimary, fontSize = 12.sp), cursorBrush = SolidColor(palette.accent))
            }
        }
        ComponentType.SUB_PANEL_ENTRY -> SubPanelEntryLinkSection(
            draft, repository, palette, modalTrack, modalTextPrimary, modalTextSecondary
        ) { syncLive() }
        else -> Unit
    }
}

@Composable
private fun AppLaunchModeRow(
    draft: ComponentEditDraft,
    accent: Color,
    modalTrack: Color,
    modalTextPrimary: Color,
    syncLive: () -> Boolean
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("默认打开方式", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(modalTrack).padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(AppLaunchMode.NORMAL to "普通打开", AppLaunchMode.FLOATING to "小窗打开").forEach { (mode, label) ->
                val sel = draft.appLaunchMode == mode
                val bg = if (sel) accent else Color.Transparent
                val fg = if (sel) Color.White else modalTextPrimary
                val fw = if (sel) FontWeight.SemiBold else FontWeight.Medium
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(7.dp)).background(bg)
                        .clickable { draft.appLaunchMode = mode; syncLive() }.padding(vertical = 7.dp)
                ) { Text(label, fontSize = 11.5.sp, fontWeight = fw, color = fg) }
            }
        }
    }
}

@Composable
private fun ColumnScope.ContentKeyboardLauncherBlock(
    item: ComponentItem,
    draft: ComponentEditDraft,
    accent: Color,
    syncLive: () -> Boolean
) {
    val currentKbdSpec = remember(item, draft.intentUri, draft.gridSpanX, draft.gridSpanY, draft.w, draft.h) {
        val base = AppKeyboardLauncherSpec.fromIntentUri(draft.intentUri)
        if (!draft.intentUri.contains("mode=") && isSingleIconLauncherItem(draft.applyTo(item))) {
            base.copy(presentationMode = LauncherCardPresentationMode.POPUP_ICON)
        } else base
    }
    fun updateKbdSpec(next: AppKeyboardLauncherSpec) {
        draft.intentUri = mergeFloatingPodStyleParams(next.encodeToIntentUri(), draft.intentUri)
        syncLive()
    }
    Text("键盘快启设置", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        KeyboardCardLayout.entries.forEach { layoutMode ->
            FilterChip(selected = currentKbdSpec.layout == layoutMode,
                onClick = { updateKbdSpec(currentKbdSpec.copy(layout = layoutMode)) }, label = { Text(layoutMode.label) })
        }
    }
    Text("候选排序方向", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        KeyboardCandidateOrderMode.entries.forEach { orderMode ->
            FilterChip(selected = currentKbdSpec.candidateOrderMode == orderMode,
                onClick = { updateKbdSpec(currentKbdSpec.copy(candidateOrderMode = orderMode)) }, label = { Text(orderMode.label) })
        }
    }
    PropertySwitch("全键盘显示数字行 (1-0)", currentKbdSpec.showNumberRow) { updateKbdSpec(currentKbdSpec.copy(showNumberRow = it)) }
    PropertySwitch("启动应用后自动清空输入", currentKbdSpec.clearAfterLaunch) { updateKbdSpec(currentKbdSpec.copy(clearAfterLaunch = it)) }
    PropertySwitch("仅剩唯一匹配时自动启动", currentKbdSpec.autoLaunchSingleMatch) {
        updateKbdSpec(currentKbdSpec.copy(autoLaunchSingleMatch = it))
    }
    PropertySwitch("候选应用显示名称", currentKbdSpec.showAppLabels) { updateKbdSpec(currentKbdSpec.copy(showAppLabels = it)) }
    NumberStepper(
        label = "默认展示常用应用数",
        value = currentKbdSpec.maxCandidates,
        minimum = 4,
        maximum = 48,
        onValueChange = { v -> updateKbdSpec(currentKbdSpec.copy(maxCandidates = v.coerceIn(4, 48))) }
    )
}

@Composable
internal fun ComponentEditGeometrySection(
    item: ComponentItem,
    draft: ComponentEditDraft,
    liveState: GlobalMinusOneState,
    resolvedPageIndex: Int,
    originalPageId: String,
    parentContainer: ComponentItem?,
    pendingDraft: Boolean,
    repository: MinusOneRepository,
    palette: PanelPalette,
    modalTrack: Color,
    modalTextPrimary: Color,
    modalTextSecondary: Color,
    syncLive: () -> Boolean,
    onReportWriteResult: (LayoutMutationResult) -> Unit,
    onRequestClose: () -> Unit
) {
    val activePage = liveState.pages.getOrNull(resolvedPageIndex)
    val inGridContainer = parentContainer?.containerLayout == ContainerLayoutType.GRID
    val inGridPage = parentContainer == null && activePage?.layoutType == PageLayoutType.GRID
    if (inGridPage || inGridContainer) {
        val maxColsHint = if (inGridContainer) {
            parentContainer!!.containerColumns.coerceIn(1, 8)
        } else {
            com.example.globalminusone.data.policy.derivePageGridMetrics(
                availableWidthDp = repository.estimatedPageGridWidthDp(),
                itemSizeDp = activePage?.gridItemSizeDp ?: 58,
                itemGapDp = activePage?.gridItemGapDp ?: 8,
                columnCount = activePage?.gridColumnCount ?: 0,
                iconSizeDp = activePage?.gridIconSizeDp ?: 0
            ).columns
        }
        Text(
            text = if (inGridContainer) "容器内占格（最多 ${maxColsHint} 列）" else "网格占格（列 × 行）",
            color = modalTextSecondary,
            fontSize = 11.sp
        )
        Text("多格跨度快捷预设", color = palette.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                Triple("默认", 0, 0),
                Triple("1×1", 1, 1),
                Triple("2×1", 2, 1),
                Triple("2×2", 2, 2),
                Triple("3×2", 3, 2),
                Triple("整行×1", com.example.globalminusone.data.policy.GRID_SPAN_FULL_ROW, 1),
                Triple("整行×2", com.example.globalminusone.data.policy.GRID_SPAN_FULL_ROW, 2),
                Triple("整行×4", com.example.globalminusone.data.policy.GRID_SPAN_FULL_ROW, 4),
                Triple("整行×6", com.example.globalminusone.data.policy.GRID_SPAN_FULL_ROW, 6)
            ).forEach { (presetLabel, sx, sy) ->
                val activeSpan = draft.gridSpanX == sx && draft.gridSpanY == sy
                Surface(
                    onClick = {
                        draft.gridSpanX = sx
                        draft.gridSpanY = sy
                        if (sy > 0) draft.autoHeight = false
                        if (inGridContainer && sx > 0 && !isContainerGridIconItem(item)) {
                            val hostCols = liveState.advancedConfig.gridColumns.coerceIn(8, 64)
                            val effCols = if (sx >= com.example.globalminusone.data.policy.GRID_SPAN_FULL_ROW) maxColsHint else sx
                            draft.w = containerGridSpanWidth(effCols, maxColsHint, hostCols, parentContainer!!.containerItemGapDp)
                        }
                        syncLive()
                    },
                    shape = RoundedCornerShape(8.dp),
                    color = if (activeSpan) palette.accent else modalTrack
                ) {
                    Text(
                        presetLabel,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                        fontSize = 11.sp,
                        fontWeight = if (activeSpan) FontWeight.Bold else FontWeight.Normal,
                        color = if (activeSpan) Color.White else modalTextPrimary,
                        maxLines = 1
                    )
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val displaySpanX = if (draft.gridSpanX >= com.example.globalminusone.data.policy.GRID_SPAN_FULL_ROW) maxColsHint else draft.gridSpanX
            NumberStepper(
                label = "占格列数 (0默认)",
                value = displaySpanX,
                minimum = 0,
                maximum = 12,
                onValueChange = { v ->
                    val clamped = v.coerceIn(0, 12)
                    draft.gridSpanX = clamped
                    if (inGridContainer && clamped > 0 && !isContainerGridIconItem(item)) {
                        val hostCols = repository.state.value.advancedConfig.gridColumns.coerceIn(8, 64)
                        draft.w = containerGridSpanWidth(clamped, maxColsHint, hostCols, parentContainer!!.containerItemGapDp)
                    }
                    syncLive()
                },
                modifier = Modifier.weight(1f)
            )
            NumberStepper(
                label = "占格行数 (0默认)",
                value = draft.gridSpanY,
                minimum = 0,
                maximum = 12,
                onValueChange = { v ->
                    draft.gridSpanY = v.coerceIn(0, 12)
                    if (draft.gridSpanY > 0) draft.autoHeight = false
                    syncLive()
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
    val freeGeometry = !inGridPage && !inGridContainer
    if (freeGeometry) {
        Text(
            text = if (parentContainer == null && activePage?.layoutType == PageLayoutType.LINEAR) "线性卡片宽高" else "自由布局坐标与宽高",
            color = palette.accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
    }

    if (item.type in setOf(ComponentType.FOLDER, ComponentType.CONTAINER_BOX, ComponentType.OPERATION_BAR, ComponentType.APP_ICON, ComponentType.CUSTOM_SHORTCUT, ComponentType.STATIC_SHORTCUT)) {
        PropertySwitch("按内容自动高度", draft.autoHeight) {
            draft.autoHeight = it
            if (it) draft.gridSpanY = 0
            syncLive()
        }
    }
    if (liveState.pages.getOrNull(resolvedPageIndex)?.layoutType == PageLayoutType.LINEAR) {
        Text("线性布局按顺序排列，可调宽高；切换网格或自由布局后可多格摆放与缩放。", color = modalTextSecondary, fontSize = 11.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                if (pendingDraft && !syncLive()) return@OutlinedButton
                val result = repository.trySetPageLayoutType(originalPageId, PageLayoutType.GRID)
                onReportWriteResult(result)
                if (result == LayoutMutationResult.APPLIED) onRequestClose()
            }) {
                Text("切换网格布局", color = palette.accent, fontSize = 12.sp)
            }
            OutlinedButton(onClick = {
                if (pendingDraft && !syncLive()) return@OutlinedButton
                val result = repository.trySetPageLayoutType(originalPageId, PageLayoutType.FREE)
                onReportWriteResult(result)
                if (result == LayoutMutationResult.APPLIED) onRequestClose()
            }) {
                Text("切换自由布局", color = palette.accent, fontSize = 12.sp)
            }
        }
    }
    if (freeGeometry && (parentContainer != null || activePage?.layoutType == PageLayoutType.FREE)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberStepper(
                label = "X坐标",
                value = draft.x,
                maximum = (liveState.advancedConfig.gridColumns - draft.w).coerceAtLeast(0),
                onValueChange = {
                    draft.x = it.coerceIn(0, (repository.state.value.advancedConfig.gridColumns - draft.w).coerceAtLeast(0))
                    syncLive()
                },
                modifier = Modifier.weight(1f)
            )
            NumberStepper(label = "Y坐标", value = draft.y, onValueChange = { draft.y = it.coerceAtLeast(0); syncLive() }, modifier = Modifier.weight(1f))
        }
    }
    if (freeGeometry) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberStepper(
                label = "W (宽)",
                value = draft.w,
                minimum = 1,
                maximum = (liveState.advancedConfig.gridColumns - if (parentContainer == null && activePage?.layoutType == PageLayoutType.LINEAR) 0 else draft.x).coerceAtLeast(1),
                onValueChange = {
                    draft.w = it.coerceIn(1, (repository.state.value.advancedConfig.gridColumns - if (parentContainer == null && activePage?.layoutType == PageLayoutType.LINEAR) 0 else draft.x).coerceAtLeast(1))
                    syncLive()
                },
                modifier = Modifier.weight(1f)
            )
            NumberStepper(
                label = "H (高)",
                value = draft.h,
                minimum = 1,
                maximum = 120,
                onValueChange = { draft.h = it.coerceIn(1, 120); draft.autoHeight = false; syncLive() },
                modifier = Modifier.weight(1f)
            )
        }
    }
    if (inGridContainer && !isContainerGridIconItem(item)) {
        Text("精细宽高微调 (清除对应跨格设置)", color = palette.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberStepper(
                label = "W (宽)",
                value = draft.w,
                minimum = 1,
                maximum = liveState.advancedConfig.gridColumns.coerceIn(8, 64),
                onValueChange = { v ->
                    draft.w = v.coerceIn(1, repository.state.value.advancedConfig.gridColumns.coerceIn(8, 64))
                    draft.gridSpanX = 0
                    syncLive()
                },
                modifier = Modifier.weight(1f)
            )
            NumberStepper(
                label = "H (高)",
                value = draft.h,
                minimum = 1,
                maximum = 120,
                onValueChange = { v ->
                    draft.h = v.coerceIn(1, 120)
                    draft.gridSpanY = 0
                    draft.autoHeight = false
                    syncLive()
                },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
internal fun ComponentEditAppearanceSection(
    draft: ComponentEditDraft,
    palette: PanelPalette,
    modalTrack: Color,
    modalTextPrimary: Color,
    syncLive: () -> Boolean
) {
    val bgSwatches = listOf(
        "纯白亮色" to 0xFFFFFFFFL, "柔和暖白" to 0xFFF7F8FAL,
        "暗黑深灰" to 0xFF1E222BL, "纯黑OLED" to 0xFF000000L, "雾蓝卡片" to 0xFF1E3A5FL
    )
    Text(text = "卡片背景色", color = palette.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    CompactColorSwatchRow(
        selectedHex = draft.selectedBgColor,
        swatches = bgSwatches,
        accent = palette.accent,
        track = modalTrack,
        textPrimary = modalTextPrimary
    ) { draft.selectedBgColor = it; syncLive() }

    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val bgAlphaText = if (draft.bgAlphaPercent >= 0) "${draft.bgAlphaPercent}%"
            else "跟随全局 (${palette.themeConfig.cardBgAlphaPercent}%)"
            Text(text = "背景不透明度: $bgAlphaText", color = modalTextPrimary, fontSize = 12.sp)
            if (draft.bgAlphaPercent >= 0) {
                Text(
                    text = "恢复跟随", color = palette.accent, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable { draft.bgAlphaPercent = -1; syncLive() }
                )
            }
        }
        Slider(
            value = (if (draft.bgAlphaPercent >= 0) draft.bgAlphaPercent else palette.themeConfig.cardBgAlphaPercent).toFloat(),
            onValueChange = { draft.bgAlphaPercent = it.toInt(); syncLive() },
            valueRange = 0f..100f,
            colors = SliderDefaults.colors(thumbColor = palette.accent, activeTrackColor = palette.accent)
        )
    }

    val textSwatches = listOf(
        "深炭黑字" to 0xFF1F2329L, "纯白亮字" to 0xFFFFFFFFL,
        "柔和灰白" to 0xFFD0D5DDL, "科技蓝字" to 0xFF2196F3L, "琥珀金字" to 0xFFF59E0BL
    )
    Text(text = "文字/标题颜色", color = palette.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    CompactColorSwatchRow(
        selectedHex = draft.selectedTextColor,
        swatches = textSwatches,
        accent = palette.accent,
        track = modalTrack,
        textPrimary = modalTextPrimary
    ) { draft.selectedTextColor = it; syncLive() }

    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val textAlphaText = if (draft.textAlphaPercent >= 0) "${draft.textAlphaPercent}%"
            else "跟随全局 (${palette.themeConfig.textAlphaPercent}%)"
            Text(text = "文字不透明度: $textAlphaText", color = modalTextPrimary, fontSize = 12.sp)
            if (draft.textAlphaPercent >= 0) {
                Text(
                    text = "恢复跟随", color = palette.accent, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable { draft.textAlphaPercent = -1; syncLive() }
                )
            }
        }
        Slider(
            value = (if (draft.textAlphaPercent >= 0) draft.textAlphaPercent else palette.themeConfig.textAlphaPercent).toFloat(),
            onValueChange = { draft.textAlphaPercent = it.toInt(); syncLive() },
            valueRange = 10f..100f,
            colors = SliderDefaults.colors(thumbColor = palette.accent, activeTrackColor = palette.accent)
        )
    }

    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val cornerText = if (draft.cornerRadius < 0) "跟随全局 (${palette.themeConfig.cardCornerRadiusDp}dp)" else "${draft.cornerRadius}dp"
            Text(text = "卡片圆角: $cornerText", color = modalTextPrimary, fontSize = 12.sp)
            if (draft.cornerRadius >= 0) {
                Text(
                    text = "恢复跟随", color = palette.accent, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable { draft.cornerRadius = -1; syncLive() }
                )
            }
        }
        Slider(
            value = (if (draft.cornerRadius < 0) palette.themeConfig.cardCornerRadiusDp else draft.cornerRadius).toFloat(),
            onValueChange = { draft.cornerRadius = it.toInt(); syncLive() },
            valueRange = 0f..50f,
            colors = SliderDefaults.colors(thumbColor = palette.accent, activeTrackColor = palette.accent)
        )
    }

    var showRotation by remember { mutableStateOf(draft.rotation != 0) }
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(modalTrack)
            .clickable { showRotation = !showRotation }.padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("旋转角度 (${draft.rotation}°)", color = modalTextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Text(if (showRotation) "收起" else "展开", color = palette.accent, fontSize = 11.sp)
    }
    if (showRotation) {
        Column {
            NumberStepper("旋转角度 (°)", draft.rotation, { draft.rotation = it; syncLive() }, maximum = 360)
            Slider(
                value = draft.rotation.toFloat(),
                onValueChange = { draft.rotation = it.toInt(); syncLive() },
                valueRange = 0f..360f,
                colors = SliderDefaults.colors(thumbColor = palette.accent, activeTrackColor = palette.accent)
            )
        }
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable @Composable
private fun CompactColorSwatchRow(
    selectedHex: Long?,
    swatches: List<Pair<String, Long>>,
    accent: Color,
    track: Color,
    textPrimary: Color,
    onSelect: (Long?) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val followActive = selectedHex == null
        val followBg = if (followActive) accent else track
        val followFg = if (followActive) Color.White else textPrimary
        val followWeight = if (followActive) FontWeight.SemiBold else FontWeight.Medium
        Box(
            modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(followBg)
                .clickable { onSelect(null) }.padding(horizontal = 10.dp, vertical = 5.dp)
        ) { Text("跟随全局", fontSize = 11.sp, fontWeight = followWeight, color = followFg) }
        swatches.forEach { (label, hex) ->
            val isSelected = selectedHex == hex
            val ringWidth = if (isSelected) 2.dp else 0.8.dp
            val ringColor = if (isSelected) accent else textPrimary.copy(alpha = 0.25f)
            Box(
                modifier = Modifier.size(24.dp).clip(CircleShape).background(Color(hex))
                    .border(ringWidth, ringColor, CircleShape)
                    .semantics { contentDescription = label; selected = isSelected }
                    .clickable { onSelect(hex) }
            )
        }
    }
}

@Composable
internal fun ComponentEditContainerSection(
    section: String,
    item: ComponentItem,
    draft: ComponentEditDraft,
    liveState: GlobalMinusOneState,
    resolvedPageIndex: Int,
    liveChildren: List<ComponentItem>,
    repository: MinusOneRepository,
    palette: PanelPalette,
    modalTrack: Color,
    modalTextPrimary: Color,
    modalTextSecondary: Color,
    syncLive: () -> Boolean
) {
    when (section) {
        "容器与行为", "内部排列", "内部尺寸与间距" -> {
            if (item.type == ComponentType.CONTAINER_BOX) {
                PropertySwitch("紧凑容器", draft.containerCompact) { draft.containerCompact = it; syncLive() }
            }
            PropertySectionCard(title = "排列模式") {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = modalTrack,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(
                            ContainerLayoutType.GRID to "自动排列",
                            ContainerLayoutType.FREE to "自由摆放"
                        ).forEach { (mode, label) ->
                            val selected = draft.containerLayout == mode
                            Surface(
                                onClick = { draft.containerLayout = mode; syncLive() },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(8.dp),
                                color = if (selected) palette.accent else Color.Transparent
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (selected) {
                                        Icon(
                                            Icons.Rounded.Check,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(14.dp).padding(end = 3.dp)
                                        )
                                    }
                                    Text(
                                        text = label,
                                        color = if (selected) Color.White else modalTextPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (draft.containerLayout == ContainerLayoutType.GRID) {
                GridDimensionControls(
                    draft.containerColumns,
                    draft.iconSize,
                    draft.itemGap,
                    onColumns = { draft.containerColumns = it; syncLive() },
                    onIconSize = { draft.iconSize = it; draft.itemSize = 0; syncLive() },
                    onGap = { draft.itemGap = it; syncLive() },
                    maxColumns = 8,
                    allowAutoColumns = false,
                    rowGapDp = draft.rowGap.coerceIn(com.example.globalminusone.data.MIN_GRID_GAP_DP, com.example.globalminusone.data.MAX_GRID_GAP_DP),
                    onRowGap = { draft.rowGap = it; draft.itemSize = 0; syncLive() }
                )
                val compactDensity = androidx.compose.ui.platform.LocalDensity.current
                val compactPresentation = LocalContainerPresentation.current
                val fallbackWidthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.toFloat()
                Surface(
                    onClick = {
                        val liveContainer = liveChildren.findComponent(item.id) ?: item
                        val availableWidthDp = compactPresentation?.panelBounds?.let { bounds ->
                            with(compactDensity) { (bounds.right - bounds.left).toDp().value }
                        } ?: fallbackWidthDp
                        val compactMetrics = containerCompactTargetMetrics(
                            item = liveContainer.copy(containerColumns = draft.containerColumns.coerceIn(1, 8)),
                            availableWidthDp = availableWidthDp,
                            editingInside = true,
                            gridColumns = liveState.advancedConfig.gridColumns,
                            configuredHeightUnitDp = liveState.advancedConfig.heightUnitDp
                        )
                        repository.compactContainerGridPlacements(
                            pageIndex = resolvedPageIndex,
                            containerId = item.id,
                            widthDp = compactMetrics.widthDp,
                            stepYDp = compactMetrics.stepYDp,
                            iconColumns = compactMetrics.columns
                        )
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = palette.accent.copy(alpha = 0.12f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Rounded.GridView, contentDescription = null, tint = palette.accent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("紧凑对齐子卡片", color = palette.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            } else {
                PropertySectionCard {
                    Text("子卡片按保存坐标与尺寸摆放，进入内部编辑后可长按拖动调整位置。", color = modalTextSecondary, fontSize = 12.sp)
                }
            }
        }
        "图标与文字留白" -> {
            PropertySectionCard {
                Text("应用于网格中的每项；上下内边距分别作用于顶部和底部，图文间隔作用于图标与标题之间。", color = modalTextSecondary, fontSize = 12.sp)
                if (draft.itemSize > 0) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("旧版固定格尺寸 ${draft.itemSize}dp 仍生效", color = modalTextSecondary, fontSize = 12.sp)
                        Surface(onClick = { draft.itemSize = 0; syncLive() }, shape = RoundedCornerShape(8.dp), color = palette.accent.copy(alpha = 0.12f)) {
                            Text("改为按内容自动", color = palette.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
                        }
                    }
                }
                NumberStepper("上下内边距 (dp)", draft.itemPaddingVertical, { draft.itemPaddingVertical = it; syncLive() }, minimum = 0, maximum = 48)
                NumberStepper(
                    "图文间隔 (dp)",
                    draft.iconLabelGap,
                    { draft.iconLabelGap = it; syncLive() },
                    minimum = com.example.globalminusone.data.MIN_ICON_LABEL_GAP_DP,
                    maximum = com.example.globalminusone.data.MAX_ICON_LABEL_GAP_DP
                )
                Surface(
                    onClick = { draft.itemPaddingVertical = 0; draft.iconLabelGap = 2; draft.itemSize = 0; syncLive() },
                    shape = RoundedCornerShape(9.dp),
                    color = modalTrack,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                        Text("恢复默认留白", color = modalTextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
        "文件夹窗口" -> {
            PropertySectionCard {
                Text(
                    "设为 0 表示按内容自动适应（1 列单竖条工具可自动收窄至 104dp）；手动宽度支持 92–1200dp，窄窗在浏览态自动将编辑与属性收纳进 ⋮ 菜单。",
                    color = modalTextSecondary,
                    fontSize = 12.sp
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(onClick = { draft.popupWidth = 0; syncLive() }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(9.dp), color = modalTrack) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 7.dp)) {
                            Text("宽度自动", color = modalTextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    Surface(onClick = { draft.popupWidth = 104; syncLive() }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(9.dp), color = modalTrack) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 7.dp)) {
                            Text("极简 104dp", color = modalTextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    Surface(onClick = { draft.popupHeight = 0; syncLive() }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(9.dp), color = modalTrack) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 7.dp)) {
                            Text("高度自动", color = modalTextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                NumberStepper("窗口宽度 (dp)", draft.popupWidth, { draft.popupWidth = it; syncLive() }, minimum = 0, maximum = 1200)
                NumberStepper("窗口高度 (dp)", draft.popupHeight, { draft.popupHeight = it; syncLive() }, minimum = 0, maximum = 1200)
            }
        }
    }
}
