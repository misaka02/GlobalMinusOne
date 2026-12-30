package com.example.globalminusone.ui.panel.container

import android.content.Context
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.example.globalminusone.ui.AppIcons as Icons
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.BuildConfig
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.GlobalMinusOneState
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.QuickActionItem
import com.example.globalminusone.data.operations.findComponent
import com.example.globalminusone.data.policy.containerRowGapDp
import com.example.globalminusone.data.style.ThemeStyleResolver
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.SystemController
import com.example.globalminusone.ui.panel.AlipayPayAvatarIcon
import com.example.globalminusone.ui.panel.editor.CardDestinationPicker
import com.example.globalminusone.ui.panel.cards.CardLayoutActions
import com.example.globalminusone.ui.panel.cards.CardLayoutSnapshot
import com.example.globalminusone.ui.panel.cards.LocalCloseContainerPopup
import com.example.globalminusone.ui.panel.editor.CardPropertyEditors
import com.example.globalminusone.ui.panel.CoolapkAvatarIcon
import com.example.globalminusone.ui.panel.CropShortcutIcon
import com.example.globalminusone.ui.panel.EyeShortcutIcon
import com.example.globalminusone.ui.panel.GlobalMinusOneAvatarIcon
import com.example.globalminusone.ui.panel.editor.GridDimensionControls
import com.example.globalminusone.ui.panel.editor.GridDimensionInput
import com.example.globalminusone.ui.panel.cards.LegacyContainerActions
import com.example.globalminusone.ui.panel.cards.LegacyContainerSystemActions
import com.example.globalminusone.ui.panel.cards.LocalCardColors
import com.example.globalminusone.ui.panel.cards.LocalIsEditMode
import com.example.globalminusone.ui.panel.cards.LocalLayoutLocked
import com.example.globalminusone.ui.panel.LocalContainerPopupId
import com.example.globalminusone.ui.panel.LocalFolderReturnState
import com.example.globalminusone.ui.panel.LocalPanelActions
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.LocalResolvedContainerStyle
import com.example.globalminusone.ui.panel.shell.LocalInspectorHintHandler
import com.example.globalminusone.ui.shared.clickableWithHint
import com.example.globalminusone.ui.panel.currentResolvedPageStyle
import com.example.globalminusone.ui.panel.cards.resolveLiveContainer
import com.example.globalminusone.ui.panel.cards.resolveLiveEffectivePageIndex
import com.example.globalminusone.ui.panel.cards.resolveSourcePageId
import com.example.globalminusone.ui.panel.cards.resolveTargetPageIndex
import com.example.globalminusone.ui.panel.cards.updateComponentByPageId
import com.example.globalminusone.ui.panel.PlayPauseShortcutIcon
import com.example.globalminusone.ui.panel.QqAvatarIcon
import com.example.globalminusone.ui.panel.VoiceShortcutIcon
import com.example.globalminusone.ui.panel.WebLinkAvatarIcon
import com.example.globalminusone.ui.panel.WechatAvatarIcon
import com.example.globalminusone.ui.panel.WechatPayAvatarIcon
import com.example.globalminusone.ui.panel.cards.getQuickActionIcon
import com.example.globalminusone.ui.panel.currentPanelOverlayTokens
import com.example.globalminusone.ui.panel.shell.InspectorSheetConfig
import com.example.globalminusone.ui.panel.shell.InspectorSheetContainer
import com.example.globalminusone.ui.panel.shell.InspectorSheetPortalHost

@Stable
internal class ContainerQuickLayoutUiState {
    var expanded by mutableStateOf(false)
        private set
    var requestedInput by mutableStateOf<Int?>(null)
        private set

    fun canInteract(layoutLocked: Boolean, containerAccessible: Boolean): Boolean =
        !layoutLocked && containerAccessible

