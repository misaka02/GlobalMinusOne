package com.example.globalminusone.ui.panel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.policy.TabletAdaptiveUiPolicy
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.motion.overlayDialogMotion
import com.example.globalminusone.ui.panel.file.FLOATING_WINDOW_MIN_HEIGHT_DP
import com.example.globalminusone.ui.panel.file.FloatingWindowGeometryState
import com.example.globalminusone.ui.panel.file.fileBrowserNarrowChrome
import com.example.globalminusone.ui.panel.file.floatingWindowDrag
import com.example.globalminusone.ui.panel.file.floatingWindowPresentationBounds
import com.example.globalminusone.ui.panel.file.floatingWindowResize
import com.example.globalminusone.ui.panel.file.opaqueFilePalette
import com.example.globalminusone.ui.panel.file.visibleFileWindowHeight
import com.example.globalminusone.ui.panel.file.workspaceWindowBounds
import com.example.globalminusone.data.style.OverlayChromeRadiiDp
import kotlin.math.roundToInt

internal const val FLOATING_WINDOW_CORNER_DP = OverlayChromeRadiiDp.FLOATING_WINDOW_CORNER
internal const val FLOATING_WINDOW_BORDER_DP = OverlayChromeRadiiDp.FLOATING_WINDOW_BORDER
private const val FLOATING_WINDOW_RESIZE_BAR_DP = 24

internal val LocalFloatingWindowContentVisible = compositionLocalOf { true }

/**
 * Synchronously tracks reopen transitions (via either visibility edge or explicit open generation)
 * so [FloatingPanelWindow] resets `savedCollapsed` on the exact first reopened frame without
 * waiting for an asynchronous `LaunchedEffect` or mutating Compose state during composition.
 */
internal class FloatingWindowCollapseGenerationTracker(
    initialVisible: Boolean,
    initialOpenGeneration: Int
) {
    var lastVisible: Boolean = initialVisible
        private set
    var lastOpenGeneration: Int = initialOpenGeneration
        private set
    var effectiveResetEpoch: Int = 0
        private set

    /**
     * Pure, side-effect-free calculation of the reset epoch for the current composition frame so
     * abandoned/cancelled recompositions never mutate tracker state prematurely.
     */
    fun peekResetEpoch(visible: Boolean, openGeneration: Int): Int {
        val reopenedByVisibility = visible && !lastVisible
        val reopenedByToken = openGeneration != lastOpenGeneration
        return if (reopenedByVisibility || reopenedByToken) {
            effectiveResetEpoch + 1
        } else {
            effectiveResetEpoch
        }
    }

    fun advance(visible: Boolean, openGeneration: Int): Int {
        effectiveResetEpoch = peekResetEpoch(visible, openGeneration)
        lastVisible = visible
        lastOpenGeneration = openGeneration
        return effectiveResetEpoch
    }
}

private data class FloatingDragHandleMod(val value: Modifier)

