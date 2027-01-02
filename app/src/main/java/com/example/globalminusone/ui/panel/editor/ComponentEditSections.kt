package com.example.globalminusone.ui.panel.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.AppLaunchMode
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentOrientation
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.policy.AppKeyboardLauncherSpec
import com.example.globalminusone.data.policy.KeyboardCandidateOrderMode
import com.example.globalminusone.data.policy.KeyboardCardLayout
import com.example.globalminusone.data.policy.LauncherCardPresentationMode
import com.example.globalminusone.data.policy.POPOUT_CAPABLE_CARD_TYPES
import com.example.globalminusone.data.policy.SHELL_COMMAND_TEMPLATES
import com.example.globalminusone.data.policy.ShellCommandSpec
import com.example.globalminusone.data.policy.ShellExecutionMode
import com.example.globalminusone.data.policy.isSingleIconLauncherItem
import com.example.globalminusone.data.policy.mergeFloatingPodStyleParams
import com.example.globalminusone.data.policy.withFloatingPodStyle
import com.example.globalminusone.data.state.PanelComponentEditSlice
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.PanelPalette
import com.example.globalminusone.ui.panel.keyboard.FloatingPodStyleDialog
import com.example.globalminusone.ui.panel.shell.LocalInspectorHintHandler
import com.example.globalminusone.ui.shared.GmoCollapsibleSummaryCard
import com.example.globalminusone.ui.shared.GmoCompactSwitch
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.GmoHorizontalPresetRail
import com.example.globalminusone.ui.shared.GmoPresetChipItem
import com.example.globalminusone.ui.shared.GmoSectionCaption
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.GmoSegmentOption
import com.example.globalminusone.ui.shared.GmoSegmentedControl
import com.example.globalminusone.ui.shared.GmoSlimSliderRow
import com.example.globalminusone.ui.shared.clickableWithHint
import com.example.globalminusone.ui.shared.gmoDragPeekChromeFade
import kotlin.math.roundToInt

@Immutable
private data class AppearanceExactInputTarget(
    val label: String,
    val value: Int,
    val minimum: Int,
    val maximum: Int,
    val onApply: (Int) -> Unit
)

@Composable
internal fun OrientationSelectorRow(
    selected: ComponentOrientation,
    modifier: Modifier = Modifier,
    onSelect: (ComponentOrientation) -> Unit
) {
    val options = remember {
        ComponentOrientation.entries.map { GmoSegmentOption(it, it.label) }
    }
    GmoSegmentedControl(
        options = options,
        selected = selected,
        onSelect = onSelect,
        modifier = modifier,
        onShowHint = LocalInspectorHintHandler.current
    )
}

@Composable
internal fun PresentationModeSelectorRow(
    selected: LauncherCardPresentationMode,
    modifier: Modifier = Modifier,
    onSelect: (LauncherCardPresentationMode) -> Unit
) {
    val options = remember {
        LauncherCardPresentationMode.entries.map { GmoSegmentOption(it, it.label) }
    }
    GmoSegmentedControl(
        options = options,
        selected = selected,
        onSelect = onSelect,
        modifier = modifier,
        onShowHint = LocalInspectorHintHandler.current
    )
}

private fun isIconTileCardType(type: ComponentType): Boolean = type in setOf(
    ComponentType.APP_ICON, ComponentType.CUSTOM_SHORTCUT, ComponentType.STATIC_SHORTCUT,
    ComponentType.WEBSITE_LINK, ComponentType.FILE_SHORTCUT, ComponentType.SUB_PANEL_ENTRY
)

