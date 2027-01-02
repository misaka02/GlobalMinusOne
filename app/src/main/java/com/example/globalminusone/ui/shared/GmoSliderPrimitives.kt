package com.example.globalminusone.ui.shared

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoColors
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import kotlinx.coroutines.CancellationException
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Opacity applied to non-active sheet regions while a slider row is being dragged. */
internal const val GMO_DRAG_PEEK_DIM_ALPHA: Float = 0.06f

/** Minimum touch target dimension (dp) for slider nudge, reset, value pill, and track controls. */
internal const val GMO_SLIDER_MIN_TOUCH_TARGET_DP: Int = 36

internal data class GmoSliderNudgeAccessibility(
    val contentDescription: String,
    val enabled: Boolean,
    val role: Role = Role.Button
)

internal fun resolveSliderNudgeAccessibility(
    label: String,
    isIncrement: Boolean,
    enabled: Boolean
): GmoSliderNudgeAccessibility {
    val cleanLabel = label.trim().ifEmpty { "数值" }
    val prefix = if (isIncrement) "增大" else "减小"
    return GmoSliderNudgeAccessibility(
        contentDescription = "$prefix$cleanLabel",
        enabled = enabled,
        role = Role.Button
    )
}

/**
 * Row-level drag-peek coordinator provided by inspector sheets.
 * While any [GmoSlimSliderRow] drags, non-active cards/chrome fade to [GMO_DRAG_PEEK_DIM_ALPHA]
 * while the active slider row remains crisp (`1.0f`) over the live panel canvas.
 */
@Stable
internal class GmoDragPeekState(
    private val onActiveSliderChanged: ((String?) -> Unit)? = null
) {
    var activeSliderId by mutableStateOf<String?>(null)
        private set

    val isPeeking: Boolean
        get() = activeSliderId != null

    fun beginDrag(sliderId: String) {
        if (sliderId.isBlank()) return
        if (activeSliderId != sliderId) {
            activeSliderId = sliderId
            onActiveSliderChanged?.invoke(sliderId)
        }
    }

    fun endDrag(sliderId: String) {
        if (activeSliderId == sliderId) {
            activeSliderId = null
            onActiveSliderChanged?.invoke(null)
        }
    }

    fun clear() {
        if (activeSliderId != null) {
            activeSliderId = null
            onActiveSliderChanged?.invoke(null)
        }
    }

    private var animatedDimAlphaProvider: (() -> Float)? = null

    fun bindAnimatedDimAlpha(provider: (() -> Float)?) {
        animatedDimAlphaProvider = provider
    }

    fun alphaFor(sliderId: String? = null, peekAlpha: Float = GMO_DRAG_PEEK_DIM_ALPHA): Float = when {
        activeSliderId == null -> 1f
        sliderId != null && activeSliderId == sliderId -> 1f
        else -> peekAlpha.coerceIn(0f, 1f)
    }

    /**
     * Draw/layer-phase alpha reader driven by the single sheet-root drag-peek animation so
     * dragging a slider never triggers frame-by-frame full-sheet recomposition.
     */
    fun currentAlphaFor(sliderId: String? = null, peekAlpha: Float = GMO_DRAG_PEEK_DIM_ALPHA): Float {
        val active = activeSliderId
        if (sliderId != null && active == sliderId) return 1f
        return animatedDimAlphaProvider?.invoke()?.coerceIn(0f, 1f) ?: alphaFor(sliderId, peekAlpha)
    }
}

internal val LocalGmoDragPeek = staticCompositionLocalOf<GmoDragPeekState?> { null }

/** Applies row-level 6% drag-peek dimming in the graphicsLayer phase with zero recomposition. */
@Composable
internal fun Modifier.gmoDragPeekChromeFade(enabled: Boolean = true): Modifier {
    val dragPeek = LocalGmoDragPeek.current
    if (!enabled || dragPeek == null) return this
    return this.graphicsLayer { alpha = dragPeek.currentAlphaFor(sliderId = null) }
}