/** Shared screen workspace window; the caller provides full-overlay constraints and persistence. */
@NonRestartableComposable
@Composable
internal fun FloatingPanelWindow(
    windowId: String,
    title: String,
    initialWidthFraction: Float = 0.9f,
    initialHeightFraction: Float = 0.55f,
    initialXFraction: Float = 0.05f,
    initialYFraction: Float = 0.18f,
    minHeightDp: Int = FLOATING_WINDOW_MIN_HEIGHT_DP,
    onGeometryCommitted: (Float, Float, Float, Float) -> Unit = { _, _, _, _ -> },
    onClose: (() -> Unit)? = null,
    allowCollapse: Boolean = false,
    visible: Boolean = true,
    openGeneration: Int = 0,
    onContentVisibilityChanged: (Boolean) -> Unit = {},
    headerHeightDp: Int = 48,
    customHeader: (@Composable RowScope.(Modifier, Boolean, () -> Unit) -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val palette = opaqueFilePalette(LocalPanelPalette.current)
    val configuration = LocalConfiguration.current
    val initialGeo = TabletAdaptiveUiPolicy.resolveFloatingWindowInitialGeometry(
        configuration.screenWidthDp.toFloat(),
        configuration.screenHeightDp.toFloat(),
        initialWidthFraction,
        initialHeightFraction,
        initialXFraction,
        initialYFraction
    )
    val state = remember(windowId) {
        FloatingWindowGeometryState(
            initialGeo.widthFraction, initialGeo.heightFraction,
            initialGeo.xFraction, initialGeo.yFraction
        )
    }
    var userAdjusted by remember(windowId) { mutableStateOf(false) }
    val collapseTracker = remember(windowId) {
        FloatingWindowCollapseGenerationTracker(visible, openGeneration)
    }
    val collapseResetEpoch = collapseTracker.peekResetEpoch(visible, openGeneration)
    SideEffect {
        collapseTracker.advance(visible, openGeneration)
    }
    var savedCollapsed by rememberSaveable(windowId, collapseResetEpoch) { mutableStateOf(false) }
    val contentVisible = !allowCollapse || !savedCollapsed
    FloatingWindowEffects(
        windowId, state, visible, contentVisible, initialWidthFraction, initialHeightFraction,
        initialXFraction, initialYFraction,
        configuration.screenWidthDp.toFloat(), configuration.screenHeightDp.toFloat(),
        userAdjusted, onContentVisibilityChanged
    )
    FloatingWindowMeasurer(
        state, palette, title, minHeightDp, headerHeightDp,
        allowCollapse, contentVisible, onClose, { savedCollapsed = !savedCollapsed },
        { userAdjusted = true }, onGeometryCommitted, customHeader, content
    )
}

@Composable
private fun FloatingWindowMeasurer(
    state: FloatingWindowGeometryState,
    palette: PanelPalette,
    title: String,
    minHeightDp: Int,
    headerHeightDp: Int,
    allowCollapse: Boolean,
    contentVisible: Boolean,
    onClose: (() -> Unit)?,
    onToggleCollapse: () -> Unit,
    onUserAdjust: () -> Unit,
    onCommitGeometry: (Float, Float, Float, Float) -> Unit,
    customHeader: (@Composable RowScope.(Modifier, Boolean, () -> Unit) -> Unit)?,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val view = LocalView.current
    val configuration = LocalConfiguration.current
    val imeBottom = WindowInsets.ime.getBottom(density)
    var containerTop by remember { mutableFloatStateOf(0f) }
    var pendingGeometryCommit by remember(state) { mutableStateOf(false) }
    val screenHeight = rememberScreenHeightPx(view, configuration.orientation, configuration.screenHeightDp)
    val commitGeometry by rememberUpdatedState(onCommitGeometry)

    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { coords ->
        val origin = IntArray(2)
        view.rootView.getLocationOnScreen(origin)
        containerTop = coords.positionInWindow().y + origin[1]
    }) {
        val availableW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val availableH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val visibleH = visibleFileWindowHeight(availableH, containerTop, screenHeight, imeBottom)
        val minWidthDp = TabletAdaptiveUiPolicy.resolveFloatingWindowMinWidthDp(availableW / density.density)
        val minW = with(density) { minWidthDp.dp.toPx() }.coerceAtMost(availableW)
        val minH = with(density) { minHeightDp.dp.toPx() }.coerceAtMost(availableH)
        val window = workspaceWindowBounds(
            availableW, availableH, visibleH, minW, minH,
            state.widthFraction, state.heightFraction, state.xFraction, state.yFraction
        )
        val headerPx = with(density) { headerHeightDp.coerceIn(36, 56).dp.toPx() }
        val shown = floatingWindowPresentationBounds(window, availableH, visibleH, headerPx, state.yFraction, contentVisible)
        val flushGeometryCommit: () -> Unit = {
            val sw = state.widthFraction.coerceIn(minW / availableW, 1f)
            val sh = state.heightFraction.coerceIn(minH / availableH, 1f)
            val svh = if (contentVisible) sh else headerPx.coerceAtMost(availableH) / availableH
            commitGeometry(
                sw,
                sh,
                state.xFraction.coerceIn(0f, (1f - sw).coerceAtLeast(0f)),
                state.yFraction.coerceIn(0f, (1f - svh).coerceAtLeast(0f))
            )
        }
        val latestFlush by rememberUpdatedState(flushGeometryCommit)
        LaunchedEffect(imeBottom, pendingGeometryCommit) {
            if (imeBottom <= 0 && pendingGeometryCommit) {
                pendingGeometryCommit = false
                latestFlush()
            }
        }
        DisposableEffect(state) {
            onDispose {
                if (pendingGeometryCommit) {
                    pendingGeometryCommit = false
                    latestFlush()
                }
            }
        }
        val saveGeo: () -> Unit = {
            onUserAdjust()
            if (imeBottom <= 0) {
                pendingGeometryCommit = false
                flushGeometryCommit()
            } else {
                pendingGeometryCommit = true
            }
        }
        val dragMod = FloatingDragHandleMod(
            Modifier.floatingWindowDrag(
                state, title, availableW, availableH, minW, minH, headerPx, imeBottom, contentVisible, saveGeo
            )
        )
        FloatingWindowShell(
            state, palette, shown, availableW, availableH, minW, minH, imeBottom, contentVisible,
            headerHeightDp.coerceIn(36, 56), title, allowCollapse, onClose, onToggleCollapse,
            customHeader, saveGeo, dragMod, content
        )
    }
}

