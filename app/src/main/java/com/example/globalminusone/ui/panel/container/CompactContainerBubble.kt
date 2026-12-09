package com.example.globalminusone.ui.panel.container

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.*
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.SystemController
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.motion.MotionTokens
import com.example.globalminusone.data.policy.COMPACT_CONTAINER_DIVIDER_DP
import com.example.globalminusone.data.policy.COMPACT_CONTAINER_GAP_DP
import com.example.globalminusone.data.policy.COMPACT_CONTAINER_HORIZONTAL_PADDING_DP
import com.example.globalminusone.data.policy.COMPACT_CONTAINER_PADDING_DP
import com.example.globalminusone.data.policy.CONTAINER_VIEWPORT_MAX_DP
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.QuickActionItem
import com.example.globalminusone.data.policy.compactContainerAddRowHeightDp
import com.example.globalminusone.data.policy.compactContainerHeaderHeightDp
import com.example.globalminusone.data.policy.containerRowGapDp
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import com.example.globalminusone.ui.panel.cards.CardLayoutActions
import com.example.globalminusone.ui.panel.cards.CardLayoutSnapshot
import com.example.globalminusone.ui.panel.editor.CardPropertyEditors
import com.example.globalminusone.ui.panel.cards.LegacyContainerActions
import com.example.globalminusone.ui.panel.cards.LocalCardColors
import com.example.globalminusone.ui.panel.cards.LocalLayoutLocked
import com.example.globalminusone.ui.panel.LocalPanelActions
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.gesture.LocalPanelScrollTarget
import com.example.globalminusone.ui.panel.cards.cardLayoutSnapshot
import com.example.globalminusone.ui.panel.gesture.containerPanelScroll
import com.example.globalminusone.ui.panel.cards.getQuickActionIcon
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.cards.rememberCardLayoutActions
import com.example.globalminusone.ui.panel.editor.rememberCardPropertyEditors
import com.example.globalminusone.ui.panel.gesture.ContainerScrollRoute
import com.example.globalminusone.ui.panel.gesture.rememberContainerScrollRoute
import com.example.globalminusone.ui.panel.cards.rememberLegacyContainerActions

private fun resolveCompactBubbleSurface(item: ComponentItem, theme: ThemeConfig): Pair<Color, Int> {
    val alphaPct = when {
        !theme.cardBackground -> 0
        item.bgAlphaPercent in 0..100 -> item.bgAlphaPercent
        else -> theme.cardBgAlphaPercent
    }
    val rgb = ((item.bgColorHex ?: theme.defaultCardBgColorHex) and 0x00FFFFFFL) or 0xFF000000L
    val radius = if (item.cornerRadiusDp >= 0) item.cornerRadiusDp else theme.cardCornerRadiusDp
    return Color(rgb).copy(alpha = alphaPct / 100f) to radius
}

@NonRestartableComposable
@Composable
private fun CompactContainerCurtainEffect(curtain: CompactCurtainState, animMs: Int) {
    LaunchedEffect(curtain.expanded, animMs) {
        if (animMs <= 0) {
            curtain.progress.snapTo(if (curtain.expanded) 1f else 0f)
        } else {
            val spec = if (curtain.expanded) MotionTokens.overlayEnterSpring(animMs) else MotionTokens.overlayExitSpring(animMs)
            curtain.progress.animateTo(if (curtain.expanded) 1f else 0f, spec)
        }
    }
}