internal enum class GmoSliderGestureDecision {
    UNDECIDED,
    START_HORIZONTAL_DRAG,
    YIELD_TO_VERTICAL_SCROLL
}

internal fun evaluateSliderDragDecision(
    dxAbs: Float,
    dyAbs: Float,
    touchSlop: Float
): GmoSliderGestureDecision {
    val safeSlop = if (touchSlop.isFinite()) touchSlop.coerceAtLeast(1f) else 1f
    val safeDx = if (dxAbs.isFinite()) abs(dxAbs) else 0f
    val safeDy = if (dyAbs.isFinite()) abs(dyAbs) else 0f
    return when {
        safeDy > safeSlop && safeDy >= safeDx -> GmoSliderGestureDecision.YIELD_TO_VERTICAL_SCROLL
        safeDx > safeSlop && safeDx > safeDy * 1.15f -> GmoSliderGestureDecision.START_HORIZONTAL_DRAG
        else -> GmoSliderGestureDecision.UNDECIDED
    }
}

internal fun sliderReleaseTravelPx(
    downX: Float,
    downY: Float,
    releaseX: Float,
    releaseY: Float,
    trackedMaxTravelPx: Float
): Float {
    val baseTravel = if (trackedMaxTravelPx.isFinite()) trackedMaxTravelPx.coerceAtLeast(0f) else Float.POSITIVE_INFINITY
    if (!downX.isFinite() || !downY.isFinite() || !releaseX.isFinite() || !releaseY.isFinite()) {
        return Float.POSITIVE_INFINITY
    }
    val releaseTravel = hypot(abs(releaseX - downX), abs(releaseY - downY))
    return if (releaseTravel.isFinite()) maxOf(baseTravel, releaseTravel) else Float.POSITIVE_INFINITY
}

internal fun shouldCommitSliderTap(
    startedDrag: Boolean,
    yieldedToScroll: Boolean,
    pointerCancelled: Boolean,
    maxTravelPx: Float,
    touchSlop: Float
): Boolean {
    if (startedDrag || yieldedToScroll || pointerCancelled) return false
    val safeSlop = if (touchSlop.isFinite()) touchSlop.coerceAtLeast(1f) else 1f
    val safeTravel = if (maxTravelPx.isFinite()) maxTravelPx else Float.POSITIVE_INFINITY
    return safeTravel <= safeSlop
}

internal fun shouldInvokeSliderFinished(
    dispatchedValue: Boolean,
    pointerCancelled: Boolean = false
): Boolean = dispatchedValue && !pointerCancelled

private fun isValidSliderRange(valueRange: ClosedFloatingPointRange<Float>): Boolean {
    val start = valueRange.start
    val end = valueRange.endInclusive
    return start.isFinite() && end.isFinite() && start < end && (end - start).isFinite()
}

internal fun fractionForSliderValue(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>
): Float {
    if (!isValidSliderRange(valueRange) || !value.isFinite()) return 0f
    val span = valueRange.endInclusive - valueRange.start
    return ((value - valueRange.start) / span).coerceIn(0f, 1f)
}

private fun fallbackInvalidSliderRange(rawValue: Float, start: Float, end: Float): Float = when {
    rawValue.isFinite() -> rawValue
    start.isFinite() -> start
    end.isFinite() -> end
    else -> 0f
}

private fun resolveNonDivisibleLastGridStop(start: Float, end: Float, step: Float): Float? {
    val span = end - start
    if (!span.isFinite()) return null
    val totalSteps = span / step
    if (!totalSteps.isFinite() || totalSteps > Int.MAX_VALUE.toFloat()) return null
    val lastGridValue = (start + floor(totalSteps) * step).coerceIn(start, end)
    val eps = 1e-5f * maxOf(1f, step)
    return if (end - lastGridValue > eps) lastGridValue else null
}

