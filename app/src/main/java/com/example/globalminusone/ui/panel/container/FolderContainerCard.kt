package com.example.globalminusone.ui.panel.container

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.example.globalminusone.data.*
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.ui.AppIcons as Icons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import com.example.globalminusone.data.policy.FolderPreviewMode
import com.example.globalminusone.data.QuickActionItem
import com.example.globalminusone.data.policy.containerCompactTargetMetrics
import com.example.globalminusone.data.policy.containerIconSizeDp
import com.example.globalminusone.data.operations.collectComponentTreeIcons
import com.example.globalminusone.data.operations.findComponent
import com.example.globalminusone.data.policy.resolveFolderPreviewMode
import com.example.globalminusone.data.style.ThemeStyleResolver
import com.example.globalminusone.ui.panel.LocalResolvedContainerStyle
import com.example.globalminusone.ui.panel.currentResolvedPageStyle
import com.example.globalminusone.ui.panel.editor.CardDestinationPicker
import com.example.globalminusone.ui.panel.editor.CardDestructiveAction
import com.example.globalminusone.ui.panel.editor.CardDestructiveConfirmationContent
import com.example.globalminusone.ui.panel.editor.CardDestructiveRequest
import com.example.globalminusone.ui.panel.cards.CardLayoutActions
import com.example.globalminusone.ui.panel.cards.CardLayoutSnapshot
import com.example.globalminusone.ui.panel.editor.CardPropertyEditors
import com.example.globalminusone.ui.panel.cards.LegacyContainerActions
import com.example.globalminusone.ui.panel.cards.LocalCardColors
import com.example.globalminusone.ui.panel.cards.LocalCloseContainerPopup
import com.example.globalminusone.ui.panel.LocalPanelActions
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.core.back.OverlayBackRegistry
import com.example.globalminusone.ui.panel.PanelBackEffect
import com.example.globalminusone.ui.panel.cards.UserIconCache
import com.example.globalminusone.ui.panel.cards.rememberUserIconBitmap
import com.example.globalminusone.ui.panel.cards.isLiveContainerAccessible
import com.example.globalminusone.ui.panel.cards.resolveLiveEffectivePageIndex
import com.example.globalminusone.ui.panel.cards.resolveSourcePageId
import com.example.globalminusone.ui.panel.cards.updateComponentByPageId
import com.example.globalminusone.ui.panel.LocalContainerPopupChain
import com.example.globalminusone.ui.panel.LocalFolderReturnState

/**
 * Owns transient popup & secondary-overlay state for [FolderContainerContent] so animated close,
 * layout lock, and fail-closed invalidation share one deterministic cleanup path.
 */
@Stable
internal class FolderPopupState {
    var open by mutableStateOf(false)
    var openRequested by mutableStateOf(false)
    var editingInside by mutableStateOf(false)
    var menuExpanded by mutableStateOf(false)
    var properties by mutableStateOf(false)
    var propertySection by mutableStateOf("")
    var childPropertiesId by mutableStateOf<String?>(null)
    var childPropertySection by mutableStateOf("")
    var childTransferId by mutableStateOf<String?>(null)
    var childDestructiveRequest by mutableStateOf<CardDestructiveRequest?>(null)
    var actionToEdit by mutableStateOf<QuickActionItem?>(null)

    fun openFolder() {
        open = true
        openRequested = true
    }

    fun clearSecondaryOverlays() {
        menuExpanded = false
        properties = false
        propertySection = ""
        childPropertiesId = null
        childPropertySection = ""
        childTransferId = null
        childDestructiveRequest = null
        actionToEdit = null
    }

    /**
     * Initiates folder closing. Always clears all secondary overlays immediately (even while
     * exit animation is running) so destructive or edit dialogs cannot stay rendered or clickable
     * during closing frames. Returns `true` when closed synchronously (`animationDurationMs <= 0`).
     */
    fun closeFolder(animationDurationMs: Int): Boolean {
        clearSecondaryOverlays()
        return if (animationDurationMs <= 0) {
            forceClose()
            true
        } else {
            openRequested = false
            false
        }
    }

    fun forceClose() {
        openRequested = false
        open = false
        editingInside = false
        clearSecondaryOverlays()
    }

    fun onLayoutLocked() {
        editingInside = false
        clearSecondaryOverlays()
    }