@Composable
private fun FloatingWindowEffects(
    windowId: String,
    state: FloatingWindowGeometryState,
    visible: Boolean,
    contentVisible: Boolean,
    initW: Float,
    initH: Float,
    initX: Float,
    initY: Float,
    screenWidthDp: Float,
    screenHeightDp: Float,
    userAdjusted: Boolean,
    onVisibilityChange: (Boolean) -> Unit
) {
    val visibilityChanged by rememberUpdatedState(onVisibilityChange)
    val latestVisible by rememberUpdatedState(visible)
    val latestUserAdjusted by rememberUpdatedState(userAdjusted)
    LaunchedEffect(visible, contentVisible) {
        if (visible) {
            visibilityChanged(contentVisible)
        }
    }
    DisposableEffect(windowId) {
        onDispose {
            if (latestVisible) {
                visibilityChanged(false)
            }
        }
    }
    LaunchedEffect(initW, initH, initX, initY, screenWidthDp, screenHeightDp) {
        if (!state.activelyManipulating && !latestUserAdjusted) {
            val adapted = TabletAdaptiveUiPolicy.resolveFloatingWindowInitialGeometry(
                screenWidthDp, screenHeightDp, initW, initH, initX, initY
            )
            state.widthFraction = adapted.widthFraction
            state.heightFraction = adapted.heightFraction
            state.xFraction = adapted.xFraction
            state.yFraction = adapted.yFraction
        }
    }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    DisposableEffect(windowId, focusManager, keyboard) {
        onDispose {
            if (latestVisible) {
                focusManager.clearFocus(force = true)
                keyboard?.hide()
            }
        }
    }
    LaunchedEffect(visible, contentVisible) {
        if (!visible || !contentVisible) { focusManager.clearFocus(force = true); keyboard?.hide() }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun rememberScreenHeightPx(view: android.view.View, orientation: Int, screenHeightDp: Int): Float =
    remember(view, orientation, screenHeightDp) {
        val metrics = android.util.DisplayMetrics()
        view.display?.getRealMetrics(metrics)
        metrics.heightPixels.takeIf { it > 0 }?.toFloat() ?: view.resources.displayMetrics.heightPixels.toFloat()
    }

@Composable
private fun FloatingWindowShell(
    state: FloatingWindowGeometryState,
    palette: PanelPalette,
    shown: com.example.globalminusone.ui.panel.file.WorkspaceWindowBounds,
    availableW: Float,
    availableH: Float,
    minW: Float,
    minH: Float,
    imeBottom: Int,
    contentVisible: Boolean,
    headerDp: Int,
    title: String,
    allowCollapse: Boolean,
    onClose: (() -> Unit)?,
    onToggleCollapse: () -> Unit,
    customHeader: (@Composable RowScope.(Modifier, Boolean, () -> Unit) -> Unit)?,
    onSaveGeometry: () -> Unit,
    dragHandle: FloatingDragHandleMod,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val tokens = currentPanelOverlayTokens(isDark = palette.isDark)
    val shape = RoundedCornerShape(FLOATING_WINDOW_CORNER_DP.dp)
    val offsetX = (shown.x + state.dragTranslation.x).roundToInt()
    val offsetY = (shown.y + state.dragTranslation.y).roundToInt()
    val escapeMod = if (onClose != null) {
        Modifier.onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyUp && event.key == Key.Escape) {
                focusManager.clearFocus(force = true)
                keyboard?.hide()
                onClose()
                true
            } else false
        }
    } else Modifier
    val outerRimMod = if (tokens.isDark) {
        Modifier.border(0.5.dp, tokens.hairline, shape)
    } else {
        Modifier.border(0.5.dp, tokens.cardBorder, shape)
    }
    Column(
        Modifier.offset { IntOffset(offsetX, offsetY) }
            .width(with(density) { shown.width.toDp() }).height(with(density) { shown.height.toDp() })
            .then(escapeMod)
            .overlayDialogMotion(minScale = 0.94f)
            .shadow(elevation = if (tokens.isDark) 10.dp else 6.dp, shape = shape, clip = false)
            .clip(shape).background(tokens.sheetBg)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
            .then(outerRimMod)
    ) {
        FloatingWindowHeaderRow(
            headerDp, palette, tokens, title, shown.width, allowCollapse,
            contentVisible, onClose, onToggleCollapse, customHeader, dragHandle
        )
        FloatingWindowBodyFrame(
            shownHeightPx = shown.height,
            headerDp = headerDp,
            contentVisible = contentVisible,
            modifier = if (contentVisible) Modifier.weight(1f) else Modifier.height(0.dp),
            content = content
        )
        if (contentVisible) {
            FloatingWindowResizeBar(
                state, title, palette, tokens, availableW, availableH, minW, minH, imeBottom, onSaveGeometry
            )
        }
    }
}