internal fun stepSliderValue(
    rawValue: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    step: Float
): Float {
    val start = valueRange.start
    val end = valueRange.endInclusive
    if (!start.isFinite() || !end.isFinite()) return fallbackInvalidSliderRange(rawValue, start, end)
    if (start >= end) return start
    val clamped = (if (rawValue.isFinite()) rawValue else start).coerceIn(start, end)
    if (!step.isFinite() || step <= 0f) return clamped
    val lastGridStop = resolveNonDivisibleLastGridStop(start, end, step)
    if (lastGridStop != null && clamped >= lastGridStop) {
        val eps = 1e-5f * maxOf(1f, step)
        val midpoint = lastGridStop + (end - lastGridStop) * 0.5f
        return if (clamped >= midpoint - eps) end else lastGridStop
    }
    val stepCount = (clamped - start) / step
    if (!stepCount.isFinite() || abs(stepCount) > Int.MAX_VALUE.toFloat()) return clamped
    val stepped = start + stepCount.roundToInt() * step
    return if (stepped.isFinite()) stepped.coerceIn(start, end) else clamped
}

internal fun valueForSliderFraction(
    fraction: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    step: Float = 0f,
    fallbackFraction: Float = 0f
): Float {
    if (!isValidSliderRange(valueRange)) return stepSliderValue(Float.NaN, valueRange, step)
    val safeFallback = if (fallbackFraction.isFinite()) fallbackFraction.coerceIn(0f, 1f) else 0f
    val clampedFraction = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else safeFallback
    val raw = valueRange.start + clampedFraction * (valueRange.endInclusive - valueRange.start)
    return stepSliderValue(raw, valueRange, step)
}

internal fun resolveSliderDragFraction(
    xPx: Float,
    widthPx: Float,
    thumbRadiusPx: Float,
    fallbackFraction: Float? = null
): Float? {
    val safeFallback = fallbackFraction?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
    if (!xPx.isFinite() || !widthPx.isFinite() || !thumbRadiusPx.isFinite() || widthPx <= 0f) {
        return safeFallback
    }
    val safeRadius = thumbRadiusPx.coerceAtLeast(0f)
    val usableWidth = (widthPx - safeRadius * 2f).coerceAtLeast(1f)
    if (!usableWidth.isFinite()) return safeFallback
    val normalized = (xPx - safeRadius) / usableWidth
    return if (normalized.isFinite()) normalized.coerceIn(0f, 1f) else safeFallback
}

private fun resolveStepBackFromNonGridEnd(
    current: Float,
    effectiveDelta: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    step: Float
): Float? {
    if (!isValidSliderRange(valueRange) || !step.isFinite() || step <= 0f) return null
    val eps = 1e-5f * maxOf(1f, step)
    if (effectiveDelta >= 0f || abs(effectiveDelta) > step + eps) return null
    val lastGridStop = resolveNonDivisibleLastGridStop(valueRange.start, valueRange.endInclusive, step) ?: return null
    return if (current > lastGridStop + eps) lastGridStop else null
}

internal fun nudgeSliderValue(
    current: Float,
    delta: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    step: Float = 0f
): Float {
    val safeCurrent = if (current.isFinite()) current else valueRange.start
    val safeDelta = if (delta.isFinite()) delta else 0f
    if (safeDelta == 0f) return stepSliderValue(safeCurrent, valueRange, step)
    val hasValidStep = step.isFinite() && step > 0f
    val effectiveDelta = if (hasValidStep && abs(safeDelta) < step) {
        if (safeDelta > 0f) step else -step
    } else {
        safeDelta
    }
    resolveStepBackFromNonGridEnd(safeCurrent, effectiveDelta, valueRange, step)?.let { return it }
    val snapped = stepSliderValue(safeCurrent + effectiveDelta, valueRange, step)
    if (hasValidStep && snapped == stepSliderValue(safeCurrent, valueRange, step)) {
        val fallbackStep = if (effectiveDelta > 0f) step else -step
        return stepSliderValue(safeCurrent + fallbackStep, valueRange, step)
    }
    return snapped
}

