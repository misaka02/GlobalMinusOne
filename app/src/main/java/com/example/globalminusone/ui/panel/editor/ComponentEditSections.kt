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
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.shell.InspectorCompactSlider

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
    onTextEdit: () -> Unit = { syncLive() },
    onPickIcon: () -> Unit = {},
    onRestoreIcon: (() -> Unit)? = null,
    onPickFileOrImage: (isImage: Boolean) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ContentTitleAndIconBlock(
            item.type, draft, palette.accent, modalTrack, modalTextPrimary, modalTextSecondary,
            syncLive, onTextEdit, onPickIcon, onRestoreIcon
        )
        if (item.type == ComponentType.NOTE_CARD || item.type == ComponentType.TEXT_LABEL) {
            ContentNoteAndMarkdownBlock(
                item, draft, originalPageId, pendingDraft, palette.accent,
                modalTrack, modalTextPrimary, modalTextSecondary, syncLive, onTextEdit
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
            item, draft, repository, palette, modalTrack, modalTextPrimary, modalTextSecondary,
            syncLive, onTextEdit, onPickFileOrImage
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
    onTextEdit: () -> Unit,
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
        modifier = Modifier.fillMaxWidth().heightIn(min = 36.dp).clip(RoundedCornerShape(8.dp))
            .background(modalTrack).padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (draft.titleText.isEmpty()) Text("输入名称", color = modalTextSecondary, fontSize = 12.sp)
        BasicTextField(
            value = draft.titleText, onValueChange = { draft.titleText = it; onTextEdit() },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            textStyle = TextStyle(color = modalTextPrimary, fontSize = 12.sp), cursorBrush = SolidColor(accent)
        )
    }
    if (isIconTile) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(modalTrack)
                    .clickable(onClick = onPickIcon).padding(vertical = 7.dp)
            ) { Text("更换图标", color = modalTextPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium) }
            if (onRestoreIcon != null) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(modalTrack)
                        .clickable(onClick = onRestoreIcon).padding(vertical = 7.dp)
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
    syncLive: () -> Boolean,
    onTextEdit: () -> Unit
) {
    Text(text = "文本内容", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    Box(
        modifier = Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(8.dp)).background(modalTrack)
    ) {
        BasicTextField(
            value = draft.textContent,
            onValueChange = { draft.textContent = it; onTextEdit() },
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
    onTextEdit: () -> Unit,
    onPickFileOrImage: (isImage: Boolean) -> Unit
) {
    when (item.type) {
        ComponentType.APP_ICON -> AppLaunchModeRow(draft, palette.accent, modalTrack, modalTextPrimary, syncLive)
        ComponentType.SINGLE_IMAGE, ComponentType.FILE_SHORTCUT -> {
            val isImage = item.type == ComponentType.SINGLE_IMAGE
            if (!isImage) Text("文件在面板内预览；权限失效时可重新选择。", color = modalTextSecondary, fontSize = 11.5.sp)
            OutlinedButton(onClick = { onPickFileOrImage(isImage) }, modifier = Modifier.fillMaxWidth()) {
                Text(if (isImage) "选择 / 更换图片" else "重新选择文件", color = palette.accent)
            }
        }
        ComponentType.WEBSITE_LINK, ComponentType.CUSTOM_SHORTCUT -> {
            Text(text = "目标地址 / Intent", color = palette.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Box(modifier = Modifier.fillMaxWidth().heightIn(min = 36.dp).clip(RoundedCornerShape(8.dp))
                .background(modalTrack).padding(horizontal = 10.dp, vertical = 7.dp), contentAlignment = Alignment.CenterStart) {
                if (draft.intentUri.isEmpty()) Text("https:// 或 intent:#Intent;...", color = modalTextSecondary, fontSize = 12.sp)
                BasicTextField(value = draft.intentUri, onValueChange = { draft.intentUri = it; onTextEdit() },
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

@Suppress("LongParameterList")
@Composable
internal fun ComponentEditGeometrySection(
    item: ComponentItem,
    draft: ComponentEditDraft,
    liveState: GlobalMinusOneState,
    resolvedPageIndex: Int,
    parentContainer: ComponentItem?,
    repository: MinusOneRepository,
    palette: PanelPalette,
    modalTrack: Color,
    modalTextPrimary: Color,
    syncLive: () -> Boolean
) {
    val activePage = liveState.pages.getOrNull(resolvedPageIndex)
    val inGridContainer = parentContainer?.containerLayout == ContainerLayoutType.GRID
    val inGridPage = parentContainer == null && activePage?.layoutType == PageLayoutType.GRID
    val freeGeometry = !inGridPage && !inGridContainer
    val autoHeightSupported = item.type in setOf(
        ComponentType.FOLDER, ComponentType.CONTAINER_BOX, ComponentType.OPERATION_BAR,
        ComponentType.APP_ICON, ComponentType.CUSTOM_SHORTCUT, ComponentType.STATIC_SHORTCUT
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (inGridPage || inGridContainer) {
            GridSpanEditorBlock(
                item, draft, liveState, activePage, parentContainer, inGridContainer,
                repository, palette, modalTrack, modalTextPrimary, syncLive
            )
        }
        if (freeGeometry) {
            val isLinear = parentContainer == null && activePage?.layoutType == PageLayoutType.LINEAR
            Text(
                text = if (isLinear) "线性卡片宽高" else "自由布局坐标与宽高",
                color = palette.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold
            )
        }
        if (autoHeightSupported) {
            PropertySwitch("按内容自动高度", draft.autoHeight) {
                draft.autoHeight = it
                if (it) draft.gridSpanY = 0
                syncLive()
            }
        }
        FreeCardBoundsEditorBlock(
            item, draft, liveState, activePage, parentContainer, inGridContainer,
            freeGeometry, repository, palette, syncLive
        )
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
    Text(text = "卡片背景色", color = palette.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    com.example.globalminusone.ui.CardBgColorPicker(
        selectedHex = draft.selectedBgColor,
        accent = palette.accent,
        trackColor = modalTrack,
        textPrimary = modalTextPrimary,
        textSecondary = modalTextPrimary.copy(alpha = 0.68f),
        allowFollowGlobal = true,
        onSelect = { hex ->
            draft.selectedBgColor = hex
            val nextAlpha = com.example.globalminusone.data.policy.resolvePerCardBgSelectionAlpha(
                selectedBgColor = hex,
                currentItemBgAlphaPercent = draft.bgAlphaPercent,
                theme = palette.themeConfig
            )
            if (nextAlpha != draft.bgAlphaPercent) {
                draft.bgAlphaPercent = nextAlpha
            }
            syncLive()
        }
    )

    val effectiveGlobalAlpha = if (palette.themeConfig.cardBackground) palette.themeConfig.cardBgAlphaPercent else 0
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val bgAlphaText = if (draft.bgAlphaPercent >= 0) "${draft.bgAlphaPercent}%"
            else "跟随全局 (${effectiveGlobalAlpha}%)"
            Text(text = "背景不透明度: $bgAlphaText", color = modalTextPrimary, fontSize = 12.sp)
            if (draft.bgAlphaPercent >= 0) {
                Text(
                    text = "恢复跟随", color = palette.accent, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable { draft.bgAlphaPercent = -1; syncLive() }
                )
            }
        }
        InspectorCompactSlider(
            value = (if (draft.bgAlphaPercent >= 0) draft.bgAlphaPercent else effectiveGlobalAlpha).toFloat(),
            onValueChange = { draft.bgAlphaPercent = it.toInt(); syncLive() },
            valueRange = 0f..100f,
            accent = palette.accent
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
        InspectorCompactSlider(
            value = (if (draft.textAlphaPercent >= 0) draft.textAlphaPercent else palette.themeConfig.textAlphaPercent).toFloat(),
            onValueChange = { draft.textAlphaPercent = it.toInt(); syncLive() },
            valueRange = 10f..100f,
            accent = palette.accent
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
        InspectorCompactSlider(
            value = (if (draft.cornerRadius < 0) palette.themeConfig.cardCornerRadiusDp else draft.cornerRadius).toFloat(),
            onValueChange = { draft.cornerRadius = it.toInt(); syncLive() },
            valueRange = 0f..50f,
            accent = palette.accent
        )
    }

    var showRotation by remember { mutableStateOf(draft.rotation != 0) }
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(modalTrack)
            .clickable { showRotation = !showRotation }.padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("旋转角度 (${draft.rotation}°)", color = modalTextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Text(if (showRotation) "收起" else "展开", color = palette.accent, fontSize = 11.sp)
    }
    if (showRotation) {
        Column {
            NumberStepper("旋转角度 (°)", draft.rotation, { draft.rotation = it; syncLive() }, maximum = 360)
            InspectorCompactSlider(
                value = draft.rotation.toFloat(),
                onValueChange = { draft.rotation = it.toInt(); syncLive() },
                valueRange = 0f..360f,
                accent = palette.accent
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

@Suppress("LongParameterList")
@Composable
internal fun ComponentEditContainerSection(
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
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (item.type == ComponentType.CONTAINER_BOX) {
            PropertySwitch("紧凑容器", draft.containerCompact) { draft.containerCompact = it; syncLive() }
        }
        ContainerLayoutModeCard(draft.containerLayout, palette.accent, modalTrack, modalTextPrimary) {
            draft.containerLayout = it; syncLive()
        }
        if (draft.containerLayout == ContainerLayoutType.GRID) {
            ContainerGridLayoutBlock(
                item, draft, liveState, resolvedPageIndex, liveChildren,
                repository, palette, modalTextSecondary, syncLive
            )
        } else {
            PropertySectionCard {
                Text("子卡片按保存坐标与尺寸摆放，进入内部编辑后可长按拖动调整位置。", color = modalTextSecondary, fontSize = 11.5.sp)
            }
        }
        ContainerFolderWindowCard(item, draft, modalTrack, modalTextPrimary, syncLive)
    }
}
