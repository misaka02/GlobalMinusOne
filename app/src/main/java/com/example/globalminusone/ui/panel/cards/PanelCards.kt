package com.example.globalminusone.ui.panel.cards

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.example.globalminusone.core.ports.PhotoCubePickerRequest
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.operations.findComponent
import com.example.globalminusone.data.policy.containerEditingMode
import com.example.globalminusone.service.WidgetHostManager
import com.example.globalminusone.system.SystemController
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.panel.LocalPanelActions
import com.example.globalminusone.ui.panel.container.ContainerBoxContent
import com.example.globalminusone.ui.panel.container.LocalFolderEditAction
import com.example.globalminusone.ui.panel.container.LocalFolderEditing
import com.example.globalminusone.ui.panel.container.LocalFolderOpenProperties
import com.example.globalminusone.ui.panel.container.NestedContainerContent
import com.example.globalminusone.ui.shared.activityEntryRequestsOrNull

private val LAUNCHER_AND_SHORTCUT_CARD_TYPES = setOf(
    ComponentType.SHELL_COMMAND,
    ComponentType.CUSTOM_SHORTCUT,
    ComponentType.STATIC_SHORTCUT,
    ComponentType.APP_ICON,
    ComponentType.APP_DRAWER_CARD,
    ComponentType.APP_KEYBOARD_LAUNCHER,
    ComponentType.RECENT_APPS_CARD,
    ComponentType.FILE_SHORTCUT,
    ComponentType.WEBSITE_LINK,
    ComponentType.SUB_PANEL_ENTRY,
    ComponentType.FILE_BROWSER
)

private val CONTENT_MEDIA_AND_TOOL_CARD_TYPES = setOf(
    ComponentType.APP_WIDGET,
    ComponentType.HITOKOTO_CARD,
    ComponentType.NOTE_CARD,
    ComponentType.TEXT_LABEL,
    ComponentType.CLIPBOARD_CARD,
    ComponentType.SINGLE_IMAGE,
    ComponentType.PHOTO_CUBE,
    ComponentType.CALCULATOR_CARD,
    ComponentType.COUNTDOWN_CARD,
    ComponentType.QR_CODE_CARD,
    ComponentType.TRANSFER_STASH_CARD,
    ComponentType.MEDIA_CONTROL_CARD,
    ComponentType.CUSTOM_CARD,
    ComponentType.AI_AGENT_CARD
)

/**
 * Top-level card renderer entry point: wraps each component with [ComponentWrapperContent] and
 * routes to isolated domain card slots so high-frequency state streams only recompose leaf cards.
 */
@Composable
fun RenderComponentItem(
    item: ComponentItem,
    pageIndex: Int,
    repository: MinusOneRepository,
    systemController: SystemController,
    widgetHostManager: WidgetHostManager,
    isEditMode: Boolean,
    isSelected: Boolean,
    onBrightnessAdjusting: (Boolean) -> Unit,
    onRequestClose: () -> Unit,
    onOpenMainApp: () -> Unit,
    onOpenEditDialog: (ComponentItem) -> Unit,
    onOpenBottomNineKeyBar: () -> Unit,
    onOpenAddComponent: () -> Unit
) {
    val context = LocalContext.current
    val capabilities = LocalCardRuntimeCapabilities.current
        ?: rememberCardRuntimeCapabilities(repository, systemController, widgetHostManager, context)
    val closeContainerPopup = LocalCloseContainerPopup.current
    val folderEdit = LocalFolderEditAction.current
    val folderProperties = LocalFolderOpenProperties.current
    var widgetMenuTrigger by remember(item.id) { mutableIntStateOf(0) }

    ComponentWrapperContent(
        item = item,
        pageIndex = pageIndex,
        layoutActions = capabilities.layoutActions,
        menuActions = capabilities.menuActions,
        destinationPicker = capabilities.destinationPicker,
        isEditMode = isEditMode,
        onOpenEditDialog = { selected ->
            if (folderProperties != null) {
                folderProperties(selected)
            } else {
                if (folderEdit == null) closeContainerPopup()
                onOpenEditDialog(selected)
            }
        },
        externalMenuTrigger = widgetMenuTrigger
    ) {
        when (item.type) {
            ComponentType.CONTAINER_BOX,
            ComponentType.FOLDER -> ContainerCardSlot(
                item = item,
                pageIndex = pageIndex,
                repository = repository,
                systemController = systemController,
                widgetHostManager = widgetHostManager,
                capabilities = capabilities,
                isEditMode = isEditMode,
                onBrightnessAdjusting = onBrightnessAdjusting,
                onRequestClose = onRequestClose,
                onOpenMainApp = onOpenMainApp,
                onOpenEditDialog = onOpenEditDialog,
                onOpenBottomNineKeyBar = onOpenBottomNineKeyBar
            )
            in LAUNCHER_AND_SHORTCUT_CARD_TYPES -> RenderLauncherOrShortcutCardSlot(
                item = item,
                repository = repository,
                context = context,
                isEditMode = isEditMode,
                onRequestClose = onRequestClose
            )
            in CONTENT_MEDIA_AND_TOOL_CARD_TYPES -> RenderContentMediaOrToolCardSlot(
                item = item,
                pageIndex = pageIndex,
                repository = repository,
                capabilities = capabilities,
                isEditMode = isEditMode,
                onWidgetMenuTrigger = { widgetMenuTrigger++ },
                onOpenPhotoCubePicker = {
                    val latest = repository.state.value
                    val page = latest.pages.firstOrNull { it.components.findComponent(item.id) != null }
                    if (page != null && !latest.advancedConfig.layoutLocked) {
                        context.activityEntryRequestsOrNull()?.openPhotoCubePicker(
                            PhotoCubePickerRequest(pageId = page.id, componentId = item.id)
                        )
                    }
                }
            )
            else -> RenderSystemOrStatusCardSlot(
                item = item,
                repository = repository,
                capabilities = capabilities,
                context = context,
                isEditMode = isEditMode,
                onBrightnessAdjusting = onBrightnessAdjusting,
                onRequestClose = onRequestClose,
                onOpenBottomNineKeyBar = onOpenBottomNineKeyBar
            )
        }
    }
}