@Composable
internal fun ComponentEditContentSection(
    item: ComponentItem,
    draft: ComponentEditDraft,
    originalPageId: String,
    pendingDraft: Boolean,
    repository: MinusOneRepository,
    syncLive: () -> Boolean,
    onTextEdit: () -> Unit = { syncLive() },
    onPickIcon: () -> Unit = {},
    onRestoreIcon: (() -> Unit)? = null,
    onPickFileOrImage: (isImage: Boolean) -> Unit
) {
    val colors = GmoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ContentTitleAndIconBlock(
            type = item.type,
            draft = draft,
            syncLive = syncLive,
            onTextEdit = onTextEdit,
            onPickIcon = onPickIcon,
            onRestoreIcon = onRestoreIcon
        )
        if (item.type == ComponentType.NOTE_CARD || item.type == ComponentType.TEXT_LABEL) {
            ContentNoteAndMarkdownBlock(
                item = item,
                draft = draft,
                originalPageId = originalPageId,
                pendingDraft = pendingDraft,
                syncLive = syncLive,
                onTextEdit = onTextEdit
            )
        }
        if (item.type == ComponentType.CUSTOM_CARD) {
            GmoSectionCard {
                com.example.globalminusone.ui.panel.customcard.CustomCardPropertyEditorSection(
                    draft = draft,
                    accent = colors.accent,
                    track = colors.surfaceWell,
                    textPrimary = colors.textPrimary,
                    textSecondary = colors.textSecondary,
                    onSyncLive = { syncLive() }
                )
            }
        }
        if (item.type == ComponentType.SHELL_COMMAND) {
            ContentShellCommandBlock(item, draft, syncLive, onTextEdit)
        }
        ContentPopoutStyleBlock(item, draft, syncLive)
        ContentTargetSpecificBlock(
            item = item,
            draft = draft,
            repository = repository,
            syncLive = syncLive,
            onTextEdit = onTextEdit,
            onPickFileOrImage = onPickFileOrImage
        )
        if (item.type == ComponentType.APP_KEYBOARD_LAUNCHER) {
            ContentKeyboardLauncherBlock(item, draft, syncLive)
        }
    }
}

@Composable
private fun ContentTitleAndIconBlock(
    type: ComponentType,
    draft: ComponentEditDraft,
    syncLive: () -> Boolean,
    onTextEdit: () -> Unit,
    onPickIcon: () -> Unit,
    onRestoreIcon: (() -> Unit)?
) {
    val colors = GmoTheme.colors
    val onShowHint = LocalInspectorHintHandler.current
    val isIconTile = isIconTileCardType(type)

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = if (isIconTile) "名称与图标" else "标题与显示")
        GmoSectionCard {
            Row(
                modifier = Modifier.fillMaxWidth().gmoDragPeekChromeFade(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TitleWellInput(
                    value = draft.titleText,
                    placeholder = if (isIconTile) "输入显示名称" else "输入卡片标题",
                    onValueChange = { draft.titleText = it; onTextEdit() },
                    modifier = Modifier.weight(1f)
                )
                if (isIconTile) {
                    IconTileInlineActions(onPickIcon, onRestoreIcon, onShowHint)
                } else {
                    TitleBarToggleInline(
                        checked = draft.showTitle,
                        onCheckedChange = { commitComponentLayoutEdit(draft, syncLive) { showTitle = it } },
                        onShowHint = onShowHint
                    )
                }
            }
        }
    }
}

@Composable
private fun TitleWellInput(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = GmoTheme.colors
    Box(
        modifier = modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
            .background(colors.surfaceWell)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (value.isEmpty()) {
            Text(text = placeholder, color = colors.textMuted, fontSize = 12.sp)
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            textStyle = TextStyle(color = colors.textPrimary, fontSize = 12.5.sp),
            cursorBrush = SolidColor(colors.accent)
        )
    }
}

