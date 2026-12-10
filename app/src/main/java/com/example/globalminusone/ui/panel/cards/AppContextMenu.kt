package com.example.globalminusone.ui.panel.cards

import android.content.Intent
import android.content.ComponentName
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import com.example.globalminusone.data.*
import com.example.globalminusone.system.file.PanelFileBrowser
import com.example.globalminusone.browser.EmbeddedAppResolution
import com.example.globalminusone.browser.EmbeddedAppTargets
import com.example.globalminusone.ui.collectStateSlice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.globalminusone.data.AppLaunchMode
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.policy.LauncherCardPresentationMode
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.policy.POPOUT_CAPABLE_CARD_TYPES
import com.example.globalminusone.data.QuickActionItem
import com.example.globalminusone.data.operations.findComponent
import com.example.globalminusone.data.policy.isSingleIconLauncherItem
import com.example.globalminusone.data.policy.withCardPresentationMode
import com.example.globalminusone.data.policy.withFloatingPodStyle
import com.example.globalminusone.ui.panel.EmbeddedApplicationTarget
import com.example.globalminusone.ui.panel.keyboard.FloatingPodStyleDialog
import com.example.globalminusone.ui.panel.container.LocalFolderEditAction
import com.example.globalminusone.ui.panel.container.LocalFolderGridSpacing
import com.example.globalminusone.ui.panel.container.LocalFolderIconSizeDp
import com.example.globalminusone.ui.panel.container.LocalFolderItemInteraction
import com.example.globalminusone.ui.panel.container.LocalFolderReturnState
import com.example.globalminusone.ui.panel.LocalPanelActions
import com.example.globalminusone.ui.panel.PanelAlertDialog
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.container.RenderContainerActionIcon
import com.example.globalminusone.ui.panel.editor.cardLongPressToEdit

internal val LocalAppEditAction = staticCompositionLocalOf<(() -> Unit)?> { null }
internal val LocalAppEditLabel = staticCompositionLocalOf { "编辑应用卡片" }
private data class AppMenuTargets(
    val launch: ComponentName? = null,
    val embedded: ComponentName? = null,
    val embeddedReason: String? = null,
    val resolving: Boolean = false,
    val info: ApplicationInfo? = null
)

internal fun resolveAppContextRestoreVisibility(
    card: ComponentItem?,
    legacyAction: QuickActionItem?,
    appearance: AppAppearanceOverride?
): Pair<Boolean, Boolean> {
    val showRestoreIcon = when {
        legacyAction != null -> legacyAction.iconName.isNotBlank() && legacyAction.iconName != "bolt"
        card != null -> card.iconUri.isNotBlank()
        else -> appearance?.iconUri?.isNotBlank() == true
    }
    val showRestoreName = card == null && legacyAction == null && appearance?.displayName?.isNotBlank() == true
    return showRestoreIcon to showRestoreName
}

internal fun isAppContextMenuCardType(type: ComponentType): Boolean = type in setOf(
    ComponentType.APP_ICON, ComponentType.CUSTOM_SHORTCUT, ComponentType.STATIC_SHORTCUT,
    ComponentType.SHELL_COMMAND, ComponentType.WEBSITE_LINK, ComponentType.FILE_SHORTCUT,
    ComponentType.SUB_PANEL_ENTRY
)

