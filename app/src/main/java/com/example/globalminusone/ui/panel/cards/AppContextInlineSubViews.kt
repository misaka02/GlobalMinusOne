package com.example.globalminusone.ui.panel.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.AppLaunchMode
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.QuickActionItem
import com.example.globalminusone.data.isContainerType
import com.example.globalminusone.data.operations.componentPath
import com.example.globalminusone.data.operations.findComponent
import com.example.globalminusone.data.operations.flattenComponents
import com.example.globalminusone.data.policy.GRID_SPAN_FULL_ROW
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.panelOverlayTokens

internal class InlineSubViewRequest(
    val subView: String,
    val label: String,
    val subtitle: String,
    val card: ComponentItem?,
    val legacyAction: QuickActionItem?,
    val packageName: String,
    val showRestoreIcon: Boolean,
    val showRestoreName: Boolean,
    val pageLayoutType: PageLayoutType?,
    val editable: Boolean,
    val actions: AppCardMenuActions?,
    val pageId: String?,
    val containerId: String,
    val propsCallbacks: InlinePropsCallbacks,
    val onSaveRename: (String) -> Unit,
    val onRestoreName: () -> Unit,
    val onSelectLegacyIcon: (String) -> Unit,
    val onConfirmTransfer: (targetPageId: String, targetContainerId: String?) -> Unit,
    val onConfirmRemove: () -> Unit,
    val onConfirmUninstall: () -> Unit,
    val onBack: () -> Unit
)

internal fun buildAppContextSubViewModel(req: InlineSubViewRequest): AppContextSheetModel? = when (req.subView) {
    "props" -> inlineSubSheet("${req.label} · 属性", req.card?.type?.label ?: req.subtitle, req.onBack) {
        AppCardInlinePropsBody(
            card = req.card, initialName = req.label, showRestoreIcon = req.showRestoreIcon,
            showRestoreName = req.showRestoreName, pageLayoutType = req.pageLayoutType,
            editable = req.editable, callbacks = req.propsCallbacks
        )
    }
    "rename" -> inlineSubSheet("重命名 · ${req.label}", req.subtitle, req.onBack) {
        AppCardInlineRenameBody(
            initialName = req.label, isGlobalOverride = req.card == null && req.legacyAction == null,
            showRestoreName = req.showRestoreName, onSave = req.onSaveRename, onRestoreName = req.onRestoreName
        )
    }
    "copy", "move" -> {
        val title = if (req.subView == "move") "移动到" else if (req.card != null) "复制到" else "添加到"
        inlineSubSheet(title, req.label, req.onBack) {
            if (req.actions != null && req.pageId != null) {
                val layout = req.actions.currentLayout
                AppCardInlineDestinationBody(layout.pages, layout.layoutLocked, req.card?.id, req.onConfirmTransfer)
            }
        }
    }
    "legacy-icon" -> inlineSubSheet("选择内置图标", req.label, req.onBack) {
        AppCardInlineLegacyIconBody(req.onSelectLegacyIcon)
    }
    "remove" -> inlineSubSheet("移除卡片？", req.label, req.onBack) {
        AppCardInlineConfirmBody("从当前位置移除「${req.label}」，不会卸载应用。", "确认移除", req.onBack, req.onConfirmRemove)
    }
    "uninstall" -> inlineSubSheet("卸载「${req.label}」？", req.subtitle, req.onBack) {
        AppCardInlineConfirmBody(
            "将交给系统再次确认卸载，应用数据可能被删除。", "继续卸载", req.onBack, req.onConfirmUninstall
        )
    }
    else -> null
}

private fun inlineSubSheet(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    body: @Composable ColumnScope.() -> Unit
): AppContextSheetModel = AppContextSheetModel(
    title = title, subtitle = subtitle, primaryTiles = emptyList(),
    secondaryActions = emptyList(), destructiveActions = emptyList(),
    onBack = onBack, customBody = body
)

internal class InlinePropsCallbacks(
    val onSaveRename: (String) -> Unit,
    val onRestoreName: () -> Unit,
    val onSaveIntentUri: (String) -> Unit,
    val onSelectLaunchMode: (AppLaunchMode) -> Unit,
    val onSelectGridSpan: (Int, Int) -> Unit,
    val onPickIcon: () -> Unit,
    val onRestoreIcon: () -> Unit,
    val onOpenAdvanced: (() -> Unit)?
)