    fun reconcile(layoutLocked: Boolean, containerAccessible: Boolean): Boolean {
        if (!canInteract(layoutLocked, containerAccessible)) {
            expanded = false
            requestedInput = null
            return false
        }
        return true
    }

    fun openSheet(
        layoutActions: CardLayoutActions,
        sourcePageId: String?,
        fallbackPageIndex: Int,
        containerId: String
    ): Boolean {
        val live = layoutActions.current
        val livePageIndex = resolveLiveEffectivePageIndex(live.pages, sourcePageId, fallbackPageIndex, containerId)
        if (!canInteract(live.layoutLocked, livePageIndex >= 0)) {
            expanded = false
            requestedInput = null
            return false
        }
        expanded = true
        return true
    }

    fun requestDimensionInput(
        kind: Int,
        layoutActions: CardLayoutActions,
        sourcePageId: String?,
        fallbackPageIndex: Int,
        containerId: String
    ): Boolean {
        expanded = false
        val live = layoutActions.current
        val livePageIndex = resolveLiveEffectivePageIndex(live.pages, sourcePageId, fallbackPageIndex, containerId)
        if (!canInteract(live.layoutLocked, livePageIndex >= 0)) {
            requestedInput = null
            return false
        }
        requestedInput = kind
        return true
    }

    fun dismissSheet() {
        expanded = false
    }

    fun dismissInput() {
        requestedInput = null
    }
}

internal fun isQuickLayoutSheetActive(liveState: CardLayoutSnapshot, effectivePageIndex: Int): Boolean =
    !liveState.layoutLocked && effectivePageIndex >= 0

internal fun updateQuickLayoutContainerIfUnlocked(
    layoutActions: CardLayoutActions,
    sourcePageId: String?,
    fallbackPageIndex: Int,
    containerId: String,
    transform: (ComponentItem) -> ComponentItem
): Boolean {
    if (layoutActions.current.layoutLocked) return false
    return layoutActions.updateComponentByPageId(sourcePageId, fallbackPageIndex, containerId, transform)
}

@Composable
internal fun ContainerQuickLayoutContent(
    item: ComponentItem, pageIndex: Int, layoutActions: CardLayoutActions?, onAddChild: (() -> Unit)? = null
) {
    if (layoutActions == null) return
    val panelPalette = LocalPanelPalette.current
    val cardPalette = LocalCardColors.current
    val liveState = layoutActions.observe()
    val locked = liveState.layoutLocked
    val uiState = remember(item.id) { ContainerQuickLayoutUiState() }
    val liveContainer = resolveLiveContainer(liveState.pages, pageIndex, item.id, hasLayoutActions = true)
    LaunchedEffect(locked, liveContainer.accessible) {
        uiState.reconcile(locked, liveContainer.accessible)
    }
    val canOpen = uiState.canInteract(locked, liveContainer.accessible)
    val isGrid = item.containerLayout == ContainerLayoutType.GRID
    val cols = item.containerColumns.coerceIn(1, 8)
    ContainerQuickLayoutDimensionInput(
        kind = uiState.requestedInput.takeIf { canOpen },
        item = item,
        cols = cols,
        sourcePageId = liveContainer.sourcePageId,
        effectivePageIndex = liveContainer.effectivePageIndex,
        layoutActions = layoutActions,
        onDismiss = { uiState.dismissInput() }
    )
    ContainerQuickLayoutChip(
        isGrid = isGrid,
        cols = cols,
        enabled = canOpen,
        accent = panelPalette.accent,
        inactiveTextColor = cardPalette.textSecondary,
        onClick = {
            uiState.openSheet(
                layoutActions = layoutActions,
                sourcePageId = liveContainer.sourcePageId,
                fallbackPageIndex = liveContainer.effectivePageIndex,
                containerId = item.id
            )
        }
    )
    ContainerQuickLayoutSheetPortal(
        visible = uiState.expanded && canOpen,
        item = item,
        pageIndex = liveContainer.effectivePageIndex,
        layoutActions = layoutActions,
        onAddChild = onAddChild,
        onRequestInput = { kind ->
            uiState.requestDimensionInput(
                kind = kind,
                layoutActions = layoutActions,
                sourcePageId = liveContainer.sourcePageId,
                fallbackPageIndex = liveContainer.effectivePageIndex,
                containerId = item.id
            )
        },
        onDismiss = { uiState.dismissSheet() }
    )
}