@Composable
private fun IconTileInlineActions(
    onPickIcon: () -> Unit,
    onRestoreIcon: (() -> Unit)?,
    onShowHint: ((String) -> Unit)?
) {
    val colors = GmoTheme.colors
    val chipShape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp)
    val pickMod = if (onShowHint != null) {
        Modifier.clickableWithHint("选择自定义图标图片", onShowHint, onClick = onPickIcon)
    } else {
        Modifier.clickable(onClick = onPickIcon)
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = 36.dp)
            .clip(chipShape)
            .background(colors.surfaceControl)
            .then(pickMod)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text("换图标", color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
    if (onRestoreIcon != null) {
        val restoreMod = if (onShowHint != null) {
            Modifier.clickableWithHint("恢复组件默认图标", onShowHint, onClick = onRestoreIcon)
        } else {
            Modifier.clickable(onClick = onRestoreIcon)
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(36.dp)
                .clip(chipShape)
                .background(colors.accentSoft)
                .then(restoreMod)
        ) {
            Icon(Icons.Rounded.RestartAlt, contentDescription = "恢复默认图标", tint = colors.accentText, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun TitleBarToggleInline(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onShowHint: ((String) -> Unit)?
) {
    val colors = GmoTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("标题栏", color = colors.textSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        GmoCompactSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            hint = "切换是否显示卡片顶部标题栏",
            onShowHint = onShowHint,
            colors = colors
        )
    }
}

@Composable
private fun ContentNoteAndMarkdownBlock(
    item: ComponentItem,
    draft: ComponentEditDraft,
    originalPageId: String,
    pendingDraft: Boolean,
    syncLive: () -> Boolean,
    onTextEdit: () -> Unit
) {
    val colors = GmoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "文本内容")
        GmoSectionCard {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp)
                    .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
                    .background(colors.surfaceWell)
            ) {
                BasicTextField(
                    value = draft.textContent,
                    onValueChange = { draft.textContent = it; onTextEdit() },
                    modifier = Modifier.fillMaxSize().padding(10.dp),
                    textStyle = TextStyle(color = colors.textPrimary, fontSize = 12.5.sp),
                    cursorBrush = SolidColor(colors.accent)
                )
            }
            if (item.type == ComponentType.NOTE_CARD) {
                GmoHairlineDivider(colors = colors)
                val resolvedMdUri = com.example.globalminusone.data.policy.resolveNoteMarkdownUri(draft.markdownUri, draft.intentUri)
                com.example.globalminusone.ui.panel.tools.NoteMarkdownBindingSection(
                    pageId = originalPageId,
                    componentId = item.id,
                    pendingDraft = pendingDraft,
                    boundUri = resolvedMdUri,
                    boundSubtitle = item.subtitle,
                    fileTemplate = draft.markdownFileTemplate,
                    entryTemplate = draft.markdownEntryTemplate,
                    accent = colors.accent,
                    textPrimary = colors.textPrimary,
                    textSecondary = colors.textSecondary,
                    onFileTemplateChange = { draft.markdownFileTemplate = it; onTextEdit() },
                    onEntryTemplateChange = { draft.markdownEntryTemplate = it; onTextEdit() },
                    onClearBinding = {
                        commitComponentLayoutEdit(draft, syncLive) {
                            markdownUri = ""
                            if (com.example.globalminusone.data.policy.isValidMarkdownBindingUri(intentUri)) intentUri = ""
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun ContentShellCommandBlock(
    item: ComponentItem,
    draft: ComponentEditDraft,
    syncLive: () -> Boolean,
    onTextEdit: () -> Unit
) {
    val colors = GmoTheme.colors
    val onShowHint = LocalInspectorHintHandler.current
    val currentSpec = ShellCommandSpec.fromComponent(item.copy(textContent = draft.textContent, intentUri = draft.intentUri))
    val highRisk = ShellCommandSpec.isHighRiskCommand(draft.textContent)
    fun updateShellSpecImmediate(updated: ShellCommandSpec, newTitle: String? = null) {
        commitComponentLayoutEdit(draft, syncLive) {
            if (newTitle != null) titleText = newTitle
            textContent = updated.command
            intentUri = updated.encodeToIntentUri()
        }
    }
    val templateItems = remember {
        SHELL_COMMAND_TEMPLATES.map { tpl -> GmoPresetChipItem(tpl, tpl.title) }
    }
    val activeTemplate = SHELL_COMMAND_TEMPLATES.firstOrNull { tpl ->
        draft.textContent.trim() == tpl.command.trim() && currentSpec.mode == tpl.mode
    }
    val modeOptions = remember {
        ShellExecutionMode.entries.map { GmoSegmentOption(it, it.badge) }
    }
    val timeoutOptions = remember {
        listOf(5, 10, 20, 45).map { GmoSegmentOption(it, "${it}s") }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "Shell 脚本与执行策略")
        GmoSectionCard {
            GmoHorizontalPresetRail(
                items = templateItems,
                selected = activeTemplate,
                onSelect = { tpl ->
                    updateShellSpecImmediate(
                        updated = currentSpec.copy(
                            command = tpl.command,
                            mode = tpl.mode,
                            requireConfirm = tpl.requireConfirm,
                            preferCompactTile = tpl.preferCompactTile
                        ),
                        newTitle = tpl.title
                    )
                },
                onShowHint = onShowHint,
                colors = colors
            )
            GmoSegmentedControl(
                options = modeOptions,
                selected = currentSpec.mode,
                onSelect = { updateShellSpecImmediate(currentSpec.copy(mode = it)) },
                onShowHint = onShowHint,
                colors = colors
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 76.dp, max = 140.dp)
                    .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
                    .background(colors.surfaceWell)
            ) {
                BasicTextField(
                    value = draft.textContent,
                    onValueChange = { rawCmd ->
                        val cmd = rawCmd.take(4096)
                        draft.textContent = cmd
                        draft.intentUri = currentSpec.copy(command = cmd).encodeToIntentUri()
                        onTextEdit()
                    },
                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                    textStyle = TextStyle(color = colors.textPrimary, fontSize = 12.sp),
                    cursorBrush = SolidColor(colors.accent)
                )
            }
            if (highRisk) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
                        .background(colors.destructiveSoft)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "检测到敏感关键字：运行时将强制要求二次确认。",
                        color = colors.destructive,
                        fontSize = 11.sp
                    )
                }
            }
            GmoHairlineDivider(colors = colors)
            InlinePropertySwitchRow(
                label = "紧凑 1×1 图标卡展示",
                checked = currentSpec.preferCompactTile,
                onChange = { updateShellSpecImmediate(currentSpec.copy(preferCompactTile = it)) }
            )
            InlinePropertySwitchRow(
                label = "执行前确认弹窗",
                checked = currentSpec.requireConfirm || highRisk,
                enabled = !highRisk,
                onChange = { updateShellSpecImmediate(currentSpec.copy(requireConfirm = it)) }
            )
            GmoHairlineDivider(colors = colors)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("超时", color = colors.textSecondary, style = GmoTypography.hint, fontWeight = FontWeight.Medium)
                GmoSegmentedControl(
                    options = timeoutOptions,
                    selected = currentSpec.timeoutSec,
                    onSelect = { updateShellSpecImmediate(currentSpec.copy(timeoutSec = it)) },
                    modifier = Modifier.weight(1f),
                    colors = colors
                )
            }
        }
    }
}

