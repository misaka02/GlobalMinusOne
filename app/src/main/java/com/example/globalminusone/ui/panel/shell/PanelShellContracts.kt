package com.example.globalminusone.ui.panel.shell

import androidx.compose.runtime.Immutable
import com.example.globalminusone.data.PageLayoutType

internal enum class EditStudioDrawer {
    NONE,
    PAGE,
    CANVAS
}

@Immutable
internal data class EditStudioState(
    val currentPage: Int,
    val totalPages: Int,
    val pageName: String,
    val layoutType: PageLayoutType,
    val selectedCardTitle: String?,
    val subPanelTitle: String?,
    val panelGeometryActive: Boolean,
    val triggerZoneActive: Boolean,
    val isDraggingGeometry: Boolean = false
)

@Immutable
internal data class EditStudioActions(
    val onPrevPage: () -> Unit,
    val onNextPage: () -> Unit,
    val onAdd: () -> Unit,
    val onDone: () -> Unit,
    val onSelectLayoutType: (PageLayoutType) -> Unit,
    val onNewPage: () -> Unit,
    val onCompactGrid: (() -> Unit)?,
    val onPanelGeometry: () -> Unit,
    val onPanelNumbers: () -> Unit,
    val onTriggerZone: () -> Unit,
    val onGlobalProperties: () -> Unit,
    val onCardProperties: (() -> Unit)?,
    val onClearSelection: () -> Unit,
    val onExitSubPanel: (() -> Unit)?,
    val onSubPanelSettings: (() -> Unit)?
)

@Immutable
internal data class PanelCommandSheetActions(
    val onDismiss: () -> Unit,
    val onNavigatePage: (Int) -> Unit,
    val onSelectLayoutType: (PageLayoutType) -> Unit,
    val onToggleLockOpenPage: () -> Unit,
    val onSwapPageLeft: () -> Unit,
    val onSwapPageRight: () -> Unit,
    val onNewPage: () -> Unit,
    val onDeleteCurrentPage: () -> Unit,
    val onToggleEditMode: () -> Unit,
    val onOpenAddComponent: () -> Unit,
    val onOpenThemeAppearance: () -> Unit,
    val onOpenPanelSize: () -> Unit,
    val onToggleLayoutLock: () -> Unit,
    val onTempDisable: () -> Unit,
    val onOpenFileBrowser: () -> Unit,
    val onOpenBrowser: () -> Unit,
    val onOpenSettings: () -> Unit,
    val foregroundBindLabel: String? = null,
    val foregroundBoundHere: Boolean = false,
    val onToggleBindForegroundApp: () -> Unit = {},
    val onOpenAiAgent: () -> Unit = {}
)
