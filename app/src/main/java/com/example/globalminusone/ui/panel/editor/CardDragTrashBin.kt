package com.example.globalminusone.ui.panel.editor

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.resolvedModalMenuMs
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.motion.MotionTokens
import com.example.globalminusone.ui.panel.PanelPalette

internal fun isPointInTrashZone(point: Offset, bounds: Rect, slopPx: Float): Boolean {
    if (bounds.isEmpty || !point.x.isFinite() || !point.y.isFinite()) return false
    val s = slopPx.coerceAtLeast(0f)
    return point.x in (bounds.left - s)..(bounds.right + s) &&
        point.y in (bounds.top - s)..(bounds.bottom + s)
}

internal fun shouldArmTrashHover(start: Offset?, current: Offset, minTravelPx: Float): Boolean {
    if (minTravelPx <= 0f) return true
    val origin = start ?: return true
    if (!origin.isValid() || !current.isValid()) return false
    val dx = current.x - origin.x
    val dy = current.y - origin.y
    return dx * dx + dy * dy >= minTravelPx * minTravelPx
}

@Stable
internal class CardDragTrashState {
    var activeDragTitle by mutableStateOf<String?>(null)
    var trashBoundsInRoot by mutableStateOf(Rect.Zero)
    var pointerInRoot by mutableStateOf<Offset?>(null)
    var dragStartInRoot by mutableStateOf<Offset?>(null)
    var dragArmed by mutableStateOf(false)
    var armDistancePx by mutableFloatStateOf(0f)
    var hitSlopPx by mutableFloatStateOf(0f)

    val isDragging: Boolean get() = activeDragTitle != null

    val isHoveringTrash: Boolean
        get() {
            val pt = pointerInRoot ?: return false
            val armed = dragArmed || armDistancePx <= 0f
            return armed && activeDragTitle != null && !trashBoundsInRoot.isEmpty &&
                isPointInTrashZone(pt, trashBoundsInRoot, hitSlopPx)
        }

    fun beginDrag(title: String, rootPoint: Offset?) {
        activeDragTitle = title.ifBlank { "卡片" }
        dragStartInRoot = rootPoint
        pointerInRoot = rootPoint
        dragArmed = armDistancePx <= 0f
    }

    fun beginCardDrag(title: String, coords: LayoutCoordinates?, localPoint: Offset) {
        beginDrag(title, coords?.takeIf { it.isAttached }?.localToRoot(localPoint))
    }

    fun updatePointer(rootPoint: Offset?) {
        val pt = rootPoint ?: return
        if (!pt.isValid()) return
        pointerInRoot = pt
        if (!dragArmed && shouldArmTrashHover(dragStartInRoot, pt, armDistancePx)) {
            dragArmed = true
        }
    }

    fun trackCardMove(coords: LayoutCoordinates?, localPoint: Offset, fallbackDelta: Offset) {
        val rootPt = coords?.takeIf { it.isAttached }?.localToRoot(localPoint)
        if (rootPt != null) updatePointer(rootPt) else moveBy(fallbackDelta)
    }

    fun moveBy(delta: Offset) {
        val cur = pointerInRoot ?: return
        if (delta.x.isFinite() && delta.y.isFinite()) {
            updatePointer(cur + delta)
        }
    }

    fun consumeDropOnTrash(): Boolean {
        val hovering = isHoveringTrash
        cancelDrag()
        return hovering
    }

    fun cancelDrag() {
        activeDragTitle = null
        dragStartInRoot = null
        pointerInRoot = null
        dragArmed = false
    }
}

private fun Offset.isValid(): Boolean = x.isFinite() && y.isFinite()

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
    panelBoundsInRoot: Rect,
    screenHeightPx: Float,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val hovering = state.isHoveringTrash
    val activeTitle = state.activeDragTitle
    val armPx = with(density) { 24.dp.toPx() }
    val slopPx = with(density) { 14.dp.toPx() }

    LaunchedEffect(armPx, slopPx) {
        state.armDistancePx = armPx
        state.hitSlopPx = slopPx
    }
    LaunchedEffect(hovering) {
        if (hovering) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    val navBottomPx = WindowInsets.navigationBars.getBottom(density).toFloat()
    val safeScreenBottomPx = (screenHeightPx - navBottomPx).coerceAtLeast(panelBoundsInRoot.top + 1f)
    val clippedBottomPx = (panelBoundsInRoot.bottom - safeScreenBottomPx).coerceAtLeast(0f)
    val bottomPaddingDp = with(density) { clippedBottomPx.toDp() } + 8.dp
    val boxLeftPx = panelBoundsInRoot.left.roundToInt()
    val boxTopPx = panelBoundsInRoot.top.roundToInt()
    val boxWidthDp = with(density) { panelBoundsInRoot.width.coerceAtLeast(1f).toDp() }
    val boxHeightDp = with(density) { panelBoundsInRoot.height.coerceAtLeast(1f).toDp() }

    val animMs = palette.themeConfig.resolvedModalMenuMs()
    val enterAnim = if (animMs <= 0) EnterTransition.None else {
        fadeIn(MotionTokens.overlayEnterSpring(animMs)) + slideInVertically(MotionTokens.screenSlideEnterSpring(animMs)) { it }
    }
    val exitAnim = if (animMs <= 0) ExitTransition.None else {
        fadeOut(MotionTokens.overlayExitSpring(animMs)) + slideOutVertically(MotionTokens.screenSlideExitSpring(animMs)) { it }
    }
    Box(
        modifier = modifier
            .offset { IntOffset(boxLeftPx, boxTopPx) }
            .size(boxWidthDp, boxHeightDp)
            .padding(start = 8.dp, end = 8.dp, bottom = bottomPaddingDp),
        contentAlignment = Alignment.BottomCenter
    ) {
        AnimatedVisibility(visible = activeTitle != null, enter = enterAnim, exit = exitAnim) {
            CardDragTrashPill(
                activeTitle = activeTitle.orEmpty(),
                hovering = hovering,
                animMs = animMs,
                palette = palette,
                onBoundsReady = { bounds -> state.trashBoundsInRoot = bounds }
            )
        }
    }
}

@Composable
private fun CardDragTrashPill(
    activeTitle: String,
    hovering: Boolean,
    animMs: Int,
    palette: PanelPalette,
    onBoundsReady: (Rect) -> Unit
) {
    val scaleSpec = if (animMs <= 0) snap<Float>() else MotionTokens.cardSettleSpring(animMs)
    val scale by animateFloatAsState(targetValue = if (hovering) 1.03f else 1f, animationSpec = scaleSpec, label = "trash-scale")
    val danger = Color(0xFFDC2626)
    val bg = if (hovering) danger else palette.cardBackground.copy(alpha = 0.96f)
    val fg = if (hovering) Color.White else danger
    val border = if (hovering) danger else danger.copy(alpha = 0.6f)

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = bg,
        border = BorderStroke(1.2.dp, border),
        shadowElevation = if (hovering) 10.dp else 6.dp,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .onGloballyPositioned { onBoundsReady(it.boundsInRoot()) }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
        ) {
            Icon(Icons.Rounded.Delete, contentDescription = "回收站", tint = fg, modifier = Modifier.size(18.dp))
            Text(
                text = if (hovering) "松手移除「$activeTitle」" else "拖至底部此处移除卡片",
                color = fg,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
