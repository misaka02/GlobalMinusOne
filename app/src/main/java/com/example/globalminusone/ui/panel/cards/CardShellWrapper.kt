package com.example.globalminusone.ui.panel.cards

import android.widget.Toast
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.isContainerType
import com.example.globalminusone.data.policy.isSingleIconLauncherItem
import com.example.globalminusone.data.policy.isSliderBarType
import com.example.globalminusone.data.policy.resolveComponentVertical
import com.example.globalminusone.data.style.LightOverlayChromeTokens
import com.example.globalminusone.data.style.ThemeStyleResolver
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.LocalPanelActions
import com.example.globalminusone.ui.panel.LocalResolvedContainerStyle
import com.example.globalminusone.ui.panel.container.ContainerQuickLayoutContent
import com.example.globalminusone.ui.panel.container.LocalFolderEditAction
import com.example.globalminusone.ui.panel.container.LocalFolderGridSpacing
import com.example.globalminusone.ui.panel.container.LocalFolderItemInteraction
import com.example.globalminusone.ui.panel.container.LocalInContainerChild
import com.example.globalminusone.ui.panel.currentResolvedPageStyle
import com.example.globalminusone.ui.panel.editor.CardDestinationPicker
import com.example.globalminusone.ui.panel.editor.CardDestructiveAction
import com.example.globalminusone.ui.panel.editor.CardDestructiveRequest
import com.example.globalminusone.ui.panel.editor.ConfirmationWriteResult
import com.example.globalminusone.ui.panel.editor.cardLongPressToEdit
import com.example.globalminusone.ui.panel.editor.confirmCardDestructiveAction
import com.example.globalminusone.ui.panel.editor.rememberCardDestinationPicker
import com.example.globalminusone.ui.panel.gesture.LocalAddAboveComponent
import com.example.globalminusone.ui.panel.gesture.panelCardBounds

private val BARE_GRID_ICON_TYPES = setOf(
    ComponentType.APP_ICON,
    ComponentType.CUSTOM_SHORTCUT,
    ComponentType.STATIC_SHORTCUT,
    ComponentType.FILE_SHORTCUT,
    ComponentType.WEBSITE_LINK,
    ComponentType.FOLDER,
    ComponentType.SUB_PANEL_ENTRY
)

private val EMPTY_CONTEXT_SHEET_MODEL = AppContextSheetModel(
    title = "",
    subtitle = "",
    primaryTiles = emptyList(),
    secondaryActions = emptyList(),
    destructiveActions = emptyList()
)

internal fun shouldOpenCardMenuForExternalTrigger(
    currentTrigger: Int,
    lastConsumedTrigger: Int,
    isEditMode: Boolean,
    layoutLocked: Boolean
): Boolean = currentTrigger > lastConsumedTrigger && !isEditMode && !layoutLocked

internal fun shouldDismissCardMenuOnEditModeTransition(
    previousEditMode: Boolean,
    currentEditMode: Boolean
): Boolean = previousEditMode != currentEditMode

internal fun cardEditActionLabelFor(type: ComponentType): String = when (type) {
    ComponentType.APP_DRAWER_CARD -> "编辑抽屉卡片"
    ComponentType.APP_KEYBOARD_LAUNCHER -> "编辑键盘快启卡片"
    ComponentType.RECENT_APPS_CARD -> "编辑最近运行卡片"
    ComponentType.BRIGHTNESS_BAR -> "编辑亮度卡片"
    ComponentType.VOLUME_BAR -> "编辑音量卡片"
    ComponentType.CLIPBOARD_CARD -> "编辑剪贴板卡片"
    ComponentType.NOTE_CARD -> "编辑便签卡片"
    ComponentType.APP_WIDGET -> "编辑小部件卡片"
    ComponentType.STAT_BATTERY_DETAIL -> "编辑电池详情卡片"
    ComponentType.SINGLE_IMAGE -> "编辑图片卡片"
    ComponentType.PHOTO_CUBE -> "编辑魔方相册卡片"
    ComponentType.HITOKOTO_CARD -> "编辑一言卡片"
    else -> "编辑应用卡片"
}