@Composable
private fun ContentPopoutStyleBlock(
    item: ComponentItem,
    draft: ComponentEditDraft,
    syncLive: () -> Boolean
) {
    if (item.type !in POPOUT_CAPABLE_CARD_TYPES) return
    val colors = GmoTheme.colors
    var showPodStyleDialog by remember(item.id) { mutableStateOf(false) }
    val draftPreviewItem = remember(
        item, draft.intentUri, draft.markdownUri, draft.gridSpanX, draft.gridSpanY,
        draft.w, draft.h, draft.selectedBgColor, draft.bgAlphaPercent, draft.selectedTextColor, draft.textAlphaPercent
    ) { draft.applyTo(item) }
    if (showPodStyleDialog) {
        FloatingPodStyleDialog(item = draftPreviewItem, onDismiss = { showPodStyleDialog = false }) { updatedStyle ->
            val mutated = withFloatingPodStyle(draftPreviewItem, updatedStyle)
            commitComponentLayoutEdit(draft, syncLive) {
                intentUri = mutated.intentUri
                markdownUri = mutated.markdownUri
            }.also { if (it) showPodStyleDialog = false }
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .gmoDragPeekChromeFade()
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp))
            .background(colors.surfaceCard)
            .clickable { showPodStyleDialog = true }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = "自定义弹出舱尺寸与样式",
            style = GmoTypography.rowLabel,
            color = colors.textPrimary,
            fontWeight = FontWeight.SemiBold
        )
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun ColumnScope.ContentTargetSpecificBlock(
    item: ComponentItem,
    draft: ComponentEditDraft,
    repository: MinusOneRepository,
    syncLive: () -> Boolean,
    onTextEdit: () -> Unit,
    onPickFileOrImage: (isImage: Boolean) -> Unit
) {
    when (item.type) {
        ComponentType.APP_ICON -> AppLaunchModeRow(draft, syncLive)
        ComponentType.SINGLE_IMAGE, ComponentType.FILE_SHORTCUT -> TargetFileOrImageSection(
            isImage = item.type == ComponentType.SINGLE_IMAGE,
            onPick = { onPickFileOrImage(item.type == ComponentType.SINGLE_IMAGE) }
        )
        ComponentType.WEBSITE_LINK, ComponentType.CUSTOM_SHORTCUT -> TargetUriSection(
            uri = draft.intentUri,
            onUriChange = { draft.intentUri = it; onTextEdit() }
        )
        ComponentType.SUB_PANEL_ENTRY -> SubPanelEntryLinkSection(
            draft = draft,
            repository = repository
        ) { syncLive() }
        else -> Unit
    }
}