/**
 * Canonical high-density slim slider row (`4dp` rounded track + `16dp` white thumb with `2dp`
 * accent ring). Header integrates `label + optional reset + (−) + clickable tnum value pill + (+)`
 * on a single row and hooks into [LocalGmoDragPeek] for row-level 6% live canvas peek.
 */
@Composable
internal fun GmoSlimSliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueText: String,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    sliderId: String = label,
    step: Float = 1f,
    nudgeStep: Float = step,
    enabled: Boolean = true,
    showNudgeButtons: Boolean = true,
    dragPeekEnabled: Boolean = true,
    onValueClick: (() -> Unit)? = null,
    onReset: (() -> Unit)? = null,
    onValueChangeFinished: (() -> Unit)? = null,
    onValueChangeCancelled: (() -> Unit)? = null,
    onDragActiveChange: ((Boolean) -> Unit)? = null,
    hint: String? = null,
    onShowHint: ((String) -> Unit)? = null,
    colors: GmoColors = GmoTheme.colors
) {
    val dragPeek = LocalGmoDragPeek.current
    val resolvedId = remember(sliderId, label) { sliderId.ifBlank { label } }
    var isDragging by remember { mutableStateOf(false) }
    val latestOnDragActive by rememberUpdatedState(onDragActiveChange)
    val latestDragPeek by rememberUpdatedState(dragPeek)

    DisposableEffect(resolvedId, dragPeekEnabled) {
        onDispose {
            if (dragPeekEnabled) {
                latestDragPeek?.endDrag(resolvedId)
            }
            latestOnDragActive?.invoke(false)
        }
    }

    val peekMod = if (dragPeekEnabled && dragPeek != null) {
        Modifier.gmoActiveSliderRowPeek(dragPeek, resolvedId, colors.surfaceCard, colors.accentRing)
    } else {
        Modifier
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(peekMod)
            .alpha(if (enabled) 1f else 0.45f),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        GmoSlimSliderHeader(
            label = label,
            value = value,
            valueRange = valueRange,
            valueText = valueText,
            nudgeStep = nudgeStep,
            step = step,
            enabled = enabled,
            showNudgeButtons = showNudgeButtons,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            onValueClick = onValueClick,
            onReset = onReset,
            hint = hint,
            onShowHint = onShowHint,
            colors = colors
        )
        GmoSlimSliderTrack(
            label = label,
            value = value,
            valueRange = valueRange,
            step = step,
            enabled = enabled,
            isDragging = isDragging,
            valueText = valueText,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            onValueChangeCancelled = onValueChangeCancelled,
            onDragStateChange = { active ->
                isDragging = active
                if (dragPeekEnabled) {
                    if (active) dragPeek?.beginDrag(resolvedId) else dragPeek?.endDrag(resolvedId)
                }
                onDragActiveChange?.invoke(active)
            },
            colors = colors
        )
    }
}

