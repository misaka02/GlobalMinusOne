package com.example.globalminusone.ui.panel.cards

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.isContainerType
import com.example.globalminusone.data.policy.GRID_SPAN_FULL_ROW
import com.example.globalminusone.data.policy.LauncherCardPresentationMode
import com.example.globalminusone.data.policy.POPOUT_CAPABLE_CARD_TYPES
import com.example.globalminusone.data.policy.isSingleIconLauncherItem
import com.example.globalminusone.data.policy.withCardPresentationMode
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.editor.CardDestructiveAction
import com.example.globalminusone.ui.motion.overlayScrim
import com.example.globalminusone.ui.motion.overlaySheetMotion
import com.example.globalminusone.ui.panel.LocalPanelOverlayPortal
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelModalBackHandler
import com.example.globalminusone.ui.panel.PanelOverlayRadii
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.panelOverlayTokens

internal data class AppContextSheetAction(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val onClick: () -> Unit
)

internal data class AppContextSheetModel(
    val title: String,
    val subtitle: String,
    val primaryTiles: List<AppContextSheetAction>,
    val secondaryActions: List<AppContextSheetAction>,
    val destructiveActions: List<AppContextSheetAction>
)

@Composable
internal fun AppContextActionSheetHost(
    visible: Boolean,
    model: AppContextSheetModel,
    onDismiss: () -> Unit
) {
    val portal = LocalPanelOverlayPortal.current
    val portalKey = remember { Any() }
    val latestModel by rememberUpdatedState(model)
    val latestDismiss by rememberUpdatedState(onDismiss)
    val palette = LocalPanelPalette.current
    val latestPalette by rememberUpdatedState(palette)

    DisposableEffect(visible, portalKey) {
        if (visible) {
            PanelModalBackHandler.register(portalKey, PanelModalBackHandler.PRIORITY_PROPERTY_MODAL) {
                latestDismiss()
                true
            }
        } else {
            PanelModalBackHandler.unregister(portalKey)
        }
        onDispose { PanelModalBackHandler.unregister(portalKey) }
    }

    if (portal != null) {
        DisposableEffect(portal, portalKey, visible) {
            if (visible) {
                portal.upsert(portalKey) {
                    val currentPalette = latestPalette
                    val tokens = panelOverlayTokens(currentPalette)
                    AppContextActionSheetOverlay(latestModel, currentPalette.accent, tokens, latestDismiss)
                }
            } else if (portal.contains(portalKey)) {
                portal.remove(portalKey)
            }
            onDispose {
                if (portal.contains(portalKey)) portal.remove(portalKey)
            }
        }
    } else if (visible) {
        AppContextActionSheetOverlay(latestModel, palette.accent, panelOverlayTokens(palette), latestDismiss)
    }
}