@Composable
private fun TargetFileOrImageSection(
    isImage: Boolean,
    onPick: () -> Unit
) {
    val colors = GmoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(
            title = if (isImage) "图片资源" else "目标文件",
            subtitle = if (isImage) null else "文件在面板内预览，权限失效时可重选"
        )
        GmoSectionCard {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 38.dp)
                    .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
                    .background(colors.surfaceControl)
                    .clickable(onClick = onPick)
                    .padding(vertical = 8.dp)
            ) {
                Text(
                    text = if (isImage) "选择 / 更换图片" else "重新选择文件",
                    color = colors.textPrimary,
                    style = GmoTypography.rowLabel,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun TargetUriSection(
    uri: String,
    onUriChange: (String) -> Unit
) {
    val colors = GmoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "目标地址 / Intent")
        GmoSectionCard {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 38.dp)
                    .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
                    .background(colors.surfaceWell)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (uri.isEmpty()) {
                    Text("https:// 或 intent:#Intent;...", color = colors.textMuted, fontSize = 12.sp)
                }
                BasicTextField(
                    value = uri,
                    onValueChange = onUriChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    textStyle = TextStyle(color = colors.textPrimary, fontSize = 12.sp),
                    cursorBrush = SolidColor(colors.accent)
                )
            }
        }
    }
}

@Composable
private fun AppLaunchModeRow(
    draft: ComponentEditDraft,
    syncLive: () -> Boolean
) {
    val options = remember {
        listOf(
            GmoSegmentOption(AppLaunchMode.NORMAL, "普通打开", "使用默认全屏方式启动应用"),
            GmoSegmentOption(AppLaunchMode.FLOATING, "小窗打开", "以自由悬浮小窗启动支持的应用")
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "默认打开方式")
        GmoSectionCard {
            GmoSegmentedControl(
                options = options,
                selected = draft.appLaunchMode,
                onSelect = { commitComponentLayoutEdit(draft, syncLive) { appLaunchMode = it } },
                onShowHint = LocalInspectorHintHandler.current
            )
        }
    }
}

@Composable
private fun ContentKeyboardLauncherBlock(
    item: ComponentItem,
    draft: ComponentEditDraft,
    syncLive: () -> Boolean
) {
    val colors = GmoTheme.colors
    val onShowHint = LocalInspectorHintHandler.current
    val currentKbdSpec = remember(item, draft.intentUri, draft.gridSpanX, draft.gridSpanY, draft.w, draft.h) {
        val base = AppKeyboardLauncherSpec.fromIntentUri(draft.intentUri)
        if (!draft.intentUri.contains("mode=") && isSingleIconLauncherItem(draft.applyTo(item))) {
            base.copy(presentationMode = LauncherCardPresentationMode.POPUP_ICON)
        } else base
    }
    fun updateKbdSpec(next: AppKeyboardLauncherSpec) {
        commitComponentLayoutEdit(draft, syncLive) {
            intentUri = mergeFloatingPodStyleParams(next.encodeToIntentUri(), intentUri)
        }
    }
    val layoutOptions = remember {
        KeyboardCardLayout.entries.map { GmoSegmentOption(it, it.label) }
    }
    val orderOptions = remember {
        KeyboardCandidateOrderMode.entries.map { GmoSegmentOption(it, it.label) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "键盘快启设置")
        GmoSectionCard {
            GmoSegmentedControl(
                options = layoutOptions,
                selected = currentKbdSpec.layout,
                onSelect = { updateKbdSpec(currentKbdSpec.copy(layout = it)) },
                onShowHint = onShowHint,
                colors = colors
            )
            Text("候选排序方向", style = GmoTypography.hint, color = colors.textSecondary, fontWeight = FontWeight.Medium)
            GmoSegmentedControl(
                options = orderOptions,
                selected = currentKbdSpec.candidateOrderMode,
                onSelect = { updateKbdSpec(currentKbdSpec.copy(candidateOrderMode = it)) },
                onShowHint = onShowHint,
                colors = colors
            )
            GmoHairlineDivider(colors = colors)
            InlinePropertySwitchRow("全键盘显示数字行 (1-0)", currentKbdSpec.showNumberRow) {
                updateKbdSpec(currentKbdSpec.copy(showNumberRow = it))
            }
            InlinePropertySwitchRow("启动应用后自动清空输入", currentKbdSpec.clearAfterLaunch) {
                updateKbdSpec(currentKbdSpec.copy(clearAfterLaunch = it))
            }
            InlinePropertySwitchRow("仅剩唯一匹配时自动启动", currentKbdSpec.autoLaunchSingleMatch) {
                updateKbdSpec(currentKbdSpec.copy(autoLaunchSingleMatch = it))
            }
            InlinePropertySwitchRow("候选应用显示名称", currentKbdSpec.showAppLabels) {
                updateKbdSpec(currentKbdSpec.copy(showAppLabels = it))
            }
            GmoHairlineDivider(colors = colors)
            NumberStepper(
                label = "默认展示常用应用数",
                value = currentKbdSpec.maxCandidates,
                minimum = 4,
                maximum = 48,
                onValueChange = { v -> updateKbdSpec(currentKbdSpec.copy(maxCandidates = v.coerceIn(4, 48))) }
            )
        }
    }
}

