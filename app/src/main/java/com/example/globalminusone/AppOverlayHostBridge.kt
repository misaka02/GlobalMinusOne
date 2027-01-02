package com.example.globalminusone

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalFocusManager
import com.example.globalminusone.theme.GlobalMinusOneTheme
import com.example.globalminusone.browser.BrowserFileChooserBridge
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.core.back.OverlayBackRegistry
import com.example.globalminusone.core.ports.ActionPickerRequest
import com.example.globalminusone.core.ports.ActivityEntryRequests
import com.example.globalminusone.core.ports.FileAccessRequest
import com.example.globalminusone.core.ports.OverlayMountHandle
import com.example.globalminusone.core.ports.PhotoCubePickerRequest
import com.example.globalminusone.core.ports.WidgetPickerRequest
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.style.ThemeStyleResolver
import com.example.globalminusone.service.overlay.EXTRA_FORCE_SETTINGS
import com.example.globalminusone.service.overlay.EmbeddedAppPanelMountSpec
import com.example.globalminusone.service.overlay.OverlayHostBridge
import com.example.globalminusone.service.overlay.OverlayPanelMountSpec
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.panel.EmbeddedAppPanel
import com.example.globalminusone.ui.panel.LocalOverlayBackRegistry
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.MinusOneOverlayContainer
import com.example.globalminusone.ui.panel.cards.UserIconCache
import com.example.globalminusone.ui.panel.toPanelPalette
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Layer-5 composition-root implementation connecting `service/` host ports to `ui/panel/` and
 * root Activities without reverse compile-time imports inside lower layers.
 */