@Composable
internal fun AppContextMenuTarget(
    packageName: String, label: String, enabled: Boolean, onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onEdit: (() -> Unit)? = LocalAppEditAction.current,
    editLabel: String = LocalAppEditLabel.current,
    legacyAction: QuickActionItem? = null,
    isPopOutLauncherIcon: Boolean = false,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val folderInteraction = LocalFolderItemInteraction.current
    val folderEdit = LocalFolderEditAction.current
    val folderReturn = LocalFolderReturnState.current
    val effectiveEnabled = enabled || folderInteraction != null
    val env = LocalAppMenuEnvironment.current
    val actions = env?.actions
    val liveState = actions?.observeMenuState()
    val locked = liveState?.layoutLocked ?: LocalLayoutLocked.current
    val card = env?.item?.takeIf {
        legacyAction == null && (
            isAppContextMenuCardType(it.type) ||
                (isPopOutLauncherIcon && it.type in POPOUT_CAPABLE_CARD_TYPES)
            )
    }
    val editable = actions != null && !locked
    var expanded by remember(packageName, label) { mutableStateOf(false) }
    var heldMenu by remember(packageName, label) { mutableStateOf(false) }
    var subView by remember(packageName, label) { mutableStateOf("") }
    var dialog by remember { mutableStateOf("") }
    val panelOpen = LocalPanelOpen.current
    LaunchedEffect(panelOpen, expanded) {
        if (!panelOpen) { expanded = false; heldMenu = false; subView = ""; dialog = "" }
        else if (!expanded) subView = ""
    }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val latestClick by rememberUpdatedState(onClick)
    DisposableEffect(folderInteraction, packageName, label) {
        val menu: () -> Unit = {
            heldMenu = true; expanded = true
            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
        }
        val finish: () -> Unit = { heldMenu = false; expanded = true }
        val dismiss: () -> Unit = { heldMenu = false; expanded = false }
        val tap: () -> Unit = { latestClick() }
        folderInteraction?.openMenu = menu
        folderInteraction?.finishHoldMenu = finish
        folderInteraction?.dismissHeldMenu = dismiss
        folderInteraction?.tap = tap
        onDispose {
            folderInteraction?.let {
                if (it.openMenu === menu) it.openMenu = null
                if (it.finishHoldMenu === finish) it.finishHoldMenu = null
                if (it.dismissHeldMenu === dismiss) it.dismissHeldMenu = null
                if (it.tap === tap) it.tap = null
            }
        }
    }
    val panelActions = LocalPanelActions.current
    val openEmbedded = panelActions.openEmbeddedApplication
    val closePanel = panelActions.closePanelForExternalApp
    val (showRestoreIcon, showRestoreName) = resolveAppContextRestoreVisibility(
        card = card,
        legacyAction = legacyAction,
        appearance = actions?.currentAppearanceOverrides?.get(packageName)
    )
    val targets by produceState(
        AppMenuTargets(), context, packageName, expanded, subView == "uninstall", openEmbedded != null
    ) {
        value = AppMenuTargets()
        if ((expanded || subView == "uninstall") && packageName.isNotBlank()) {
            value = AppMenuTargets(resolving = true)
            value = withContext(Dispatchers.IO) {
                val pm = context.packageManager
                val launch = runCatching { pm.getLaunchIntentForPackage(packageName)?.component }.getOrNull()
                val info = runCatching { pm.getApplicationInfo(packageName, 0) }.getOrNull()
                val resolution = if (expanded && openEmbedded != null) {
                    if (launch != null) EmbeddedAppTargets.resolveWithReason(context, launch)
                    else EmbeddedAppResolution.Unsupported("应用没有可启动的桌面入口")
                } else null
                AppMenuTargets(
                    launch = launch,
                    embedded = (resolution as? EmbeddedAppResolution.Supported)?.component,
                    embeddedReason = (resolution as? EmbeddedAppResolution.Unsupported)?.reason,
                    resolving = false,
                    info = info
                )
            }
        }
    }
    val embeddedComponent = targets.embedded
    val applicationInfo = targets.info
    fun failed() { Toast.makeText(context, "更改未保存，请重试", Toast.LENGTH_SHORT).show() }
    fun mutateCard(transform: (ComponentItem) -> ComponentItem): Boolean =
        mutateAppMenuCard(actions, env?.pageId, card, transform)
    fun mutateLegacy(transform: (QuickActionItem) -> QuickActionItem): Boolean =
        mutateAppMenuLegacy(actions, env?.pageId, env?.item?.id.orEmpty(), legacyAction, transform)
    val saveRename: (String) -> Boolean = { nextName ->
        when {
            legacyAction != null -> mutateLegacy { it.copy(title = nextName) }
            card != null -> mutateCard { it.copy(title = nextName) }
            else -> actions?.updateAppAppearance(packageName, displayName = nextName) == true
        }
    }
    val restoreOriginalName: () -> Boolean = {
        actions?.updateAppAppearance(packageName, displayName = "") == true
    }
    val restoreDefaultIcon: () -> Boolean = {
        when {
            legacyAction != null -> mutateLegacy { it.copy(iconName = "bolt") }
            card != null -> mutateCard { it.copy(iconUri = "") }
            else -> actions?.updateAppAppearance(packageName, iconUri = "") == true
        }
    }
    Box(modifier.semantics(mergeDescendants = true) {
        contentDescription = label
        if (effectiveEnabled) onLongClick(label = "打开应用或快捷方式菜单") { expanded = true; true }
    }.cardLongPressToEdit(packageName to label, effectiveEnabled && (folderInteraction == null || locked)) { expanded = true }
        .clickable(enabled = effectiveEnabled, onClick = onClick)) {
        content()
        val openCardOrApp: () -> Unit = {
            expanded = false
            if (card?.type == ComponentType.APP_ICON && card.appLaunchMode == AppLaunchMode.FLOATING) {
                com.example.globalminusone.system.AppAndIntentLauncher.launchApp(context, packageName)
                if (liveState?.autoCloseOnWidgetClick == true) closePanel?.invoke()
            } else onClick()
        }
        val openIconPicker: () -> Unit = {
            if (legacyAction != null) subView = "legacy-icon" else {
                expanded = false
                if (card != null) { folderReturn?.clear(); PanelFileBrowser.requestComponentIcon(context, env!!.pageId, card.id) }
                else if (packageName.isNotBlank()) { folderReturn?.clear(); PanelFileBrowser.requestAppIcon(context, packageName) }
            }
        }
        val primaryTiles = listOfNotNull(
            when {
                isPopOutLauncherIcon -> AppContextSheetAction("展开", Icons.Rounded.OpenInNew, true) { openCardOrApp() }
                openEmbedded != null && packageName.isNotBlank() -> AppContextSheetAction(
                    "小窗", Icons.Rounded.OpenInNew, embeddedComponent != null
                ) {
                    expanded = false; embeddedComponent?.let { openEmbedded(EmbeddedApplicationTarget(it, label)) }
                }
                else -> AppContextSheetAction("打开", Icons.Rounded.OpenInNew, true) { openCardOrApp() }
            },
            if (card != null && isAppContextMenuCardType(card.type)) {
                AppContextSheetAction("属性", Icons.Rounded.Tune, !locked) { subView = "props" }
            } else onEdit?.let {
                AppContextSheetAction("属性", Icons.Rounded.Tune, !locked) { expanded = false; it() }
            },
            actions?.let { AppContextSheetAction("换图标", Icons.Rounded.Image, editable) { openIconPicker() } },
            actions?.let { AppContextSheetAction("调布局", Icons.Rounded.GridView, editable) {
                expanded = false
                val current = it.currentLayout
                val target = current.pages.firstOrNull { p -> p.id == env?.pageId }?.components?.findComponent(env?.item?.id.orEmpty())
                if (target != null && !current.layoutLocked) {
                    if (folderEdit != null) folderEdit() else it.setEditMode(true)
                    it.selectComponent(target.id)
                } else failed()
            } }
        )
        val launchModeGroup = if (card?.type == ComponentType.APP_ICON && actions != null) {
            listOf(
                AppContextSheetSegmentGroup(
                    title = "默认打开方式",
                    options = listOf(
                        AppContextSheetSegment("普通打开", card.appLaunchMode == AppLaunchMode.NORMAL) {
                            if (mutateCard { it.copy(appLaunchMode = AppLaunchMode.NORMAL) }) expanded = false else failed()
                        },
                        AppContextSheetSegment("小窗打开", card.appLaunchMode == AppLaunchMode.FLOATING) {
                            if (mutateCard { it.copy(appLaunchMode = AppLaunchMode.FLOATING) }) expanded = false else failed()
                        }
                    )
                )
            )
        } else emptyList()
        val secondaryActions = buildList {
            if (openEmbedded != null && packageName.isNotBlank() &&
                (card?.appLaunchMode == AppLaunchMode.FLOATING || embeddedComponent == null)
            ) {
                add(AppContextSheetAction("全屏打开", Icons.Rounded.OpenInNew) { openCardOrApp() })
            }
            if (actions != null) {
                if (card != null && card.type in POPOUT_CAPABLE_CARD_TYPES) {
                    add(AppContextSheetAction("弹窗样式", Icons.Rounded.Tune, editable) { expanded = false; dialog = "pod-style" })
                    val nextMode = if (isSingleIconLauncherItem(card)) {
                        LauncherCardPresentationMode.INLINE_CARD
                    } else LauncherCardPresentationMode.POPUP_ICON
                    val toggleText = if (nextMode == LauncherCardPresentationMode.POPUP_ICON) "切为图标" else "切为平铺"
                    add(AppContextSheetAction(toggleText, Icons.Rounded.SwapHoriz, editable) {
                        if (mutateCard { withCardPresentationMode(it, nextMode) }) expanded = false else failed()
                    })
                }
                add(AppContextSheetAction("重命名", Icons.Rounded.EditNote, editable) { subView = "rename" })
                if (showRestoreIcon) {
                    add(AppContextSheetAction("恢复图标", Icons.Rounded.RestartAlt, editable) {
                        if (restoreDefaultIcon()) expanded = false else failed()
                    })
                }
                if (showRestoreName) {
                    add(AppContextSheetAction("恢复原名", Icons.Rounded.RestartAlt, editable) {
                        if (restoreOriginalName()) expanded = false else failed()
                    })
                }
                add(AppContextSheetAction(if (card != null) "复制到" else "添加到", Icons.Rounded.ContentCopy, editable) {
                    subView = "copy"
                })
                if (card != null) add(AppContextSheetAction("移动到", Icons.Rounded.SwapHoriz, editable) {
                    subView = "move"
                })
            }
            if (packageName.isNotBlank()) {
                add(AppContextSheetAction("应用详情", Icons.Rounded.Info) {
                    expanded = false
                    try {
                        val uri = Uri.parse("package:$packageName")
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)
                        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        closePanel?.invoke()
                    } catch (_: Exception) {
                        Toast.makeText(context, "无法打开应用详情", Toast.LENGTH_SHORT).show()
                    }
                })
            }
        }
        val canUninstall = applicationInfo != null && packageName != context.packageName &&
            applicationInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
        val destructiveActions = buildList {
            if (actions != null && (card != null || legacyAction != null)) {
                add(AppContextSheetAction("移除卡片", Icons.Rounded.DeleteOutline, editable, destructive = true) {
                    subView = "remove"
                })
            }
            if (canUninstall) {
                add(AppContextSheetAction("卸载应用", Icons.Rounded.Delete, true, destructive = true) {
                    subView = "uninstall"
                })
            }
        }
        val subtitleLabel = when {
            embeddedComponent != null -> "支持面板小窗"
            card != null -> card.type.label
            packageName.isNotBlank() -> "应用"
            else -> editLabel
        }
        val canCheckEmbedded = openEmbedded != null && packageName.isNotBlank() && !targets.resolving
        val unavailableNote = if (canCheckEmbedded && embeddedComponent == null && targets.launch != null) {
            "小窗暂不可用：${targets.embeddedReason ?: "此应用不支持"}"
        } else null
        val pageLayoutType = actions?.currentLayout?.pages?.firstOrNull { it.id == env?.pageId }?.layoutType
        val sheetModel = buildAppContextSubViewModel(InlineSubViewRequest(
            subView = subView, label = label, subtitle = subtitleLabel, card = card,
            legacyAction = legacyAction, packageName = packageName,
            showRestoreIcon = showRestoreIcon, showRestoreName = showRestoreName,
            pageLayoutType = pageLayoutType, editable = editable, actions = actions,
            pageId = env?.pageId, containerId = env?.item?.id.orEmpty(),
            propsCallbacks = InlinePropsCallbacks(
                onSaveRename = { if (saveRename(it)) subView = "" else failed() },
                onRestoreName = { if (restoreOriginalName()) subView = "" else failed() },
                onSaveIntentUri = { uri -> if (mutateCard { it.copy(intentUri = uri) }) subView = "" else failed() },
                onSelectLaunchMode = { mode -> if (!mutateCard { it.copy(appLaunchMode = mode) }) failed() },
                onSelectGridSpan = { sx, sy -> if (!mutateCard { applyGridSpanUpdate(it, sx, sy) }) failed() },
                onPickIcon = openIconPicker,
                onRestoreIcon = { if (!restoreDefaultIcon()) failed() },
                onOpenAdvanced = onEdit?.let { cb -> { subView = ""; expanded = false; cb() } }
            ),
            onSaveRename = { if (saveRename(it)) { subView = ""; expanded = false } else failed() },
            onRestoreName = { if (restoreOriginalName()) { subView = ""; expanded = false } else failed() },
            onSelectLegacyIcon = { key ->
                if (mutateLegacy { it.copy(iconName = "custom:$key") }) { subView = ""; expanded = false } else failed()
            },
            onConfirmTransfer = { targetPageId, containerId ->
                val saved = if (actions == null || env == null) false
                else if (card != null) actions.transferComponent(env.pageId, card.id, targetPageId, containerId, subView != "move")
                else {
                    val appOv = actions.currentAppearanceOverrides[packageName]
                    val created = if (legacyAction != null) ComponentItem(
                        type = ComponentType.CUSTOM_SHORTCUT, title = legacyAction.title,
                        packageName = legacyAction.packageName, intentUri = legacyAction.intentUri, iconName = legacyAction.iconName
                    ) else ComponentItem(
                        type = ComponentType.APP_ICON, title = appOv?.displayName?.takeIf { it.isNotBlank() } ?: label,
                        packageName = packageName, iconUri = appOv?.iconUri.orEmpty()
                    )
                    actions.placeMenuComponent(targetPageId, containerId, created)
                }
                if (saved) { Toast.makeText(context, "已保存到所选位置", Toast.LENGTH_SHORT).show(); subView = ""; expanded = false } else failed()
            },
            onConfirmRemove = {
                val st = actions?.currentLayout
                val idx = st?.pages?.indexOfFirst { it.id == env?.pageId } ?: -1
                val ok = when {
                    st == null || st.layoutLocked || idx < 0 -> false
                    legacyAction != null -> st.pages[idx].components.findComponent(env!!.item.id)
                        ?.containerActions?.any { it.id == legacyAction.id } == true &&
                        actions.removeActionFromContainer(idx, env.item.id, legacyAction.id)
                    card != null -> actions.removeComponent(idx, card.id)
                    else -> true
                }
                if (ok) { subView = ""; expanded = false } else failed()
            },
            onConfirmUninstall = {
                subView = ""; expanded = false
                try {
                    val info = context.packageManager.getApplicationInfo(packageName, 0)
                    check(info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0)
                    check(packageName != context.packageName); closePanel?.invoke()
                    val del = Intent(Intent.ACTION_DELETE, Uri.fromParts("package", packageName, null))
                    context.startActivity(del.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) { Toast.makeText(context, "无法卸载此应用", Toast.LENGTH_SHORT).show() }
            },
            onBack = { subView = "" }
        )) ?: AppContextSheetModel(
            title = label, subtitle = subtitleLabel, primaryTiles = primaryTiles,
            secondaryActions = secondaryActions, destructiveActions = destructiveActions,
            segmentedGroups = launchModeGroup, statusNote = unavailableNote
        )
        AppContextActionSheetHost(
            visible = expanded && effectiveEnabled && panelOpen,
            model = sheetModel,
            onDismiss = { expanded = false; heldMenu = false; subView = "" }
        )
    }
    if (dialog == "pod-style" && card != null) {
        FloatingPodStyleDialog(
            item = card,
            onDismiss = { dialog = "" },
            onSave = { updatedStyle ->
                val saved = mutateCard { withFloatingPodStyle(it, updatedStyle) }
                if (saved) dialog = "" else failed()
                saved
            }
        )
    }
}