@Composable
internal fun ComponentEditGeometrySection(
    item: ComponentItem,
    draft: ComponentEditDraft,
    liveSlice: PanelComponentEditSlice,
    resolvedPageIndex: Int,
    parentContainer: ComponentItem?,
    repository: MinusOneRepository,
    syncLive: () -> Boolean
) {
    val activePage = liveSlice.pages.getOrNull(resolvedPageIndex)
    val inGridContainer = parentContainer?.containerLayout == ContainerLayoutType.GRID
    val inGridPage = parentContainer == null && activePage?.layoutType == PageLayoutType.GRID
    val freeGeometry = !inGridPage && !inGridContainer
    val autoHeightSupported = item.type in setOf(
        ComponentType.FOLDER, ComponentType.CONTAINER_BOX, ComponentType.OPERATION_BAR,
        ComponentType.APP_ICON, ComponentType.CUSTOM_SHORTCUT, ComponentType.STATIC_SHORTCUT
    )
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (inGridPage || inGridContainer) {
            GridSpanEditorBlock(
                item = item,
                draft = draft,
                liveSlice = liveSlice,
                activePage = activePage,
                parentContainer = parentContainer,
                inGridContainer = inGridContainer,
                repository = repository,
                syncLive = syncLive
            )
        }
        if (autoHeightSupported) {
            PropertySwitch("按内容自动高度", draft.autoHeight) {
                commitComponentLayoutEdit(draft, syncLive) {
                    autoHeight = it
                    if (it) gridSpanY = 0
                }
            }
        }
        FreeCardBoundsEditorBlock(
            item = item,
            draft = draft,
            liveSlice = liveSlice,
            activePage = activePage,
            parentContainer = parentContainer,
            inGridContainer = inGridContainer,
            freeGeometry = freeGeometry,
            repository = repository,
            syncLive = syncLive
        )
    }
}

@Composable
internal fun ComponentEditAppearanceSection(
    draft: ComponentEditDraft,
    palette: PanelPalette,
    syncLive: () -> Boolean
) {
    var showRotation by remember(draft) { mutableStateOf(false) }
    var exactTarget by remember(draft) { mutableStateOf<AppearanceExactInputTarget?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AppearanceBackgroundCard(draft, palette, syncLive) { exactTarget = it }
        AppearanceTextAndCornerCard(draft, palette, syncLive) { exactTarget = it }
        AppearanceRotationCard(draft, showRotation, { showRotation = !showRotation }, syncLive) { exactTarget = it }
    }

    exactTarget?.let { target ->
        ExactNumberInput(
            label = target.label,
            value = target.value,
            minimum = target.minimum,
            maximum = target.maximum,
            onCommit = target.onApply,
            onDismiss = { exactTarget = null }
        )
    }
}