internal data class CardShellRimSpec(
    val showBorder: Boolean,
    val borderWidthDp: Float,
    val borderColorArgb: Long,
    val shadowElevationDp: Float
)

/**
 * Pure-elevation card rim policy (`docs/UI_STYLE_REFERENCE.md` §1 & §3):
 * - Dark cards: zero outline border (pure luminance step against panel/canvas).
 * - Light visible cards: ultra-faint `0.5dp` rim (`rgba(15,23,42,0.04)`) + `1dp` soft elevation.
 * - Transparent or content-drawn cards: zero border, zero elevation.
 */
internal fun resolveCardShellRimSpec(
    contentDrawsSurface: Boolean,
    bgAlpha: Float,
    isDarkSurface: Boolean
): CardShellRimSpec {
    val visibleSurface = !contentDrawsSurface && bgAlpha.isFinite() && bgAlpha >= 0.05f
    if (!visibleSurface || isDarkSurface) {
        return CardShellRimSpec(showBorder = false, borderWidthDp = 0f, borderColorArgb = 0L, shadowElevationDp = 0f)
    }
    return CardShellRimSpec(
        showBorder = true,
        borderWidthDp = 0.5f,
        borderColorArgb = LightOverlayChromeTokens.cardBorderArgb,
        shadowElevationDp = 1f
    )
}

private data class CardShellLayoutFlags(
    val bareGridIcon: Boolean,
    val contentDrawsSurface: Boolean,
    val isWrap: Boolean,
    val slimVerticalCard: Boolean,
    val delegatesToInnerInteraction: Boolean,
    val showHeader: Boolean,
    val showFloatingQuickLayout: Boolean
)

private fun isBareGridIconItem(item: ComponentItem, inGridIconCell: Boolean): Boolean =
    inGridIconCell && (item.type in BARE_GRID_ICON_TYPES || isSingleIconLauncherItem(item))

private fun isWrapHeightCard(item: ComponentItem): Boolean =
    item.autoHeight && !item.containerCompact &&
        (item.type == ComponentType.CONTAINER_BOX || item.type == ComponentType.OPERATION_BAR)

private fun isSlimVerticalSliderCard(item: ComponentItem, bareGridIcon: Boolean, isWrap: Boolean): Boolean =
    !bareGridIcon && !isWrap && resolveComponentVertical(item) && isSliderBarType(item.type) && item.gridSpanX <= 1

private fun resolveCardShellLayoutFlags(
    item: ComponentItem,
    inGridIconCell: Boolean,
    isEditMode: Boolean,
    layoutLocked: Boolean,
    inFolderEdit: Boolean
): CardShellLayoutFlags {
    val bareGridIcon = isBareGridIconItem(item, inGridIconCell)
    val isCompactBox = item.type == ComponentType.CONTAINER_BOX && item.containerCompact
    val isWrap = isWrapHeightCard(item)
    val showHeader = !bareGridIcon && item.showTitle && item.title.isNotBlank() && !isCompactBox
    val canEditFloatingBox = isEditMode && !layoutLocked && !inFolderEdit && !showHeader
    return CardShellLayoutFlags(
        bareGridIcon = bareGridIcon,
        contentDrawsSurface = bareGridIcon || item.type == ComponentType.FOLDER || isCompactBox,
        isWrap = isWrap,
        slimVerticalCard = isSlimVerticalSliderCard(item, bareGridIcon, isWrap),
        delegatesToInnerInteraction = isAppContextMenuCardType(item.type) || isSingleIconLauncherItem(item),
        showHeader = showHeader,
        showFloatingQuickLayout = canEditFloatingBox && item.type == ComponentType.CONTAINER_BOX && !item.containerCompact
    )
}

