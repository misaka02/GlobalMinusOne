package com.example.globalminusone.ui.panel.container

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.policy.containerIconSizeDp
import com.example.globalminusone.data.policy.containerRowGapDp
import com.example.globalminusone.data.resolvedModalMenuMs
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.LocalResolvedContainerStyle
import com.example.globalminusone.ui.panel.PanelOverlayRadii
import com.example.globalminusone.ui.panel.PanelOverlayTokens
import com.example.globalminusone.ui.panel.cards.ActionSheetAnchorTracker
import com.example.globalminusone.ui.panel.cards.AppContextActionSheetHost
import com.example.globalminusone.ui.panel.cards.AppContextSheetAction
import com.example.globalminusone.ui.panel.cards.AppContextSheetModel
import com.example.globalminusone.ui.panel.currentPanelOverlayTokens
import com.example.globalminusone.ui.panel.editor.GridDimensionControls
import com.example.globalminusone.ui.panel.gesture.shouldEnableChildHorizontalScroll
import com.example.globalminusone.ui.panel.shell.InspectorSheetConfig
import com.example.globalminusone.ui.panel.shell.InspectorSheetContainer
import com.example.globalminusone.ui.panel.shell.InspectorSheetPortalHost
import com.example.globalminusone.ui.panel.shell.LocalInspectorHintHandler
import com.example.globalminusone.ui.shared.GmoFooterBar
import com.example.globalminusone.ui.shared.GmoSectionCaption
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.MicroHintBanner
import com.example.globalminusone.ui.shared.clickableWithHint
import com.example.globalminusone.ui.shared.rememberLongPressHintState

internal data class FolderToolbarDensity(
    val compactHeader: Boolean,
    val compactMenu: Boolean,
    val ultraCompactHeader: Boolean
)

/** Adapts folder popup chrome to container inner width so narrow single-tool popups stay unobstructed. */
internal fun folderToolbarDensity(contentWidthDp: Float): FolderToolbarDensity = FolderToolbarDensity(
    compactHeader = contentWidthDp < 216f,
    compactMenu = contentWidthDp < 168f,
    ultraCompactHeader = contentWidthDp < 124f
)

internal const val FOLDER_HEADER_TOUCH_TARGET_DP: Float = 36f
internal const val FOLDER_HEADER_DONE_LABELED_WIDTH_DP: Float = 62f
internal const val FOLDER_HEADER_MIN_TITLE_WIDTH_DP: Float = 44f

internal data class FolderHeaderLayoutSpec(
    val showDoneChip: Boolean,
    val showDoneLabel: Boolean,
    val showMenuButton: Boolean,
    val showCloseButton: Boolean,
    val buttonGapDp: Float,
    val estimatedTrailingWidthDp: Float
)

/**
 * Reserves at least [FOLDER_HEADER_MIN_TITLE_WIDTH_DP] for the clickable folder title while keeping
 * every rendered header button at a >= 36dp touch target. On narrow popups (including
 * `ultraCompactHeader < 124dp`), secondary actions fold into the ⋮ menu and edit quick strip.
 */
internal fun resolveFolderHeaderLayoutSpec(
    contentWidthDp: Float,
    editing: Boolean,
    locked: Boolean,
    fontScale: Float = 1f
): FolderHeaderLayoutSpec {
    val safeWidth = contentWidthDp.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val safeFontScale = (fontScale.takeIf { it.isFinite() } ?: 1f).coerceIn(1f, 2.5f)
    val density = folderToolbarDensity(safeWidth)
    val narrowGap = if (density.ultraCompactHeader || safeWidth < 170f) 4f else 6f
    if (locked) {
        return FolderHeaderLayoutSpec(
            showDoneChip = false,
            showDoneLabel = false,
            showMenuButton = false,
            showCloseButton = true,
            buttonGapDp = narrowGap,
            estimatedTrailingWidthDp = FOLDER_HEADER_TOUCH_TARGET_DP + narrowGap
        )
    }
    if (!editing) {
        val twoBtnTrailing = FOLDER_HEADER_TOUCH_TARGET_DP * 2f + narrowGap * 2f
        val showClose = !density.ultraCompactHeader && safeWidth - twoBtnTrailing >= FOLDER_HEADER_MIN_TITLE_WIDTH_DP
        return FolderHeaderLayoutSpec(
            showDoneChip = false,
            showDoneLabel = false,
            showMenuButton = true,
            showCloseButton = showClose,
            buttonGapDp = narrowGap,
            estimatedTrailingWidthDp = if (showClose) twoBtnTrailing else FOLDER_HEADER_TOUCH_TARGET_DP + narrowGap
        )
    }
    return resolveEditingFolderHeaderLayoutSpec(safeWidth, safeFontScale, density, narrowGap)
}

