package com.example.globalminusone.ui.panel.layout

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.*
import com.example.globalminusone.service.WidgetHostManager
import com.example.globalminusone.system.SystemController
import kotlinx.coroutines.flow.collect
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.state.PanelPageLayoutState
import com.example.globalminusone.data.MAX_CARD_SPACING_DP
import com.example.globalminusone.data.MIN_CARD_SPACING_DP
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.PageConfig
import com.example.globalminusone.data.policy.componentDisplayHeightDp
import com.example.globalminusone.data.policy.isSingleIconLauncherItem
import com.example.globalminusone.data.policy.isSliderBarType
import com.example.globalminusone.ui.panel.gesture.LocalPanelScrollTarget
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.buildUniqueLazyKeys
import com.example.globalminusone.ui.panel.cards.RenderComponentItem
import com.example.globalminusone.ui.panel.editor.cardLongPressToEdit
import com.example.globalminusone.ui.panel.container.compactCurtainFractions
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.panel.gesture.rememberPanelFlingBehavior
import com.example.globalminusone.ui.panel.gesture.rememberPanelScrollTarget
import com.example.globalminusone.ui.panel.LocalPageViewportActive

@Composable
fun LinearLayoutPage(page: PageConfig, pageIndex: Int, layoutState: PanelPageLayoutState, repository: MinusOneRepository,
    systemController: SystemController, widgetHostManager: WidgetHostManager,
    onBrightnessAdjusting: (Boolean) -> Unit, onRequestClose: () -> Unit, onOpenMainApp: () -> Unit,
    onOpenEditDialog: (ComponentItem) -> Unit, onOpenBottomNineKeyBar: () -> Unit, onOpenAddComponent: () -> Unit) {
    val editing = layoutState.isEditMode
    val viewport = LocalPageViewport.current ?: remember(page.id) { PageViewportMemory() }
    val componentIds = remember(page.components) { page.components.map { it.id } }
    val list = remember(page.id) { initialLinearViewport(viewport, componentIds) }
    val scrollTarget = rememberPanelScrollTarget(list)
    val visit = remember(page.id) { ViewportVisit() }
    val render: @Composable (ComponentItem) -> Unit = { item ->
        RenderComponentItem(item, pageIndex, repository, systemController, widgetHostManager, editing,
            layoutState.selectedComponentId == item.id, onBrightnessAdjusting, onRequestClose, onOpenMainApp,
            onOpenEditDialog, onOpenBottomNineKeyBar, onOpenAddComponent)
    }
    if (editing) {
        val active = LocalPageViewportActive.current
        val editingRevision = viewport.restoreRevision
        SideEffect {
            visit.active = active
            visit.editing = true
            visit.restoreRevision = editingRevision
        }
        EditableLinearPage(page, layoutState, repository, viewport.linearAnchor,
            onViewportAnchorChanged = { if (active) viewport.recordLinearAnchor(it, editingRevision) }, content = render)
        return
    }
    LinearPageViewportObserver(page.id, componentIds, viewport, list, visit)
    val density = LocalDensity.current
    val expansion = compactCurtainFractions(page.components)
    val componentKeys = remember(page.components) { buildUniqueLazyKeys(page.components) { it.id } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = layoutState.gridColumns.coerceIn(8, 64)
        val width = (maxWidth.value - 24f).coerceAtLeast(1f)
        CompositionLocalProvider(LocalPanelScrollTarget provides scrollTarget) {
        LazyColumn(state = list, flingBehavior = rememberPanelFlingBehavior(), userScrollEnabled = true,
            modifier = Modifier.fillMaxSize().onSizeChanged {
                if (it.width > 0 && density.density.isFinite() && density.density > 0f) {
                    repository.updatePanelLayoutMetrics(with(density) { it.width.toDp().value }, density.fontScale)
                }
            }
                .cardLongPressToEdit("linear-background", !layoutState.layoutLocked, ignoreOwnedGesture = true) { repository.setEditMode(true) },
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(layoutState.cardSpacingDp.coerceIn(com.example.globalminusone.data.MIN_CARD_SPACING_DP, com.example.globalminusone.data.MAX_CARD_SPACING_DP).dp)) {
            itemsIndexed(page.components, key = { idx, _ -> componentKeys[idx] }) { _, item ->
                val fraction = item.w.coerceIn(1, columns).toFloat() / columns
                val expected = componentDisplayHeightDp(item, width * fraction, columns, layoutState.heightUnitDp, density.fontScale, compactExpansion = expansion)
                Box(Modifier.fillMaxWidth(fraction).height(expected.dp)
                    .ownPanelScrollGestures(
                        enabled = item.type == ComponentType.APP_WIDGET &&
                            !com.example.globalminusone.data.policy.isSingleIconLauncherItem(item),
                        lockFromDown = false,
                        axis = PanelGestureAxis.Both
                    )) { render(item) }
            }
        }
        }
    }
}