@Suppress("UnusedParameter")
@Composable
fun ComponentWrapper(
    item: ComponentItem,
    modifier: Modifier = Modifier,
    pageIndex: Int = 0,
    repository: MinusOneRepository? = null,
    isEditMode: Boolean = false,
    onOpenAddComponent: (() -> Unit)? = null,
    onOpenEditDialog: ((ComponentItem) -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val shared = LocalCardRuntimeCapabilities.current
    ComponentWrapperContent(
        item = item,
        modifier = modifier,
        pageIndex = pageIndex,
        layoutActions = shared?.layoutActions ?: repository?.let { rememberCardLayoutActions(it) },
        menuActions = shared?.menuActions ?: repository?.let { rememberAppCardMenuActions(it) },
        destinationPicker = shared?.destinationPicker ?: repository?.let { rememberCardDestinationPicker(it) },
        isEditMode = isEditMode,
        onOpenEditDialog = onOpenEditDialog,
        content = content
    )
}

@Composable
internal fun ComponentWrapperContent(
    item: ComponentItem,
    modifier: Modifier = Modifier,
    pageIndex: Int = 0,
    layoutActions: CardLayoutActions?,
    menuActions: AppCardMenuActions?,
    destinationPicker: CardDestinationPicker?,
    isEditMode: Boolean = false,
    onOpenEditDialog: ((ComponentItem) -> Unit)? = null,
    externalMenuTrigger: Int = 0,
    content: @Composable () -> Unit
) {
    val pageStyle = currentResolvedPageStyle()
    val containerStyle = LocalResolvedContainerStyle.current
    val cardStyle = remember(
        item.bgColorHex,
        item.bgAlphaPercent,
        item.textColorHex,
        item.textAlphaPercent,
        item.cornerRadiusDp,
        pageStyle,
        containerStyle
    ) {
        ThemeStyleResolver.resolveCardStyle(item, pageStyle, containerStyle)
    }
    val cardPalette = remember(cardStyle) { cardStyle.toCardColorPalette() }
    val shape = remember(cardStyle.cornerRadiusDp) { RoundedCornerShape(cardStyle.cornerRadiusDp.dp) }

    val layoutLocked = LocalLayoutLocked.current
    val folderEdit = LocalFolderEditAction.current
    val insideContainerChild = LocalInContainerChild.current
    val slotInteraction = LocalFolderItemInteraction.current
    val flags = resolveCardShellLayoutFlags(
        item = item,
        inGridIconCell = LocalContainerGridIconCell.current,
        isEditMode = isEditMode,
        layoutLocked = layoutLocked,
        inFolderEdit = folderEdit != null
    )
    val labelGapDp = LocalFolderGridSpacing.current
        ?.takeIf { LocalContainerGridIconCell.current && item.type == ComponentType.FOLDER }
        ?.labelGapDp ?: 6

    var showMenu by remember(item.id) { mutableStateOf(false) }
    var menuSubView by remember(item.id) { mutableStateOf("") }
    val anchorTracker = remember(item.id) { ActionSheetAnchorTracker() }
    var cardAnchorBounds by remember(item.id) { mutableStateOf<Rect?>(null) }
    val openCardMenu: () -> Unit = {
        cardAnchorBounds = anchorTracker.snapshotBoundsInRoot()
        showMenu = true
    }

    val canBindOrdinaryHold = !isEditMode && !layoutLocked && !flags.delegatesToInnerInteraction && !insideContainerChild
    BindCardMenuLifecycle(
        itemId = item.id,
        showMenu = showMenu,
        layoutLocked = layoutLocked,
        isEditMode = isEditMode,
        externalMenuTrigger = externalMenuTrigger,
        canBindOrdinaryHold = canBindOrdinaryHold,
        slotInteraction = slotInteraction,
        onOpenMenu = openCardMenu,
        onResetMenu = { showMenu = false; menuSubView = ""; cardAnchorBounds = null },
        onClearSubView = { menuSubView = "" }
    )

    val sourcePageId = resolveSourcePageId(layoutActions?.current?.pages.orEmpty(), pageIndex, item.id)
    val appMenuEnv = rememberAppMenuEnvironment(menuActions, destinationPicker, sourcePageId, item)
    val editAction: (() -> Unit)? = remember(onOpenEditDialog, item) {
        onOpenEditDialog?.let { callback -> { callback(item) } }
    }

    CompositionLocalProvider(
        LocalFolderItemInteraction provides if (flags.delegatesToInnerInteraction) slotInteraction else null,
        LocalAppMenuEnvironment provides appMenuEnv,
        LocalResolvedCardStyle provides cardStyle,
        LocalCardColors provides cardPalette,
        LocalIsEditMode provides isEditMode,
        LocalAppEditAction provides editAction,
        LocalAppEditLabel provides cardEditActionLabelFor(item.type)
    ) {
        CardShellSurfaceHost(
            item = item,
            modifier = modifier,
            pageIndex = pageIndex,
            flags = flags,
            shape = shape,
            bgColor = Color(cardStyle.bgArgb),
            isDarkSurface = cardStyle.isDarkSurface,
            isEditMode = isEditMode,
            layoutLocked = layoutLocked,
            inFolderEdit = folderEdit != null,
            canHoldSurface = slotInteraction == null && layoutActions != null && canBindOrdinaryHold,
            labelGapDp = labelGapDp,
            cardPalette = cardPalette,
            layoutActions = layoutActions,
            onAnchorPositioned = anchorTracker::onPositioned,
            onOpenMenu = openCardMenu,
            content = content
        )
        if (layoutActions != null) {
            CardContextMenuHost(
                visible = showMenu && !layoutLocked,
                menuSubView = menuSubView,
                item = item,
                pageIndex = pageIndex,
                sourcePageId = sourcePageId,
                isEditMode = isEditMode,
                layoutLocked = layoutLocked,
                insideContainerChild = insideContainerChild,
                folderEdit = folderEdit,
                layoutActions = layoutActions,
                addToContainer = LocalPanelActions.current.addToContainer,
                addAboveComponent = LocalAddAboveComponent.current,
                onOpenEditDialog = onOpenEditDialog,
                anchorBoundsInRoot = cardAnchorBounds,
                onSubViewChange = { menuSubView = it },
                onDismiss = { showMenu = false; menuSubView = "" }
            )
        }
    }
}

@Composable
private fun rememberAppMenuEnvironment(
    menuActions: AppCardMenuActions?,
    destinationPicker: CardDestinationPicker?,
    sourcePageId: String?,
    item: ComponentItem
): AppMenuEnvironment? = remember(menuActions, destinationPicker, sourcePageId, item) {
    if (menuActions != null && destinationPicker != null) {
        AppMenuEnvironment(
            menuActions,
            destinationPicker,
            sourcePageId.orEmpty(),
            item
        )
    } else {
        null
    }
}

@Composable
private fun BindCardMenuLifecycle(
    itemId: String,
    showMenu: Boolean,
    layoutLocked: Boolean,
    isEditMode: Boolean,
    externalMenuTrigger: Int,
    canBindOrdinaryHold: Boolean,
    slotInteraction: com.example.globalminusone.ui.panel.container.FolderItemInteraction?,
    onOpenMenu: () -> Unit,
    onResetMenu: () -> Unit,
    onClearSubView: () -> Unit
) {
    val panelOpen = LocalPanelOpen.current
    val latestOpenMenu by rememberUpdatedState(onOpenMenu)
    val latestResetMenu by rememberUpdatedState(onResetMenu)
    val latestClearSubView by rememberUpdatedState(onClearSubView)
    val latestIsEditMode by rememberUpdatedState(isEditMode)
    val latestLayoutLocked by rememberUpdatedState(layoutLocked)
    var lastConsumedTrigger by remember(itemId) { mutableIntStateOf(externalMenuTrigger) }
    var previousEditMode by remember(itemId) { mutableStateOf(isEditMode) }
    LaunchedEffect(panelOpen, layoutLocked, showMenu) {
        if (!panelOpen || layoutLocked) latestResetMenu() else if (!showMenu) latestClearSubView()
    }
    LaunchedEffect(itemId, isEditMode) {
        if (shouldDismissCardMenuOnEditModeTransition(previousEditMode, isEditMode)) {
            previousEditMode = isEditMode
            latestResetMenu()
        }
    }
    LaunchedEffect(itemId, externalMenuTrigger) {
        if (externalMenuTrigger != lastConsumedTrigger) {
            val shouldOpen = shouldOpenCardMenuForExternalTrigger(
                currentTrigger = externalMenuTrigger,
                lastConsumedTrigger = lastConsumedTrigger,
                isEditMode = latestIsEditMode,
                layoutLocked = latestLayoutLocked
            )
            lastConsumedTrigger = externalMenuTrigger
            if (shouldOpen) latestOpenMenu()
        }
    }
    if (slotInteraction != null && canBindOrdinaryHold) {
        DisposableEffect(slotInteraction, itemId) {
            val finish: () -> Unit = { latestOpenMenu() }
            slotInteraction.finishHoldMenu = finish
            onDispose { if (slotInteraction.finishHoldMenu === finish) slotInteraction.finishHoldMenu = null }
        }
    }
}

@Composable
private fun CardShellSurfaceHost(
    item: ComponentItem,
    modifier: Modifier,
    pageIndex: Int,
    flags: CardShellLayoutFlags,
    shape: RoundedCornerShape,
    bgColor: Color,
    isDarkSurface: Boolean,
    isEditMode: Boolean,
    layoutLocked: Boolean,
    inFolderEdit: Boolean,
    canHoldSurface: Boolean,
    labelGapDp: Int,
    cardPalette: CardColorPalette,
    layoutActions: CardLayoutActions?,
    onAnchorPositioned: (LayoutCoordinates) -> Unit,
    onOpenMenu: () -> Unit,
    content: @Composable () -> Unit
) {
    val addToContainer = LocalPanelActions.current.addToContainer
    val wrapperBgColor = if (flags.contentDrawsSurface) Color.Transparent else bgColor
    val marginModifier = if (flags.bareGridIcon) {
        Modifier
    } else {
        Modifier.padding(
            start = item.marginLeftDp.coerceAtLeast(0).dp,
            end = item.marginRightDp.coerceAtLeast(0).dp,
            top = item.marginTopDp.coerceAtLeast(0).dp,
            bottom = item.marginBottomDp.coerceAtLeast(0).dp
        )
    }
    val rimSpec = resolveCardShellRimSpec(
        contentDrawsSurface = flags.contentDrawsSurface,
        bgAlpha = bgColor.alpha,
        isDarkSurface = isDarkSurface
    )
    val borderModifier = if (rimSpec.showBorder) {
        Modifier.border(width = rimSpec.borderWidthDp.dp, color = Color(rimSpec.borderColorArgb), shape = shape)
    } else {
        Modifier
    }
    val baseCardModifier = when {
        flags.slimVerticalCard -> Modifier.widthIn(max = 72.dp).fillMaxSize()
        flags.isWrap -> modifier.wrapContentHeight()
        else -> modifier
    }
    val surfaceCard: @Composable () -> Unit = {
        Surface(
            modifier = baseCardModifier
                .then(marginModifier)
                .then(borderModifier)
                .panelCardBounds(item.id)
                .onGloballyPositioned(onAnchorPositioned)
                .cardLongPressToEdit(
                    item.id,
                    canHoldSurface,
                    requireIdleOwnership = !isSliderBarType(item.type) && item.type != ComponentType.APP_WIDGET
                ) { onOpenMenu() },
            shape = shape,
            color = wrapperBgColor,
            shadowElevation = rimSpec.shadowElevationDp.dp
        ) {
            CardShellColumn(
                item = item,
                pageIndex = pageIndex,
                flags = flags,
                isEditMode = isEditMode,
                layoutLocked = layoutLocked,
                inFolderEdit = inFolderEdit,
                labelGapDp = labelGapDp,
                cardPalette = cardPalette,
                layoutActions = layoutActions,
                addToContainer = addToContainer,
                onOpenMenu = onOpenMenu,
                content = content
            )
        }
    }
    if (flags.slimVerticalCard) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) { surfaceCard() }
    } else {
        surfaceCard()
    }
}