@Composable
private fun ContainerQuickLayoutChip(
    isGrid: Boolean,
    cols: Int,
    enabled: Boolean,
    accent: Color,
    inactiveTextColor: Color,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val inspectorHintHandler = LocalInspectorHintHandler.current
    val onShowHint: (String) -> Unit = inspectorHintHandler ?: { hint ->
        Toast.makeText(context, hint, Toast.LENGTH_SHORT).show()
    }
    val hint = if (enabled) {
        if (isGrid) "点击调整当前容器的网格列数、间距或切换自由排布" else "点击切换容器排布方式或调整网格参数"
    } else {
        "布局已锁定，解锁后可调整容器排布方式"
    }
    val chipDesc = if (isGrid) "容器布局：${cols}列网格" else "容器布局：自由排布"
    Box(
        modifier = Modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickableWithHint(
                hint = hint,
                onShowHint = onShowHint,
                enabled = enabled,
                onClick = onClick
            )
            .semantics(mergeDescendants = true) {
                contentDescription = chipDesc
                role = Role.Button
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(if (isGrid) accent.copy(alpha = 0.16f) else accent.copy(alpha = 0.08f))
                .padding(horizontal = 7.dp, vertical = 3.dp)
        ) {
            Text(
                text = if (isGrid) "${cols}列网格 ▾" else "自由 ▾",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (isGrid) accent else inactiveTextColor,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ContainerQuickLayoutDimensionInput(
    kind: Int?,
    item: ComponentItem,
    cols: Int,
    sourcePageId: String?,
    effectivePageIndex: Int,
    layoutActions: CardLayoutActions,
    onDismiss: () -> Unit
) {
    if (kind == null) return
    GridDimensionInput(
        kind = kind,
        columnCount = cols,
        iconSizeDp = item.containerIconSizeDp,
        gapDp = item.containerItemGapDp,
        onColumns = { value -> updateQuickLayoutContainerIfUnlocked(layoutActions, sourcePageId, effectivePageIndex, item.id) { it.copy(containerColumns = value) } },
        onIconSize = { value -> updateQuickLayoutContainerIfUnlocked(layoutActions, sourcePageId, effectivePageIndex, item.id) { it.copy(containerIconSizeDp = value) } },
        onGap = { value -> updateQuickLayoutContainerIfUnlocked(layoutActions, sourcePageId, effectivePageIndex, item.id) { it.copy(containerItemGapDp = value) } },
        onDismiss = onDismiss,
        maxColumns = 8,
        allowAutoColumns = false,
        rowGapDp = containerRowGapDp(item),
        onRowGap = { value -> updateQuickLayoutContainerIfUnlocked(layoutActions, sourcePageId, effectivePageIndex, item.id) { it.copy(containerRowGapDp = value) } }
    )
}

@Composable
private fun ContainerQuickLayoutSheetPortal(
    visible: Boolean,
    item: ComponentItem,
    pageIndex: Int,
    layoutActions: CardLayoutActions,
    onAddChild: (() -> Unit)?,
    onRequestInput: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val panelPalette = LocalPanelPalette.current
    val latestDismiss by rememberUpdatedState(onDismiss)
    InspectorSheetPortalHost(visible = visible, onDismiss = onDismiss) {
        val liveState = layoutActions.observe()
        val livePages = liveState.pages
        val liveSourcePageId = resolveSourcePageId(livePages, pageIndex, item.id)
        val effectivePageIndex = resolveLiveEffectivePageIndex(livePages, liveSourcePageId, pageIndex, item.id)
        val sheetActive = isQuickLayoutSheetActive(liveState, effectivePageIndex)
        LaunchedEffect(sheetActive) {
            if (!sheetActive) latestDismiss()
        }
        if (sheetActive) {
            val latestItem = livePages.getOrNull(effectivePageIndex)?.components?.findComponent(item.id) ?: item
            val tokens = currentPanelOverlayTokens(panelPalette)
            InspectorSheetContainer(
                config = InspectorSheetConfig(
                    title = "容器内部排版",
                    subtitle = latestItem.title.ifBlank { "容器" },
                    showExpandToggle = false,
                    showPeekToggle = false,
                    allowAutoPeek = false
                ),
                accent = panelPalette.accent,
                tokens = tokens,
                onDismiss = onDismiss
            ) {
                ContainerQuickLayoutSheetBody(
                    item = latestItem,
                    pageIndex = effectivePageIndex,
                    sourcePageId = liveSourcePageId,
                    layoutActions = layoutActions,
                    accent = panelPalette.accent,
                    tokens = tokens,
                    onAddChild = onAddChild,
                    onRequestInput = onRequestInput,
                    onClose = onDismiss
                )
            }
        }
    }
}

@Composable
private fun ContainerQuickLayoutSheetBody(
    item: ComponentItem,
    pageIndex: Int,
    sourcePageId: String?,
    layoutActions: CardLayoutActions,
    accent: Color,
    tokens: com.example.globalminusone.ui.panel.PanelOverlayTokens,
    onAddChild: (() -> Unit)?,
    onRequestInput: (Int) -> Unit,
    onClose: () -> Unit
) {
    val isGrid = item.containerLayout == ContainerLayoutType.GRID
    val cols = item.containerColumns.coerceIn(1, 8)
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ContainerLayoutModeRow(item, pageIndex, sourcePageId, layoutActions, accent, tokens)
        if (isGrid) {
            GridDimensionControls(
                columnCount = cols, iconSizeDp = item.containerIconSizeDp, gapDp = item.containerItemGapDp,
                onColumns = { v -> updateQuickLayoutContainerIfUnlocked(layoutActions, sourcePageId, pageIndex, item.id) { it.copy(containerColumns = v) } },
                onIconSize = { v -> updateQuickLayoutContainerIfUnlocked(layoutActions, sourcePageId, pageIndex, item.id) { it.copy(containerIconSizeDp = v) } },
                onGap = { v -> updateQuickLayoutContainerIfUnlocked(layoutActions, sourcePageId, pageIndex, item.id) { it.copy(containerItemGapDp = v) } },
                modifier = Modifier.fillMaxWidth(), maxColumns = 8, allowAutoColumns = false,
                rowGapDp = containerRowGapDp(item),
                onRowGap = { v -> updateQuickLayoutContainerIfUnlocked(layoutActions, sourcePageId, pageIndex, item.id) { it.copy(containerRowGapDp = v) } },
                onRequestInput = onRequestInput
            )
        }
        if (onAddChild != null) {
            HorizontalDivider(color = tokens.divider, thickness = 0.6.dp)
            FilledTonalButton(
                onClick = {
                    if (!layoutActions.current.layoutLocked) {
                        onClose()
                        onAddChild()
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("＋ 添加子卡片")
            }
        }
    }
}

@Composable
private fun ContainerLayoutModeRow(
    item: ComponentItem,
    pageIndex: Int,
    sourcePageId: String?,
    layoutActions: CardLayoutActions,
    accent: Color,
    tokens: com.example.globalminusone.ui.panel.PanelOverlayTokens
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(ContainerLayoutType.GRID to "网格布局", ContainerLayoutType.FREE to "自由布局").forEach { (mode, label) ->
            val selected = item.containerLayout == mode
            Surface(
                onClick = { updateQuickLayoutContainerIfUnlocked(layoutActions, sourcePageId, pageIndex, item.id) { it.copy(containerLayout = mode) } },
                shape = RoundedCornerShape(10.dp),
                color = if (selected) accent.copy(alpha = 0.18f) else tokens.chipBg,
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = label,
                    modifier = Modifier.padding(vertical = 8.dp).fillMaxWidth(),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    fontSize = 12.5.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) accent else tokens.textPrimary
                )
            }
        }
    }
}

@Composable
internal fun ContainerBoxContent(
    item: ComponentItem, pageIndex: Int, layoutActions: CardLayoutActions?,
    propertyEditors: CardPropertyEditors?, destinationPicker: CardDestinationPicker?, legacyActions: LegacyContainerActions,
    eyeProtectionEnabled: Boolean, isEditMode: Boolean, onRequestClose: () -> Unit, onOpenMainApp: () -> Unit,
    nestedContent: (@Composable (CardLayoutSnapshot) -> Unit)?
) {
    if (item.type == ComponentType.FOLDER) {
        FolderContainerContent(
            item = item,
            pageIndex = pageIndex,
            layoutActions = layoutActions,
            propertyEditors = propertyEditors,
            destinationPicker = destinationPicker,
            legacyActions = legacyActions,
            eyeProtectionEnabled = eyeProtectionEnabled,
            editing = isEditMode,
            onClosePanel = onRequestClose,
            onMain = onOpenMainApp,
            nestedContent = nestedContent
        )
        return
    }
    if (item.containerCompact) {
        CompactContainerContent(
            item = item,
            layoutActions = layoutActions,
            propertyEditors = propertyEditors,
            legacyActions = legacyActions,
            eyeProtectionEnabled = eyeProtectionEnabled,
            isEditMode = isEditMode,
            onRequestClose = onRequestClose,
            onOpenMainApp = onOpenMainApp,
            pageIndex = pageIndex,
            nestedContent = nestedContent
        )
        return
    }
    val cardColors = LocalCardColors.current
    val actions = item.containerActions
    var editingAction by remember(item.id) { mutableStateOf<QuickActionItem?>(null) }
    val addToContainer = LocalPanelActions.current.addToContainer
    val liveState = layoutActions?.observe() ?: CardLayoutSnapshot(
        pages = emptyList(), editMode = isEditMode, layoutLocked = LocalLayoutLocked.current,
        selectedComponentId = null, gridColumns = 32, heightUnitDp = 0, animationDurationMs = 0
    )
    val liveContainer = resolveLiveContainer(liveState.pages, pageIndex, item.id, layoutActions != null)
    val liveSourcePageId = liveContainer.sourcePageId
    val effectivePageIndex = liveContainer.effectivePageIndex
    val containerAccessible = liveContainer.accessible
    LaunchedEffect(containerAccessible, liveState.layoutLocked) {
        if (!containerAccessible || liveState.layoutLocked) editingAction = null
    }
    if (!containerAccessible) return
    editingAction?.let { action ->
        if (layoutActions != null && !liveState.layoutLocked) {
            propertyEditors?.LegacyAction(effectivePageIndex, item.id, action) { editingAction = null }
        }
    }

    if (actions.isEmpty() && item.containerComponents.isEmpty()) {
        val folderReturn = LocalFolderReturnState.current
        val enclosingFolderId = LocalContainerPopupId.current
        val folderEditing = LocalFolderEditing.current
        val closeEnclosingPopup = LocalCloseContainerPopup.current
        val modeLabel = if (item.containerLayout == ContainerLayoutType.GRID) {
            "${item.containerColumns.coerceIn(1, 8)}列网格"
        } else {
            "自由布局"
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !liveState.layoutLocked && addToContainer != null) {
                    dispatchContainerAddChild(
                        containerId = item.id,
                        panelAdd = addToContainer,
                        layoutActions = layoutActions,
                        sourcePageId = liveSourcePageId,
                        effectivePageIndex = effectivePageIndex,
                        enclosingFolderId = enclosingFolderId,
                        folderEditing = folderEditing,
                        folderReturn = folderReturn,
                        closeEnclosingPopup = closeEnclosingPopup
                    )
                }
                .padding(vertical = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = if (liveState.layoutLocked) "暂无子卡片" else "＋ 添加子卡片",
                fontSize = 12.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Medium,
                color = if (liveState.layoutLocked) cardColors.textSecondary else cardColors.accent
            )
            Text(
                text = "当前：$modeLabel",
                fontSize = 10.sp,
                lineHeight = 12.sp,
                color = cardColors.textSecondary
            )
        }
        return
    }

    val pageStyle = currentResolvedPageStyle()
    val parentContainerStyle = LocalResolvedContainerStyle.current
    val childContainerStyle = remember(
        item.bgColorHex,
        item.bgAlphaPercent,
        item.cornerRadiusDp,
        pageStyle,
        parentContainerStyle
    ) {
        ThemeStyleResolver.resolveContainerStyle(item, pageStyle, parentContainerStyle)
    }
    CompositionLocalProvider(LocalResolvedContainerStyle provides childContainerStyle) {
        ContainerChildrenList(
            item = item,
            pageIndex = effectivePageIndex,
            layoutLocked = liveState.layoutLocked,
            eyeProtectionEnabled = eyeProtectionEnabled,
            layoutActions = layoutActions,
            legacyActions = legacyActions,
            editing = isEditMode,
            onRequestClose = onRequestClose,
            onOpenMainApp = onOpenMainApp,
            onEditLegacyAction = { editingAction = it },
            nestedContent = nestedContent?.let { renderNested -> { renderNested(liveState) } }
        )
    }
}

@Composable
fun RenderContainerActionIcon(
    action: QuickActionItem,
    eyeCareActive: Boolean,
    modifier: Modifier = Modifier.size(38.dp)
) {
    val context = LocalContext.current
    val cardColors = LocalCardColors.current
    val title = action.title
    val iconName = action.iconName.lowercase()
    val pkg = action.packageName ?: ""
    val uri = action.intentUri ?: ""
    val effectivePkg = remember(pkg, uri) { AppAndIntentLauncher.resolveEffectivePackageName(pkg, uri) }
    val cacheGen by AppAndIntentLauncher.cacheGeneration.collectAsState()
    val cachedBitmap = remember(effectivePkg, cacheGen) {
        if (effectivePkg.isNotBlank()) AppAndIntentLauncher.peekAppIconBitmap(effectivePkg) else null
    }
    var loadedBitmap by remember(effectivePkg, cacheGen) { mutableStateOf(cachedBitmap) }
    val resolvedBitmap = cachedBitmap ?: loadedBitmap
    LaunchedEffect(context, effectivePkg, cacheGen) {
        if (effectivePkg.isNotBlank() && resolvedBitmap == null &&
            !AppAndIntentLauncher.isKnownMissingPackage(effectivePkg)
        ) {
            AppAndIntentLauncher.getAppInfoCached(context, effectivePkg)
            loadedBitmap = AppAndIntentLauncher.peekAppIconBitmap(effectivePkg)
        }
    }

    when {
        iconName.startsWith("custom:") -> Icon(getQuickActionIcon(iconName), contentDescription = title,
            tint = cardColors.accent, modifier = modifier)
        title == "QQ" || iconName == "qq" || pkg == "com.tencent.mobileqq" -> {
            QqAvatarIcon(modifier = modifier)
        }
        title == "微信" && (pkg == "com.tencent.mm" || uri.startsWith("weixin://")) -> {
            WechatAvatarIcon(modifier = modifier)
        }
        title == "酷安" || iconName == "coolapk" || pkg == "com.coolapk.market" -> {
            CoolapkAvatarIcon(modifier = modifier)
        }
        title == "全局负一屏" || iconName == "globalminusone" || pkg == BuildConfig.APPLICATION_ID -> {
            GlobalMinusOneAvatarIcon(modifier = modifier)
        }
        title == "区域截屏" || iconName == "crop" -> {
            CropShortcutIcon(modifier = modifier)
        }
        title == "全局护眼" || iconName == "visibility" || iconName == "eye" -> {
            EyeShortcutIcon(active = eyeCareActive, modifier = modifier)
        }
        title == "播放/暂停" || iconName == "play_pause" || iconName == "playarrow" -> {
            PlayPauseShortcutIcon(modifier = modifier)
        }
        title == "语音助手" || iconName == "mic" -> {
            VoiceShortcutIcon(modifier = modifier)
        }
        (title == "扫一扫" || title == "付款码") && (pkg.contains("alipay", ignoreCase = true) || uri.contains("alipay", ignoreCase = true) || iconName.contains("alipay")) -> {
            AlipayPayAvatarIcon(modifier = modifier)
        }
        (title == "扫一扫" || title == "付款码") && (pkg.contains("tencent", ignoreCase = true) || uri.contains("weixin", ignoreCase = true) || iconName.contains("wechat")) -> {
            WechatPayAvatarIcon(modifier = modifier)
        }
        resolvedBitmap != null -> {
            Image(
                bitmap = resolvedBitmap,
                contentDescription = title,
                modifier = modifier.clip(RoundedCornerShape(10.dp))
            )
        }
        title in listOf("百度", "微博", "京东", "淘宝") || uri.startsWith("http://") || uri.startsWith("https://") -> {
            WebLinkAvatarIcon(modifier = modifier)
        }
        else -> {
            Box(
                modifier = modifier
                    .clip(CircleShape)
                    .background(cardColors.iconBackground),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.ArrowDownward,
                    contentDescription = title,
                    tint = cardColors.textPrimary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

internal fun executeLegacyContainerAction(
    action: QuickActionItem, context: Context, toggleEyeProtection: (() -> Unit)?,
    systemActions: LegacyContainerSystemActions?, scope: kotlinx.coroutines.CoroutineScope,
    onRequestClose: () -> Unit, onOpenMainApp: () -> Unit
) {
    when (action.intentUri.trim()) {
        "action:com.example.globalminusone.MAIN" -> {
            onRequestClose()
            onOpenMainApp()
        }
        "action:screenshot_region" -> {
            if (systemActions != null) {
                systemActions.takeRegionScreenshot()
            } else {
                AppAndIntentLauncher.launchQuickAction(context, action)
            }
        }
        "action:screen_assistant" -> {
            if (systemActions != null) {
                systemActions.launchScreenAssistant()
            } else {
                AppAndIntentLauncher.launchQuickAction(context, action)
            }
        }
        "action:breeno_touch" -> {
            if (systemActions != null) {
                systemActions.launchBreenoTouch()
            } else {
                AppAndIntentLauncher.launchQuickAction(context, action)
            }
        }
        "action:eye_protection" -> {
            toggleEyeProtection?.invoke()
            Toast.makeText(context, "已切换护眼模式", Toast.LENGTH_SHORT).show()
        }
        "action:media_play_pause" -> {
            try {
                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
                val wasActive = audioManager?.isMusicActive == true
                audioManager?.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
                audioManager?.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
                systemActions?.performTickHaptic()
                if (!wasActive) {
                    Toast.makeText(context, "已发送播放/暂停指令（当前无活跃媒体）", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(context, "媒体控制失败: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
        "action:voice_assist" -> {
            onRequestClose()
            systemActions?.launchVoiceAssistant()
        }
        else -> {
            if (AppAndIntentLauncher.launchQuickAction(context, action)) onRequestClose()
        }
    }
}