    fun canRenderSecondaryOverlay(containerAccessible: Boolean, layoutLocked: Boolean): Boolean =
        open && openRequested && containerAccessible && !layoutLocked
}

internal fun sanitizeWindowAnchorRect(left: Float, top: Float, right: Float, bottom: Float): IntRect? {
    if (!left.isFinite() || !top.isFinite() || !right.isFinite() || !bottom.isFinite()) return null
    val rect = IntRect(left.roundToInt(), top.roundToInt(), right.roundToInt(), bottom.roundToInt())
    return rect.takeIf { it.width > 0 && it.height > 0 }
}

@Composable
internal fun FolderContainerContent(
    item: ComponentItem, pageIndex: Int, layoutActions: CardLayoutActions?,
    propertyEditors: CardPropertyEditors?, destinationPicker: CardDestinationPicker?, legacyActions: LegacyContainerActions,
    eyeProtectionEnabled: Boolean, editing: Boolean, onClosePanel: () -> Unit, onMain: () -> Unit,
    nestedContent: (@Composable (CardLayoutSnapshot) -> Unit)?
) {
    val popupState = remember(item.id) { FolderPopupState() }
    var anchorBounds by remember(item.id) { mutableStateOf(IntRect.Zero) }
    val anchorCoords = remember(item.id) { arrayOfNulls<LayoutCoordinates>(1) }
    val sourcePageId = resolveSourcePageId(layoutActions?.current?.pages.orEmpty(), pageIndex, item.id)

    fun updateAnchorBoundsFromCoords(coords: LayoutCoordinates?) {
        val rect = coords?.takeIf { it.isAttached }?.boundsInWindow()?.let { b ->
            sanitizeWindowAnchorRect(b.left, b.top, b.right, b.bottom)
        } ?: return
        if (rect != anchorBounds) {
            anchorBounds = rect
        }
    }

    fun openFolder(restoreEditing: Boolean = false) {
        updateAnchorBoundsFromCoords(anchorCoords[0])
        popupState.openFolder()
        if (restoreEditing && layoutActions?.current?.layoutLocked != true) {
            popupState.editingInside = true
        }
    }

    fun clearSelectedFolderChild() {
        val repo = layoutActions ?: return
        val currentState = repo.current
        val selectedId = currentState.selectedComponentId
        val targetPage = resolveLiveEffectivePageIndex(currentState.pages, sourcePageId, pageIndex, item.id)
        if (selectedId != null && currentState.pages.getOrNull(targetPage)?.components?.findComponent(item.id)?.containerComponents?.findComponent(selectedId) != null) {
            repo.selectComponent(null)
        }
    }

    fun forceCloseFolder() {
        popupState.forceClose()
        clearSelectedFolderChild()
    }

    fun closeFolder() {
        val animMs = layoutActions?.current?.animationDurationMs ?: 0
        if (popupState.closeFolder(animMs)) {
            clearSelectedFolderChild()
        }
    }

    val folderReturn = LocalFolderReturnState.current
    LaunchedEffect(folderReturn?.reopenFolderId, folderReturn?.triggerToken, item.id) {
        val restoreEditing = folderReturn?.consumeRestoreEditing(item.id)
        if (restoreEditing != null) {
            openFolder(restoreEditing = restoreEditing)
        }
    }

    val context = LocalContext.current
    val palette = LocalCardColors.current
    val panelPalette = LocalPanelPalette.current
    val pageStyle = currentResolvedPageStyle()
    val parentContainerStyle = LocalResolvedContainerStyle.current
    val folderContainerStyle = remember(
        item.bgColorHex,
        item.bgAlphaPercent,
        item.cornerRadiusDp,
        pageStyle,
        parentContainerStyle
    ) {
        ThemeStyleResolver.resolveContainerStyle(item, pageStyle, parentContainerStyle)
    }
    val add = LocalPanelActions.current.addToContainer
    val parentClosePopup = LocalCloseContainerPopup.current
    val customImageBitmap = rememberUserIconBitmap(context, item.iconUri)
    LaunchedEffect(context, item.id, item.containerComponents, item.containerActions) {
        val packages = linkedSetOf<String>()
        val uris = linkedSetOf<String>()
        collectComponentTreeIcons(listOf(item), packages, uris)
        if (packages.isNotEmpty()) AppAndIntentLauncher.pinPackages(packages)
        val revisions = layoutActions?.imageAccessRevisions.orEmpty()
        coroutineScope {
            if (uris.isNotEmpty()) launch { UserIconCache.prewarm(context, uris, revisions) }
            if (packages.isNotEmpty()) launch { AppAndIntentLauncher.prewarmPackages(context, packages) }
        }
    }
    val previewItems = remember(item.containerComponents, item.containerActions) {
        item.containerComponents.take(4).map {
            FolderPreviewEntry(
                title = it.title,
                packageName = AppAndIntentLauncher.resolveEffectivePackageName(it.packageName, it.intentUri),
                iconUri = it.iconUri,
                type = it.type
            )
        } + item.containerActions.take((4 - item.containerComponents.size).coerceAtLeast(0)).map {
            FolderPreviewEntry(
                title = it.title,
                packageName = AppAndIntentLauncher.resolveEffectivePackageName(it.packageName, it.intentUri),
                iconUri = "",
                type = null
            )
        }
    }
    val totalItemCount = item.containerComponents.size + item.containerActions.size
    val previewMode = com.example.globalminusone.data.policy.resolveFolderPreviewMode(totalItemCount)

    BoxWithConstraints(
        Modifier.fillMaxSize().onGloballyPositioned { coords ->
            anchorCoords[0] = coords
            updateAnchorBoundsFromCoords(coords)
        }
    ) {
        val gridSpacing = LocalFolderGridSpacing.current
        val hasGridLabel = !item.showTitle && item.title.isNotBlank()
        val gridLabelHeight = if (hasGridLabel) with(LocalDensity.current) { 20.sp.toDp() } else 0.dp
        val verticalPadding = (gridSpacing?.paddingDp ?: 0).coerceAtLeast(0).dp
        val labelGapInt = if (hasGridLabel) (gridSpacing?.labelGapDp ?: 0) else 0
        val labelGap = labelGapInt.dp
        val iconHeightBudget = if (gridSpacing != null) maxHeight - verticalPadding * 2 - gridLabelHeight - labelGap
            else maxHeight - if (item.showTitle) 0.dp else 20.dp
        val iconSize = minOf(LocalFolderIconSizeDp.current?.dp ?: 62.dp, maxWidth,
            iconHeightBudget.coerceAtLeast(1.dp))
        val cellSize = ((iconSize - 10.dp) / 2).coerceIn(1.dp, 22.dp)
        Column(
            Modifier.fillMaxSize()
                .clickable(enabled = !editing) { openFolder() }
                .then(if (gridSpacing != null) Modifier.padding(vertical = verticalPadding) else Modifier),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = if (gridSpacing != null) Arrangement.Top else Arrangement.Center
        ) {
            val folderTileBg = folderContainerStyle.tileSurface?.let { surface ->
                Color(surface.opaqueRgbHex).copy(alpha = (surface.alphaPercent / 100f).coerceIn(0f, 1f))
            } ?: palette.iconBackground.copy(alpha = folderContainerStyle.popupAlpha)
            val folderTileShape = remember(folderContainerStyle.cornerRadiusDp) {
                RoundedCornerShape(folderContainerStyle.cornerRadiusDp.dp)
            }
            if (customImageBitmap != null) {
                Image(customImageBitmap, null, Modifier.size(iconSize).clip(folderTileShape))
            } else when (previewMode) {
                com.example.globalminusone.data.policy.FolderPreviewMode.EMPTY -> {
                    Box(
                        Modifier
                            .size(iconSize)
                            .clip(folderTileShape)
                            .background(folderTileBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Folder,
                            contentDescription = item.title,
                            modifier = Modifier.size((iconSize * 0.52f).coerceIn(18.dp, 32.dp)),
                            tint = palette.textSecondary.copy(alpha = 0.65f)
                        )
                    }
                }
                com.example.globalminusone.data.policy.FolderPreviewMode.SINGLE -> {
                    val sole = previewItems.firstOrNull()
                    val singleSize = (iconSize - 6.dp).coerceAtLeast(20.dp)
                    Box(
                        Modifier
                            .size(iconSize)
                            .clip(folderTileShape)
                            .background(folderTileBg),
                        contentAlignment = Alignment.Center
                    ) {
                        if (sole != null) {
                            FolderChildPreviewGlyph(sole, singleSize, palette.accent)
                        } else {
                            Icon(
                                Icons.Folder,
                                contentDescription = item.title,
                                modifier = Modifier.size((iconSize * 0.52f).coerceIn(18.dp, 32.dp)),
                                tint = palette.textSecondary.copy(alpha = 0.65f)
                            )
                        }
                    }
                }
                com.example.globalminusone.data.policy.FolderPreviewMode.GRID_2X2 -> {
                    Column(
                        Modifier.size(iconSize).clip(folderTileShape).background(folderTileBg).padding(5.dp),
                        verticalArrangement = Arrangement.SpaceEvenly
                    ) {
                        repeat(2) { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                repeat(2) { col ->
                                    val preview = previewItems.getOrNull(row * 2 + col)
                                    Box(Modifier.size(cellSize), contentAlignment = Alignment.Center) {
                                        if (preview != null) {
                                            FolderChildPreviewGlyph(preview, cellSize, palette.accent)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (gridSpacing != null) {
                if (hasGridLabel) {
                    Spacer(Modifier.height(labelGapInt.coerceAtLeast(0).dp))
                    Text(item.title,
                        modifier = Modifier.height(gridLabelHeight)
                            .then(if (labelGapInt < 0) Modifier.offset(y = labelGap) else Modifier),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium, lineHeight = 20.sp, color = palette.textPrimary)
                }
            } else if (!item.showTitle) {
                Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium, color = palette.textPrimary)
            }
        }

        if (popupState.open) {
            val state = layoutActions?.observe() ?: CardLayoutSnapshot(
                pages = emptyList(), editMode = editing, layoutLocked = false,
                selectedComponentId = null, gridColumns = 32, heightUnitDp = 0, animationDurationMs = 0
            )
            LaunchedEffect(state.layoutLocked) {
                if (state.layoutLocked) {
                    popupState.onLayoutLocked()
                }
            }
            val latestEditingInside by rememberUpdatedState(popupState.editingInside)
            val latestMenuExpanded by rememberUpdatedState(popupState.menuExpanded)
            DisposableEffect(folderReturn, item.id) {
                val setter: (Boolean) -> Unit = { popupState.editingInside = it }
                folderReturn?.registerFolderEditSetter(item.id, setter)
                onDispose {
                    folderReturn?.unregisterFolderEditSetter(item.id, setter)
                }
            }
            PanelBackEffect(
                priority = OverlayBackRegistry.PRIORITY_FOLDER_INNER,
                ownerKeyPrefix = "folder.inner.${item.id}",
                enabled = popupState.openRequested
            ) {
                when {
                    latestMenuExpanded -> { popupState.menuExpanded = false; true }
                    latestEditingInside -> {
                        popupState.editingInside = false
                        clearSelectedFolderChild()
                        true
                    }
                    else -> false
                }
            }

            val effectivePageIndex = resolveLiveEffectivePageIndex(state.pages, sourcePageId, pageIndex, item.id)
            val containerAccessible = isLiveContainerAccessible(layoutActions != null, effectivePageIndex)
            val liveSourcePageId = state.pages.getOrNull(effectivePageIndex)?.id
            LaunchedEffect(containerAccessible) {
                if (!containerAccessible) {
                    forceCloseFolder()
                }
            }

            ContainerAnchoredPopup(
                item = item,
                anchorBounds = anchorBounds,
                onDismiss = ::closeFolder,
                expanded = popupState.openRequested,
                forceFullColumns = popupState.editingInside,
                gridColumns = state.gridColumns,
                onDismissAnimationEnd = ::forceCloseFolder,
                overlay = {
                    if (popupState.canRenderSecondaryOverlay(containerAccessible, state.layoutLocked)) {
                        popupState.actionToEdit?.let { action ->
                            if (layoutActions != null) {
                                propertyEditors?.LegacyAction(effectivePageIndex, item.id, action) { popupState.actionToEdit = null }
                            }
                        }
                        // Keep an ID, not a copied child: layout changes and deletion must follow live state.
                        val propertyId = if (popupState.properties) item.id else popupState.childPropertiesId
                        val propertyTarget = propertyId?.let { state.pages.getOrNull(effectivePageIndex)?.components?.findComponent(it) }
                        if (propertyTarget != null && layoutActions != null) {
                            FolderWindowLayer {
                                propertyEditors?.Component(propertyTarget, effectivePageIndex,
                                    initialSection = if (popupState.properties) popupState.propertySection else popupState.childPropertySection) {
                                    popupState.properties = false
                                    popupState.propertySection = ""
                                    popupState.childPropertiesId = null
                                    popupState.childPropertySection = ""
                                }
                            }
                        }
                        popupState.childDestructiveRequest?.let { request ->
                            if (layoutActions != null && request.pageId.isNotBlank()) {
                                FolderWindowLayer {
                                    CardDestructiveConfirmationContent(request, layoutActions) { popupState.childDestructiveRequest = null }
                                }
                            }
                        }
                        popupState.childTransferId?.let { targetChildId ->
                            if (layoutActions != null && !liveSourcePageId.isNullOrBlank()) {
                                FolderWindowLayer {
                                    destinationPicker?.Show(
                                        excludedSubtreeId = targetChildId,
                                        title = "移动到",
                                        onDismiss = { popupState.childTransferId = null }
                                    ) { targetPageId, targetContainerId ->
                                        val saved = layoutActions.transferComponent(liveSourcePageId, targetChildId, targetPageId, targetContainerId, copy = false)
                                        if (!saved) {
                                            android.widget.Toast.makeText(context, "布局已锁定或目标已失效", android.widget.Toast.LENGTH_SHORT).show()
                                        } else {
                                            android.widget.Toast.makeText(context, "已移动到所选位置", android.widget.Toast.LENGTH_SHORT).show()
                                            popupState.childTransferId = null
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                header = {
                val compactDensity = LocalDensity.current
                val compactPanelBounds = LocalContainerPresentation.current?.panelBounds
                val screenWidthDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.toFloat()
                val availableCompactWidthDp = compactPanelBounds?.let { bounds ->
                    with(compactDensity) { (bounds.right - bounds.left).toDp().value }
                } ?: screenWidthDp
                val popupFolderChain = LocalContainerPopupChain.current
                val selectedChild = if (containerAccessible && popupState.editingInside && !state.layoutLocked) {
                    state.selectedComponentId?.let { selId -> item.containerComponents.firstOrNull { it.id == selId } }
                } else null
                val currentPageId = liveSourcePageId.orEmpty()
                FolderWindowToolbar(
                    item = item, editing = popupState.editingInside, locked = state.layoutLocked || !containerAccessible,
                    menuExpanded = popupState.menuExpanded, onMenu = { if (containerAccessible) popupState.menuExpanded = it },
                    onEdit = {
                        if (!containerAccessible) {
                            popupState.editingInside = false
                            clearSelectedFolderChild()
                        } else if (popupState.editingInside) {
                            popupState.editingInside = false
                            clearSelectedFolderChild()
                            folderReturn?.setFoldersEditing(
                                resolveEnclosingFolderIdsForEditToggle(popupFolderChain, item.id, item.id),
                                false
                            )
                        } else {
                            popupState.editingInside = true
                        }
                    },
                    onOpenSection = { section ->
                        if (containerAccessible) {
                            popupState.propertySection = section
                            popupState.properties = true
                        }
                    },
                    onAdd = if (containerAccessible && !state.layoutLocked && add != null) ({
                        val liveTarget = layoutActions?.let {
                            resolveLiveEffectivePageIndex(it.current.pages, liveSourcePageId, effectivePageIndex, item.id)
                        } ?: effectivePageIndex
                        if (isLiveContainerAccessible(layoutActions != null, liveTarget)) {
                            folderReturn?.markPending(item.id, restoreEditing = popupState.editingInside)
                            forceCloseFolder()
                            add(item.id)
                        } else {
                            forceCloseFolder()
                        }
                    }) else null,
                    onCompactGrid = if (containerAccessible && layoutActions != null && item.containerLayout == ContainerLayoutType.GRID) ({
                        val targetPage = resolveLiveEffectivePageIndex(layoutActions.current.pages, liveSourcePageId, effectivePageIndex, item.id)
                        val compacted = if (targetPage >= 0) {
                            val compactMetrics = containerCompactTargetMetrics(
                                item = item,
                                availableWidthDp = availableCompactWidthDp,
                                editingInside = popupState.editingInside,
                                gridColumns = state.gridColumns,
                                configuredHeightUnitDp = state.heightUnitDp
                            )
                            layoutActions.compactContainerGridPlacements(
                                pageIndex = targetPage,
                                containerId = item.id,
                                widthDp = compactMetrics.widthDp,
                                stepYDp = compactMetrics.stepYDp,
                                iconColumns = compactMetrics.columns
                            )
                        } else {
                            false
                        }
                        android.widget.Toast.makeText(
                            context,
                            if (compacted) "已紧凑对齐文件夹内图标" else "文件夹已是紧凑排布或保存失败",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }) else null,
                    onInlineGridChange = if (containerAccessible && layoutActions != null && item.containerLayout == ContainerLayoutType.GRID) { col, iconSz, gap, rowGap ->
                        val targetPage = resolveLiveEffectivePageIndex(layoutActions.current.pages, liveSourcePageId, effectivePageIndex, item.id)
                        val saved = if (targetPage >= 0) {
                            layoutActions.updateComponentByPageId(liveSourcePageId, targetPage, item.id) { comp ->
                                comp.copy(
                                    containerColumns = col ?: comp.containerColumns,
                                    containerIconSizeDp = iconSz ?: comp.containerIconSizeDp,
                                    containerItemSizeDp = if (iconSz != null || rowGap != null) 0 else comp.containerItemSizeDp,
                                    containerItemGapDp = gap ?: comp.containerItemGapDp,
                                    containerRowGapDp = rowGap ?: comp.containerRowGapDp
                                )
                            }
                        } else {
                            false
                        }
                        if (!saved) {
                            android.widget.Toast.makeText(context, "布局已锁定或目标已失效，未保存文件夹排布", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    } else null,
                    selectedChild = selectedChild,
                    onOpenSelectedProperties = selectedChild?.takeIf { containerAccessible }?.let { sel ->
                        {
                            popupState.childPropertySection = ""
                            popupState.childPropertiesId = sel.id
                        }
                    },
                    onOpenSelectedGeometry = selectedChild?.takeIf { containerAccessible }?.let { sel ->
                        {
                            popupState.childPropertySection = "位置与尺寸"
                            popupState.childPropertiesId = sel.id
                        }
                    },
                    onMoveSelectedChild = if (containerAccessible && layoutActions != null && selectedChild != null && currentPageId.isNotBlank()) ({
                        val targetPage = resolveLiveEffectivePageIndex(layoutActions.current.pages, liveSourcePageId, effectivePageIndex, item.id)
                        if (targetPage >= 0) popupState.childTransferId = selectedChild.id else forceCloseFolder()
                    }) else null,
                    onDeleteSelectedChild = if (containerAccessible && layoutActions != null && selectedChild != null && currentPageId.isNotBlank()) ({
                        val livePages = layoutActions.current.pages
                        val targetPage = resolveLiveEffectivePageIndex(livePages, liveSourcePageId, effectivePageIndex, item.id)
                        val verifiedPageId = livePages.getOrNull(targetPage)?.id.orEmpty()
                        if (targetPage >= 0 && verifiedPageId.isNotBlank()) {
                            popupState.childDestructiveRequest = CardDestructiveRequest(
                                pageId = verifiedPageId,
                                componentId = selectedChild.id,
                                title = selectedChild.title.ifBlank { selectedChild.type.label },
                                action = CardDestructiveAction.DELETE
                            )
                        } else {
                            forceCloseFolder()
                        }
                    }) else null,
                    onClearSelection = ::clearSelectedFolderChild,
                    onClose = ::closeFolder
                )
                }
            ) {
                if (containerAccessible) {
                    val enterFolderEdit = remember(popupState) { { popupState.editingInside = true } }
                    val openChildProperties = remember(popupState) {
                        { child: ComponentItem ->
                            popupState.childPropertySection = ""
                            popupState.childPropertiesId = child.id
                        }
                    }
                    val folderClosePopup = remember(parentClosePopup) { { forceCloseFolder(); parentClosePopup() } }
                    CompositionLocalProvider(
                        LocalFolderEditing provides popupState.editingInside,
                        LocalFolderIconSizeDp provides if (item.containerLayout == ContainerLayoutType.GRID) containerIconSizeDp(item) else null,
                        LocalFolderEditAction provides enterFolderEdit,
                        LocalFolderOpenProperties provides openChildProperties
                    ) {
                        if (item.containerActions.isNotEmpty() || item.containerComponents.isNotEmpty()) {
                            ContainerChildrenList(
                                item = item,
                                pageIndex = effectivePageIndex,
                                layoutLocked = state.layoutLocked,
                                eyeProtectionEnabled = eyeProtectionEnabled,
                                layoutActions = layoutActions,
                                legacyActions = legacyActions,
                                editing = popupState.editingInside,
                                onRequestClose = onClosePanel,
                                onOpenMainApp = onMain,
                                onEditLegacyAction = { popupState.actionToEdit = it },
                                nestedContent = if (nestedContent != null) ({
                                    CompositionLocalProvider(LocalCloseContainerPopup provides folderClosePopup) {
                                        nestedContent(state)
                                    }
                                }) else null
                            )
                        }
                    }
                    if (item.containerActions.isEmpty() && item.containerComponents.isEmpty()) {
                        val emptyColor = com.example.globalminusone.ui.panel.currentPanelOverlayTokens(
                            folderContainerStyle.isDarkSurface
                        ).textSecondary
                        Text("暂无项目", style = MaterialTheme.typography.bodySmall, color = emptyColor)
                    }
                }
            }
        }
    }
}

private data class FolderPreviewEntry(
    val title: String,
    val packageName: String,
    val iconUri: String,
    val type: ComponentType?
)

@Composable
private fun FolderChildPreviewGlyph(entry: FolderPreviewEntry, size: androidx.compose.ui.unit.Dp, accentColor: Color) {
    if (entry.type == null || entry.packageName.isNotBlank() || entry.iconUri.isNotBlank()) {
        FolderPreviewIcon(entry.title, entry.packageName, entry.iconUri, size)
        return
    }
    val vector = when (entry.type) {
        ComponentType.BRIGHTNESS_BAR -> Icons.Rounded.BrightnessMedium
        ComponentType.VOLUME_BAR -> Icons.Rounded.VolumeUp
        ComponentType.SWITCH_WIFI -> Icons.Rounded.Wifi
        ComponentType.SWITCH_BLUETOOTH -> Icons.Rounded.Bluetooth
        ComponentType.SWITCH_TORCH -> Icons.Rounded.FlashlightOn
        ComponentType.SWITCH_MUTE, ComponentType.SWITCH_RINGER -> Icons.Rounded.VolumeMute
        ComponentType.SWITCH_VIBRATE -> Icons.Rounded.Vibration
        ComponentType.SWITCH_AIRPLANE -> Icons.Rounded.Flight
        ComponentType.SWITCH_LOCATION -> Icons.Rounded.LocationOn
        ComponentType.SWITCH_HOTSPOT -> Icons.Rounded.WifiTethering
        ComponentType.SWITCH_NFC -> Icons.Rounded.Nfc
        ComponentType.SWITCH_EYE_CARE -> Icons.Rounded.Visibility
        ComponentType.STAT_BATTERY_BAR, ComponentType.STAT_BATTERY_DETAIL -> Icons.Rounded.BatteryChargingFull
        ComponentType.STAT_RAM -> Icons.Rounded.Memory
        ComponentType.STAT_ROM -> Icons.Rounded.Storage
        ComponentType.NOTE_CARD -> Icons.Rounded.EditNote
        ComponentType.CLIPBOARD_CARD -> Icons.Rounded.ContentPaste
        ComponentType.FILE_BROWSER, ComponentType.FILE_SHORTCUT -> Icons.Rounded.Folder
        ComponentType.ACTION_LOCK -> Icons.Rounded.Lock
        ComponentType.ACTION_SCREENSHOT -> Icons.Rounded.Screenshot
        ComponentType.ACTION_REGION_SCREENSHOT -> Icons.Rounded.CropFree
        ComponentType.ACTION_SCREEN_ASSISTANT -> Icons.Rounded.Translate
        ComponentType.ACTION_BREENO_TOUCH -> Icons.Rounded.AutoAwesome
        ComponentType.ACTION_WECHAT_SCAN -> Icons.Rounded.QrCodeScanner
        ComponentType.APP_DRAWER_CARD -> Icons.Rounded.Apps
        ComponentType.APP_KEYBOARD_LAUNCHER -> Icons.Rounded.Keyboard
        ComponentType.RECENT_APPS_CARD -> Icons.Rounded.History
        ComponentType.APP_WIDGET, ComponentType.CUSTOM_CARD -> Icons.Rounded.Widgets
        ComponentType.PHOTO_CUBE -> Icons.Rounded.PhotoLibrary
        ComponentType.HITOKOTO_CARD -> Icons.Rounded.FormatQuote
        ComponentType.TEXT_LABEL -> Icons.Rounded.TextFields
        ComponentType.FOLDER -> Icons.Rounded.Folder
        ComponentType.SUB_PANEL_ENTRY -> Icons.Rounded.Layers
        ComponentType.CONTAINER_BOX -> Icons.Rounded.GridView
        ComponentType.WEBSITE_LINK -> Icons.Rounded.Language
        ComponentType.SINGLE_IMAGE -> Icons.Rounded.Image
        ComponentType.SHELL_COMMAND -> Icons.Rounded.Code
        ComponentType.CALCULATOR_CARD -> Icons.Rounded.Calculate
        ComponentType.COUNTDOWN_CARD -> Icons.Rounded.AccessTime
        ComponentType.QR_CODE_CARD -> Icons.Rounded.QrCodeScanner
        ComponentType.TRANSFER_STASH_CARD -> Icons.Rounded.SwapHoriz
        ComponentType.MEDIA_CONTROL_CARD -> Icons.Rounded.PlayArrow
        ComponentType.AI_AGENT_CARD -> Icons.Rounded.AutoAwesome
        else -> null
    }
    if (vector != null) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape((size * 0.28f).coerceAtLeast(6.dp)))
                .background(accentColor.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = vector,
                contentDescription = entry.title,
                tint = accentColor,
                modifier = Modifier.size((size * 0.62f).coerceAtLeast(12.dp))
            )
        }
    } else {
        FolderPreviewIcon(entry.title, entry.packageName, entry.iconUri, size)
    }
}

@Composable
private fun FolderPreviewIcon(title: String, packageName: String, iconUri: String, size: Dp) {
    val context = LocalContext.current
    val palette = LocalCardColors.current
    val customImageBitmap = rememberUserIconBitmap(context, iconUri)
    val targetPx = with(LocalDensity.current) { size.roundToPx().coerceIn(32, 96) }
    val cacheGen by AppAndIntentLauncher.cacheGeneration.collectAsState()
    val cachedPreviewBitmap = remember(packageName, customImageBitmap, cacheGen) {
        if (customImageBitmap == null && packageName.isNotBlank()) {
            AppAndIntentLauncher.peekAppIconBitmap(packageName)
        } else null
    }
    var loadedPreviewBitmap by remember(packageName, customImageBitmap, cacheGen) {
        mutableStateOf(cachedPreviewBitmap)
    }
    val resolvedPreviewBitmap = cachedPreviewBitmap ?: loadedPreviewBitmap
    LaunchedEffect(context, packageName, customImageBitmap, targetPx, cacheGen) {
        if (customImageBitmap == null && packageName.isNotBlank() && resolvedPreviewBitmap == null &&
            !AppAndIntentLauncher.isKnownMissingPackage(packageName)
        ) {
            val appInfo = AppAndIntentLauncher.getAppInfoCached(context, packageName, notify = false)
            loadedPreviewBitmap = AppAndIntentLauncher.peekAppIconBitmap(packageName)
                ?: appInfo?.icon?.let { drawable ->
                    withContext(Dispatchers.Default) {
                        runCatchingCancellable { drawable.toBitmap(targetPx, targetPx).asImageBitmap() }.getOrNull()
                    }
                }
        }
    }
    if (customImageBitmap != null) Image(customImageBitmap, null, Modifier.size(size).clip(RoundedCornerShape(6.dp)))
    else if (resolvedPreviewBitmap != null) Image(resolvedPreviewBitmap, null, Modifier.size(size))
    else Box(Modifier.size(size).background(palette.accent.copy(alpha = .15f), RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
        Text(title.take(1), style = MaterialTheme.typography.labelSmall, color = palette.accent)
    }
}

/** A modal is a later child of the folder's full-window host, never another native
 * Popup attached to the icon. ComponentEditModal owns its scrim, input and back stack. */
@Composable
internal fun FolderWindowLayer(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize()) { content() }
}