@Composable
private fun CardShellColumn(
    item: ComponentItem,
    pageIndex: Int,
    flags: CardShellLayoutFlags,
    isEditMode: Boolean,
    layoutLocked: Boolean,
    inFolderEdit: Boolean,
    labelGapDp: Int,
    cardPalette: CardColorPalette,
    layoutActions: CardLayoutActions?,
    addToContainer: ((String) -> Unit)?,
    onOpenMenu: () -> Unit,
    content: @Composable () -> Unit
) {
    val sizeModifier = if (flags.isWrap) Modifier.fillMaxWidth().wrapContentHeight() else Modifier.fillMaxSize()
    val paddingModifier = if (flags.contentDrawsSurface) {
        Modifier
    } else {
        Modifier.padding(
            start = item.paddingLeftDp.coerceIn(0, 48).dp,
            end = item.paddingRightDp.coerceIn(0, 48).dp,
            top = item.paddingTopDp.coerceIn(0, 48).dp,
            bottom = item.paddingBottomDp.coerceIn(0, 48).dp
        )
    }
    Column(modifier = sizeModifier.then(paddingModifier)) {
        if (flags.showHeader) {
            CardShellHeaderRow(
                item = item,
                pageIndex = pageIndex,
                isEditMode = isEditMode,
                layoutLocked = layoutLocked,
                inFolderEdit = inFolderEdit,
                labelGapDp = labelGapDp,
                cardPalette = cardPalette,
                layoutActions = layoutActions,
                addToContainer = addToContainer,
                onOpenMenu = onOpenMenu
            )
        }
        Box(
            modifier = if (flags.isWrap) {
                Modifier.fillMaxWidth().wrapContentHeight()
            } else {
                Modifier.fillMaxWidth().weight(1f, fill = true)
            },
            contentAlignment = Alignment.Center
        ) {
            content()
            if (flags.showFloatingQuickLayout) {
                Box(Modifier.align(Alignment.TopEnd).padding(2.dp)) {
                    ContainerQuickLayoutContent(
                        item = item,
                        pageIndex = pageIndex,
                        layoutActions = layoutActions,
                        onAddChild = addToContainer?.let { cb -> { cb(item.id) } }
                    )
                }
            }
        }
    }
}