@Composable
internal fun ColumnScope.AppCardInlinePropsBody(
    card: ComponentItem?,
    initialName: String,
    showRestoreIcon: Boolean,
    showRestoreName: Boolean,
    pageLayoutType: PageLayoutType?,
    editable: Boolean,
    callbacks: InlinePropsCallbacks
) {
    val palette = LocalPanelPalette.current
    val tokens = panelOverlayTokens(palette)
    var nameDraft by remember(card?.id, initialName) { mutableStateOf(initialName) }
    var uriDraft by remember(card?.id, card?.intentUri) { mutableStateOf(card?.intentUri.orEmpty()) }
    InlineInputBlock(
        title = "显示名称", value = nameDraft, placeholder = "输入卡片名称", enabled = editable,
        saveEnabled = editable && nameDraft.isNotBlank() && nameDraft.trim() != initialName,
        accent = palette.accent, tokens = tokens, onValueChange = { nameDraft = it.take(100) },
        onSave = { callbacks.onSaveRename(nameDraft.trim()) },
        extraLabel = if (showRestoreName) "还原" else null, onExtra = callbacks.onRestoreName
    )
    InlinePropsIconRow(showRestoreIcon, editable, tokens, callbacks.onPickIcon, callbacks.onRestoreIcon)
    if (card?.type == ComponentType.APP_ICON) {
        InlineSegmentRow(
            title = "默认打开方式",
            options = listOf(
                Triple("普通打开", card.appLaunchMode == AppLaunchMode.NORMAL, AppLaunchMode.NORMAL),
                Triple("小窗打开", card.appLaunchMode == AppLaunchMode.FLOATING, AppLaunchMode.FLOATING)
            ),
            enabled = editable, accent = palette.accent, tokens = tokens, onSelect = callbacks.onSelectLaunchMode
        )
    }
    if (card != null && (card.type == ComponentType.WEBSITE_LINK || card.type == ComponentType.CUSTOM_SHORTCUT)) {
        InlineInputBlock(
            title = "目标地址 / Intent", value = uriDraft, placeholder = "https:// 或 intent:#Intent;...",
            enabled = editable, saveEnabled = editable && uriDraft.trim() != card.intentUri,
            accent = palette.accent, tokens = tokens, onValueChange = { uriDraft = it },
            onSave = { callbacks.onSaveIntentUri(uriDraft.trim()) }
        )
    }
    if (card != null && pageLayoutType == PageLayoutType.GRID) {
        InlineSegmentRow(
            title = "页面占格",
            options = listOf(
                Triple("1×1", card.gridSpanX <= 1 && card.gridSpanY <= 1, 1 to 1),
                Triple("2×1", card.gridSpanX == 2 && card.gridSpanY <= 1, 2 to 1),
                Triple("2×2", card.gridSpanX == 2 && card.gridSpanY == 2, 2 to 2),
                Triple("整行", card.gridSpanX >= GRID_SPAN_FULL_ROW, GRID_SPAN_FULL_ROW to 1)
            ),
            enabled = editable, accent = palette.accent, tokens = tokens,
            onSelect = { (sx, sy) -> callbacks.onSelectGridSpan(sx, sy) }
        )
    }
    callbacks.onOpenAdvanced?.let { InlinePillAction("高级样式与坐标 →", Icons.Rounded.Tune, editable, tokens, onClick = it) }
}

@Composable
internal fun ColumnScope.AppCardInlineRenameBody(
    initialName: String,
    isGlobalOverride: Boolean,
    showRestoreName: Boolean,
    onSave: (String) -> Unit,
    onRestoreName: () -> Unit
) {
    val palette = LocalPanelPalette.current
    val tokens = panelOverlayTokens(palette)
    var nameDraft by remember(initialName) { mutableStateOf(initialName) }
    Text(
        if (isGlobalOverride) "仅修改负一屏中的显示名称，不改动系统应用。" else "仅修改当前卡片名称。",
        color = tokens.textSecondary, fontSize = 11.sp
    )
    InlineInputBlock(
        title = "名称", value = nameDraft, placeholder = "输入显示名称", enabled = true,
        saveEnabled = nameDraft.isNotBlank(), accent = palette.accent, tokens = tokens,
        onValueChange = { nameDraft = it.take(100) }, onSave = { onSave(nameDraft.trim()) },
        extraLabel = if (showRestoreName) "恢复原名" else null, onExtra = onRestoreName
    )
}

