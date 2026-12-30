package com.example.globalminusone.ui.panel.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.PageLayoutType

internal enum class CommandSheetSubmenu {
    ADD_COMPONENT,
    THEME_APPEARANCE,
    NEW_PAGE,
    DELETE_PAGE
}

internal class CommandSheetReturnState {
    private var pendingTarget: CommandSheetSubmenu? = null

    val pendingSubmenu: CommandSheetSubmenu? get() = pendingTarget

    fun enterFromCommandSheet(submenu: CommandSheetSubmenu) {
        pendingTarget = submenu
    }

    fun clear() {
        pendingTarget = null
    }

    fun clearIfMatches(submenu: CommandSheetSubmenu) {
        if (pendingTarget == submenu) pendingTarget = null
    }

    fun consumeReturn(submenu: CommandSheetSubmenu): Boolean {
        if (pendingTarget != submenu) return false
        pendingTarget = null
        return true
    }

    fun finishSubmenu(submenu: CommandSheetSubmenu, reopen: Boolean): Boolean =
        if (reopen) consumeReturn(submenu) else { clearIfMatches(submenu); false }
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
    val isDraggingGeometry: Boolean = false,
    val selectedCardId: String? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false
)

@Immutable
internal class EditStudioActions(
    val onPrevPage: () -> Unit,
    val onNextPage: () -> Unit,
    val onAdd: () -> Unit,
    val onDone: () -> Unit,
    val onSelectLayoutType: (PageLayoutType) -> Unit,
    val onNewPage: () -> Unit,
    val onPanelGeometry: () -> Unit,
    val onPanelNumbers: () -> Unit,
    val onTriggerZone: () -> Unit,
    val onGlobalProperties: () -> Unit,
    val onCardProperties: (() -> Unit)?,
    val onClearSelection: () -> Unit,
    val onExitSubPanel: (() -> Unit)?,
    val onSubPanelSettings: (() -> Unit)?,
    val onOpenPageMenu: (() -> Unit)? = null,
    val onOpenSelectedFolder: (() -> Unit)? = null,
    val onDeleteSelectedCard: (() -> Unit)? = null,
    val onUndo: (() -> Unit)? = null,
    val onRedo: (() -> Unit)? = null
)

@Immutable
internal class PanelCommandSheetActions(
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

@Stable
internal class EditStudioInsetsState {
    var topDp by mutableStateOf(0.dp)
        private set
    var bottomDp by mutableStateOf(0.dp)
        private set
    var dockTop by mutableStateOf(false)
        private set

    fun update(top: Dp, bottom: Dp, isTop: Boolean) {
        if (topDp != top) topDp = top
        if (bottomDp != bottom) bottomDp = bottom
        if (dockTop != isTop) dockTop = isTop
    }

    fun reset() = update(0.dp, 0.dp, false)
}

internal val LocalEditStudioInsets = staticCompositionLocalOf { EditStudioInsetsState() }

@Composable
internal fun rememberEditStudioDockReporter(dockTop: Boolean): Modifier {
    val studioInsets = LocalEditStudioInsets.current
    val density = LocalDensity.current
    DisposableEffect(studioInsets) {
        onDispose { studioInsets.reset() }
    }
    return Modifier.onGloballyPositioned { coords ->
        val heightDp = with(density) { coords.size.height.toDp() } + 12.dp
        if (dockTop) studioInsets.update(heightDp, 0.dp, true) else studioInsets.update(0.dp, heightDp, false)
    }
}