@Composable
internal fun CompactContainerContent(
    item: ComponentItem, state: CardLayoutSnapshot, layoutActions: CardLayoutActions?,
    propertyEditors: CardPropertyEditors?, legacyActions: LegacyContainerActions, eyeProtectionEnabled: Boolean,
    isEditMode: Boolean, onRequestClose: () -> Unit, onOpenMainApp: () -> Unit, pageIndex: Int,
    nestedContent: (@Composable () -> Unit)?
) {
    val colors = LocalCardColors.current
    val theme = LocalPanelPalette.current.themeConfig
    val locked = LocalLayoutLocked.current
    val presentation = LocalContainerPresentation.current ?: remember { ContainerPresentation() }
    val curtain = remember(presentation, item.id) { presentation.curtain(item.id) }
    CompactContainerCurtainEffect(curtain, theme.resolvedContainerPopupMs())
    val showCurtainContent by remember(curtain) { derivedStateOf { curtain.progress.value > 0f } }
    val route = rememberContainerScrollRoute(rememberScrollState())
    var actionToEdit by remember(item.id) { mutableStateOf<QuickActionItem?>(null) }
    val editTarget = actionToEdit
    if (editTarget != null && layoutActions != null) {
        propertyEditors?.LegacyAction(pageIndex, item.id, editTarget) { actionToEdit = null }
    }
    val (background, radius) = resolveCompactBubbleSurface(item, theme)
    val hasChildren = item.containerActions.isNotEmpty() || item.containerComponents.isNotEmpty()

    Surface(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(radius.dp),
        color = background,
        border = BorderStroke(1.dp, colors.trackColor.copy(alpha = 0.24f))
    ) {
        Column(Modifier.fillMaxSize().clipToBounds()) {
            CompactContainerHeader(item, pageIndex, isEditMode, locked, curtain, colors, layoutActions)
            if (showCurtainContent) {
                CompactContainerCurtain(
                    item, curtain, route, colors, state, layoutActions, legacyActions, eyeProtectionEnabled,
                    isEditMode, hasChildren, onRequestClose, onOpenMainApp, pageIndex, { actionToEdit = it }, nestedContent
                )
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun CompactContainerHeader(
    item: ComponentItem,
    pageIndex: Int,
    isEditMode: Boolean,
    locked: Boolean,
    curtain: CompactCurtainState,
    colors: CardColorPalette,
    layoutActions: CardLayoutActions?
) {
    val folderEdit = LocalFolderEditAction.current
    val add = LocalPanelActions.current.addToContainer
    val headerHeight = compactContainerHeaderHeightDp(LocalDensity.current.fontScale).dp
    val itemCount = item.containerActions.size + item.containerComponents.size
    val hasChildren = itemCount > 0
    val headerPadEnd = if (folderEdit != null && isEditMode) 36.dp else 0.dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(headerHeight)
            .clickable {
                if (!isEditMode) curtain.expanded = !curtain.expanded else layoutActions?.selectComponent(item.id)
            }
            .padding(end = headerPadEnd)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(shape = RoundedCornerShape(8.dp), color = colors.accent.copy(alpha = 0.14f), modifier = Modifier.size(28.dp)) {
            Box(contentAlignment = Alignment.Center) { Icon(Icons.Widgets, null, Modifier.size(16.dp), tint = colors.accent) }
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    item.title.ifBlank { "容器" }, color = colors.textPrimary, style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (hasChildren) {
                    Surface(shape = RoundedCornerShape(999.dp), color = colors.trackColor.copy(alpha = 0.42f)) {
                        Text("$itemCount", Modifier.padding(horizontal = 6.dp, vertical = 1.dp), color = colors.textSecondary,
                            fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
        if (!curtain.expanded && !isEditMode && hasChildren) CollapsedChildPreviewStrip(item = item, colors = colors)
        CompactContainerHeaderActions(
            item, pageIndex, isEditMode, locked, folderEdit != null, hasChildren, curtain, colors, layoutActions, add
        )
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable
@Composable
private fun CompactContainerHeaderActions(
    item: ComponentItem,
    pageIndex: Int,
    isEditMode: Boolean,
    locked: Boolean,
    inFolder: Boolean,
    hasChildren: Boolean,
    curtain: CompactCurtainState,
    colors: CardColorPalette,
    layoutActions: CardLayoutActions?,
    add: ((String) -> Unit)?
) {
    val showQuickLayout = isEditMode && !locked && !inFolder
    val showAddPill = !showQuickLayout && curtain.expanded && !locked && add != null && hasChildren
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showQuickLayout) {
            ContainerQuickLayoutContent(item, pageIndex, layoutActions, onAddChild = add?.let { cb -> { cb(item.id) } })
        } else if (showAddPill) {
            Surface(shape = CircleShape, color = colors.accent.copy(alpha = 0.15f),
                modifier = Modifier.size(28.dp).clip(CircleShape).clickable { add?.invoke(item.id) }) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Add, "添加子卡片", tint = colors.accent, modifier = Modifier.size(16.dp)) }
            }
        }
        Surface(shape = CircleShape, color = colors.trackColor.copy(alpha = 0.36f),
            modifier = Modifier.size(28.dp).clip(CircleShape).clickable { curtain.expanded = !curtain.expanded }) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.KeyboardArrowDown, if (curtain.expanded) "收起容器" else "展开容器",
                    Modifier.size(18.dp).graphicsLayer { rotationZ = curtain.progress.value * 180f }, tint = colors.textSecondary)
            }
        }
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable
@Composable
private fun ColumnScope.CompactContainerCurtain(
    item: ComponentItem,
    curtain: CompactCurtainState,
    route: ContainerScrollRoute,
    colors: CardColorPalette,
    state: CardLayoutSnapshot,
    layoutActions: CardLayoutActions?,
    legacyActions: LegacyContainerActions,
    eyeProtectionEnabled: Boolean,
    isEditMode: Boolean,
    hasChildren: Boolean,
    onRequestClose: () -> Unit,
    onOpenMainApp: () -> Unit,
    pageIndex: Int,
    onEditAction: (QuickActionItem) -> Unit,
    nestedContent: (@Composable () -> Unit)?
) {
    val locked = LocalLayoutLocked.current
    val add = LocalPanelActions.current.addToContainer
    val gapDp = if (item.containerLayout == ContainerLayoutType.GRID) containerRowGapDp(item).dp else COMPACT_CONTAINER_GAP_DP.dp
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(COMPACT_CONTAINER_DIVIDER_DP.dp)
            .drawBehind {
                val a = 0.32f * curtain.progress.value.coerceIn(0f, 1f)
                if (a > 0f) drawRect(colors.trackColor.copy(alpha = a))
            }
    )
    CompositionLocalProvider(LocalPanelScrollTarget provides route.target) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .layout { measurable, constraints ->
                        // Measure children at constant max viewport height rather than
                        // passing the animating curtain height so inner grids don't re-subcompose 60fps.
                        val capPx = CONTAINER_VIEWPORT_MAX_DP.dp.roundToPx().coerceAtLeast(1)
                        val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = capPx))
                        val layoutH = if (constraints.hasBoundedHeight) constraints.maxHeight else placeable.height
                        layout(constraints.maxWidth, layoutH) { placeable.placeRelative(0, 0) }
                    }
                    .graphicsLayer { alpha = ((curtain.progress.value - 0.08f) / 0.92f).coerceIn(0f, 1f) }
                    .containerPanelScroll(route, !isEditMode)
                    .ownPanelScrollGestures(!isEditMode)
                    .padding(horizontal = COMPACT_CONTAINER_HORIZONTAL_PADDING_DP.dp, vertical = COMPACT_CONTAINER_PADDING_DP.dp),
                verticalArrangement = Arrangement.spacedBy(gapDp)
            ) {
                if (hasChildren) {
                    CompactContainerCurtainChildren(
                        item, pageIndex, state, eyeProtectionEnabled, layoutActions,
                        legacyActions, isEditMode, colors, onRequestClose, onOpenMainApp, onEditAction, nestedContent
                    )
                } else {
                    CompactContainerEmptyPlaceholder(item.id, locked, add, colors)
                }
            }
        }
    }
}