internal class AppOverlayHostBridge(
    private val appContext: Context,
    private val launchFileAccessSpec: ((FileAccessIntentSpec, Int) -> Boolean)? = null,
    private val launchWithBal: (Context, () -> Intent, Int, String?) -> Boolean = { ctx, buildIntent, requestCode, toast ->
        AppAndIntentLauncher.launchActivityWithBalFallback(ctx, buildIntent(), requestCode, toast)
    }
) : OverlayHostBridge, ActivityEntryRequests {

    override fun mountMainPanel(
        composeView: ComposeView,
        spec: OverlayPanelMountSpec,
        backRegistry: OverlayBackRegistry
    ): OverlayMountHandle {
        val disposed = AtomicBoolean(false)
        composeView.setContent {
            val focusManager = LocalFocusManager.current
            DisposableEffect(focusManager) {
                spec.onBindClearInputFocus { focusManager.clearFocus(force = true) }
                onDispose { spec.onBindClearInputFocus(null) }
            }
            CompositionLocalProvider(LocalOverlayBackRegistry provides backRegistry) {
                MinusOneOverlayContainer(
                    repository = spec.repository,
                    systemController = spec.systemController,
                    widgetHostManager = spec.widgetHostManager,
                    openProgressProvider = spec.openProgressProvider,
                    activeSide = spec.activeSideProvider(),
                    activeAnchor = spec.activeAnchorProvider(),
                    activeSession = spec.activeSessionProvider(),
                    onDragCloseProgress = spec.onDragCloseProgress,
                    onSettleDragClose = spec.onSettleDragClose,
                    openSessionToken = spec.openSessionTokenProvider(),
                    triggerZoneRequestToken = spec.triggerZoneRequestTokenProvider(),
                    triggerZoneTargetSpotId = spec.triggerZoneTargetSpotIdProvider(),
                    onConsumeTriggerZoneRequest = spec.onConsumeTriggerZoneRequest,
                    onOpenEmbeddedApplication = { target ->
                        spec.onOpenEmbeddedApplication(target.component, target.label)
                    },
                    onBrowserHostInputAllowed = spec.onBrowserHostInputAllowed,
                    onFloatingWorkspaceInputMode = spec.onFloatingWorkspaceInputMode,
                    onRequestClose = spec.onRequestClose,
                    onOpenMainApp = spec.onOpenMainApp,
                    onRequestBindWidget = { pageId, containerId, beforeId, targetGridCell ->
                        spec.onRequestBindWidget(
                            WidgetPickerRequest(
                                pageId = pageId,
                                containerId = containerId,
                                beforeComponentId = beforeId,
                                targetGridCol = targetGridCell?.first,
                                targetGridRow = targetGridCell?.second
                            )
                        )
                    }
                )
            }
        }
        return OverlayMountHandle {
            if (!disposed.compareAndSet(false, true)) return@OverlayMountHandle
            spec.onBindClearInputFocus(null)
        }
    }

    override fun mountEmbeddedAppPanel(
        composeView: ComposeView,
        spec: EmbeddedAppPanelMountSpec
    ): OverlayMountHandle {
        val disposed = AtomicBoolean(false)
        composeView.setContent {
            val themeConfig = spec.repository.collectStateSlice { it.themeConfig }.value
            val panelStyle = ThemeStyleResolver.resolvePanelStyle(themeConfig)
            val palette = panelStyle.toPanelPalette()
            SideEffect {
                spec.onPanelStyleChanged(panelStyle)
            }
            CompositionLocalProvider(LocalPanelPalette provides palette) {
                GlobalMinusOneTheme(darkTheme = palette.isDark) {
                    EmbeddedAppPanel(
                        component = spec.component,
                        minimized = spec.minimizedProvider(),
                        showBottomBackBar = false,
                        rootAuthorizer = spec.rootAuthorizer,
                        onNativeViewChanged = spec.onNativeViewChanged,
                        onConnectionChanged = spec.onConnectionChanged,
                        onHostInputAllowed = spec.onHostInputAllowed,
                        onExternalAuthorization = spec.onExternalAuthorization,
                        onBackHandlerChanged = spec.onBackHandlerChanged
                    )
                }
            }
        }
        return OverlayMountHandle {
            if (!disposed.compareAndSet(false, true)) return@OverlayMountHandle
            spec.onBackHandlerChanged(null)
        }
    }

    override suspend fun prewarmUserIcons(
        context: Context,
        uris: Collection<String>,
        revisions: Map<String, Long>
    ) {
        UserIconCache.prewarm(context.applicationContext ?: context, uris, revisions)
    }

    override fun createForceSettingsIntent(context: Context, openScreen: String?): Intent =
        Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_FORCE_SETTINGS, true)
            if (!openScreen.isNullOrBlank()) {
                putExtra("open_screen", openScreen)
            }
        }

    private fun launchHostActivity(
        requestCode: Int,
        category: RuntimeLogCategory,
        failureCode: String,
        failureToast: String? = null,
        buildIntent: () -> Intent
    ): Boolean = runCatchingCancellable {
        launchWithBal(appContext, buildIntent, requestCode, failureToast)
    }.fold(
        onSuccess = { launched ->
            if (!launched) {
                AppRuntimeLogStore.warn(category, failureCode, "BAL PendingIntent 与直接 startActivity 均拉起失败")
            }
            launched
        },
        onFailure = { failure ->
            AppRuntimeLogStore.warn(
                category,
                failureCode,
                "${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(120)}"
            )
            false
        }
    )

    override fun openMainSettings(openScreen: String?, forceSettings: Boolean): Boolean {
        val baseCode = if (forceSettings) 0x474D00 else 0x474D10
        val requestCode = when (openScreen) {
            "SCREEN_ASSISTANT" -> baseCode or 0x02
            null, "" -> baseCode
            else -> (baseCode or 0x01) or ((openScreen.hashCode() and 0xFF) shl 8)
        }
        val toast = if (forceSettings) {
            "无法从后台拉起设置，请从桌面长按应用图标选择“应用设置”或“OCR 与识屏”"
        } else {
            null
        }
        return launchHostActivity(
            requestCode = requestCode,
            category = RuntimeLogCategory.OVERLAY,
            failureCode = "MAIN_SETTINGS_LAUNCH_FAIL",
            failureToast = toast
        ) {
            Intent(appContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                if (forceSettings) putExtra(EXTRA_FORCE_SETTINGS, true)
                if (!openScreen.isNullOrBlank()) putExtra("open_screen", openScreen)
            }
        }
    }

    override fun requestBluetoothPermission(): Boolean = launchHostActivity(
        requestCode = 0x474D20,
        category = RuntimeLogCategory.PRIVILEGE,
        failureCode = "BT_PERMISSION_LAUNCH_FAIL"
    ) {
        Intent(appContext, MainActivity::class.java)
            .setAction(MainActivity.ACTION_REQUEST_BLUETOOTH_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    override fun openWidgetPicker(request: WidgetPickerRequest): Boolean = launchHostActivity(
        requestCode = 0x474D30,
        category = RuntimeLogCategory.OVERLAY,
        failureCode = "WIDGET_PICKER_LAUNCH_FAIL"
    ) {
        Intent(appContext, WidgetPickerActivity::class.java).apply {
            putExtra("target_page_id", request.pageId)
            putExtra("container_id", request.containerId)
            putExtra("before_component_id", request.beforeComponentId)
            if (request.targetGridCol != null && request.targetGridRow != null) {
                putExtra("target_grid_col", request.targetGridCol)
                putExtra("target_grid_row", request.targetGridRow)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        }
    }

    override fun openWidgetReconfigure(appWidgetId: Int): Boolean {
        if (appWidgetId <= 0) return false
        return launchHostActivity(
            requestCode = 0x474D31,
            category = RuntimeLogCategory.OVERLAY,
            failureCode = "WIDGET_RECONFIGURE_LAUNCH_FAIL",
            failureToast = "无法打开小部件配置页面"
        ) {
            WidgetPickerActivity.createReconfigureIntent(appContext, appWidgetId)
        }
    }

    override fun openPhotoCubePicker(request: PhotoCubePickerRequest): Boolean = launchHostActivity(
        requestCode = 0x474D40,
        category = RuntimeLogCategory.OVERLAY,
        failureCode = "PHOTO_CUBE_PICKER_LAUNCH_FAIL"
    ) {
        val targetCell = if (request.targetGridCol != null && request.targetGridRow != null) {
            request.targetGridCol to request.targetGridRow
        } else null
        PhotoCubePickerActivity.createIntent(
            context = appContext,
            pageId = request.pageId,
            componentId = request.componentId,
            containerId = request.containerId,
            beforeId = request.beforeComponentId,
            targetGridCell = targetCell
        )
    }

    override fun openActionPicker(request: ActionPickerRequest): Boolean = launchHostActivity(
        requestCode = 0x474D50,
        category = RuntimeLogCategory.OVERLAY,
        failureCode = "ACTION_PICKER_LAUNCH_FAIL"
    ) {
        request.toActionPickerIntent(appContext)
    }

    override fun openFileAccess(request: FileAccessRequest): Boolean {
        val requestCode = fileAccessRequestCode(request)
        val spec = buildFileAccessIntentSpec(request)
        val specLauncher = launchFileAccessSpec
        if (specLauncher != null) {
            return runCatchingCancellable { specLauncher(spec, requestCode) }.getOrDefault(false)
        }
        return launchHostActivity(
            requestCode = requestCode,
            category = RuntimeLogCategory.FILE,
            failureCode = "FILE_ACCESS_LAUNCH_FAIL",
            failureToast = null
        ) {
            buildFileAccessIntent(appContext, spec)
        }
    }
}

internal data class FileAccessIntentSpec(
    val action: String,
    val flags: Int,
    val extras: Map<String, Any?> = emptyMap()
)

private fun fileAccessRequestCode(request: FileAccessRequest): Int = when (request) {
    is FileAccessRequest.AddDirectory -> 0x474D60
    FileAccessRequest.AuthorizeSharedFiles -> 0x474D61
    is FileAccessRequest.PickComponentIcon -> 0x474D62
    is FileAccessRequest.PickAppIcon -> 0x474D63
    is FileAccessRequest.PickFileShortcut -> 0x474D64
    is FileAccessRequest.PickImageCard -> 0x474D65
    is FileAccessRequest.PickNoteMarkdown -> 0x474D66
    is FileAccessRequest.PickCustomCardFile -> 0x474D67
    FileAccessRequest.PickBackupPageFile -> 0x474D68
    is FileAccessRequest.PickBrowserUpload -> 0x474D69
    is FileAccessRequest.PickAiAttachment -> 0x474D6A
}

private fun filePlacementExtras(
    pageId: String?,
    componentId: String?,
    containerId: String?,
    beforeComponentId: String?,
    targetGridCol: Int?,
    targetGridRow: Int?
): Map<String, Any?> = buildMap {
    put(FileAccessActivity.EXTRA_PAGE_ID, pageId)
    if (componentId != null) put(FileAccessActivity.EXTRA_COMPONENT_ID, componentId)
    put("container_id", containerId)
    put("before_component_id", beforeComponentId)
    if (targetGridCol != null && targetGridRow != null) {
        put("target_grid_col", targetGridCol)
        put("target_grid_row", targetGridRow)
    }
}

private fun addDirectoryIntentSpec(
    request: FileAccessRequest.AddDirectory,
    pickerFlags: Int
): FileAccessIntentSpec = FileAccessIntentSpec(
    action = if (request.writable) {
        FileAccessActivity.ACTION_ADD_WRITABLE_DIRECTORY
    } else {
        FileAccessActivity.ACTION_ADD_DIRECTORY
    },
    flags = if (request.returnToSettings) Intent.FLAG_ACTIVITY_NEW_TASK else pickerFlags,
    extras = buildMap {
        if (request.returnToSettings) put(FileAccessActivity.EXTRA_RETURN_TO_SETTINGS, true)
        request.replaceUri?.let { put(FileAccessActivity.EXTRA_REPLACE_URI, it) }
    }
)

internal fun buildFileAccessIntentSpec(request: FileAccessRequest): FileAccessIntentSpec {
    val pickerFlags = Intent.FLAG_ACTIVITY_NEW_TASK or
        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
        Intent.FLAG_ACTIVITY_NO_ANIMATION
    return when (request) {
        is FileAccessRequest.AddDirectory -> addDirectoryIntentSpec(request, pickerFlags)
        FileAccessRequest.AuthorizeSharedFiles -> FileAccessIntentSpec(
            action = FileAccessActivity.ACTION_ALL_FILES,
            flags = pickerFlags
        )
        is FileAccessRequest.PickComponentIcon -> FileAccessIntentSpec(
            action = FileAccessActivity.ACTION_PICK_COMPONENT_ICON,
            flags = pickerFlags,
            extras = mapOf(
                FileAccessActivity.EXTRA_PAGE_ID to request.pageId,
                FileAccessActivity.EXTRA_COMPONENT_ID to request.componentId
            )
        )
        is FileAccessRequest.PickAppIcon -> FileAccessIntentSpec(
            action = FileAccessActivity.ACTION_PICK_APP_ICON,
            flags = pickerFlags,
            extras = mapOf(FileAccessActivity.EXTRA_ICON_PACKAGE to request.packageName)
        )
        is FileAccessRequest.PickFileShortcut -> FileAccessIntentSpec(
            action = FileAccessActivity.ACTION_PICK_FILE,
            flags = pickerFlags,
            extras = filePlacementExtras(
                request.pageId, request.componentId, request.containerId,
                request.beforeComponentId, request.targetGridCol, request.targetGridRow
            )
        )
        is FileAccessRequest.PickImageCard -> FileAccessIntentSpec(
            action = FileAccessActivity.ACTION_PICK_IMAGE,
            flags = pickerFlags,
            extras = filePlacementExtras(
                request.pageId, request.componentId, request.containerId,
                request.beforeComponentId, request.targetGridCol, request.targetGridRow
            )
        )
        is FileAccessRequest.PickNoteMarkdown -> FileAccessIntentSpec(
            action = if (request.pickDirectory) {
                FileAccessActivity.ACTION_PICK_NOTE_MARKDOWN_TREE
            } else {
                FileAccessActivity.ACTION_PICK_NOTE_MARKDOWN
            },
            flags = pickerFlags,
            extras = mapOf(
                FileAccessActivity.EXTRA_PAGE_ID to request.pageId,
                FileAccessActivity.EXTRA_COMPONENT_ID to request.componentId
            )
        )
        is FileAccessRequest.PickCustomCardFile -> FileAccessIntentSpec(
            action = FileAccessActivity.ACTION_PICK_CUSTOM_CARD_FILE,
            flags = pickerFlags,
            extras = filePlacementExtras(
                request.pageId, null, request.containerId,
                request.beforeComponentId, request.targetGridCol, request.targetGridRow
            )
        )
        FileAccessRequest.PickBackupPageFile -> FileAccessIntentSpec(
            action = FileAccessActivity.ACTION_PICK_BACKUP_PAGE_FILE,
            flags = pickerFlags
        )
        is FileAccessRequest.PickBrowserUpload -> FileAccessIntentSpec(
            action = FileAccessActivity.ACTION_PICK_BROWSER_UPLOAD,
            flags = Intent.FLAG_ACTIVITY_NEW_TASK,
            extras = mapOf(
                BrowserFileChooserBridge.EXTRA_REQUEST_ID to request.requestId,
                BrowserFileChooserBridge.EXTRA_ALLOW_MULTIPLE to request.allowMultiple,
                BrowserFileChooserBridge.EXTRA_ACCEPT_TYPES to request.acceptTypes.toTypedArray()
            )
        )
        is FileAccessRequest.PickAiAttachment -> FileAccessIntentSpec(
            action = if (request.isImage) {
                FileAccessActivity.ACTION_PICK_AI_IMAGE
            } else {
                FileAccessActivity.ACTION_PICK_AI_FILE
            },
            flags = pickerFlags,
            extras = mapOf(FileAccessActivity.EXTRA_AI_RETURN_TARGET to request.returnTargetName)
        )
    }
}

internal fun buildFileAccessIntent(context: Context, request: FileAccessRequest): Intent =
    buildFileAccessIntent(context, buildFileAccessIntentSpec(request))

private fun buildFileAccessIntent(context: Context, spec: FileAccessIntentSpec): Intent =
    Intent(context, FileAccessActivity::class.java).apply {
        action = spec.action
        addFlags(spec.flags)
        spec.extras.forEach { (key, value) ->
            when (value) {
                is Boolean -> putExtra(key, value)
                is Int -> putExtra(key, value)
                is Long -> putExtra(key, value)
                is String -> putExtra(key, value)
                is Array<*> -> @Suppress("UNCHECKED_CAST") putExtra(key, value as Array<String>)
                null -> putExtra(key, null as String?)
            }
        }
    }
