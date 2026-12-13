package com.example.globalminusone.ui.panel.cards

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.PageLayoutType
import com.example.globalminusone.data.TriggerSide
import com.example.globalminusone.data.isContainerType
import com.example.globalminusone.data.policy.LauncherCardPresentationMode
import com.example.globalminusone.data.policy.POPOUT_CAPABLE_CARD_TYPES
import com.example.globalminusone.data.policy.isSingleIconLauncherItem
import com.example.globalminusone.data.policy.withCardPresentationMode
import com.example.globalminusone.data.resolvedModalMenuMs
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.motion.AnimatedOverlayPresence
import com.example.globalminusone.ui.motion.MotionTokens
import com.example.globalminusone.ui.motion.overlayAnchoredMenuMotion
import com.example.globalminusone.ui.motion.overlayScrim
import com.example.globalminusone.ui.panel.LocalPanelOverlayPortal
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.PanelModalBackHandler
import com.example.globalminusone.ui.panel.PanelOverlayRadii
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.editor.CardDestructiveAction
import com.example.globalminusone.ui.panel.keyboard.LocalPanelActiveSide
import com.example.globalminusone.ui.panel.panelOverlayTokens

internal class AppContextSheetAction(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val onClick: () -> Unit
)

internal class AppContextSheetSegment(val label: String, val selected: Boolean, val onClick: () -> Unit)
internal class AppContextSheetSegmentGroup(val title: String, val options: List<AppContextSheetSegment>)

internal class AppContextSheetModel(
    val title: String,
    val subtitle: String,
    val primaryTiles: List<AppContextSheetAction>,
    val secondaryActions: List<AppContextSheetAction>,
    val destructiveActions: List<AppContextSheetAction>,
    val segmentedGroups: List<AppContextSheetSegmentGroup> = emptyList(),
    val statusNote: String? = null,
    val onBack: (() -> Unit)? = null,
    val customBody: (@Composable ColumnScope.() -> Unit)? = null
)

internal fun resolveActionSheetAlignment(side: TriggerSide, anchorCenterYFraction: Float? = null): Alignment {
    val left = side == TriggerSide.LEFT
    val y = anchorCenterYFraction?.takeIf { it.isFinite() }
    return when {
        y == null || y >= 0.68f -> if (left) Alignment.BottomStart else Alignment.BottomEnd
        y < 0.36f -> if (left) Alignment.TopStart else Alignment.TopEnd
        else -> if (left) Alignment.CenterStart else Alignment.CenterEnd
    }
}

@Composable
internal fun AppContextActionSheetHost(
    visible: Boolean, model: AppContextSheetModel, onDismiss: () -> Unit, anchorBoundsInRoot: Rect? = null
) {
    val portal = LocalPanelOverlayPortal.current
    val portalKey = remember { Any() }
    val latestModel by rememberUpdatedState(model)
    val latestDismiss by rememberUpdatedState(onDismiss)
    val latestAnchor by rememberUpdatedState(anchorBoundsInRoot)
    val palette = LocalPanelPalette.current
    val latestPalette by rememberUpdatedState(palette)
    val activeSide = LocalPanelActiveSide.current
    val latestSide by rememberUpdatedState(activeSide)
    DisposableEffect(visible, portalKey) {
        if (visible) {
            PanelModalBackHandler.register(portalKey, PanelModalBackHandler.PRIORITY_PROPERTY_MODAL) { latestDismiss(); true }
        } else PanelModalBackHandler.unregister(portalKey)
        onDispose { PanelModalBackHandler.unregister(portalKey) }
    }
    if (portal != null) {
        DisposableEffect(portal, portalKey, visible) {
            if (visible) {
                portal.upsert(portalKey, animated = true) {
                    val p = latestPalette
                    AppContextActionSheetOverlay(latestModel, p.accent, panelOverlayTokens(p), latestSide, latestAnchor, latestDismiss)
                }
            } else if (portal.contains(portalKey)) {
                portal.dismiss(portalKey)
            }
            onDispose { }
        }
        DisposableEffect(portal, portalKey) {
            onDispose { if (portal.contains(portalKey)) portal.remove(portalKey) }
        }
    } else {
        AnimatedOverlayPresence(visible = visible, animMs = palette.themeConfig.resolvedModalMenuMs()) {
            AppContextActionSheetOverlay(latestModel, palette.accent, panelOverlayTokens(palette), activeSide, latestAnchor, latestDismiss)
        }
    }
}