@Composable
private fun AppContextActionSheetOverlay(
    model: AppContextSheetModel,
    accent: Color,
    tokens: PanelOverlayTokens,
    onDismiss: () -> Unit
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .overlayScrim(Color.Black, 0.24f)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 440.dp)
                .fillMaxWidth(0.94f)
                .heightIn(max = (maxHeight - 36.dp).coerceAtLeast(220.dp))
                .padding(bottom = 12.dp)
                .overlaySheetMotion()
                .clip(RoundedCornerShape(PanelOverlayRadii.Sheet))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            shape = RoundedCornerShape(PanelOverlayRadii.Sheet),
            color = tokens.elevatedSurface,
            border = BorderStroke(0.9.dp, tokens.border),
            shadowElevation = 12.dp
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionSheetHeader(model.title, model.subtitle, tokens, onDismiss)
                if (model.primaryTiles.isNotEmpty()) {
                    model.primaryTiles.chunked(5).forEach { rowTiles ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowTiles.forEach { tile -> ActionSheetPrimaryTile(tile, accent, tokens, Modifier.weight(1f)) }
                        }
                    }
                }
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    model.secondaryActions.chunked(2).forEach { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { act -> ActionSheetPillRow(act, tokens, Modifier.weight(1f)) }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                    if (model.destructiveActions.isNotEmpty()) {
                        HorizontalDivider(color = tokens.divider, thickness = 0.7.dp)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            model.destructiveActions.forEach { act -> ActionSheetPillRow(act, tokens, Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionSheetHeader(title: String, subtitle: String, tokens: PanelOverlayTokens, onDismiss: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, color = tokens.textPrimary, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) {
                Text(subtitle, color = tokens.textSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Surface(onClick = onDismiss, shape = CircleShape, color = tokens.chipBg, modifier = Modifier.size(30.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, "关闭菜单", tint = tokens.textSecondary, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun ActionSheetPrimaryTile(
    action: AppContextSheetAction,
    accent: Color,
    tokens: PanelOverlayTokens,
    modifier: Modifier = Modifier
) {
    val tint = if (action.enabled) accent else tokens.textDisabled
    val fg = if (action.enabled) tokens.textPrimary else tokens.textDisabled
    Surface(
        onClick = action.onClick,
        enabled = action.enabled,
        shape = RoundedCornerShape(13.dp),
        color = tokens.chipBg,
        border = BorderStroke(0.6.dp, tokens.border),
        modifier = modifier.heightIn(min = 56.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(action.icon, contentDescription = action.label, tint = tint, modifier = Modifier.size(18.dp))
            Text(action.label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ActionSheetPillRow(
    action: AppContextSheetAction,
    tokens: PanelOverlayTokens,
    modifier: Modifier = Modifier
) {
    val tint = when {
        !action.enabled -> tokens.textDisabled
        action.destructive -> tokens.danger
        else -> tokens.textPrimary
    }
    val bg = if (action.destructive && action.enabled) tokens.danger.copy(alpha = 0.12f) else tokens.cardBg
    val border = if (action.destructive && action.enabled) tokens.danger.copy(alpha = 0.28f) else tokens.border
    Surface(
        onClick = action.onClick,
        enabled = action.enabled,
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(0.7.dp, border),
        modifier = modifier.heightIn(min = 42.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Icon(action.icon, null, tint = tint, modifier = Modifier.size(16.dp))
            Text(action.label, color = tint, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Suppress("LongParameterList")
internal fun buildCardOptionsSheetModel(
    item: ComponentItem,
    pageIndex: Int,
    pageLayoutType: PageLayoutType?,
    inFolderEdit: Boolean,
    layoutLocked: Boolean,
    layoutActions: CardLayoutActions?,
    canAddChild: Boolean,
    canAddAbove: Boolean,
    onDismiss: () -> Unit,
    onAddChild: () -> Unit,
    onAddAbove: () -> Unit,
    onOpenProperties: () -> Unit,
    onRequestDestructive: (CardDestructiveAction) -> Unit
): AppContextSheetModel {
    val spanTiles = buildCardSpanTiles(
        item = item,
        pageIndex = pageIndex,
        isGridPage = pageLayoutType == PageLayoutType.GRID && !inFolderEdit,
        layoutActions = layoutActions,
        onDismiss = onDismiss
    )
    val containerColTiles = buildContainerColTiles(item, pageIndex, layoutActions, onDismiss)
    val secondary = buildCardSecondaryActions(
        item = item,
        pageIndex = pageIndex,
        isFreePage = pageLayoutType == PageLayoutType.FREE,
        inFolderEdit = inFolderEdit,
        layoutLocked = layoutLocked,
        layoutActions = layoutActions,
        canAddChild = canAddChild,
        canAddAbove = canAddAbove,
        onDismiss = onDismiss,
        onAddChild = onAddChild,
        onAddAbove = onAddAbove,
        onOpenProperties = onOpenProperties
    )
    val destructive = buildCardDestructiveActions(item, onDismiss, onRequestDestructive)
    return AppContextSheetModel(
        title = item.title.ifBlank { item.type.label },
        subtitle = item.type.label,
        primaryTiles = spanTiles + containerColTiles,
        secondaryActions = secondary,
        destructiveActions = destructive
    )
}

private fun buildCardSpanTiles(
    item: ComponentItem,
    pageIndex: Int,
    isGridPage: Boolean,
    layoutActions: CardLayoutActions?,
    onDismiss: () -> Unit
): List<AppContextSheetAction> {
    if (!isGridPage) return emptyList()
    return listOf(
        Triple("1×1", 1, 1),
        Triple("2×1", 2, 1),
        Triple("2×2", 2, 2),
        Triple("整行×1", GRID_SPAN_FULL_ROW, 1),
        Triple("整行×2", GRID_SPAN_FULL_ROW, 2)
    ).map { (label, sx, sy) ->
        val selected = item.gridSpanX == sx && item.gridSpanY == sy
        AppContextSheetAction(if (selected) "✓ 占格 $label" else "占格 $label", Icons.Rounded.GridView) {
            onDismiss()
            layoutActions?.updateComponent(pageIndex, item.id) { cur -> applyGridSpanUpdate(cur, sx, sy) }
        }
    }
}

private fun buildContainerColTiles(
    item: ComponentItem,
    pageIndex: Int,
    layoutActions: CardLayoutActions?,
    onDismiss: () -> Unit
): List<AppContextSheetAction> {
    if (!item.type.isContainerType()) return emptyList()
    return listOf(2, 3, 4, 5, 6).map { cols ->
        val selected = item.containerLayout == ContainerLayoutType.GRID && item.containerColumns.coerceIn(1, 8) == cols
        AppContextSheetAction(if (selected) "✓ 容器 ${cols}列" else "容器 ${cols}列", Icons.Rounded.ViewAgenda) {
            onDismiss()
            layoutActions?.updateComponent(pageIndex, item.id) {
                it.copy(containerLayout = ContainerLayoutType.GRID, containerColumns = cols)
            }
        }
    }
}

@Suppress("LongParameterList")
private fun buildCardSecondaryActions(
    item: ComponentItem,
    pageIndex: Int,
    isFreePage: Boolean,
    inFolderEdit: Boolean,
    layoutLocked: Boolean,
    layoutActions: CardLayoutActions?,
    canAddChild: Boolean,
    canAddAbove: Boolean,
    onDismiss: () -> Unit,
    onAddChild: () -> Unit,
    onAddAbove: () -> Unit,
    onOpenProperties: () -> Unit
): List<AppContextSheetAction> = buildList {
    if (item.type.isContainerType()) {
        addAll(buildContainerSecondaryActions(item, pageIndex, layoutActions, canAddChild, onDismiss, onAddChild))
    }
    if (canAddAbove && !isFreePage && !inFolderEdit) {
        add(AppContextSheetAction("在上方添加卡片", Icons.Rounded.Add, enabled = !layoutLocked) { onDismiss(); onAddAbove() })
    }
    add(AppContextSheetAction("卡片属性", Icons.Rounded.Tune) { onDismiss(); onOpenProperties() })
    if (item.type in POPOUT_CAPABLE_CARD_TYPES) {
        val nextMode = if (isSingleIconLauncherItem(item)) {
            LauncherCardPresentationMode.INLINE_CARD
        } else {
            LauncherCardPresentationMode.POPUP_ICON
        }
        val popoutAction = AppContextSheetAction(
            label = "切换为${nextMode.label}",
            icon = Icons.Rounded.OpenInNew,
            enabled = layoutActions != null && !layoutLocked
        ) {
            onDismiss()
            layoutActions?.updateComponent(pageIndex, item.id) { withCardPresentationMode(it, nextMode) }
        }
        add(popoutAction)
    }
}

private fun buildContainerSecondaryActions(
    item: ComponentItem,
    pageIndex: Int,
    layoutActions: CardLayoutActions?,
    canAddChild: Boolean,
    onDismiss: () -> Unit,
    onAddChild: () -> Unit
): List<AppContextSheetAction> {
    val compactLabel = if (item.containerCompact) "切换为平铺展开" else "切换为紧凑气泡"
    val layoutLabel = if (item.containerLayout == ContainerLayoutType.GRID) {
        "内部排列：切换自由布局"
    } else {
        "内部排列：切换网格布局"
    }
    return buildList {
        add(AppContextSheetAction("添加子卡片", Icons.Rounded.Add, enabled = canAddChild && layoutActions != null) {
            onDismiss(); onAddChild()
        })
        if (item.type == ComponentType.CONTAINER_BOX) {
            add(AppContextSheetAction(compactLabel, Icons.Rounded.Dashboard) {
                onDismiss()
                layoutActions?.updateComponent(pageIndex, item.id) { it.copy(containerCompact = !it.containerCompact) }
            })
        }
        add(AppContextSheetAction(layoutLabel, Icons.Rounded.SwapHoriz) {
            onDismiss()
            layoutActions?.updateComponent(pageIndex, item.id) { cur ->
                val nextLayout = if (cur.containerLayout == ContainerLayoutType.GRID) {
                    ContainerLayoutType.FREE
                } else {
                    ContainerLayoutType.GRID
                }
                cur.copy(containerLayout = nextLayout)
            }
        })
    }
}

private fun buildCardDestructiveActions(
    item: ComponentItem,
    onDismiss: () -> Unit,
    onRequestDestructive: (CardDestructiveAction) -> Unit
): List<AppContextSheetAction> = buildList {
    if (item.type.isContainerType()) {
        add(AppContextSheetAction("清空子项…", Icons.Rounded.DeleteOutline, destructive = true) {
            onDismiss(); onRequestDestructive(CardDestructiveAction.CLEAR_CHILDREN)
        })
    }
    add(AppContextSheetAction("删除卡片…", Icons.Rounded.Delete, destructive = true) {
        onDismiss(); onRequestDestructive(CardDestructiveAction.DELETE)
    })
}

private fun applyGridSpanUpdate(cur: ComponentItem, sx: Int, sy: Int): ComponentItem {
    if (cur.type !in POPOUT_CAPABLE_CARD_TYPES) return cur.copy(gridSpanX = sx, gridSpanY = sy, autoHeight = false)
    if (sx == 1 && sy == 1) return withCardPresentationMode(cur, LauncherCardPresentationMode.POPUP_ICON)
    val base = if (isSingleIconLauncherItem(cur)) withCardPresentationMode(cur, LauncherCardPresentationMode.INLINE_CARD) else cur
    return base.copy(gridSpanX = sx, gridSpanY = sy, autoHeight = false)
}