@Composable
private fun GmoSlimSliderHeader(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueText: String,
    nudgeStep: Float,
    step: Float,
    enabled: Boolean,
    showNudgeButtons: Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: (() -> Unit)?,
    onValueClick: (() -> Unit)?,
    onReset: (() -> Unit)?,
    hint: String?,
    onShowHint: ((String) -> Unit)?,
    colors: GmoColors
) {
    val validRange = isValidSliderRange(valueRange)
    val canDecrement = enabled && validRange && value.isFinite() && value > valueRange.start + 1e-4f
    val canIncrement = enabled && validRange && value.isFinite() && value < valueRange.endInclusive - 1e-4f
    val effectiveNudge = if (nudgeStep.isFinite() && nudgeStep > 0f) nudgeStep else 1f
    val decA11y = resolveSliderNudgeAccessibility(label, isIncrement = false, enabled = canDecrement)
    val incA11y = resolveSliderNudgeAccessibility(label, isIncrement = true, enabled = canIncrement)

    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = GMO_SLIDER_MIN_TOUCH_TARGET_DP.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        GmoSliderLabelSlot(
            label = label,
            hint = hint,
            onShowHint = onShowHint,
            colors = colors,
            modifier = Modifier.weight(1f).padding(end = 4.dp)
        )
        if (onReset != null) {
            GmoSliderActionIcon(
                icon = Icons.Rounded.RestartAlt,
                contentDescription = "重置$label",
                enabled = enabled,
                hint = "将「$label」恢复默认值",
                onShowHint = onShowHint,
                colors = colors,
                onClick = onReset
            )
        }
        if (showNudgeButtons) {
            GmoSliderNudgeButton(
                symbol = "−",
                a11y = decA11y,
                colors = colors,
                onClick = { dispatchSliderNudge(value, -effectiveNudge, valueRange, step, onValueChange, onValueChangeFinished) }
            )
        }
        GmoSliderValuePill(
            valueText = valueText,
            enabled = enabled,
            onValueClick = onValueClick,
            onShowHint = onShowHint,
            colors = colors
        )
        if (showNudgeButtons) {
            GmoSliderNudgeButton(
                symbol = "+",
                a11y = incA11y,
                colors = colors,
                onClick = { dispatchSliderNudge(value, effectiveNudge, valueRange, step, onValueChange, onValueChangeFinished) }
            )
        }
    }
}

private fun dispatchSliderNudge(
    current: Float,
    delta: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    step: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: (() -> Unit)?
) {
    val next = nudgeSliderValue(current, delta, valueRange, step)
    if (next != current) {
        onValueChange(next)
        onValueChangeFinished?.invoke()
    }
}

@Composable
private fun GmoSliderLabelSlot(
    label: String,
    hint: String?,
    onShowHint: ((String) -> Unit)?,
    colors: GmoColors,
    modifier: Modifier = Modifier
) {
    val labelMod = if (onShowHint != null && !hint.isNullOrBlank()) {
        modifier
            .clip(RoundedCornerShape(6.dp))
            .clickableWithHint(hint = hint, onShowHint = onShowHint, onClick = { onShowHint(hint) })
    } else {
        modifier
    }
    Text(
        text = label,
        style = GmoTypography.rowLabel,
        color = colors.textPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = labelMod
    )
}

@Composable
private fun GmoSliderActionIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    enabled: Boolean,
    hint: String?,
    onShowHint: ((String) -> Unit)?,
    colors: GmoColors,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp)
    val clickMod = if (onShowHint != null && !hint.isNullOrBlank()) {
        Modifier.clickableWithHint(hint = hint, onShowHint = onShowHint, enabled = enabled, onClick = onClick)
    } else {
        Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    }
    Box(
        modifier = Modifier
            .size(GMO_SLIDER_MIN_TOUCH_TARGET_DP.dp)
            .clip(shape)
            .then(clickMod)
            .semantics(mergeDescendants = true) {
                this.contentDescription = contentDescription
                role = Role.Button
                if (!enabled) disabled()
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(shape)
                .background(colors.surfaceControl)
                .alpha(if (enabled) 1f else 0.38f),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

@Composable
private fun GmoSliderNudgeButton(
    symbol: String,
    a11y: GmoSliderNudgeAccessibility,
    colors: GmoColors,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp)
    Box(
        modifier = Modifier
            .size(GMO_SLIDER_MIN_TOUCH_TARGET_DP.dp)
            .clip(shape)
            .clickable(enabled = a11y.enabled, role = a11y.role, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = a11y.contentDescription
                role = a11y.role
                if (!a11y.enabled) disabled()
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = 30.dp, height = 28.dp)
                .clip(shape)
                .background(colors.surfaceControl)
                .alpha(if (a11y.enabled) 1f else 0.38f),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = symbol,
                style = GmoTypography.numericValue,
                color = colors.textPrimary
            )
        }
    }
}

