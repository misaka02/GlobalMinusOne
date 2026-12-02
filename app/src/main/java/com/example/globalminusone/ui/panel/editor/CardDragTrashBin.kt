package com.example.globalminusone.ui.panel.editor

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.PanelPalette

internal fun isPointInTrashZone(point: Offset, bounds: Rect, slopPx: Float): Boolean {
    if (bounds.isEmpty || !point.x.isFinite() || !point.y.isFinite()) return false
    val s = slopPx.coerceAtLeast(0f)
    return point.x in (bounds.left - s)..(bounds.right + s) &&
        point.y in (bounds.top - s)..(bounds.bottom + s)
}

@Stable
internal class CardDragTrashState {
    var activeDragTitle by mutableStateOf<String?>(null)
    var trashBoundsInRoot by mutableStateOf(Rect.Zero)
    var pointerInRoot by mutableStateOf<Offset?>(null)
    var hitSlopPx by mutableFloatStateOf(0f)

    val isHoveringTrash: Boolean
        get() {
            val pt = pointerInRoot ?: return false
            return activeDragTitle != null && !trashBoundsInRoot.isEmpty &&
                isPointInTrashZone(pt, trashBoundsInRoot, hitSlopPx)
        }

    fun beginDrag(title: String, rootPoint: Offset?) {
        activeDragTitle = title.ifBlank { "卡片" }
        pointerInRoot = rootPoint
    }

    fun beginCardDrag(title: String, coords: LayoutCoordinates?, localPoint: Offset) {
        beginDrag(title, coords?.takeIf { it.isAttached }?.localToRoot(localPoint))
    }

    fun moveBy(delta: Offset) {
        val cur = pointerInRoot ?: return
        if (delta.x.isFinite() && delta.y.isFinite()) {
            pointerInRoot = cur + delta
        }
    }

    fun consumeDropOnTrash(): Boolean {
        val hovering = isHoveringTrash
        activeDragTitle = null
        pointerInRoot = null
        return hovering
    }

    fun cancelDrag() {
        activeDragTitle = null
        pointerInRoot = null
    }
}

@Suppress("CompositionLocalAllowlist")
internal val LocalCardDragTrashState = staticCompositionLocalOf<CardDragTrashState?> { null }

internal fun removeDraggedCardWithToast(
    context: Context,
    repository: MinusOneRepository,
    pageId: String,
    item: ComponentItem,
    allowWhenNotEditing: Boolean = false
): Boolean {
    val latest = repository.state.value
    if (latest.advancedConfig.layoutLocked || (!latest.editMode && !allowWhenNotEditing)) return false
    val targetPage = latest.pages.indexOfFirst { it.id == pageId }
    if (targetPage < 0) return false
    val removed = repository.removeComponent(targetPage, item.id)
    if (removed) {
        val label = item.title.ifBlank { item.type.label }
        Toast.makeText(context, "已移除「$label」", Toast.LENGTH_SHORT).show()
    }
    return removed
}

@Composable
internal fun CardDragTrashBinOverlay(
    state: CardDragTrashState,
    palette: PanelPalette,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val hovering = state.isHoveringTrash
    val activeTitle = state.activeDragTitle

    LaunchedEffect(hovering) {
        if (hovering) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    AnimatedVisibility(
        visible = activeTitle != null,
        enter = fadeIn() + slideInVertically { -it },
        exit = fadeOut() + slideOutVertically { -it },
        modifier = modifier
    ) {
        val slopPx = with(density) { 18.dp.toPx() }
        CardDragTrashPill(
            activeTitle = activeTitle.orEmpty(),
            hovering = hovering,
            palette = palette,
            onBoundsReady = { bounds -> state.trashBoundsInRoot = bounds; state.hitSlopPx = slopPx }
        )
    }
}

@Composable
private fun CardDragTrashPill(
    activeTitle: String,
    hovering: Boolean,
    palette: PanelPalette,
    onBoundsReady: (Rect) -> Unit
) {
    val scale by animateFloatAsState(targetValue = if (hovering) 1.07f else 1f, label = "trash-scale")
    val danger = Color(0xFFDC2626)
    val bg = if (hovering) danger else palette.cardBackground.copy(alpha = 0.94f)
    val fg = if (hovering) Color.White else danger
    val border = if (hovering) danger else danger.copy(alpha = 0.55f)

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = bg,
        border = BorderStroke(1.2.dp, border),
        shadowElevation = if (hovering) 10.dp else 4.dp,
        modifier = Modifier
            .statusBarsPadding()
            .padding(top = 10.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .onGloballyPositioned { onBoundsReady(it.boundsInRoot()) }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Rounded.Delete, contentDescription = "回收站", tint = fg, modifier = Modifier.size(18.dp))
            Text(
                text = if (hovering) "松手移除「$activeTitle」" else "拖至此处移除卡片",
                color = fg,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