private fun resolveAnchorFraction(anchorBounds: Rect?, hostBounds: Rect, fallbackHeight: Float): Float? {
    val top = if (hostBounds.height > 1f) hostBounds.top else 0f
    val height = if (hostBounds.height > 1f) hostBounds.height else fallbackHeight
    if (anchorBounds == null || anchorBounds.isEmpty || height <= 1f) return null
    return ((anchorBounds.center.y - top) / height).coerceIn(0f, 1f)
}

@Composable
private fun AppContextActionSheetOverlay(
    model: AppContextSheetModel, accent: Color, tokens: PanelOverlayTokens,
    activeSide: TriggerSide, anchorBoundsInRoot: Rect?, onDismiss: () -> Unit
) {
    val hostView = LocalView.current
    val animMs = LocalPanelPalette.current.themeConfig.resolvedModalMenuMs()
    var hostBounds by remember { mutableStateOf(Rect.Zero) }
    val anchorFraction = resolveAnchorFraction(anchorBoundsInRoot, hostBounds, hostView.height.toFloat())
    val pivotX = if (activeSide == TriggerSide.LEFT) 0.14f else 0.86f
    val pivotY = anchorFraction ?: 0.86f
    val bodyKey = (model.customBody != null) to model.title
    var previousBodyKey by remember { mutableStateOf(bodyKey) }
    val bodyAlpha = remember { Animatable(1f) }
    LaunchedEffect(bodyKey, animMs) {
        if (bodyKey == previousBodyKey) return@LaunchedEffect
        previousBodyKey = bodyKey
        if (animMs <= 0) {
            bodyAlpha.snapTo(1f)
        } else {
            bodyAlpha.snapTo(0.25f)
            bodyAlpha.animateTo(1f, MotionTokens.overlayEnterSpring(animMs))
        }
    }
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().onGloballyPositioned { hostBounds = it.boundsInRoot() }
            .statusBarsPadding().navigationBarsPadding().imePadding().overlayScrim(Color.Black, 0.20f)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
        contentAlignment = resolveActionSheetAlignment(activeSide, anchorFraction)
    ) {
        val widthFraction = if (maxWidth < 310.dp) 0.90f else 0.78f
        Surface(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp).widthIn(min = 236.dp, max = 288.dp)
                .fillMaxWidth(widthFraction).heightIn(max = (maxHeight - 36.dp).coerceAtLeast(220.dp))
                .overlayAnchoredMenuMotion(anchorFractionX = pivotX, anchorFractionY = pivotY)
                .animateContentSize(animationSpec = MotionTokens.sizeSpring(animMs))
                .clip(RoundedCornerShape(PanelOverlayRadii.Sheet))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            shape = RoundedCornerShape(PanelOverlayRadii.Sheet),
            color = tokens.elevatedSurface, border = BorderStroke(0.9.dp, tokens.border), shadowElevation = 12.dp
        ) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionSheetHeader(model.title, model.subtitle, tokens, model.onBack, onDismiss)
                Box(Modifier.weight(1f, fill = false).graphicsLayer { alpha = bodyAlpha.value }) {
                    val customBody = model.customBody
                    if (customBody != null) {
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp), content = customBody)
                    } else ActionSheetDefaultBody(model, accent, tokens)
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun ActionSheetDefaultBody(
    model: AppContextSheetModel,
    accent: Color,
    tokens: PanelOverlayTokens,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        model.statusNote?.takeIf { it.isNotBlank() }?.let { note ->
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(tokens.chipBg)) {
                Text(
                    note, color = tokens.textSecondary, fontSize = 10.5.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 5.dp)
                )
            }
        }
        model.primaryTiles.chunked(4).forEach { rowTiles ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowTiles.forEach { tile -> ActionSheetPrimaryTile(tile, accent, tokens, Modifier.weight(1f)) }
            }
        }
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            model.segmentedGroups.forEach { group ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(group.title, color = tokens.textSecondary, fontSize = 10.5.sp, fontWeight = FontWeight.Medium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        group.options.forEach { ActionSheetSegmentChip(it, accent, tokens, Modifier.weight(1f)) }
                    }
                }
            }
            model.secondaryActions.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    pair.forEach { act -> ActionSheetPillRow(act, tokens, Modifier.weight(1f)) }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            if (model.destructiveActions.isNotEmpty()) {
                HorizontalDivider(color = tokens.divider, thickness = 0.7.dp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    model.destructiveActions.forEach { act -> ActionSheetPillRow(act, tokens, Modifier.weight(1f)) }
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun ActionSheetHeader(
    title: String,
    subtitle: String,
    tokens: PanelOverlayTokens,
    onBack: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (onBack != null) {
            Box(
                Modifier.size(26.dp).clip(CircleShape).background(tokens.chipBg).clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Rounded.ArrowBack, "返回", tint = tokens.textPrimary, modifier = Modifier.size(14.dp)) }
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = tokens.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) {
                Text(subtitle, color = tokens.textSecondary, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(
            Modifier.size(26.dp).clip(CircleShape).background(tokens.chipBg).clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Rounded.Close, "关闭菜单", tint = tokens.textSecondary, modifier = Modifier.size(14.dp)) }
    }
}

@NonRestartableComposable
@Composable
private fun ActionSheetPrimaryTile(
    action: AppContextSheetAction,
    accent: Color,
    tokens: PanelOverlayTokens,
    modifier: Modifier = Modifier
) {
    val tint = if (action.enabled) accent else tokens.textDisabled
    val fg = if (action.enabled) tokens.textPrimary else tokens.textDisabled
    val shape = RoundedCornerShape(11.dp)
    Column(
        modifier = modifier.heightIn(min = 48.dp).clip(shape).background(tokens.chipBg).border(0.6.dp, tokens.border, shape)
            .clickable(enabled = action.enabled, onClick = action.onClick).padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(action.icon, contentDescription = action.label, tint = tint, modifier = Modifier.size(16.dp))
        Text(action.label, color = fg, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@NonRestartableComposable
@Composable
private fun ActionSheetSegmentChip(
    option: AppContextSheetSegment,
    accent: Color,
    tokens: PanelOverlayTokens,
    modifier: Modifier = Modifier
) {
    val selected = option.selected
    val bg = if (selected) accent else tokens.chipBg
    val fg = if (selected) Color.White else tokens.textPrimary
    val shape = RoundedCornerShape(9.dp)
    val base = modifier.heightIn(min = 30.dp).clip(shape).background(bg)
    val bordered = if (selected) base else base.border(0.6.dp, tokens.border, shape)
    Box(
        contentAlignment = Alignment.Center,
        modifier = bordered.clickable(onClick = option.onClick).padding(horizontal = 3.dp, vertical = 5.dp)
    ) {
        Text(
            option.label, color = fg, fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1
        )
    }
}

@NonRestartableComposable
@Composable
private fun ActionSheetPillRow(action: AppContextSheetAction, tokens: PanelOverlayTokens, modifier: Modifier = Modifier) {
    val tint = when {
        !action.enabled -> tokens.textDisabled
        action.destructive -> tokens.danger
        else -> tokens.textPrimary
    }
    val bg = if (action.destructive && action.enabled) tokens.danger.copy(alpha = 0.12f) else tokens.cardBg
    val borderColor = if (action.destructive && action.enabled) tokens.danger.copy(alpha = 0.28f) else tokens.border
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = modifier.heightIn(min = 36.dp).clip(shape).background(bg).border(0.7.dp, borderColor, shape)
            .clickable(enabled = action.enabled, onClick = action.onClick).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(action.icon, null, tint = tint, modifier = Modifier.size(14.dp))
        Text(action.label, color = tint, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Suppress("LongParameterList")
internal fun buildCardOptionsSheetModel(
    item: ComponentItem, pageIndex: Int, pageLayoutType: PageLayoutType?,
    inFolderEdit: Boolean, layoutLocked: Boolean, layoutActions: CardLayoutActions?,
    canAddChild: Boolean, canAddAbove: Boolean, onDismiss: () -> Unit,
    onAddChild: () -> Unit, onAddAbove: () -> Unit, onOpenProperties: () -> Unit,
    onRequestDestructive: (CardDestructiveAction) -> Unit,
    isEditMode: Boolean = false, onEnterEdit: (() -> Unit)? = null,
    onTransfer: ((move: Boolean) -> Unit)? = null,
    onMoveLinearOrder: ((up: Boolean) -> Unit)? = null,
    onRename: (() -> Unit)? = null,
    dismissOnInlineSubView: Boolean = false
): AppContextSheetModel {
    val primaryTiles = buildCardPrimaryTiles(
        item, pageIndex, isEditMode, layoutLocked, layoutActions, canAddChild,
        onDismiss, onEnterEdit, onAddChild, onOpenProperties
    )
    val segmentedGroups = listOfNotNull(
        buildContainerColSegmentGroup(item, pageIndex, layoutActions, onDismiss)
    )
    val secondary = buildCardSecondaryActions(
        item, pageIndex, pageLayoutType, inFolderEdit, isEditMode, layoutLocked, layoutActions,
        canAddAbove, onDismiss, onAddAbove, onTransfer, onMoveLinearOrder, onRename, dismissOnInlineSubView
    )
    return AppContextSheetModel(
        title = item.title.ifBlank { item.type.label }, subtitle = item.type.label,
        primaryTiles = primaryTiles, secondaryActions = secondary,
        destructiveActions = buildCardDestructiveActions(item, onDismiss, onRequestDestructive, dismissOnInlineSubView),
        segmentedGroups = segmentedGroups
    )
}

@Suppress("LongParameterList")
private fun buildCardPrimaryTiles(
    item: ComponentItem, pageIndex: Int, isEditMode: Boolean, layoutLocked: Boolean,
    layoutActions: CardLayoutActions?, canAddChild: Boolean, onDismiss: () -> Unit,
    onEnterEdit: (() -> Unit)?, onAddChild: () -> Unit, onOpenProperties: () -> Unit
): List<AppContextSheetAction> = buildList {
    if (!isEditMode && onEnterEdit != null) {
        add(AppContextSheetAction("编辑布局", Icons.Rounded.Edit, !layoutLocked) { onDismiss(); onEnterEdit() })
    }
    add(AppContextSheetAction("属性", Icons.Rounded.Tune) { onDismiss(); onOpenProperties() })
    if (item.type.isContainerType() && canAddChild) {
        add(AppContextSheetAction("加子卡", Icons.Rounded.Add, layoutActions != null && !layoutLocked) { onDismiss(); onAddChild() })
    }
    if (item.type in POPOUT_CAPABLE_CARD_TYPES) {
        val nextMode = if (isSingleIconLauncherItem(item)) LauncherCardPresentationMode.INLINE_CARD
        else LauncherCardPresentationMode.POPUP_ICON
        val shortLabel = if (nextMode == LauncherCardPresentationMode.POPUP_ICON) "切图标" else "切平铺"
        add(AppContextSheetAction(shortLabel, Icons.Rounded.OpenInNew, layoutActions != null && !layoutLocked) {
            onDismiss()
            layoutActions?.updateComponent(pageIndex, item.id) { withCardPresentationMode(it, nextMode) }
        })
    }
}

private fun buildContainerColSegmentGroup(
    item: ComponentItem, pageIndex: Int, layoutActions: CardLayoutActions?, onDismiss: () -> Unit
): AppContextSheetSegmentGroup? {
    if (!item.type.isContainerType()) return null
    val options = listOf(2, 3, 4, 5, 6).map { cols ->
        val selected = item.containerLayout == ContainerLayoutType.GRID && item.containerColumns.coerceIn(1, 8) == cols
        AppContextSheetSegment("${cols}列", selected) {
            onDismiss()
            layoutActions?.updateComponent(pageIndex, item.id) {
                it.copy(containerLayout = ContainerLayoutType.GRID, containerColumns = cols)
            }
        }
    }
    return AppContextSheetSegmentGroup("内部列数", options)
}

@Suppress("LongParameterList")
private fun buildCardSecondaryActions(
    item: ComponentItem, pageIndex: Int, pageLayoutType: PageLayoutType?, inFolderEdit: Boolean,
    isEditMode: Boolean, layoutLocked: Boolean, layoutActions: CardLayoutActions?, canAddAbove: Boolean,
    onDismiss: () -> Unit, onAddAbove: () -> Unit,
    onTransfer: ((move: Boolean) -> Unit)?, onMoveLinearOrder: ((up: Boolean) -> Unit)?,
    onRename: (() -> Unit)?, dismissOnInlineSubView: Boolean
): List<AppContextSheetAction> {
    val actions = mutableListOf<AppContextSheetAction>()
    fun wrapSubView(run: () -> Unit): () -> Unit = {
        if (dismissOnInlineSubView) {
            onDismiss()
        }
        run()
    }
    onRename?.let { actions += AppContextSheetAction("重命名", Icons.Rounded.EditNote, !layoutLocked, onClick = wrapSubView(it)) }
    if (item.type == ComponentType.CONTAINER_BOX) {
        val nextCompact = !item.containerCompact
        actions += AppContextSheetAction(if (item.containerCompact) "切换为平铺展开" else "切换为紧凑气泡", Icons.Rounded.Dashboard) {
            onDismiss(); layoutActions?.updateComponent(pageIndex, item.id) { it.copy(containerCompact = nextCompact) }
        }
    }
    if (item.type.isContainerType()) {
        val isGrid = item.containerLayout == ContainerLayoutType.GRID
        val nextLayout = if (isGrid) ContainerLayoutType.FREE else ContainerLayoutType.GRID
        actions += AppContextSheetAction(if (isGrid) "内部：自由布局" else "内部：网格布局", Icons.Rounded.SwapHoriz) {
            onDismiss(); layoutActions?.updateComponent(pageIndex, item.id) { it.copy(containerLayout = nextLayout) }
        }
    }
    if (inFolderEdit) return actions
    onMoveLinearOrder?.takeIf { !isEditMode && pageLayoutType == PageLayoutType.LINEAR }?.let { moveLinear ->
        actions += AppContextSheetAction("上移", Icons.Rounded.KeyboardArrowUp, !layoutLocked) { onDismiss(); moveLinear(true) }
        actions += AppContextSheetAction("下移", Icons.Rounded.KeyboardArrowDown, !layoutLocked) { onDismiss(); moveLinear(false) }
    }
    onTransfer?.let { transfer ->
        actions += AppContextSheetAction("复制到", Icons.Rounded.ContentCopy, !layoutLocked, onClick = wrapSubView { transfer(false) })
        actions += AppContextSheetAction("移动到", Icons.Rounded.SwapHoriz, !layoutLocked, onClick = wrapSubView { transfer(true) })
    }
    if (canAddAbove && pageLayoutType != PageLayoutType.FREE) {
        actions += AppContextSheetAction("上方添加", Icons.Rounded.Add, !layoutLocked) { onDismiss(); onAddAbove() }
    }
    return actions
}

private fun buildCardDestructiveActions(
    item: ComponentItem, onDismiss: () -> Unit, onRequestDestructive: (CardDestructiveAction) -> Unit,
    dismissOnInlineSubView: Boolean
): List<AppContextSheetAction> = buildList {
    if (item.type.isContainerType()) {
        add(AppContextSheetAction("清空子项", Icons.Rounded.DeleteOutline, destructive = true) {
            if (dismissOnInlineSubView) onDismiss()
            onRequestDestructive(CardDestructiveAction.CLEAR_CHILDREN)
        })
    }
    add(AppContextSheetAction("删除卡片", Icons.Rounded.Delete, destructive = true) {
        if (dismissOnInlineSubView) onDismiss()
        onRequestDestructive(CardDestructiveAction.DELETE)
    })
}