private fun resolveEditingFolderHeaderLayoutSpec(
    safeWidth: Float,
    safeFontScale: Float,
    density: FolderToolbarDensity,
    narrowGap: Float
): FolderHeaderLayoutSpec {
    val wideGap = 6f
    val scaledDoneLabeledWidth = FOLDER_HEADER_DONE_LABELED_WIDTH_DP * safeFontScale
    val fullLabeledTrailing = scaledDoneLabeledWidth + FOLDER_HEADER_TOUCH_TARGET_DP * 2f + wideGap * 3f
    if (safeWidth - fullLabeledTrailing >= FOLDER_HEADER_MIN_TITLE_WIDTH_DP && (!density.compactHeader || safeFontScale <= 1.05f)) {
        return FolderHeaderLayoutSpec(
            showDoneChip = true,
            showDoneLabel = true,
            showMenuButton = true,
            showCloseButton = true,
            buttonGapDp = wideGap,
            estimatedTrailingWidthDp = fullLabeledTrailing
        )
    }
    val threeIconTrailing = FOLDER_HEADER_TOUCH_TARGET_DP * 3f + wideGap * 3f
    if (safeWidth - threeIconTrailing >= FOLDER_HEADER_MIN_TITLE_WIDTH_DP) {
        return FolderHeaderLayoutSpec(
            showDoneChip = true,
            showDoneLabel = false,
            showMenuButton = true,
            showCloseButton = true,
            buttonGapDp = wideGap,
            estimatedTrailingWidthDp = threeIconTrailing
        )
    }
    val twoIconTrailing = FOLDER_HEADER_TOUCH_TARGET_DP * 2f + narrowGap * 2f
    if (!density.ultraCompactHeader && safeWidth - twoIconTrailing >= FOLDER_HEADER_MIN_TITLE_WIDTH_DP) {
        return FolderHeaderLayoutSpec(
            showDoneChip = true,
            showDoneLabel = false,
            showMenuButton = true,
            showCloseButton = false,
            buttonGapDp = narrowGap,
            estimatedTrailingWidthDp = twoIconTrailing
        )
    }
    return FolderHeaderLayoutSpec(
        showDoneChip = false,
        showDoneLabel = false,
        showMenuButton = true,
        showCloseButton = false,
        buttonGapDp = 4f,
        estimatedTrailingWidthDp = FOLDER_HEADER_TOUCH_TARGET_DP + 4f
    )
}

/**
 * Policy flag controlling whether the permanent two-button ("编辑内部布局 | 文件夹属性") row
 * appears beneath the folder title. Both actions live in the ⋮ menu so browsing keeps full vertical space.
 */
internal fun shouldShowFolderHeaderDualActionRow(
    editing: Boolean = false,
    locked: Boolean = false
): Boolean = false

internal enum class FolderToolbarSecondaryMode { NONE, SELECTED_CHILD, EDIT_QUICK }

/**
 * Guarantees folder chrome never stacks 3-4 bars:
 * - Browse or locked: 1 layer (quiet header only).
 * - Editing with selected child: 2 layers (header + selected child action strip).
 * - Editing without selection: 2 layers (header + compact edit quick strip; grid tuning opens
 *   in a pure-elevation inspector sheet with 6% Drag Peek over the live folder).
 */
internal fun resolveFolderToolbarSecondaryMode(
    editing: Boolean,
    locked: Boolean,
    hasSelectedChild: Boolean
): FolderToolbarSecondaryMode = when {
    !editing || locked -> FolderToolbarSecondaryMode.NONE
    hasSelectedChild -> FolderToolbarSecondaryMode.SELECTED_CHILD
    else -> FolderToolbarSecondaryMode.EDIT_QUICK
}

internal fun resolveFolderToolbarVisibleLayerCount(
    editing: Boolean,
    locked: Boolean,
    hasSelectedChild: Boolean
): Int = if (resolveFolderToolbarSecondaryMode(editing, locked, hasSelectedChild) == FolderToolbarSecondaryMode.NONE) 1 else 2