@Composable
private fun AppearanceDraftSliderRow(
    label: String,
    sliderId: String,
    effectiveValue: Int,
    minVal: Int,
    maxVal: Int,
    valueText: String,
    exactLabel: String,
    canReset: Boolean,
    resetValue: Int,
    draft: ComponentEditDraft,
    syncLive: () -> Boolean,
    onRequestExact: (AppearanceExactInputTarget) -> Unit,
    assignValue: ComponentEditDraft.(Int) -> Unit
) {
    GmoSlimSliderRow(
        label = label,
        sliderId = sliderId,
        value = effectiveValue.toFloat(),
        valueRange = minVal.toFloat()..maxVal.toFloat(),
        valueText = valueText,
        onValueChange = { raw ->
            if (raw.isFinite()) {
                commitComponentLayoutEdit(draft, syncLive) { assignValue(raw.roundToInt().coerceIn(minVal, maxVal)) }
            }
        },
        onValueClick = {
            onRequestExact(AppearanceExactInputTarget(exactLabel, effectiveValue, minVal, maxVal) { v ->
                commitComponentLayoutEdit(draft, syncLive) { assignValue(v) }
            })
        },
        onReset = if (canReset) ({ commitComponentLayoutEdit(draft, syncLive) { assignValue(resetValue) }; Unit }) else null,
        onShowHint = LocalInspectorHintHandler.current,
        colors = GmoTheme.colors
    )
}

@Composable
private fun AppearanceBackgroundCard(
    draft: ComponentEditDraft,
    palette: PanelPalette,
    syncLive: () -> Boolean,
    onRequestExact: (AppearanceExactInputTarget) -> Unit
) {
    val colors = GmoTheme.colors
    val effectiveGlobalAlpha = if (palette.themeConfig.cardBackground) palette.themeConfig.cardBgAlphaPercent else 0
    val effectiveBgAlpha = if (draft.bgAlphaPercent >= 0) draft.bgAlphaPercent else effectiveGlobalAlpha
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "卡片背景")
        GmoSectionCard {
            Box(modifier = Modifier.fillMaxWidth().gmoDragPeekChromeFade()) {
                com.example.globalminusone.ui.CardBgColorPicker(
                    selectedHex = draft.selectedBgColor,
                    accent = colors.accent,
                    trackColor = colors.surfaceWell,
                    textPrimary = colors.textPrimary,
                    textSecondary = colors.textSecondary,
                    allowFollowGlobal = true,
                    onSelect = { hex ->
                        commitComponentLayoutEdit(draft, syncLive) {
                            selectedBgColor = hex
                            val nextAlpha = com.example.globalminusone.data.policy.resolvePerCardBgSelectionAlpha(
                                selectedBgColor = hex,
                                currentItemBgAlphaPercent = bgAlphaPercent,
                                theme = palette.themeConfig
                            )
                            if (nextAlpha != bgAlphaPercent) bgAlphaPercent = nextAlpha
                        }
                    }
                )
            }
            GmoHairlineDivider(colors = colors)
            AppearanceDraftSliderRow(
                label = "背景不透明度",
                sliderId = "card_bg_alpha",
                effectiveValue = effectiveBgAlpha,
                minVal = 0,
                maxVal = 100,
                valueText = if (draft.bgAlphaPercent >= 0) "${draft.bgAlphaPercent}%" else "全局 ${effectiveGlobalAlpha}%",
                exactLabel = "背景不透明度 (%)",
                canReset = draft.bgAlphaPercent >= 0,
                resetValue = -1,
                draft = draft,
                syncLive = syncLive,
                onRequestExact = onRequestExact,
                assignValue = { bgAlphaPercent = it }
            )
        }
    }
}