@Suppress("LongParameterList")
@NonRestartableComposable
@Composable
private fun CompactContainerCurtainChildren(
    item: ComponentItem,
    pageIndex: Int,
    state: CardLayoutSnapshot,
    eyeProtectionEnabled: Boolean,
    layoutActions: CardLayoutActions?,
    legacyActions: LegacyContainerActions,
    isEditMode: Boolean,
    colors: CardColorPalette,
    onRequestClose: () -> Unit,
    onOpenMainApp: () -> Unit,
    onEditAction: (QuickActionItem) -> Unit,
    nestedContent: (@Composable () -> Unit)?
) {
    if (item.containerActions.isNotEmpty() && layoutActions != null) {
        LegacyContainerGridContent(
            item, pageIndex, state.layoutLocked, eyeProtectionEnabled,
            layoutActions, legacyActions, isEditMode, onRequestClose, onOpenMainApp, onEditAction
        )
    } else if (layoutActions == null) {
        item.containerActions.forEach { Text(it.title, color = colors.textPrimary) }
    }
    if (item.containerComponents.isNotEmpty()) nestedContent?.invoke()
}

@NonRestartableComposable
@Composable
private fun CompactContainerEmptyPlaceholder(
    containerId: String,
    locked: Boolean,
    add: ((String) -> Unit)?,
    colors: CardColorPalette
) {
    val addHeight = compactContainerAddRowHeightDp(LocalDensity.current.fontScale).dp
    if (!locked && add != null) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = colors.accent.copy(alpha = 0.10f),
            border = BorderStroke(1.dp, colors.accent.copy(alpha = 0.25f)),
            modifier = Modifier.fillMaxWidth().heightIn(min = addHeight).clip(RoundedCornerShape(10.dp)).clickable { add(containerId) }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(Icons.Add, null, tint = colors.accent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("空容器 · 点击添加子卡片", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
        }
    } else {
        Box(modifier = Modifier.fillMaxWidth().heightIn(min = addHeight), contentAlignment = Alignment.Center) {
            Text("还没有子卡片", color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun CollapsedChildPreviewStrip(
    item: ComponentItem,
    colors: CardColorPalette
) {
    val cacheGen by AppAndIntentLauncher.cacheGeneration.collectAsState()
    val previews = remember(item.containerComponents, item.containerActions, cacheGen) {
        buildList {
            item.containerComponents.take(3).forEach { child ->
                add(Triple(child.packageName, child.iconName, Color(child.colorHex)))
            }
            if (size < 3) {
                item.containerActions.take(3 - size).forEach { act ->
                    add(Triple(act.packageName, act.iconName, colors.accent))
                }
            }
        }
    }
    if (previews.isEmpty()) return
    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        previews.forEach { (pkg, iconName, tint) ->
            val appBmp = remember(pkg, cacheGen) {
                if (pkg.isNotBlank()) AppAndIntentLauncher.peekAppIconBitmap(pkg) else null
            }
            if (appBmp != null) {
                Image(
                    bitmap = appBmp,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(20.dp).clip(RoundedCornerShape(5.dp))
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(tint.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = getQuickActionIcon(iconName),
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }
    }
}