/** Single-window folder toolbar: 1 layer in browse mode, <= 2 layers in edit mode, Drag Peek grid sheet. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FolderWindowToolbar(
    item: ComponentItem,
    editing: Boolean,
    locked: Boolean,
    menuExpanded: Boolean,
    onMenu: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onOpenSection: (String) -> Unit,
    onAdd: (() -> Unit)?,
    onCompactGrid: (() -> Unit)? = null,
    onInlineGridChange: ((columns: Int?, iconSizeDp: Int?, gapDp: Int?, rowGapDp: Int?) -> Unit)? = null,
    selectedChild: ComponentItem? = null,
    onOpenSelectedProperties: (() -> Unit)? = null,
    onOpenSelectedGeometry: (() -> Unit)? = null,
    onMoveSelectedChild: (() -> Unit)? = null,
    onDeleteSelectedChild: (() -> Unit)? = null,
    onClearSelection: (() -> Unit)? = null,
    onClose: () -> Unit
) {
    val palette = LocalPanelPalette.current
    val containerStyle = LocalResolvedContainerStyle.current
    val toolbarTokens = currentPanelOverlayTokens(containerStyle?.isDarkSurface ?: palette.isDark)
    val animMs = palette.themeConfig.resolvedModalMenuMs()
    val hintState = rememberLongPressHintState()
    val totalCount = item.containerComponents.size + item.containerActions.size
    var gridSheetOpen by remember(item.id) { mutableStateOf(false) }

    LaunchedEffect(editing, locked) {
        if (!editing || locked) gridSheetOpen = false
    }

    val secondaryMode = resolveFolderToolbarSecondaryMode(
        editing = editing,
        locked = locked,
        hasSelectedChild = selectedChild != null
    )

    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val densitySpec = folderToolbarDensity(maxWidth.value)
        val headerSpec = resolveFolderHeaderLayoutSpec(
            contentWidthDp = maxWidth.value,
            editing = editing,
            locked = locked,
            fontScale = fontScale
        )
        val iconBtnSize = if (densitySpec.ultraCompactHeader) 30.dp else 36.dp
        val iconGlyphSize = if (densitySpec.ultraCompactHeader) 15.dp else 17.dp
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FolderToolbarHeaderRow(
                item = item,
                editing = editing,
                locked = locked,
                menuExpanded = menuExpanded,
                totalCount = totalCount,
                densitySpec = densitySpec,
                headerSpec = headerSpec,
                iconBtnSize = iconBtnSize,
                iconGlyphSize = iconGlyphSize,
                toolbarTokens = toolbarTokens,
                onMenu = onMenu,
                onEdit = onEdit,
                onOpenSection = onOpenSection,
                onAdd = onAdd,
                onClose = onClose,
                onShowHint = hintState::show
            )

            when (secondaryMode) {
                FolderToolbarSecondaryMode.NONE -> Unit
                FolderToolbarSecondaryMode.SELECTED_CHILD -> {
                    val activeChild = selectedChild ?: return@Column
                    FolderSelectedChildStrip(
                        selectedChild = activeChild,
                        toolbarTokens = toolbarTokens,
                        onOpenProperties = onOpenSelectedProperties?.let { cb -> { onMenu(false); cb() } },
                        onOpenGeometry = onOpenSelectedGeometry?.let { cb -> { onMenu(false); cb() } },
                        onMoveChild = onMoveSelectedChild?.let { cb -> { onMenu(false); cb() } },
                        onDeleteChild = onDeleteSelectedChild?.let { cb -> { onMenu(false); cb() } },
                        onClearSelection = onClearSelection?.let { cb -> { onMenu(false); cb() } },
                        onShowHint = hintState::show
                    )
                }
                FolderToolbarSecondaryMode.EDIT_QUICK -> {
                    FolderEditQuickStrip(
                        item = item,
                        gridSheetOpen = gridSheetOpen,
                        toolbarTokens = toolbarTokens,
                        onDoneEditing = if (!headerSpec.showDoneChip) ({ onMenu(false); onEdit() }) else null,
                        onAdd = onAdd?.let { cb -> { onMenu(false); cb() } },
                        onOpenGridSheet = if (item.containerLayout == ContainerLayoutType.GRID && onInlineGridChange != null) ({
                            onMenu(false)
                            gridSheetOpen = !gridSheetOpen
                        }) else null,
                        onCompactGrid = if (item.containerLayout == ContainerLayoutType.GRID && onCompactGrid != null) ({
                            onMenu(false)
                            onCompactGrid()
                        }) else null,
                        onShowHint = hintState::show
                    )
                }
            }

            MicroHintBanner(
                activeHint = hintState.active,
                animMs = animMs,
                containerColor = toolbarTokens.surfaceCard,
                borderColor = toolbarTokens.accentRing,
                iconTint = toolbarTokens.accent,
                textColor = toolbarTokens.textPrimary,
                onDismiss = hintState::dismiss
            )
        }
    }

    if (item.containerLayout == ContainerLayoutType.GRID && onInlineGridChange != null) {
        FolderGridTuningSheetHost(
            visible = gridSheetOpen && editing && !locked,
            item = item,
            tokens = toolbarTokens,
            onCompactGrid = onCompactGrid,
            onInlineGridChange = onInlineGridChange,
            onDismiss = { gridSheetOpen = false }
        )
    }
}

@Composable
private fun FolderToolbarHeaderRow(
    item: ComponentItem,
    editing: Boolean,
    locked: Boolean,
    menuExpanded: Boolean,
    totalCount: Int,
    densitySpec: FolderToolbarDensity,
    headerSpec: FolderHeaderLayoutSpec,
    iconBtnSize: Dp,
    iconGlyphSize: Dp,
    toolbarTokens: PanelOverlayTokens,
    onMenu: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onOpenSection: (String) -> Unit,
    onAdd: (() -> Unit)?,
    onClose: () -> Unit,
    onShowHint: (String) -> Unit
) {
    val ultra = densitySpec.ultraCompactHeader
    val titleAnchorTracker = remember(item.id) { ActionSheetAnchorTracker() }
    val menuAnchorTracker = remember(item.id) { ActionSheetAnchorTracker() }
    var menuAnchorBounds by remember(item.id) { mutableStateOf<Rect?>(null) }
    LaunchedEffect(menuExpanded) {
        if (!menuExpanded) menuAnchorBounds = null
    }
    val toggleMenuFromAnchor: (ActionSheetAnchorTracker, ActionSheetAnchorTracker) -> Unit = { primary, fallback ->
        if (!menuExpanded) {
            menuAnchorBounds = primary.snapshotBoundsInRoot() ?: fallback.snapshotBoundsInRoot()
            onMenu(true)
        } else {
            menuAnchorBounds = null
            onMenu(false)
        }
    }
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = if (ultra) 36.dp else 40.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(headerSpec.buttonGapDp.dp)
    ) {
        FolderHeaderTitleSlot(
            title = item.title,
            editing = editing,
            locked = locked,
            totalCount = totalCount,
            ultra = ultra,
            toolbarTokens = toolbarTokens,
            onToggleMenu = { toggleMenuFromAnchor(titleAnchorTracker, menuAnchorTracker) },
            onEnterEdit = onEdit,
            modifier = Modifier.weight(1f).onGloballyPositioned(titleAnchorTracker::onPositioned)
        )
        if (headerSpec.showDoneChip) {
            FolderHeaderDoneChip(
                showLabel = headerSpec.showDoneLabel,
                iconBtnSize = iconBtnSize,
                toolbarTokens = toolbarTokens,
                onShowHint = onShowHint,
                onClick = { onMenu(false); onEdit() }
            )
        }
        if (headerSpec.showMenuButton) {
            FolderHeaderMenuSlot(
                menuExpanded = menuExpanded,
                iconBtnSize = iconBtnSize,
                iconGlyphSize = iconGlyphSize,
                toolbarTokens = toolbarTokens,
                menuAnchorTracker = menuAnchorTracker,
                onToggleMenu = { toggleMenuFromAnchor(menuAnchorTracker, titleAnchorTracker) },
                onShowHint = onShowHint
            )
        }
        if (headerSpec.showCloseButton) {
            FolderCircleIconButton(
                icon = Icons.Close,
                contentDesc = "关闭文件夹",
                hint = "收起当前文件夹浮窗",
                bgColor = toolbarTokens.surfaceControl,
                tint = toolbarTokens.textSecondary,
                size = iconBtnSize,
                glyphSize = iconGlyphSize,
                onShowHint = onShowHint,
                onClick = onClose
            )
        }
    }
    AppContextActionSheetHost(
        visible = menuExpanded,
        model = buildFolderToolbarSheetModel(
            item = item,
            editing = editing,
            hasAdd = onAdd != null,
            onDismiss = { menuAnchorBounds = null; onMenu(false) },
            onEdit = onEdit,
            onAction = { key ->
                when (key) {
                    "add" -> onAdd?.invoke()
                    "close" -> onClose()
                    else -> onOpenSection(key)
                }
            }
        ),
        onDismiss = { menuAnchorBounds = null; onMenu(false) },
        anchorBoundsInRoot = menuAnchorBounds
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderHeaderTitleSlot(
    title: String,
    editing: Boolean,
    locked: Boolean,
    totalCount: Int,
    ultra: Boolean,
    toolbarTokens: PanelOverlayTokens,
    onToggleMenu: () -> Unit,
    onEnterEdit: () -> Unit,
    modifier: Modifier = Modifier
) {
    val titleSize = if (ultra) 13.sp else 15.sp
    val titleLineHeight = if (ultra) 18.sp else 20.sp
    val gap = if (ultra) 4.dp else 6.dp
    val showCountBadge = !editing && !ultra && totalCount > 0
    val semanticsLabel = if (editing) "$title，内部编辑中" else title
    Row(
        modifier = modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(8.dp))
            .combinedClickable(
                enabled = !locked,
                onClick = onToggleMenu,
                onLongClick = { if (!editing) onEnterEdit() }
            )
            .semantics { contentDescription = semanticsLabel },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(gap)
    ) {
        Text(
            text = title.ifBlank { "文件夹" },
            color = toolbarTokens.textPrimary,
            fontSize = titleSize,
            lineHeight = titleLineHeight,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        if (showCountBadge) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(toolbarTokens.surfaceWell)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "$totalCount",
                    color = toolbarTokens.textSecondary,
                    style = GmoTypography.numericValueCompact,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun FolderHeaderDoneChip(
    showLabel: Boolean,
    iconBtnSize: Dp,
    toolbarTokens: PanelOverlayTokens,
    onShowHint: (String) -> Unit,
    onClick: () -> Unit
) {
    val pillShape = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .heightIn(min = 36.dp)
            .widthIn(min = 36.dp)
            .clip(pillShape)
            .clickableWithHint(hint = "完成文件夹内部编辑并返回浏览模式", onShowHint = onShowHint, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = "完成编辑"
                role = Role.Button
            },
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .height(iconBtnSize)
                .clip(pillShape)
                .background(toolbarTokens.ctaPrimaryBg)
                .padding(horizontal = if (showLabel) 10.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(Icons.Check, contentDescription = null, Modifier.size(14.dp), tint = toolbarTokens.ctaPrimaryFg)
            if (showLabel) {
                Text(
                    text = "完成",
                    color = toolbarTokens.ctaPrimaryFg,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun FolderHeaderMenuSlot(
    menuExpanded: Boolean,
    iconBtnSize: Dp,
    iconGlyphSize: Dp,
    toolbarTokens: PanelOverlayTokens,
    menuAnchorTracker: ActionSheetAnchorTracker,
    onToggleMenu: () -> Unit,
    onShowHint: (String) -> Unit
) {
    Box(Modifier.onGloballyPositioned(menuAnchorTracker::onPositioned)) {
        FolderCircleIconButton(
            icon = Icons.MoreVert,
            contentDesc = "文件夹菜单",
            hint = "打开文件夹操作菜单（编辑布局、添加项目、属性与窗口大小）",
            bgColor = if (menuExpanded) toolbarTokens.accentSoft else toolbarTokens.surfaceControl,
            tint = if (menuExpanded) toolbarTokens.accentText else toolbarTokens.textSecondary,
            size = iconBtnSize,
            glyphSize = iconGlyphSize,
            onShowHint = onShowHint,
            onClick = onToggleMenu
        )
    }
}

@NonRestartableComposable
@Composable
private fun FolderCircleIconButton(
    icon: ImageVector,
    contentDesc: String,
    hint: String,
    bgColor: Color,
    tint: Color,
    size: Dp,
    glyphSize: Dp,
    onShowHint: (String) -> Unit,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickableWithHint(hint = hint, onShowHint = onShowHint, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = contentDesc
                role = Role.Button
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(bgColor),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(glyphSize), tint = tint)
        }
    }
}

@Composable
private fun FolderSelectedChildStrip(
    selectedChild: ComponentItem,
    toolbarTokens: PanelOverlayTokens,
    onOpenProperties: (() -> Unit)?,
    onOpenGeometry: (() -> Unit)?,
    onMoveChild: (() -> Unit)?,
    onDeleteChild: (() -> Unit)?,
    onClearSelection: (() -> Unit)?,
    onShowHint: (String) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(PanelOverlayRadii.Well),
        color = toolbarTokens.surfaceCard,
        border = null
    ) {
        val selectedBarScroll = rememberScrollState()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(selectedBarScroll, enabled = shouldEnableChildHorizontalScroll(true, selectedBarScroll.maxValue))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "已选：${selectedChild.title.ifBlank { selectedChild.type.label }}",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = toolbarTokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 110.dp)
            )
            onOpenProperties?.let {
                FolderQuickTag("属性", "编辑所选子卡片的外观与内容", toolbarTokens.accentSoft, toolbarTokens.accentText, onShowHint, it)
            }
            onOpenGeometry?.let {
                FolderQuickTag("尺寸", "调整所选子卡片的位置与宽高跨度", toolbarTokens.surfaceControl, toolbarTokens.textPrimary, onShowHint, it)
            }
            onMoveChild?.let {
                FolderQuickTag("移动", "将所选子卡片移出或转入其他页面/文件夹", toolbarTokens.surfaceControl, toolbarTokens.textPrimary, onShowHint, it)
            }
            onDeleteChild?.let {
                FolderQuickTag("删除", "从文件夹移除当前所选子卡片", toolbarTokens.destructiveSoft, toolbarTokens.destructive, onShowHint, it)
            }
            onClearSelection?.let {
                FolderCircleIconButton(
                    icon = Icons.Close,
                    contentDesc = "取消选中",
                    hint = "取消当前子项选中，返回文件夹快捷工具条",
                    bgColor = toolbarTokens.surfaceControl,
                    tint = toolbarTokens.textSecondary,
                    size = 36.dp,
                    glyphSize = 15.dp,
                    onShowHint = onShowHint,
                    onClick = it
                )
            }
        }
    }
}

@Composable
private fun FolderEditQuickStrip(
    item: ComponentItem,
    gridSheetOpen: Boolean,
    toolbarTokens: PanelOverlayTokens,
    onDoneEditing: (() -> Unit)? = null,
    onAdd: (() -> Unit)?,
    onOpenGridSheet: (() -> Unit)?,
    onCompactGrid: (() -> Unit)?,
    onShowHint: (String) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(PanelOverlayRadii.Well),
        color = toolbarTokens.surfaceWell,
        border = null
    ) {
        val quickBarScroll = rememberScrollState()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(quickBarScroll, enabled = shouldEnableChildHorizontalScroll(true, quickBarScroll.maxValue))
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            onDoneEditing?.let {
                FolderQuickTag(
                    label = "✓ 完成",
                    hint = "完成文件夹内部编辑并返回浏览模式",
                    bgColor = toolbarTokens.ctaPrimaryBg,
                    textColor = toolbarTokens.ctaPrimaryFg,
                    onShowHint = onShowHint,
                    onClick = it
                )
            }
            onAdd?.let {
                FolderQuickTag(
                    label = "＋ 添加",
                    hint = "向「${item.title.ifBlank { "文件夹" }}」添加应用、工具或嵌套文件夹",
                    bgColor = toolbarTokens.accentSoft,
                    textColor = toolbarTokens.accentText,
                    onShowHint = onShowHint,
                    onClick = it
                )
            }
            onOpenGridSheet?.let {
                FolderQuickTag(
                    label = if (gridSheetOpen) "网格参数 ▴" else "网格参数 ▾",
                    hint = "打开文件夹网格调参面板（支持拖动滑条实时透视）",
                    bgColor = if (gridSheetOpen) toolbarTokens.ctaPrimaryBg else toolbarTokens.surfaceControl,
                    textColor = if (gridSheetOpen) toolbarTokens.ctaPrimaryFg else toolbarTokens.textPrimary,
                    onShowHint = onShowHint,
                    onClick = it
                )
            }
            onCompactGrid?.let {
                FolderQuickTag(
                    label = "紧凑对齐",
                    hint = "清除空白格并按当前列数重新紧凑排齐文件夹内容",
                    bgColor = toolbarTokens.surfaceControl,
                    textColor = toolbarTokens.textPrimary,
                    onShowHint = onShowHint,
                    onClick = it
                )
            }
        }
    }
}

@Composable
private fun FolderGridTuningSheetHost(
    visible: Boolean,
    item: ComponentItem,
    tokens: PanelOverlayTokens,
    onCompactGrid: (() -> Unit)?,
    onInlineGridChange: (columns: Int?, iconSizeDp: Int?, gapDp: Int?, rowGapDp: Int?) -> Unit,
    onDismiss: () -> Unit
) {
    val iconSize = containerIconSizeDp(item) ?: item.containerIconSizeDp
    val rowGap = containerRowGapDp(item)
    val subtitle = "${item.containerColumns}列 · 图标${if (iconSize <= 0) "自动" else "${iconSize}dp"} · 横${item.containerItemGapDp}/纵${rowGap}dp"
    InspectorSheetPortalHost(visible = visible, onDismiss = onDismiss) {
        InspectorSheetContainer(
            config = InspectorSheetConfig(
                title = "文件夹网格 · ${item.title.ifBlank { "文件夹" }}",
                subtitle = subtitle,
                showExpandToggle = false,
                compactFit = true
            ),
            accent = tokens.accent,
            tokens = tokens,
            onDismiss = onDismiss
        ) {
            val onShowHint = LocalInspectorHintHandler.current
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GmoSectionCaption(
                    title = "文件夹内部网格",
                    trailing = onCompactGrid?.let { compact ->
                        {
                            val clickMod = if (onShowHint != null) {
                                Modifier.clickableWithHint(
                                    hint = "清除空白格并重新紧凑排齐文件夹内图标",
                                    onShowHint = onShowHint,
                                    onClick = compact
                                )
                            } else {
                                Modifier.clickable(onClick = compact)
                            }
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 36.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(tokens.accentSoft)
                                    .then(clickMod)
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "紧凑对齐",
                                    color = tokens.accentText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                )
                GmoSectionCard {
                    GridDimensionControls(
                        columnCount = item.containerColumns,
                        iconSizeDp = iconSize,
                        gapDp = item.containerItemGapDp,
                        onColumns = { onInlineGridChange(it, null, null, null) },
                        onIconSize = { onInlineGridChange(null, it, null, null) },
                        onGap = { onInlineGridChange(null, null, it, null) },
                        maxColumns = 8,
                        allowAutoColumns = false,
                        rowGapDp = rowGap,
                        onRowGap = { onInlineGridChange(null, null, null, it) }
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            GmoFooterBar(
                primaryLabel = "完成",
                onPrimaryClick = onDismiss,
                onShowHint = onShowHint
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun FolderQuickTag(
    label: String,
    hint: String,
    bgColor: Color,
    textColor: Color,
    onShowHint: (String) -> Unit,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(PanelOverlayRadii.Pill))
            .background(bgColor)
            .clickableWithHint(hint = hint, onShowHint = onShowHint, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

private fun buildFolderToolbarSheetModel(
    item: ComponentItem,
    editing: Boolean,
    hasAdd: Boolean,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onAction: (String) -> Unit
): AppContextSheetModel {
    val primary = buildList {
        add(AppContextSheetAction(if (editing) "完成编辑" else "编辑布局", Icons.Rounded.Edit) { onDismiss(); onEdit() })
        if (hasAdd) add(AppContextSheetAction("添加项目", Icons.Rounded.Add) { onDismiss(); onAction("add") })
        add(AppContextSheetAction("属性", Icons.Rounded.Tune) { onDismiss(); onAction("") })
    }
    val secondary = listOf(
        AppContextSheetAction("内部排列", Icons.Rounded.GridView) { onDismiss(); onAction("内部排列") },
        AppContextSheetAction("图标留白", Icons.Rounded.TextFields) { onDismiss(); onAction("图标与文字留白") },
        AppContextSheetAction("窗口大小", Icons.Rounded.OpenInNew) { onDismiss(); onAction("文件夹窗口") },
        AppContextSheetAction("关闭文件夹", Icons.Rounded.Close) { onDismiss(); onAction("close") }
    )
    return AppContextSheetModel(
        title = item.title.ifBlank { "文件夹" },
        subtitle = if (item.containerLayout == ContainerLayoutType.GRID) "网格 · ${item.containerColumns}列" else "自由摆放",
        primaryTiles = primary,
        secondaryActions = secondary,
        destructiveActions = emptyList()
    )
}