@Composable
private fun ContainerCardSlot(
    item: ComponentItem,
    pageIndex: Int,
    repository: MinusOneRepository,
    systemController: SystemController,
    widgetHostManager: WidgetHostManager,
    capabilities: CardRuntimeCapabilities,
    isEditMode: Boolean,
    onBrightnessAdjusting: (Boolean) -> Unit,
    onRequestClose: () -> Unit,
    onOpenMainApp: () -> Unit,
    onOpenEditDialog: (ComponentItem) -> Unit,
    onOpenBottomNineKeyBar: () -> Unit
) {
    val addToContainer = LocalPanelActions.current.addToContainer
    val layoutActions = capabilities.layoutActions
    val eyeCareEnabled = if (item.containerActions.isNotEmpty()) {
        repository.collectStateSlice("eye_care") { it.advancedConfig.eyeProtectionEnabled }.value
    } else {
        false
    }
    ContainerBoxContent(
        item = item,
        pageIndex = pageIndex,
        layoutActions = layoutActions,
        propertyEditors = capabilities.propertyEditors,
        destinationPicker = capabilities.destinationPicker,
        legacyActions = capabilities.legacyActions,
        eyeProtectionEnabled = eyeCareEnabled,
        isEditMode = isEditMode,
        onRequestClose = onRequestClose,
        onOpenMainApp = onOpenMainApp,
        nestedContent = { layoutSnapshot ->
            val liveSourcePageId = resolveSourcePageId(layoutSnapshot.pages, pageIndex, item.id)
            val livePageIndex = resolveLiveEffectivePageIndex(
                pages = layoutSnapshot.pages,
                sourcePageId = liveSourcePageId,
                fallbackPageIndex = pageIndex,
                componentId = item.id
            )
            NestedContainerContent(
                container = item,
                pageIndex = livePageIndex,
                state = layoutSnapshot,
                layoutActions = layoutActions,
                onOpenEditDialog = onOpenEditDialog,
                content = { child ->
                    RenderComponentItem(
                        item = child,
                        pageIndex = livePageIndex,
                        repository = repository,
                        systemController = systemController,
                        widgetHostManager = widgetHostManager,
                        isEditMode = containerEditingMode(
                            layoutSnapshot.editMode,
                            if (LocalFolderEditAction.current != null) LocalFolderEditing.current else null,
                            layoutSnapshot.layoutLocked
                        ),
                        isSelected = layoutSnapshot.selectedComponentId == child.id,
                        onBrightnessAdjusting = onBrightnessAdjusting,
                        onRequestClose = onRequestClose,
                        onOpenMainApp = onOpenMainApp,
                        onOpenEditDialog = onOpenEditDialog,
                        onOpenBottomNineKeyBar = onOpenBottomNineKeyBar,
                        onOpenAddComponent = { addToContainer?.invoke(item.id) }
                    )
                }
            )
        }
    )
}
