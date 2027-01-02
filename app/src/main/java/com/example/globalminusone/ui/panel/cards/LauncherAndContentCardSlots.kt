package com.example.globalminusone.ui.panel.cards

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import com.example.globalminusone.data.AppLaunchMode
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.QuickActionItem
import com.example.globalminusone.data.policy.FloatingPodHorizontalAnchor
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.panel.LocalPageViewportActive
import com.example.globalminusone.ui.panel.LocalPanelActions
import com.example.globalminusone.ui.panel.agent.AiAgentCardContent
import com.example.globalminusone.ui.panel.container.LocalInContainerChild
import com.example.globalminusone.ui.panel.customcard.CustomCardPanelSlot
import com.example.globalminusone.ui.panel.keyboard.AppKeyboardLauncherCard
import com.example.globalminusone.ui.panel.keyboard.FloatingPodKind
import com.example.globalminusone.ui.panel.keyboard.FunctionalCardPopOutWrapper
import com.example.globalminusone.ui.panel.tools.ClipboardQrCardContent
import com.example.globalminusone.ui.panel.tools.CountdownTimerCardContent
import com.example.globalminusone.ui.panel.tools.MediaControlCardContent
import com.example.globalminusone.ui.panel.tools.QuickCalculatorCardContent
import com.example.globalminusone.ui.panel.tools.TransferStashCardContent
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
internal fun RenderLauncherOrShortcutCardSlot(
    item: ComponentItem,
    repository: MinusOneRepository,
    context: Context,
    isEditMode: Boolean,
    onRequestClose: () -> Unit
) {
    val panelActions = LocalPanelActions.current
    val closeContainerPopup = LocalCloseContainerPopup.current
    when (item.type) {
        ComponentType.SHELL_COMMAND -> ShellCommandCard(item, enabled = !isEditMode)
        ComponentType.CUSTOM_SHORTCUT, ComponentType.STATIC_SHORTCUT ->
            ShortcutCardSlot(item, repository, context, isEditMode, onRequestClose)
        ComponentType.APP_ICON ->
            AppIconCardSlot(item, repository, context, isEditMode, onRequestClose)
        ComponentType.APP_DRAWER_CARD ->
            AppDrawerCardSlot(item, repository, isEditMode, onRequestClose)
        ComponentType.APP_KEYBOARD_LAUNCHER -> AppKeyboardLauncherCard(
            item = item,
            isEditMode = isEditMode,
            onRequestClose = {
                if (repository.state.value.advancedConfig.autoCloseOnWidgetClick) onRequestClose()
            }
        )
        ComponentType.RECENT_APPS_CARD ->
            RecentAppsCardSlot(item, repository, isEditMode, onRequestClose)
        ComponentType.FILE_SHORTCUT -> CustomShortcutComponent(
            item = item,
            enabled = !isEditMode,
            fallbackIcon = Icons.Rounded.Folder,
            onClick = { closeContainerPopup(); panelActions.openFileShortcut(item) }
        )
        ComponentType.WEBSITE_LINK -> CustomShortcutComponent(
            item = item,
            enabled = !isEditMode,
            fallbackIcon = Icons.Language,
            onClick = { closeContainerPopup(); panelActions.openBrowserUrl(item.intentUri) }
        )
        ComponentType.SUB_PANEL_ENTRY -> SubPanelEntryCardSlot(item, isEditMode, closeContainerPopup)
        ComponentType.FILE_BROWSER -> FileBrowserTileSlot(isEditMode, closeContainerPopup)
        else -> Unit
    }
}

@Composable
private fun ShortcutCardSlot(
    item: ComponentItem,
    repository: MinusOneRepository,
    context: Context,
    isEditMode: Boolean,
    onRequestClose: () -> Unit
) {
    CustomShortcutComponent(
        item = item,
        onClick = {
            if (isEditMode) return@CustomShortcutComponent
            AppAndIntentLauncher.launchQuickAction(
                context,
                QuickActionItem(
                    title = item.title,
                    subtitle = item.subtitle,
                    iconName = item.iconName,
                    colorHex = String.format(Locale.ROOT, "#%06X", (0xFFFFFF and item.colorHex.toInt())),
                    intentUri = item.intentUri,
                    packageName = item.packageName
                )
            )
            if (repository.state.value.advancedConfig.autoCloseOnWidgetClick) onRequestClose()
        }
    )
}

