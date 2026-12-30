package com.example.globalminusone.core.ports

enum class ActionPickerKind { ACTIVITY, CONTACT, CREATE_SHORTCUT }

/** Pure Kotlin route contract for ActionPickerActivity. Legacy extra names remain compatible. */
data class ActionPickerRequest(
    val kind: ActionPickerKind,
    val pageId: String,
    val containerId: String? = null,
    val beforeComponentId: String? = null,
    val shortcutComponent: String? = null,
    val targetGridCol: Int = -1,
    val targetGridRow: Int = -1
) {
    val targetGridCell: Pair<Int, Int>?
        get() = if (targetGridCol >= 0 && targetGridRow >= 0) targetGridCol to targetGridRow else null

    companion object {
        const val KIND = "kind"
        const val PAGE = "page_id"
        const val CONTAINER = "container_id"
        const val BEFORE = "before_component_id"
        const val SHORTCUT_COMPONENT = "shortcut_component"
        const val GRID_COL = "target_grid_col"
        const val GRID_ROW = "target_grid_row"

        fun fromLegacy(
            kind: String?,
            pageId: String?,
            containerId: String?,
            beforeId: String?,
            shortcutComponent: String? = null,
            targetGridCol: Int = -1,
            targetGridRow: Int = -1
        ): ActionPickerRequest? {
            if (pageId.isNullOrBlank()) return null
            // Previously only CONTACT selected a special picker; all other non-CREATE_SHORTCUT values mean activities.
            val parsed = when (kind) {
                ActionPickerKind.CONTACT.name -> ActionPickerKind.CONTACT
                ActionPickerKind.CREATE_SHORTCUT.name -> ActionPickerKind.CREATE_SHORTCUT
                else -> ActionPickerKind.ACTIVITY
            }
            return ActionPickerRequest(
                parsed, pageId, containerId, beforeId,
                shortcutComponent?.takeIf { it.isNotBlank() }, targetGridCol, targetGridRow
            )
        }
    }
}

sealed interface FileAccessRequest {
    data class AddDirectory(
        val returnToSettings: Boolean = true,
        val writable: Boolean = false,
        val replaceUri: String? = null
    ) : FileAccessRequest

    data object AuthorizeSharedFiles : FileAccessRequest

    data class PickComponentIcon(
        val pageId: String,
        val componentId: String
    ) : FileAccessRequest

    data class PickAppIcon(
        val packageName: String
    ) : FileAccessRequest

    data class PickFileShortcut(
        val pageId: String,
        val componentId: String? = null,
        val containerId: String? = null,
        val beforeComponentId: String? = null,
        val targetGridCol: Int? = null,
        val targetGridRow: Int? = null
    ) : FileAccessRequest

    data class PickImageCard(
        val pageId: String,
        val componentId: String? = null,
        val containerId: String? = null,
        val beforeComponentId: String? = null,
        val targetGridCol: Int? = null,
        val targetGridRow: Int? = null
    ) : FileAccessRequest

    data class PickNoteMarkdown(
        val pageId: String,
        val componentId: String,
        val pickDirectory: Boolean = false
    ) : FileAccessRequest

    data class PickCustomCardFile(
        val pageId: String?,
        val containerId: String? = null,
        val beforeComponentId: String? = null,
        val targetGridCol: Int? = null,
        val targetGridRow: Int? = null
    ) : FileAccessRequest

    data object PickBackupPageFile : FileAccessRequest

    data class PickBrowserUpload(
        val requestId: Long,
        val allowMultiple: Boolean = false,
        val acceptTypes: List<String> = emptyList()
    ) : FileAccessRequest

    data class PickAiAttachment(
        val isImage: Boolean,
        val returnTargetName: String
    ) : FileAccessRequest
}

data class WidgetPickerRequest(
    val pageId: String,
    val containerId: String? = null,
    val beforeComponentId: String? = null,
    val targetGridCol: Int? = null,
    val targetGridRow: Int? = null
)

data class PhotoCubePickerRequest(
    val pageId: String,
    val componentId: String? = null,
    val containerId: String? = null,
    val beforeComponentId: String? = null,
    val targetGridCol: Int? = null,
    val targetGridRow: Int? = null
)

/**
 * Pure Kotlin host port contracts wired by `GlobalMinusOneApplication` (Layer 5)
 * so lower layers (`system/`, `browser/`, `service/`, `ui/`) never import root Activities directly.
 */
interface ActivityEntryRequests {
    fun openMainSettings(openScreen: String? = null, forceSettings: Boolean = true): Boolean
    fun openWidgetPicker(request: WidgetPickerRequest): Boolean
    fun openWidgetReconfigure(appWidgetId: Int): Boolean = false
    fun openPhotoCubePicker(request: PhotoCubePickerRequest): Boolean
    fun openActionPicker(request: ActionPickerRequest): Boolean = false
    fun openFileAccess(request: FileAccessRequest): Boolean = false
    fun requestBluetoothPermission(): Boolean = false
}

interface ActivityEntryRequestsOwner {
    val activityEntryRequests: ActivityEntryRequests
}

/** Opaque handle returned when a Compose overlay root is mounted into a WindowManager host. */
fun interface OverlayMountHandle {
    fun dispose()
}
