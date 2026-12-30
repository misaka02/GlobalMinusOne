package com.example.globalminusone.data.state

import kotlinx.coroutines.flow.StateFlow

/**
 * Fine-grained read slice for Domain 2 (transient panel edit session).
 * Never persisted to `state_json_v5`; committed atomically only when the edit session is saved.
 */
data class PanelEditSlice(
    val editMode: Boolean = false,
    val selectedComponentId: String? = null,
    val hasDraftChanges: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false
)

/**
 * Contract for Domain 2 transient editing state backed by [PanelEditSessionStore].
 * Persisted disk JSON always strips `editMode = false` and `selectedComponentId = null`.
 */
interface PanelEditSessionContract {
    val editSlice: StateFlow<PanelEditSlice>
    val isEditMode: Boolean
    val selectedComponentId: String?

    fun beginEdit(): Boolean
    fun selectComponent(componentId: String?)
    fun hasDraftChanges(): Boolean
    fun commitEdit(): Boolean
    fun discardEdit(): Boolean
    fun undoEdit(): Boolean
    fun redoEdit(): Boolean
}
