package com.example.globalminusone.ui.panel

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.example.globalminusone.core.back.OverlayBackRegistry
import java.util.concurrent.atomic.AtomicLong

/**
 * Tracks a folder temporarily closed for `AddComponentModal` / external pickers so it reopens automatically.
 * Lifted to `ui/panel` root alongside [LocalFolderReturnState] so sibling subpackages
 * (`ui/panel/file`, `ui/panel/layout`, `ui/panel/editor`, `ui/panel/cards`) never cross-import `ui/panel/container`.
 */
internal class FolderReturnState {
    var reopenFolderId by mutableStateOf<String?>(null)
        private set
    var triggerToken by mutableIntStateOf(0)
        private set
    var pendingFolderId: String? = null
    private var pendingRestoreEditing: Boolean = false
    private var reopenRestoreEditing: Boolean = false

    fun markPending(folderId: String?, restoreEditing: Boolean = false) {
        pendingFolderId = folderId
        pendingRestoreEditing = folderId != null && restoreEditing
    }

    fun triggerPendingReopen() {
        val id = pendingFolderId
        val restoreEdit = pendingRestoreEditing
        pendingFolderId = null
        pendingRestoreEditing = false
        if (id != null) {
            reopenFolderId = id
            reopenRestoreEditing = restoreEdit
            triggerToken++
        }
    }

    fun openNow(folderId: String, restoreEditing: Boolean = false) {
        pendingFolderId = null
        pendingRestoreEditing = false
        reopenFolderId = folderId
        reopenRestoreEditing = restoreEditing
        triggerToken++
    }

    fun consume(folderId: String): Boolean = consumeRestoreEditing(folderId) != null

    /**
     * Consumes a pending reopen for [folderId] and returns whether inner folder edit mode
     * should be restored (`true`/`false`), or `null` if [folderId] is not the pending target.
     */
    fun consumeRestoreEditing(folderId: String): Boolean? {
        if (reopenFolderId != folderId) return null
        val restoreEdit = reopenRestoreEditing
        reopenFolderId = null
        reopenRestoreEditing = false
        return restoreEdit
    }

    private val folderEditSetters = LinkedHashMap<String, (Boolean) -> Unit>()

    fun registerFolderEditSetter(folderId: String, setter: (Boolean) -> Unit) {
        folderEditSetters[folderId] = setter
    }

    fun unregisterFolderEditSetter(folderId: String, setter: (Boolean) -> Unit) {
        if (folderEditSetters[folderId] === setter) {
            folderEditSetters.remove(folderId)
        }
    }

    fun setFolderEditing(folderId: String, editing: Boolean): Boolean {
        val setter = folderEditSetters[folderId] ?: return false
        setter(editing)
        return true
    }

    fun setFoldersEditing(folderIds: Collection<String>, editing: Boolean): Int {
        var updated = 0
        for (folderId in folderIds) {
            if (folderId.isNotBlank() && setFolderEditing(folderId, editing)) {
                updated++
            }
        }
        return updated
    }

    fun clear() {
        pendingFolderId = null
        pendingRestoreEditing = false
        reopenFolderId = null
        reopenRestoreEditing = false
        folderEditSetters.clear()
    }
}

internal val LocalFolderReturnState = staticCompositionLocalOf<FolderReturnState?> { null }
internal val LocalContainerPopupId = staticCompositionLocalOf<String?> { null }
internal val LocalContainerPopupChain = staticCompositionLocalOf<List<String>> { emptyList() }
internal val LocalPageViewportActive = compositionLocalOf { true }
internal val LocalOverlayBackRegistry = staticCompositionLocalOf<OverlayBackRegistry?> { null }

private val panelBackOwnerSequence = AtomicLong(0L)

@Composable
internal fun PanelBackEffect(
    priority: Int,
    ownerKeyPrefix: String,
    enabled: Boolean = true,
    onBack: () -> Boolean
) {
    val registry = LocalOverlayBackRegistry.current ?: return
    val ownerKey = remember(ownerKeyPrefix) {
        "$ownerKeyPrefix@${panelBackOwnerSequence.incrementAndGet()}"
    }
    val latestOnBack by rememberUpdatedState(onBack)
    DisposableEffect(registry, ownerKey, priority, enabled) {
        val unregister = if (enabled) {
            registry.register(ownerKey, priority) { latestOnBack() }
        } else {
            null
        }
        onDispose { unregister?.invoke() }
    }
}