@NonRestartableComposable
@Composable
private fun FloatingWindowHeaderRow(
    headerDp: Int,
    palette: PanelPalette,
    tokens: PanelOverlayTokens,
    title: String,
    windowWidthPx: Float,
    allowCollapse: Boolean,
    contentVisible: Boolean,
    onClose: (() -> Unit)?,
    onToggleCollapse: () -> Unit,
    customHeader: (@Composable RowScope.(Modifier, Boolean, () -> Unit) -> Unit)?,
    dragHandle: FloatingDragHandleMod
) {
    Column(
        Modifier.fillMaxWidth().height(headerDp.dp).background(tokens.surfaceCard)
    ) {
        Row(
            Modifier.fillMaxWidth().weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (customHeader != null) {
                customHeader(dragHandle.value, !contentVisible, onToggleCollapse)
            } else {
                FloatingWindowDefaultHeader(
                    title, windowWidthPx, palette, allowCollapse, contentVisible, onClose, onToggleCollapse, dragHandle
                )
            }
        }
        if (contentVisible) {
            HorizontalDivider(thickness = 1.dp, color = tokens.hairline)
        }
    }
}

internal fun resolveFloatingWindowBodyHeightPx(
    contentVisible: Boolean,
    constraintMaxHeightPx: Int,
    lastExpandedHeightPx: Int,
    fallbackExpandedHeightPx: Int
): Int = when {
    contentVisible && constraintMaxHeightPx > 0 -> constraintMaxHeightPx
    lastExpandedHeightPx > 0 -> lastExpandedHeightPx
    else -> fallbackExpandedHeightPx.coerceAtLeast(0)
}