@NonRestartableComposable
@Composable
internal fun ColumnScope.AppCardInlineDestinationBody(
    pages: List<PageConfig>,
    layoutLocked: Boolean,
    excludedSubtreeId: String?,
    onSelect: (pageId: String, containerId: String?) -> Unit
) {
    val palette = LocalPanelPalette.current
    val tokens = panelOverlayTokens(palette)
    val excluded = pages.asSequence().mapNotNull { it.components.findComponent(excludedSubtreeId.orEmpty()) }.firstOrNull()
    val excludedIds = excluded?.let { listOf(it).flattenComponents().map { child -> child.id }.toSet() }.orEmpty()
    Text("点击目标页或容器即可放入末尾。", color = tokens.textSecondary, fontSize = 11.sp)
    pages.forEachIndexed { idx, page ->
        val pageShape = RoundedCornerShape(10.dp)
        Row(
            Modifier.fillMaxWidth().clip(pageShape).background(palette.accent.copy(alpha = 0.12f))
                .border(0.7.dp, palette.accent.copy(alpha = 0.25f), pageShape)
                .clickable(enabled = !layoutLocked) { onSelect(page.id, null) }
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "第 ${idx + 1} 页 · ${page.name.ifBlank { "页面 ${idx + 1}" }}", color = tokens.textPrimary,
                fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
            Text(page.layoutType.label, color = palette.accent, fontSize = 10.5.sp)
        }
        page.components.flattenComponents().filter { it.type.isContainerType() && it.id !in excludedIds }.forEach { container ->
            val path = page.components.componentPath(container.id).orEmpty()
                .map { id -> page.components.findComponent(id)?.title.orEmpty().ifBlank { "容器" } }
            val containerShape = RoundedCornerShape(9.dp)
            Box(
                Modifier.fillMaxWidth().padding(start = 10.dp).clip(containerShape).background(tokens.cardBg)
                    .border(0.6.dp, tokens.border, containerShape)
                    .clickable(enabled = !layoutLocked) { onSelect(page.id, container.id) }
            ) {
                Text(
                    "↳ ${path.joinToString(" / ")}", color = tokens.textPrimary, fontSize = 11.5.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@NonRestartableComposable
@Composable
internal fun ColumnScope.AppCardInlineLegacyIconBody(onSelectKey: (String) -> Unit) {
    val tokens = panelOverlayTokens(LocalPanelPalette.current)
    val options = listOf(
        Triple("bolt", "闪电", Icons.Bolt), Triple("dashboard", "仪表", Icons.Dashboard),
        Triple("settings", "设置", Icons.Settings), Triple("explore", "浏览", Icons.Explore),
        Triple("storage", "存储", Icons.Storage)
    )
    val chipShape = RoundedCornerShape(10.dp)
    options.chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            pair.forEach { (key, name, vector) ->
                Row(
                    Modifier.weight(1f).heightIn(min = 36.dp).clip(chipShape).background(tokens.cardBg)
                        .border(0.6.dp, tokens.border, chipShape).clickable { onSelectKey(key) }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(vector, null, tint = tokens.textPrimary, modifier = Modifier.size(15.dp))
                    Text(name, color = tokens.textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                }
            }
            if (pair.size == 1) Box(Modifier.weight(1f))
        }
    }
}

@NonRestartableComposable
@Composable
internal fun ColumnScope.AppCardInlineConfirmBody(
    message: String,
    confirmLabel: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit
) {
    val tokens = panelOverlayTokens(LocalPanelPalette.current)
    val btnShape = RoundedCornerShape(10.dp)
    Text(message, color = tokens.textSecondary, fontSize = 11.5.sp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.weight(1f).heightIn(min = 36.dp).clip(btnShape).background(tokens.chipBg)
                .border(0.6.dp, tokens.border, btnShape).clickable(onClick = onCancel),
            contentAlignment = Alignment.Center
        ) { Text("取消", color = tokens.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium) }
        Box(
            Modifier.weight(1f).heightIn(min = 36.dp).clip(btnShape).background(tokens.danger.copy(alpha = 0.14f))
                .border(0.7.dp, tokens.danger.copy(alpha = 0.35f), btnShape).clickable(onClick = onConfirm),
            contentAlignment = Alignment.Center
        ) { Text(confirmLabel, color = tokens.danger, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
    }
}

@NonRestartableComposable
@Composable
private fun InlinePropsIconRow(
    showRestoreIcon: Boolean,
    editable: Boolean,
    tokens: PanelOverlayTokens,
    onPickIcon: () -> Unit,
    onRestoreIcon: () -> Unit
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        InlinePillAction("更换图标", Icons.Rounded.Image, editable, tokens, onPickIcon, Modifier.weight(1f))
        if (showRestoreIcon) {
            InlinePillAction("恢复默认", Icons.Rounded.RestartAlt, editable, tokens, onRestoreIcon, Modifier.weight(1f))
        }
    }
}

@NonRestartableComposable
@Composable
private fun <T> InlineSegmentRow(
    title: String,
    options: List<Triple<String, Boolean, T>>,
    enabled: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    onSelect: (T) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, color = tokens.textSecondary, fontSize = 10.5.sp, fontWeight = FontWeight.Medium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            options.forEach { (label, selected, payload) ->
                InlineSegmentChip(label, selected, enabled, accent, tokens, { onSelect(payload) }, Modifier.weight(1f))
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun InlineSegmentChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(9.dp)
    val base = modifier.heightIn(min = 30.dp).clip(shape).background(if (selected) accent else tokens.chipBg)
    val bordered = if (selected) base else base.border(0.6.dp, tokens.border, shape)
    Box(
        contentAlignment = Alignment.Center,
        modifier = bordered.clickable(enabled = enabled, onClick = onClick).padding(horizontal = 3.dp, vertical = 5.dp)
    ) {
        Text(
            label, color = if (selected) Color.White else tokens.textPrimary,
            fontSize = 10.5.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1
        )
    }
}

@NonRestartableComposable
@Composable
private fun InlineInputBlock(
    title: String,
    value: String,
    placeholder: String,
    enabled: Boolean,
    saveEnabled: Boolean,
    accent: Color,
    tokens: PanelOverlayTokens,
    onValueChange: (String) -> Unit,
    onSave: () -> Unit,
    extraLabel: String? = null,
    onExtra: (() -> Unit)? = null
) {
    val boxShape = RoundedCornerShape(9.dp)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, color = tokens.textSecondary, fontSize = 10.5.sp, fontWeight = FontWeight.Medium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.weight(1f).heightIn(min = 34.dp).clip(boxShape).background(tokens.chipBg)
                    .border(0.6.dp, tokens.border, boxShape).padding(horizontal = 9.dp, vertical = 7.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (value.isEmpty()) Text(placeholder, color = tokens.textDisabled, fontSize = 11.5.sp, maxLines = 1)
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = enabled,
                    singleLine = true,
                    textStyle = TextStyle(color = tokens.textPrimary, fontSize = 12.sp),
                    cursorBrush = SolidColor(accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.heightIn(min = 34.dp).clip(boxShape)
                    .background(if (saveEnabled) accent else tokens.chipBg)
                    .clickable(enabled = saveEnabled, onClick = onSave).padding(horizontal = 10.dp)
            ) {
                Text(
                    "保存",
                    color = if (saveEnabled) Color.White else tokens.textDisabled,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        if (extraLabel != null && onExtra != null) {
            InlinePillAction(extraLabel, Icons.Rounded.RestartAlt, enabled, tokens, onClick = onExtra)
        }
    }
}

@NonRestartableComposable
@Composable
private fun InlinePillAction(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    tokens: PanelOverlayTokens,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = 34.dp).clip(shape).background(tokens.cardBg)
            .border(0.6.dp, tokens.border, shape).clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(icon, null, tint = if (enabled) tokens.textPrimary else tokens.textDisabled, modifier = Modifier.size(14.dp))
        Text(
            label,
            color = if (enabled) tokens.textPrimary else tokens.textDisabled,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