@Composable
internal fun ComponentDestinationDialog(repository: MinusOneRepository, excludedSubtreeId: String?, title: String,
    onDismiss: () -> Unit, onSelect: (String, String?) -> Unit) {
    val (pages, layoutLocked) = repository.collectStateSlice { it.pages to it.advancedConfig.layoutLocked }.value
    PanelAlertDialog(onDismissRequest = onDismiss, title = { Text(title, fontWeight = FontWeight.Bold) }, text = {
        Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AppCardInlineDestinationBody(pages, layoutLocked, excludedSubtreeId, onSelect)
        }
    }, confirmButton = {}, dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}

@Composable
internal fun ContainerChildTile(action: QuickActionItem, isEditMode: Boolean, eyeCareActive: Boolean,
    modifier: Modifier, onClick: () -> Unit, onEdit: (() -> Unit)?) {
    val gridSpacing = LocalFolderGridSpacing.current
    AppContextMenuTarget(packageName = action.packageName, label = action.title, enabled = !isEditMode,
        onClick = onClick, modifier = modifier, onEdit = onEdit, editLabel = "编辑容器子项", legacyAction = action) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val measurer = rememberTextMeasurer()
            val widthPx = with(LocalDensity.current) { (maxWidth - 2.dp).coerceAtLeast(0.dp).toPx() }
            val labelFont = (11 downTo 9).firstOrNull { size ->
                measurer.measure(action.title, TextStyle(fontSize = size.sp), softWrap = false, maxLines = 1).size.width <= widthPx
            } ?: 9
            Column((if (gridSpacing != null) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
                .padding(vertical = gridSpacing?.paddingDp?.dp ?: 5.dp, horizontal = 1.dp),
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                RenderContainerActionIcon(action, eyeCareActive, Modifier.size(LocalFolderIconSizeDp.current?.dp ?: 38.dp))
                Spacer(Modifier.height(gridSpacing?.labelGapDp?.dp ?: 3.dp))
                Text(action.title, modifier = Modifier.semantics { contentDescription = action.title },
                    color = LocalCardColors.current.textPrimary, fontSize = labelFont.sp,
                    lineHeight = if (gridSpacing != null) 18.sp else androidx.compose.ui.unit.TextUnit.Unspecified,
                    maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
    }
}