@Composable
private fun AppIconCardSlot(
    item: ComponentItem,
    repository: MinusOneRepository,
    context: Context,
    isEditMode: Boolean,
    onRequestClose: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val openEmbeddedApplication = LocalPanelActions.current.openEmbeddedApplication
    AppIconComponent(
        packageName = item.packageName,
        title = item.title,
        onClick = {
            if (isEditMode) return@AppIconComponent
            if (item.appLaunchMode == AppLaunchMode.FLOATING) {
                scope.launch {
                    val (target, reason) = resolveFloatingApplicationResult(context, item.packageName, item.title)
                    if (target != null && openEmbeddedApplication != null) {
                        openEmbeddedApplication(target)
                    } else {
                        Toast.makeText(
                            context,
                            "无法以小窗打开此应用：${reason ?: "不支持独立小窗"}，未启动普通窗口",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            } else {
                AppAndIntentLauncher.launchApp(context, item.packageName)
                if (repository.state.value.advancedConfig.autoCloseOnWidgetClick) onRequestClose()
            }
        }
    )
}

@Composable
private fun FileBrowserTileSlot(isEditMode: Boolean, closeContainerPopup: () -> Unit) {
    val openFiles = LocalPanelActions.current.openFileBrowser
    SwitchTileComponent(
        title = "文件浏览",
        icon = Icons.Rounded.Folder,
        subtitle = "手机存储与已授权目录",
        enabled = !isEditMode && openFiles != null,
        onClick = { closeContainerPopup(); openFiles?.invoke() }
    )
}

@Composable
private fun AppDrawerCardSlot(
    item: ComponentItem,
    repository: MinusOneRepository,
    isEditMode: Boolean,
    onRequestClose: () -> Unit
) {
    val autoClose by repository.collectStateSlice("auto_close") { it.advancedConfig.autoCloseOnWidgetClick }
    AppDrawerComponent(
        item = item,
        isEditMode = isEditMode,
        onRequestClose = onRequestClose,
        autoCloseOnWidgetClick = autoClose
    )
}

@Composable
private fun RecentAppsCardSlot(
    item: ComponentItem,
    repository: MinusOneRepository,
    isEditMode: Boolean,
    onRequestClose: () -> Unit
) {
    FunctionalCardPopOutWrapper(
        item = item,
        podKind = FloatingPodKind.RECENT_APPS,
        defaultTitle = "最近运行",
        icon = Icons.Rounded.History,
        isEditMode = isEditMode,
        horizontalAnchor = FloatingPodHorizontalAnchor.DOCK_ACTIVE_SIDE,
        podWidthDp = 312f,
        podHeightDp = 300f,
        showHeader = true,
        inlineContent = {
            RecentAppsComponent(
                isEditMode = isEditMode,
                onRequestClose = onRequestClose,
                onAppLaunchClose = {
                    if (repository.state.value.advancedConfig.autoCloseOnWidgetClick) onRequestClose()
                }
            )
        },
        podContent = { dismiss ->
            RecentAppsComponent(
                isEditMode = false,
                onRequestClose = {
                    dismiss()
                    onRequestClose()
                },
                onAppLaunchClose = {
                    dismiss()
                    if (repository.state.value.advancedConfig.autoCloseOnWidgetClick) onRequestClose()
                }
            )
        }
    )
}

@Composable
private fun SubPanelEntryCardSlot(
    item: ComponentItem,
    isEditMode: Boolean,
    closeContainerPopup: () -> Unit
) {
    val openSubPanel = LocalPanelActions.current.openSubPanel
    val entryCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Box(Modifier.fillMaxSize().onGloballyPositioned { entryCoords[0] = it }) {
        CustomShortcutComponent(
            item = item,
            enabled = !isEditMode,
            fallbackIcon = Icons.Rounded.Layers,
            onClick = {
                closeContainerPopup()
                if (item.subPanelId.isNotBlank()) {
                    openSubPanel(item.subPanelId, entryCoords[0]?.takeIf { it.isAttached }?.boundsInWindow())
                }
            }
        )
    }
}

@Composable
internal fun RenderContentMediaOrToolCardSlot(
    item: ComponentItem,
    pageIndex: Int,
    repository: MinusOneRepository,
    capabilities: CardRuntimeCapabilities,
    isEditMode: Boolean,
    onWidgetMenuTrigger: () -> Unit,
    onOpenPhotoCubePicker: () -> Unit
) {
    val context = LocalContext.current
    val sourcePageId by repository.collectStateSlice(key = pageIndex to item.id) { state ->
        resolveSourcePageId(state.pages, pageIndex, item.id)
    }
    val saveComponentText: (String) -> Unit = { nextText ->
        val targetPage = resolveTargetPageIndex(repository.state.value.pages, sourcePageId)
        val saved = targetPage >= 0 && repository.updateComponentText(targetPage, item.id, nextText)
        if (!saved) {
            android.widget.Toast.makeText(context, "内容未保存，布局可能已锁定或卡片已变化", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    when (item.type) {
        ComponentType.APP_WIDGET -> AppWidgetCardSlot(
            item = item,
            repository = repository,
            factory = capabilities.widgetFactory,
            isEditMode = isEditMode,
            onWidgetMenuTrigger = onWidgetMenuTrigger
        )
        ComponentType.HITOKOTO_CARD -> HitokotoCardSlot(
            item = item,
            repository = repository,
            isEditMode = isEditMode
        )
        ComponentType.NOTE_CARD -> FunctionalCardPopOutWrapper(
            item = item,
            podKind = FloatingPodKind.NOTE,
            defaultTitle = "便签",
            icon = Icons.Rounded.EditNote,
            isEditMode = isEditMode,
            horizontalAnchor = FloatingPodHorizontalAnchor.DOCK_ACTIVE_SIDE,
            podWidthDp = 312f,
            podHeightDp = 260f,
            showHeader = true,
            inlineContent = { NoteCardContent(item, saveComponentText) },
            podContent = { NoteCardContent(item, saveComponentText) }
        )
        ComponentType.TEXT_LABEL -> TextLabelCardContent(item, saveComponentText)
        ComponentType.CLIPBOARD_CARD -> ClipboardCardSlot(
            item = item,
            repository = repository,
            historyActions = capabilities.clipboardHistoryActions,
            clipboardAccess = capabilities.clipboardTextAccess,
            isEditMode = isEditMode
        )
        ComponentType.SINGLE_IMAGE -> SingleImageCardSlot(
            item = item,
            repository = repository,
            isEditMode = isEditMode
        )
        ComponentType.PHOTO_CUBE -> PhotoCubeCardSlot(
            item = item,
            pageIndex = pageIndex,
            repository = repository,
            isEditMode = isEditMode,
            onOpenPicker = onOpenPhotoCubePicker
        )
        ComponentType.CALCULATOR_CARD,
        ComponentType.COUNTDOWN_CARD,
        ComponentType.QR_CODE_CARD,
        ComponentType.TRANSFER_STASH_CARD,
        ComponentType.MEDIA_CONTROL_CARD -> Stage3ToolCardPopOut(
            item = item,
            isEditMode = isEditMode,
            repository = repository,
            clipboardAccess = capabilities.clipboardTextAccess
        )
        ComponentType.CUSTOM_CARD -> CustomCardPanelSlot(
            item = item,
            isEditMode = isEditMode,
            repository = repository
        )
        ComponentType.AI_AGENT_CARD -> AiAgentCardSlot(
            item = item,
            repository = repository,
            isEditMode = isEditMode
        )
        else -> Unit
    }
}

@Composable
private fun AppWidgetCardSlot(
    item: ComponentItem,
    repository: MinusOneRepository,
    factory: WidgetCardViewFactory,
    isEditMode: Boolean,
    onWidgetMenuTrigger: () -> Unit
) {
    val widgetSafeMode by repository.collectStateSlice("widget_safe") { it.advancedConfig.widgetSafeMode }
    val insideContainerChild = LocalInContainerChild.current
    val onWidgetLongPressEdit: (() -> Unit)? = if (!isEditMode && !LocalLayoutLocked.current && !insideContainerChild) {
        onWidgetMenuTrigger
    } else {
        null
    }
    FunctionalCardPopOutWrapper(
        item = item,
        podKind = FloatingPodKind.APP_WIDGET,
        defaultTitle = item.title.ifBlank { "小部件" },
        icon = Icons.Rounded.Widgets,
        isEditMode = isEditMode,
        horizontalAnchor = FloatingPodHorizontalAnchor.DOCK_ACTIVE_SIDE,
        podWidthDp = 312f,
        podHeightDp = 220f,
        showHeader = true,
        compactWidthThresholdDp = 0f,
        compactHeightThresholdDp = 0f,
        inlineContent = {
            AppWidgetCardContent(
                item = item,
                factory = factory,
                widgetSafeMode = widgetSafeMode,
                onLongPressEdit = onWidgetLongPressEdit
            )
        },
        podContent = {
            AppWidgetCardContent(
                item = item,
                factory = factory,
                widgetSafeMode = widgetSafeMode
            )
        }
    )
}

@Composable
private fun HitokotoCardSlot(
    item: ComponentItem,
    repository: MinusOneRepository,
    isEditMode: Boolean
) {
    val context = LocalContext.current
    val customMotto by repository.collectStateSlice("hitokoto_motto") { it.appearanceConfig.customMotto }
    val onSaveMotto: (String) -> Unit = { next ->
        val saved = repository.updateAppearanceConfig { it.copy(customMotto = next) }
        if (!saved) {
            android.widget.Toast.makeText(context, "一言未保存，请重试", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    FunctionalCardPopOutWrapper(
        item = item,
        podKind = FloatingPodKind.HITOKOTO,
        defaultTitle = "一言",
        icon = Icons.Rounded.FormatQuote,
        isEditMode = isEditMode,
        horizontalAnchor = FloatingPodHorizontalAnchor.DOCK_ACTIVE_SIDE,
        podWidthDp = 300f,
        podHeightDp = 180f,
        showHeader = true,
        compactWidthThresholdDp = 0f,
        compactHeightThresholdDp = 0f,
        inlineContent = { HitokotoCardContent(customMotto, { repository.isPanelExpanded }, onSaveMotto) },
        podContent = { HitokotoCardContent(customMotto, { repository.isPanelExpanded }, onSaveMotto) }
    )
}

@Composable
private fun ClipboardCardSlot(
    item: ComponentItem,
    repository: MinusOneRepository,
    historyActions: ClipboardHistoryActions,
    clipboardAccess: ClipboardTextAccess,
    isEditMode: Boolean
) {
    val clipboardHistory by repository.collectStateSlice("clipboard_history") { it.clipboardHistory }
    FunctionalCardPopOutWrapper(
        item = item,
        podKind = FloatingPodKind.CLIPBOARD,
        defaultTitle = "剪贴板",
        icon = Icons.Rounded.ContentPaste,
        isEditMode = isEditMode,
        horizontalAnchor = FloatingPodHorizontalAnchor.DOCK_ACTIVE_SIDE,
        podWidthDp = 312f,
        podHeightDp = 290f,
        showHeader = true,
        inlineContent = { ClipboardCardContent(clipboardHistory, historyActions, clipboardAccess) },
        podContent = { ClipboardCardContent(clipboardHistory, historyActions, clipboardAccess) }
    )
}

@Composable
private fun SingleImageCardSlot(
    item: ComponentItem,
    repository: MinusOneRepository,
    isEditMode: Boolean
) {
    val selectImage = LocalPanelActions.current.selectImage
    FunctionalCardPopOutWrapper(
        item = item,
        podKind = FloatingPodKind.SINGLE_IMAGE,
        defaultTitle = "图片",
        icon = Icons.Rounded.Image,
        isEditMode = isEditMode,
        horizontalAnchor = FloatingPodHorizontalAnchor.DOCK_ACTIVE_SIDE,
        podWidthDp = 240f,
        podHeightDp = 240f,
        showHeader = true,
        compactWidthThresholdDp = 0f,
        compactHeightThresholdDp = 0f,
        inlineContent = { SingleImageCardContent(item, { selectImage(item) }) { repository.imageAccessRevisions } },
        podContent = { SingleImageCardContent(item, { selectImage(item) }) { repository.imageAccessRevisions } }
    )
}

@Composable
private fun PhotoCubeCardSlot(
    item: ComponentItem,
    pageIndex: Int,
    repository: MinusOneRepository,
    isEditMode: Boolean,
    onOpenPicker: () -> Unit
) {
    val panelVisible by repository.isPanelExpanded.collectAsState()
    val visible = panelVisible && LocalPageViewportActive.current
    val sourcePageId by repository.collectStateSlice(key = pageIndex to item.id) { state ->
        resolveSourcePageId(state.pages, pageIndex, item.id)
    }
    val onIntervalChange: (Int) -> Boolean = { seconds ->
        val targetPage = resolveTargetPageIndex(repository.state.value.pages, sourcePageId)
        if (targetPage >= 0) {
            repository.updateComponent(targetPage, item.id) {
                it.copy(photoCubeIntervalSeconds = seconds.coerceIn(2, 60))
            }
        } else {
            false
        }
    }
    FunctionalCardPopOutWrapper(
        item = item,
        podKind = FloatingPodKind.PHOTO_CUBE,
        defaultTitle = "魔方相册",
        icon = Icons.Rounded.PhotoLibrary,
        isEditMode = isEditMode,
        horizontalAnchor = FloatingPodHorizontalAnchor.DOCK_ACTIVE_SIDE,
        podWidthDp = 240f,
        podHeightDp = 240f,
        showHeader = true,
        compactWidthThresholdDp = 0f,
        compactHeightThresholdDp = 0f,
        inlineContent = {
            PhotoCubeCard(
                item = item,
                active = visible,
                playing = visible && !isEditMode,
                isEditMode = isEditMode,
                onChoose = onOpenPicker,
                onIntervalChange = onIntervalChange
            )
        },
        podContent = {
            PhotoCubeCard(
                item = item,
                active = true,
                playing = true,
                isEditMode = false,
                onChoose = onOpenPicker,
                onIntervalChange = onIntervalChange
            )
        }
    )
}

@Composable
private fun AiAgentCardSlot(
    item: ComponentItem,
    repository: MinusOneRepository,
    isEditMode: Boolean
) {
    val fallbackSaConfig by repository.collectStateSlice("ai_agent_sa") {
        it.advancedConfig.screenAssistantConfig
    }
    AiAgentCardContent(
        item = item,
        fallbackSaConfig = fallbackSaConfig,
        isEditMode = isEditMode
    )
}

@Composable
private fun Stage3ToolCardPopOut(
    item: ComponentItem,
    isEditMode: Boolean,
    repository: MinusOneRepository,
    clipboardAccess: ClipboardTextAccess
) {
    val anchor = FloatingPodHorizontalAnchor.DOCK_ACTIVE_SIDE
    when (item.type) {
        ComponentType.CALCULATOR_CARD -> FunctionalCardPopOutWrapper(
            item = item, podKind = FloatingPodKind.CALCULATOR, defaultTitle = "计算器",
            icon = Icons.Rounded.Calculate, isEditMode = isEditMode, horizontalAnchor = anchor,
            podWidthDp = 280f, podHeightDp = 310f, showHeader = true,
            inlineContent = { QuickCalculatorCardContent() },
            podContent = { QuickCalculatorCardContent() }
        )
        ComponentType.COUNTDOWN_CARD -> FunctionalCardPopOutWrapper(
            item = item, podKind = FloatingPodKind.COUNTDOWN, defaultTitle = "倒计时",
            icon = Icons.Rounded.AccessTime, isEditMode = isEditMode, horizontalAnchor = anchor,
            podWidthDp = 300f, podHeightDp = 175f, showHeader = true,
            inlineContent = { CountdownTimerCardContent(expandedState = { repository.isPanelExpanded }) },
            podContent = { CountdownTimerCardContent() }
        )
        ComponentType.QR_CODE_CARD -> QrCodeCardSlot(
            item = item,
            repository = repository,
            clipboardAccess = clipboardAccess,
            isEditMode = isEditMode
        )
        ComponentType.TRANSFER_STASH_CARD -> FunctionalCardPopOutWrapper(
            item = item, podKind = FloatingPodKind.TRANSFER_STASH, defaultTitle = "中转站",
            icon = Icons.Rounded.SwapHoriz, isEditMode = isEditMode, horizontalAnchor = anchor,
            podWidthDp = 312f, podHeightDp = 280f, showHeader = true,
            inlineContent = { TransferStashCardContent(clipboardAccess) },
            podContent = { TransferStashCardContent(clipboardAccess) }
        )
        ComponentType.MEDIA_CONTROL_CARD -> {
            val panelExpanded = { repository.isPanelExpanded }
            FunctionalCardPopOutWrapper(
                item = item, podKind = FloatingPodKind.MEDIA_CONTROL, defaultTitle = "媒体播控",
                icon = Icons.Rounded.PlayArrow, isEditMode = isEditMode, horizontalAnchor = anchor,
                podWidthDp = 300f, podHeightDp = 172f, showHeader = true,
                inlineContent = { MediaControlCardContent(panelExpanded) },
                podContent = { MediaControlCardContent(panelExpanded) }
            )
        }
        else -> Unit
    }
}

@Composable
private fun QrCodeCardSlot(
    item: ComponentItem,
    repository: MinusOneRepository,
    clipboardAccess: ClipboardTextAccess,
    isEditMode: Boolean
) {
    val clipboardHistory by repository.collectStateSlice("qr_clipboard") { it.clipboardHistory }
    FunctionalCardPopOutWrapper(
        item = item,
        podKind = FloatingPodKind.QR_CODE,
        defaultTitle = "二维码",
        icon = Icons.Rounded.QrCodeScanner,
        isEditMode = isEditMode,
        horizontalAnchor = FloatingPodHorizontalAnchor.DOCK_ACTIVE_SIDE,
        podWidthDp = 260f,
        podHeightDp = 290f,
        showHeader = true,
        inlineContent = { ClipboardQrCardContent(clipboardHistory, clipboardAccess) },
        podContent = { ClipboardQrCardContent(clipboardHistory, clipboardAccess) }
    )
}

@Composable
fun AppDrawerComponent(
    onRequestClose: () -> Unit,
    item: ComponentItem? = null,
    isEditMode: Boolean = LocalIsEditMode.current,
    autoCloseOnWidgetClick: Boolean = true
) {
    val closeOnAppLaunch: () -> Unit = { if (autoCloseOnWidgetClick) onRequestClose() }
    if (item == null) {
        IndexedAppDrawer(isEditMode, closeOnAppLaunch)
        return
    }
    FunctionalCardPopOutWrapper(
        item = item,
        podKind = FloatingPodKind.APP_DRAWER,
        defaultTitle = "应用抽屉",
        icon = Icons.Rounded.Apps,
        isEditMode = isEditMode,
        horizontalAnchor = FloatingPodHorizontalAnchor.DOCK_ACTIVE_SIDE,
        podWidthDp = -1f,
        podHeightDp = -1f,
        showHeader = true,
        autoPopInsideContainer = true,
        inlineContent = { IndexedAppDrawer(isEditMode, closeOnAppLaunch) },
        podContent = { dismiss ->
            IndexedAppDrawer(
                isEditMode = false,
                onRequestClose = {
                    dismiss()
                    if (autoCloseOnWidgetClick) onRequestClose()
                }
            )
        }
    )
}

@Composable
fun RecentAppsComponent(
    onRequestClose: () -> Unit,
    isEditMode: Boolean = LocalIsEditMode.current,
    onAppLaunchClose: () -> Unit = onRequestClose
) {
    RealRecentApps(isEditMode, onRequestClose, onAppLaunchClose)
}