@Composable
private fun GmoSliderValuePill(
    valueText: String,
    enabled: Boolean,
    onValueClick: (() -> Unit)?,
    onShowHint: ((String) -> Unit)?,
    colors: GmoColors
) {
    val clickable = onValueClick != null && enabled
    val shape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp)
    val bgColor = if (clickable) colors.accentSoft else colors.surfaceWell
    val fgColor = if (clickable) colors.accentText else colors.textPrimary
    val clickMod = when {
        clickable && onShowHint != null -> Modifier.clickableWithHint(
            hint = "点击数值可直接输入精确数字",
            onShowHint = onShowHint,
            enabled = true,
            onClick = { onValueClick?.invoke() }
        )
        clickable -> Modifier.clickable(role = Role.Button, onClick = { onValueClick?.invoke() })
        else -> Modifier
    }
    Box(
        modifier = Modifier
            .heightIn(min = GMO_SLIDER_MIN_TOUCH_TARGET_DP.dp)
            .widthIn(min = 46.dp)
            .clip(shape)
            .then(clickMod),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .widthIn(min = 44.dp)
                .heightIn(min = 28.dp)
                .clip(shape)
                .background(bgColor)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = valueText,
                style = GmoTypography.numericValue,
                color = fgColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun GmoSlimSliderTrack(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    step: Float,
    enabled: Boolean,
    isDragging: Boolean,
    valueText: String,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: (() -> Unit)?,
    onValueChangeCancelled: (() -> Unit)?,
    onDragStateChange: (Boolean) -> Unit,
    colors: GmoColors
) {
    var widthPx by remember { mutableFloatStateOf(0f) }
    val latestValueRange by rememberUpdatedState(valueRange)
    val latestStep by rememberUpdatedState(step)
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val latestOnFinished by rememberUpdatedState(onValueChangeFinished)
    val latestOnCancelled by rememberUpdatedState(onValueChangeCancelled)
    val latestOnDragState by rememberUpdatedState(onDragStateChange)

    val fraction = fractionForSliderValue(value, valueRange)
    val gestureMod = if (enabled) {
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                handleGmoSliderGesture(
                    readWidthPx = { widthPx },
                    thumbRadiusPx = (GmoMetricsDp.SLIDER_THUMB_SIZE.dp / 2).toPx(),
                    touchSlop = viewConfiguration.touchSlop,
                    onFraction = { targetFraction ->
                        latestOnValueChange(valueForSliderFraction(targetFraction, latestValueRange, latestStep))
                    },
                    onDragState = { latestOnDragState(it) },
                    onFinished = { latestOnFinished?.invoke() },
                    onCancelled = { latestOnCancelled?.invoke() }
                )
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(GMO_SLIDER_MIN_TOUCH_TARGET_DP.dp)
            .onSizeChanged { widthPx = it.width.toFloat() }
            .then(gestureMod)
            .semantics {
                contentDescription = label
                stateDescription = valueText
                if (isValidSliderRange(valueRange)) {
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        current = value.takeIf { it.isFinite() }?.coerceIn(valueRange.start, valueRange.endInclusive)
                            ?: valueRange.start,
                        range = valueRange
                    )
                }
                if (enabled) {
                    setProgress { requested ->
                        if (!isValidSliderRange(latestValueRange) || !requested.isFinite()) {
                            false
                        } else {
                            latestOnValueChange(stepSliderValue(requested, latestValueRange, latestStep))
                            latestOnFinished?.invoke()
                            true
                        }
                    }
                } else {
                    disabled()
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(GMO_SLIDER_MIN_TOUCH_TARGET_DP.dp)) {
            drawGmoSlimSlider(
                fraction = fraction,
                isDragging = isDragging,
                colors = colors
            )
        }
    }
}

private fun Modifier.gmoActiveSliderRowPeek(
    dragPeek: GmoDragPeekState,
    resolvedId: String,
    activeCardColor: Color,
    activeRingColor: Color
): Modifier = this
    .graphicsLayer { alpha = dragPeek.currentAlphaFor(sliderId = resolvedId) }
    .drawBehind {
        if (dragPeek.activeSliderId == resolvedId) {
            val padH = 8.dp.toPx()
            val padV = 4.dp.toPx()
            val radius = GmoMetricsDp.WELL_RADIUS.dp.toPx()
            val corner = CornerRadius(radius, radius)
            val rectTopLeft = Offset(-padH, -padV)
            val rectSize = Size(size.width + padH * 2f, size.height + padV * 2f)
            drawRoundRect(
                color = activeCardColor.copy(alpha = 0.96f),
                topLeft = rectTopLeft,
                size = rectSize,
                cornerRadius = corner
            )
            drawRoundRect(
                color = activeRingColor,
                topLeft = rectTopLeft,
                size = rectSize,
                cornerRadius = corner,
                style = Stroke(width = 1.dp.toPx())
            )
        }
    }

internal class GmoSliderGestureTracker(
    private val downPosition: Offset,
    private val touchSlop: Float,
    private val dispatchAt: (Float) -> Unit,
    private val onDragState: (Boolean) -> Unit
) {
    var startedDrag: Boolean = false
        private set
    var dispatchedValue: Boolean = false
        private set
    private var yieldedToScroll: Boolean = false
    var pointerCancelled: Boolean = false
        private set
    private var maxTravelPx: Float = 0f

    /** Returns `true` to continue tracking pointer events, `false` to finish the gesture. */
    fun onPointerChange(change: androidx.compose.ui.input.pointer.PointerInputChange?): Boolean {
        if (change == null) {
            pointerCancelled = true
            return false
        }
        if (!change.pressed) {
            handleRelease(change)
            return false
        }
        if (change.isConsumed) {
            pointerCancelled = true
            return false
        }
        return handleMove(change)
    }

    private fun handleRelease(change: androidx.compose.ui.input.pointer.PointerInputChange) {
        if (downPosition.x.isFinite() && downPosition.y.isFinite() &&
            change.position.x.isFinite() && change.position.y.isFinite()
        ) {
            maxTravelPx = sliderReleaseTravelPx(
                downX = downPosition.x,
                downY = downPosition.y,
                releaseX = change.position.x,
                releaseY = change.position.y,
                trackedMaxTravelPx = maxTravelPx
            )
        }
        if (change.isConsumed) {
            pointerCancelled = true
        } else if (
            downPosition.x.isFinite() &&
            shouldCommitSliderTap(startedDrag, yieldedToScroll, pointerCancelled, maxTravelPx, touchSlop)
        ) {
            change.consume()
            dispatchAt(downPosition.x)
            dispatchedValue = true
        }
    }

    private fun handleMove(change: androidx.compose.ui.input.pointer.PointerInputChange): Boolean {
        if (!downPosition.x.isFinite() || !downPosition.y.isFinite() ||
            !change.position.x.isFinite() || !change.position.y.isFinite()
        ) {
            if (startedDrag) change.consume()
            return true
        }
        val dxAbs = abs(change.position.x - downPosition.x)
        val dyAbs = abs(change.position.y - downPosition.y)
        val travel = hypot(dxAbs, dyAbs)
        if (!dxAbs.isFinite() || !dyAbs.isFinite() || !travel.isFinite()) {
            if (startedDrag) change.consume()
            return true
        }
        maxTravelPx = maxOf(maxTravelPx, travel)
        if (!startedDrag) {
            when (evaluateSliderDragDecision(dxAbs, dyAbs, touchSlop)) {
                GmoSliderGestureDecision.YIELD_TO_VERTICAL_SCROLL -> {
                    yieldedToScroll = true
                    return false
                }
                GmoSliderGestureDecision.START_HORIZONTAL_DRAG -> {
                    startedDrag = true
                    onDragState(true)
                }
                GmoSliderGestureDecision.UNDECIDED -> return true
            }
        }
        change.consume()
        dispatchAt(change.position.x)
        dispatchedValue = true
        return true
    }
}

private suspend fun AwaitPointerEventScope.handleGmoSliderGesture(
    readWidthPx: () -> Float,
    thumbRadiusPx: Float,
    touchSlop: Float,
    onFraction: (Float) -> Unit,
    onDragState: (Boolean) -> Unit,
    onFinished: () -> Unit,
    onCancelled: () -> Unit
) {
    val down = awaitFirstDown(requireUnconsumed = false)
    if (!down.position.x.isFinite() || !down.position.y.isFinite()) return
    var lastValidFraction: Float? = null
    val tracker = GmoSliderGestureTracker(
        downPosition = down.position,
        touchSlop = touchSlop,
        dispatchAt = { xPx ->
            val resolved = resolveSliderDragFraction(
                xPx = xPx,
                widthPx = readWidthPx(),
                thumbRadiusPx = thumbRadiusPx,
                fallbackFraction = lastValidFraction
            )
            if (resolved != null) {
                lastValidFraction = resolved
                onFraction(resolved)
            }
        },
        onDragState = onDragState
    )
    var coroutineCancelled = false
    try {
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id }
            if (!tracker.onPointerChange(change)) break
        }
    } catch (ce: CancellationException) {
        coroutineCancelled = true
        throw ce
    } finally {
        if (tracker.startedDrag) onDragState(false)
        if (!coroutineCancelled && shouldInvokeSliderFinished(tracker.dispatchedValue, tracker.pointerCancelled)) {
            onFinished()
        } else if (tracker.dispatchedValue && (coroutineCancelled || tracker.pointerCancelled)) {
            onCancelled()
        }
    }
}