@NonRestartableComposable
@Composable
private fun FloatingWindowBodyFrame(
    shownHeightPx: Float,
    headerDp: Int,
    contentVisible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val headerPx = with(density) { headerDp.dp.toPx() }
    val resizePx = with(density) { FLOATING_WINDOW_RESIZE_BAR_DP.dp.toPx() }
    val fallbackExpandedPx = ((shownHeightPx.takeIf { it.isFinite() } ?: 0f) - headerPx - resizePx)
        .takeIf { it.isFinite() }?.roundToInt()?.coerceAtLeast(0) ?: 0
    val lastExpandedHeightPx = remember { intArrayOf(0) }
    val semMod = if (contentVisible) Modifier else Modifier.clearAndSetSemantics {}
    Box(
        modifier.fillMaxWidth().focusProperties { canFocus = contentVisible }.then(semMod)
            .layout { measurable, bodyConstraints ->
                if (contentVisible && bodyConstraints.maxHeight > 0) {
                    lastExpandedHeightPx[0] = bodyConstraints.maxHeight
                }
                val bodyH = resolveFloatingWindowBodyHeightPx(
                    contentVisible = contentVisible,
                    constraintMaxHeightPx = bodyConstraints.maxHeight,
                    lastExpandedHeightPx = lastExpandedHeightPx[0],
                    fallbackExpandedHeightPx = fallbackExpandedPx
                )
                val placeable = measurable.measure(Constraints.fixed(bodyConstraints.maxWidth, bodyH))
                layout(bodyConstraints.maxWidth, if (contentVisible) bodyConstraints.maxHeight else 0) {
                    if (contentVisible) placeable.placeRelative(0, 0)
                }
            }
    ) {
        CompositionLocalProvider(LocalFloatingWindowContentVisible provides contentVisible) { content() }
    }
}

@Composable
private fun RowScope.FloatingWindowDefaultHeader(
    title: String,
    windowWidthPx: Float,
    palette: PanelPalette,
    allowCollapse: Boolean,
    contentVisible: Boolean,
    onClose: (() -> Unit)?,
    onToggleCollapse: () -> Unit,
    dragHandle: FloatingDragHandleMod
) {
    val density = LocalDensity.current
    val narrow = fileBrowserNarrowChrome(windowWidthPx / density.density, density.fontScale)
    Row(dragHandle.value.weight(1f).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!narrow) {
            Icon(Icons.DragHandle, null, Modifier.size(18.dp), tint = palette.textSecondary)
            Spacer(Modifier.width(6.dp))
        }
        Text(title, fontSize = 14.sp, color = palette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (allowCollapse) {
        FloatingWindowCollapseButton(narrow, contentVisible, palette, onToggleCollapse)
    }
    if (onClose != null) {
        IconButton(onClick = onClose, modifier = Modifier.size(if (narrow) 40.dp else 48.dp)) {
            Icon(Icons.Close, "关闭$title", tint = palette.textPrimary)
        }
    }
}

@NonRestartableComposable
@Composable
private fun FloatingWindowCollapseButton(
    narrow: Boolean,
    contentVisible: Boolean,
    palette: PanelPalette,
    onToggleCollapse: () -> Unit
) {
    val desc = if (contentVisible) "收起到标题栏" else "展开文件窗口"
    if (narrow) {
        IconButton(onClick = onToggleCollapse, modifier = Modifier.size(40.dp)) {
            Icon(if (contentVisible) Icons.KeyboardArrowUp else Icons.KeyboardArrowDown, desc, tint = palette.textPrimary)
        }
    } else {
        TextButton(onClick = onToggleCollapse, modifier = Modifier.height(48.dp)) {
            Text(if (contentVisible) "收起" else "展开", color = palette.textPrimary,
                modifier = Modifier.semantics { contentDescription = desc })
        }
    }
}

@NonRestartableComposable
@Composable
private fun FloatingWindowResizeBar(
    state: FloatingWindowGeometryState,
    title: String,
    palette: PanelPalette,
    tokens: PanelOverlayTokens,
    availableW: Float,
    availableH: Float,
    minW: Float,
    minH: Float,
    imeBottom: Int,
    onSaveGeometry: () -> Unit
) {
    Column(
        Modifier.fillMaxWidth().height(FLOATING_WINDOW_RESIZE_BAR_DP.dp).background(tokens.surfaceWell)
            .floatingWindowResize(state, title, availableW, availableH, minW, minH, imeBottom, onSaveGeometry)
    ) {
        HorizontalDivider(thickness = 1.dp, color = tokens.hairline)
        Box(
            Modifier.fillMaxWidth().weight(1f),
            contentAlignment = Alignment.CenterEnd
        ) {
            Icon(
                Icons.DragHandle,
                if (imeBottom > 0) "收起键盘后调整大小" else "拖动调整窗口大小",
                Modifier.padding(horizontal = 10.dp).size(18.dp).graphicsLayer { rotationZ = -45f },
                tint = palette.textSecondary
            )
        }
    }
}