@Composable
private fun CardShellHeaderRow(
    item: ComponentItem,
    pageIndex: Int,
    isEditMode: Boolean,
    layoutLocked: Boolean,
    inFolderEdit: Boolean,
    labelGapDp: Int,
    cardPalette: CardColorPalette,
    layoutActions: CardLayoutActions?,
    addToContainer: ((String) -> Unit)?,
    onOpenMenu: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = labelGapDp.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = item.title,
            modifier = Modifier.weight(1f).padding(end = if (inFolderEdit && isEditMode) 36.dp else 6.dp),
            color = cardPalette.titleColor,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!(inFolderEdit && isEditMode)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (item.type.isContainerType() && isEditMode && !layoutLocked) {
                    ContainerQuickLayoutContent(
                        item = item,
                        pageIndex = pageIndex,
                        layoutActions = layoutActions,
                        onAddChild = addToContainer?.let { cb -> { cb(item.id) } }
                    )
                }
                IconButton(
                    onClick = onOpenMenu,
                    enabled = !layoutLocked,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "卡片选项",
                        tint = cardPalette.textSecondary.copy(alpha = if (isEditMode) 0.9f else 0.65f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

/**
 * Isolated card context menu host: observes [CardLayoutActions.observe] strictly while [visible] is
 * `true`, preventing idle cards from recomposing on page edits, selection changes, or drag updates.
 */
@Composable
private fun CardContextMenuHost(
    visible: Boolean,
    menuSubView: String,
    item: ComponentItem,
    pageIndex: Int,
    sourcePageId: String?,
    isEditMode: Boolean,
    layoutLocked: Boolean,
    insideContainerChild: Boolean,
    folderEdit: (() -> Unit)?,
    layoutActions: CardLayoutActions,
    addToContainer: ((String) -> Unit)?,
    addAboveComponent: ((String) -> Unit)?,
    onOpenEditDialog: ((ComponentItem) -> Unit)?,
    anchorBoundsInRoot: Rect?,
    onSubViewChange: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var cachedModel by remember(item.id) { mutableStateOf(EMPTY_CONTEXT_SHEET_MODEL) }
    val model = if (visible) {
        val layoutSnap = layoutActions.observe()
        resolveCardContextSheetModel(
            context = context,
            layoutSnap = layoutSnap,
            menuSubView = menuSubView,
            item = item,
            pageIndex = pageIndex,
            sourcePageId = sourcePageId,
            isEditMode = isEditMode,
            layoutLocked = layoutLocked,
            insideContainerChild = insideContainerChild,
            folderEdit = folderEdit,
            layoutActions = layoutActions,
            addToContainer = addToContainer,
            addAboveComponent = addAboveComponent,
            onOpenEditDialog = onOpenEditDialog,
            onSubViewChange = onSubViewChange,
            onDismiss = onDismiss
        ).also { cachedModel = it }
    } else {
        cachedModel
    }
    AppContextActionSheetHost(
        visible = visible,
        model = model,
        onDismiss = onDismiss,
        anchorBoundsInRoot = anchorBoundsInRoot
    )
}

private fun resolveCardContextSheetModel(
    context: android.content.Context,
    layoutSnap: CardLayoutSnapshot,
    menuSubView: String,
    item: ComponentItem,
    pageIndex: Int,
    sourcePageId: String?,
    isEditMode: Boolean,
    layoutLocked: Boolean,
    insideContainerChild: Boolean,
    folderEdit: (() -> Unit)?,
    layoutActions: CardLayoutActions,
    addToContainer: ((String) -> Unit)?,
    addAboveComponent: ((String) -> Unit)?,
    onOpenEditDialog: ((ComponentItem) -> Unit)?,
    onSubViewChange: (String) -> Unit,
    onDismiss: () -> Unit
): AppContextSheetModel {
    val resolvedPageId = sourcePageId ?: resolveSourcePageId(layoutSnap.pages, pageIndex, item.id)
    val resolvedPageIndex = resolveTargetPageIndex(layoutSnap.pages, resolvedPageId)
    val page = layoutSnap.pages.getOrNull(resolvedPageIndex)
    buildCardInlineSubViewIfActive(
        context = context,
        layoutSnap = layoutSnap,
        sourcePageId = resolvedPageId,
        menuSubView = menuSubView,
        item = item,
        pageIndex = pageIndex,
        layoutLocked = layoutLocked,
        layoutActions = layoutActions,
        onSubViewChange = onSubViewChange,
        onDismiss = onDismiss
    )?.let { return it }

    return buildCardOptionsSheetModel(
        item = item,
        pageIndex = resolvedPageIndex.takeIf { it >= 0 } ?: pageIndex,
        pageLayoutType = page?.layoutType,
        inFolderEdit = folderEdit != null,
        layoutLocked = layoutLocked,
        layoutActions = layoutActions,
        canAddChild = addToContainer != null,
        canAddAbove = addAboveComponent != null,
        onDismiss = onDismiss,
        onAddChild = { addToContainer?.invoke(item.id) },
        onAddAbove = { addAboveComponent?.invoke(item.id) },
        onOpenProperties = { onOpenEditDialog?.invoke(item) },
        onRequestDestructive = { action ->
            onSubViewChange(if (action == CardDestructiveAction.CLEAR_CHILDREN) "clear" else "delete")
        },
        isEditMode = isEditMode,
        onEnterEdit = {
            if (folderEdit != null) folderEdit() else layoutActions.setEditMode(true)
            layoutActions.selectComponent(item.id)
        },
        onTransfer = if (!insideContainerChild) ({ moving -> onSubViewChange(if (moving) "move" else "copy") }) else null,
        onMoveLinearOrder = if (!insideContainerChild) ({ up ->
            val targetPage = resolveTargetPageIndex(layoutActions.current.pages, resolvedPageId)
            targetPage >= 0 && layoutActions.moveComponentOrderInLinearPage(targetPage, item.id, up)
        }) else null,
        onRename = { onSubViewChange("rename") },
        dismissOnInlineSubView = false,
        sourcePageId = resolvedPageId,
        onMutationFailed = {
            Toast.makeText(context, "更改未保存，布局可能已锁定或目标已变化", Toast.LENGTH_SHORT).show()
        }
    )
}

private fun buildCardInlineSubViewIfActive(
    context: android.content.Context,
    layoutSnap: CardLayoutSnapshot,
    sourcePageId: String?,
    menuSubView: String,
    item: ComponentItem,
    pageIndex: Int,
    layoutLocked: Boolean,
    layoutActions: CardLayoutActions,
    onSubViewChange: (String) -> Unit,
    onDismiss: () -> Unit
): AppContextSheetModel? {
    if (menuSubView.isEmpty()) return null
    return buildCardInlineSubViewModel(
        CardInlineSubViewRequest(
            subView = menuSubView,
            item = item,
            pages = layoutSnap.pages,
            layoutLocked = layoutLocked,
            onSaveRename = { nextName ->
                val saved = layoutActions.updateComponentByPageId(sourcePageId, pageIndex, item.id) {
                    it.copy(title = nextName)
                }
                if (saved) onDismiss()
                else Toast.makeText(context, "重命名未保存，布局可能已锁定或目标已变化", Toast.LENGTH_SHORT).show()
            },
            onConfirmTransfer = { targetPageId, targetContainerId ->
                val saved = sourcePageId != null && layoutActions.transferComponent(
                    sourcePageId, item.id, targetPageId, targetContainerId, copy = menuSubView != "move"
                )
                val msg = if (saved) "已保存到所选位置" else "布局已锁定或目标已失效"
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                if (saved) onDismiss()
            },
            onConfirmDelete = {
                executeCardMenuDestructiveAction(context, layoutActions, sourcePageId, item, CardDestructiveAction.DELETE, onDismiss)
            },
            onConfirmClearChildren = {
                executeCardMenuDestructiveAction(context, layoutActions, sourcePageId, item, CardDestructiveAction.CLEAR_CHILDREN, onDismiss)
            },
            onBack = { onSubViewChange("") }
        )
    )
}

private fun executeCardMenuDestructiveAction(
    context: android.content.Context,
    layoutActions: CardLayoutActions,
    sourcePageId: String?,
    item: ComponentItem,
    action: CardDestructiveAction,
    onDismiss: () -> Unit
) {
    val pageId = sourcePageId?.takeIf { it.isNotBlank() } ?: return
    val req = CardDestructiveRequest(pageId, item.id, item.title.ifBlank { "卡片" }, action)
    when (confirmCardDestructiveAction(layoutActions, req)) {
        ConfirmationWriteResult.APPLIED -> onDismiss()
        ConfirmationWriteResult.TARGET_CHANGED ->
            Toast.makeText(context, "目标已变化或布局已锁定，请重新操作", Toast.LENGTH_SHORT).show()
        ConfirmationWriteResult.WRITE_REJECTED ->
            Toast.makeText(context, "更改未应用，请重试", Toast.LENGTH_SHORT).show()
    }
}