private fun DrawScope.drawGmoSlimSlider(
    fraction: Float,
    isDragging: Boolean,
    colors: GmoColors
) {
    val trackHeightPx = GmoMetricsDp.SLIDER_TRACK_HEIGHT.dp.toPx()
    val thumbRadiusPx = (GmoMetricsDp.SLIDER_THUMB_SIZE.dp / 2).toPx()
    val centerY = size.height / 2f
    val trackStart = thumbRadiusPx
    val trackEnd = (size.width - thumbRadiusPx).coerceAtLeast(trackStart)
    val usableWidth = (trackEnd - trackStart).coerceAtLeast(0f)
    val thumbCenterX = trackStart + usableWidth * fraction
    val corner = CornerRadius(trackHeightPx / 2f, trackHeightPx / 2f)

    drawRoundRect(
        color = colors.surfaceTrack,
        topLeft = Offset(trackStart, centerY - trackHeightPx / 2f),
        size = Size(usableWidth, trackHeightPx),
        cornerRadius = corner
    )
    if (thumbCenterX > trackStart) {
        drawRoundRect(
            color = colors.accent,
            topLeft = Offset(trackStart, centerY - trackHeightPx / 2f),
            size = Size(thumbCenterX - trackStart, trackHeightPx),
            cornerRadius = corner
        )
    }
    if (isDragging) {
        drawCircle(
            color = colors.accentSoft,
            radius = thumbRadiusPx + 5.dp.toPx(),
            center = Offset(thumbCenterX, centerY)
        )
    }
    val activeRadius = if (isDragging) thumbRadiusPx * 1.08f else thumbRadiusPx
    val ringWidthPx = 2.dp.toPx()
    drawCircle(
        color = Color.White,
        radius = activeRadius - ringWidthPx / 2f,
        center = Offset(thumbCenterX, centerY)
    )
    drawCircle(
        color = colors.accent,
        radius = activeRadius - ringWidthPx / 2f,
        center = Offset(thumbCenterX, centerY),
        style = Stroke(width = ringWidthPx)
    )
}
