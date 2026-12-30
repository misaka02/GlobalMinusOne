package com.example.globalminusone.ui.panel.container

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ContainerLayoutType
import com.example.globalminusone.data.QuickActionItem
import com.example.globalminusone.data.policy.containerRowGapDp
import com.example.globalminusone.ui.panel.cards.CardLayoutActions
import com.example.globalminusone.ui.panel.cards.LegacyContainerActions
import com.example.globalminusone.ui.panel.cards.LocalCardColors

internal fun resolveContainerChildrenGapDp(item: ComponentItem, fallbackFreeGapDp: Int = 8): Int =
    if (item.containerLayout == ContainerLayoutType.GRID) {
        containerRowGapDp(item).coerceAtLeast(0)
    } else {
        fallbackFreeGapDp.coerceAtLeast(0)
    }

/**
 * Shared container children host rendered by normal container boxes, compact curtain containers,
 * and expanded folder popups so legacy [ComponentItem.containerActions] and arbitrary nested
 * [ComponentItem.containerComponents] follow one consistent layout and spacing path.
 */
@Composable
internal fun ContainerChildrenList(
    item: ComponentItem,
    pageIndex: Int,
    layoutLocked: Boolean,
    eyeProtectionEnabled: Boolean,
    layoutActions: CardLayoutActions?,
    legacyActions: LegacyContainerActions,
    editing: Boolean,
    onRequestClose: () -> Unit,
    onOpenMainApp: () -> Unit,
    onEditLegacyAction: (QuickActionItem) -> Unit,
    nestedContent: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
    freeGapDp: Int = 8
) {
    val cardColors = LocalCardColors.current
    val gapDp = resolveContainerChildrenGapDp(item, freeGapDp)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(gapDp.dp)
    ) {
        if (item.containerActions.isNotEmpty()) {
            if (layoutActions != null) {
                LegacyContainerGridContent(
                    item = item,
                    pageIndex = pageIndex,
                    layoutLocked = layoutLocked,
                    eyeProtectionEnabled = eyeProtectionEnabled,
                    layoutActions = layoutActions,
                    legacyActions = legacyActions,
                    editing = editing,
                    onClose = onRequestClose,
                    onMain = onOpenMainApp,
                    onEdit = onEditLegacyAction
                )
            } else {
                item.containerActions.forEach { action ->
                    Text(action.title, color = cardColors.textPrimary)
                }
            }
        }
        if (item.containerComponents.isNotEmpty()) {
            nestedContent?.invoke()
        }
    }
}