@Composable
private fun AppearanceTextAndCornerCard(
    draft: ComponentEditDraft,
    palette: PanelPalette,
    syncLive: () -> Boolean,
    onRequestExact: (AppearanceExactInputTarget) -> Unit
) {
    val colors = GmoTheme.colors
    val onShowHint = LocalInspectorHintHandler.current
    val effectiveTextAlpha = if (draft.textAlphaPercent >= 0) draft.textAlphaPercent else palette.themeConfig.textAlphaPercent
    val effectiveCorner = if (draft.cornerRadius >= 0) draft.cornerRadius else palette.themeConfig.cardCornerRadiusDp
    val textColorItems = remember {
        listOf(
            GmoPresetChipItem<Long?>(null, "跟随全局"),
            GmoPresetChipItem<Long?>(0xFF1F2329L, "深炭黑", Color(0xFF1F2329)),
            GmoPresetChipItem<Long?>(0xFFFFFFFFL, "纯白", Color(0xFFFFFFFF)),
            GmoPresetChipItem<Long?>(0xFFD0D5DDL, "柔灰白", Color(0xFFD0D5DD)),
            GmoPresetChipItem<Long?>(0xFF2196F3L, "科技蓝", Color(0xFF2196F3)),
            GmoPresetChipItem<Long?>(0xFFF59E0BL, "琥珀金", Color(0xFFF59E0B))
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "文字与圆角")
        GmoSectionCard {
            GmoHorizontalPresetRail(
                items = textColorItems,
                selected = draft.selectedTextColor,
                onSelect = { commitComponentLayoutEdit(draft, syncLive) { selectedTextColor = it } },
                onShowHint = onShowHint,
                colors = colors
            )
            GmoHairlineDivider(colors = colors)
            AppearanceDraftSliderRow(
                label = "文字不透明度",
                sliderId = "card_text_alpha",
                effectiveValue = effectiveTextAlpha,
                minVal = 10,
                maxVal = 100,
                valueText = if (draft.textAlphaPercent >= 0) "${draft.textAlphaPercent}%" else "全局 ${palette.themeConfig.textAlphaPercent}%",
                exactLabel = "文字不透明度 (%)",
                canReset = draft.textAlphaPercent >= 0,
                resetValue = -1,
                draft = draft,
                syncLive = syncLive,
                onRequestExact = onRequestExact,
                assignValue = { textAlphaPercent = it }
            )
            AppearanceDraftSliderRow(
                label = "卡片圆角",
                sliderId = "card_corner_radius",
                effectiveValue = effectiveCorner,
                minVal = 0,
                maxVal = 50,
                valueText = if (draft.cornerRadius >= 0) "${draft.cornerRadius}dp" else "全局 ${palette.themeConfig.cardCornerRadiusDp}dp",
                exactLabel = "卡片圆角 (dp)",
                canReset = draft.cornerRadius >= 0,
                resetValue = -1,
                draft = draft,
                syncLive = syncLive,
                onRequestExact = onRequestExact,
                assignValue = { cornerRadius = it }
            )
        }
    }
}

@Composable
private fun AppearanceRotationCard(
    draft: ComponentEditDraft,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    syncLive: () -> Boolean,
    onRequestExact: (AppearanceExactInputTarget) -> Unit
) {
    GmoCollapsibleSummaryCard(
        title = "旋转角度",
        summary = formatComponentRotationSummary(draft.rotation),
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        hint = "展开微调卡片顺时针旋转角度 (0°–360°)",
        onShowHint = LocalInspectorHintHandler.current,
        colors = GmoTheme.colors
    ) {
        AppearanceDraftSliderRow(
            label = "旋转角度",
            sliderId = "card_rotation_deg",
            effectiveValue = draft.rotation,
            minVal = 0,
            maxVal = 360,
            valueText = "${draft.rotation}°",
            exactLabel = "旋转角度 (°)",
            canReset = draft.rotation != 0,
            resetValue = 0,
            draft = draft,
            syncLive = syncLive,
            onRequestExact = onRequestExact,
            assignValue = { rotation = it }
        )
    }
}

@Composable
internal fun ComponentEditContainerSection(
    item: ComponentItem,
    draft: ComponentEditDraft,
    liveSlice: PanelComponentEditSlice,
    resolvedPageIndex: Int,
    liveChildren: List<ComponentItem>,
    repository: MinusOneRepository,
    syncLive: () -> Boolean,
    flushBeforeCompact: () -> Boolean = { true },
    onChildrenCompacted: () -> Unit = {}
) {
    val colors = GmoTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (item.type == ComponentType.CONTAINER_BOX) {
            PropertySwitch("紧凑容器", draft.containerCompact) {
                commitComponentLayoutEdit(draft, syncLive) { containerCompact = it }
            }
        }
        ContainerLayoutModeCard(draft.containerLayout) {
            commitComponentLayoutEdit(draft, syncLive) { containerLayout = it }
        }
        if (draft.containerLayout == ContainerLayoutType.GRID) {
            ContainerGridLayoutBlock(
                item = item,
                draft = draft,
                liveSlice = liveSlice,
                resolvedPageIndex = resolvedPageIndex,
                liveChildren = liveChildren,
                repository = repository,
                syncLive = syncLive,
                flushBeforeCompact = flushBeforeCompact,
                onChildrenCompacted = onChildrenCompacted
            )
        } else {
            GmoSectionCard {
                Text(
                    text = "子卡片按保存坐标与尺寸摆放，进入内部编辑后可长按拖动调整位置。",
                    color = colors.textSecondary,
                    style = GmoTypography.hint,
                    fontSize = 11.5.sp
                )
            }
        }
        ContainerFolderWindowCard(item, draft, syncLive)
    }
}
