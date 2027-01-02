package com.example.globalminusone.ui.settings

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.shared.GmoCompactSwitch
import com.example.globalminusone.ui.shared.GmoHorizontalPresetRail
import com.example.globalminusone.ui.shared.GmoPresetChipItem
import com.example.globalminusone.ui.shared.GmoSectionCaption
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.GmoSegmentOption
import com.example.globalminusone.ui.shared.GmoSegmentedControl
import com.example.globalminusone.ui.shared.GmoSlimSliderRow
import com.example.globalminusone.ui.shared.LocalSettingsMotionMs
import com.example.globalminusone.ui.shared.SettingsMicroHintBanner
import com.example.globalminusone.ui.shared.clickableWithHint
import com.example.globalminusone.ui.shared.rememberLongPressHintState

internal fun shouldUseSegmentedControlForOptionCount(optionCount: Int): Boolean = optionCount in 2..4

internal fun resolveWorkspaceSliderStep(range: ClosedFloatingPointRange<Float>): Float {
    val span = (range.endInclusive - range.start).takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
    return when {
        span <= 2f -> 0.01f
        span >= 1000f -> 50f
        else -> 1f
    }
}

internal fun resolveWorkspaceSliderNudgeStep(range: ClosedFloatingPointRange<Float>): Float {
    val span = (range.endInclusive - range.start).takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
    return when {
        span <= 2f -> 0.05f
        span >= 1000f -> 50f
        span >= 500f -> 10f
        else -> 1f
    }
}

@NonRestartableComposable @Composable
internal fun WorkspaceSectionCard(
    title: String,
    modifier: Modifier = Modifier,
    badge: String = "",
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = GmoTheme.colors
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        GmoSectionCaption(
            title = title,
            colors = colors,
            trailing = if (badge.isNotBlank()) {
                {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp))
                            .background(colors.accentSoft)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = badge,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.accentText,
                            maxLines = 1
                        )
                    }
                }
            } else null
        )
        GmoSectionCard(
            contentSpacing = 10.dp,
            colors = colors,
            content = content
        )
    }
}

@NonRestartableComposable @Composable
internal fun WorkspaceSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String = "",
    enabled: Boolean = true
) {
    val colors = GmoTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                text = title,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) colors.textPrimary else colors.textMuted
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 11.5.sp,
                    lineHeight = 15.5.sp,
                    color = if (enabled) colors.textSecondary else colors.textMuted
                )
            }
        }
        GmoCompactSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = colors
        )
    }
}

internal fun sanitizeSliderValue(value: Float, range: ClosedFloatingPointRange<Float>): Float {
    val start = range.start.takeIf { it.isFinite() } ?: 0f
    val end = range.endInclusive.takeIf { it.isFinite() } ?: start
    val lo = minOf(start, end)
    val hi = maxOf(start, end)
    val safeVal = value.takeIf { it.isFinite() } ?: lo
    return safeVal.coerceIn(lo, hi)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkspaceOptionStrip(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    optionHints: List<String> = emptyList(),
    animMs: Int = LocalSettingsMotionMs.current
) {
    val colors = GmoTheme.colors
    val hintState = rememberLongPressHintState()
    val hasHints = optionHints.any { it.isNotBlank() }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title.isNotBlank()) {
            WorkspaceOptionTitleRow(title = title, enabled = enabled, hasHints = hasHints)
        }
        if (shouldUseSegmentedControlForOptionCount(options.size)) {
            val segmentOptions = remember(options, optionHints, enabled) {
                options.mapIndexed { idx, label ->
                    GmoSegmentOption(
                        value = idx,
                        label = label,
                        hint = optionHints.getOrNull(idx),
                        enabled = enabled
                    )
                }
            }
            GmoSegmentedControl(
                options = segmentOptions,
                selected = selectedIndex,
                onSelect = onSelect,
                enabled = enabled,
                onShowHint = if (hasHints) hintState::show else null,
                colors = colors
            )
        } else {
            FlowRow(
                modifier = Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.45f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                options.forEachIndexed { idx, label ->
                    WorkspaceOptionChip(
                        label = label,
                        selected = idx == selectedIndex,
                        enabled = enabled,
                        hint = optionHints.getOrNull(idx),
                        onShowHint = hintState::show,
                        onClick = { onSelect(idx) }
                    )
                }
            }
        }
        SettingsMicroHintBanner(hintState = hintState, animMs = animMs)
    }
}

@NonRestartableComposable
@Composable
private fun WorkspaceOptionTitleRow(title: String, enabled: Boolean, hasHints: Boolean) {
    val colors = GmoTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) colors.textSecondary else colors.textMuted,
            modifier = Modifier.weight(1f)
        )
        if (hasHints) {
            Text(text = "长按看说明", fontSize = 10.sp, color = colors.textMuted)
        }
    }
}

@NonRestartableComposable
@Composable
private fun WorkspaceOptionChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    hint: String?,
    onShowHint: (String) -> Unit,
    onClick: () -> Unit
) {
    val colors = GmoTheme.colors
    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    val bg = if (selected) colors.accentSoft else colors.surfaceWell
    val fg = when {
        !enabled -> colors.textMuted
        selected -> colors.accentText
        else -> colors.textSecondary
    }
    val ringMod = if (selected) Modifier.border(1.dp, colors.accentRing, shape) else Modifier
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = 32.dp)
            .clip(shape)
            .background(bg)
            .then(ringMod)
            .clickableWithHint(hint = hint, onShowHint = onShowHint, enabled = enabled, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

internal fun resolveWorkspaceSliderDisplay(
    enabled: Boolean,
    value: Float,
    draftValue: Float?,
    valueText: String,
    range: ClosedFloatingPointRange<Float>,
    valueTextFormatter: ((Float) -> String)?
): Pair<Float, String> {
    val activeDraft = if (enabled) draftValue else null
    val currentVal = sanitizeSliderValue(activeDraft ?: value, range)
    val effectiveText = if (activeDraft != null && valueTextFormatter != null) {
        valueTextFormatter(currentVal)
    } else {
        valueText
    }
    return currentVal to effectiveText
}

private class WorkspaceSliderDragSession {
    var draftValue by mutableStateOf<Float?>(null)
    private var dragOriginValue: Float? = null
    private var emittedDuringDrag: Boolean = false
    private val throttle = SliderDragThrottle()

    fun reset() {
        draftValue = null
        dragOriginValue = null
        emittedDuringDrag = false
        throttle.reset()
    }

    fun onDragStep(
        rawValue: Float,
        persistedValue: Float,
        safeRange: ClosedFloatingPointRange<Float>,
        nowMs: Long,
        emit: (Float) -> Unit
    ) {
        val clamped = sanitizeSliderValue(rawValue, safeRange)
        if (dragOriginValue == null) dragOriginValue = sanitizeSliderValue(persistedValue, safeRange)
        draftValue = clamped
        if (throttle.shouldEmit(nowMs)) {
            emittedDuringDrag = true
            emit(clamped)
        }
    }

    fun finish(emit: (Float) -> Unit) {
        val finalVal = draftValue
        reset()
        if (finalVal != null) emit(finalVal)
    }

    fun cancel(emit: (Float) -> Unit) {
        val rollbackVal = if (emittedDuringDrag) dragOriginValue else null
        reset()
        if (rollbackVal != null) emit(rollbackVal)
    }
}

@Composable
internal fun WorkspaceSliderRow(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueText: String,
    onValueChange: (Float) -> Unit,
    onReset: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueTextFormatter: ((Float) -> String)? = null
) {
    val colors = GmoTheme.colors
    val latestOnChange by rememberUpdatedState(onValueChange)
    val latestValue by rememberUpdatedState(value)
    val dragSession = remember { WorkspaceSliderDragSession() }
    LaunchedEffect(enabled) {
        if (!enabled) dragSession.reset()
    }
    val safeRange = remember(range) {
        val s = range.start.takeIf { it.isFinite() } ?: 0f
        val e = range.endInclusive.takeIf { it.isFinite() } ?: s
        minOf(s, e)..maxOf(s, e)
    }
    val step = remember(safeRange) { resolveWorkspaceSliderStep(safeRange) }
    val nudgeStep = remember(safeRange) { resolveWorkspaceSliderNudgeStep(safeRange) }
    val (currentVal, effectiveValueText) = resolveWorkspaceSliderDisplay(
        enabled = enabled,
        value = value,
        draftValue = dragSession.draftValue,
        valueText = valueText,
        range = safeRange,
        valueTextFormatter = valueTextFormatter
    )

    GmoSlimSliderRow(
        label = title,
        value = currentVal,
        valueRange = safeRange,
        valueText = effectiveValueText,
        onValueChange = { v ->
            if (enabled) dragSession.onDragStep(v, latestValue, safeRange, SystemClock.elapsedRealtime(), latestOnChange)
        },
        modifier = modifier,
        step = step,
        nudgeStep = nudgeStep,
        enabled = enabled,
        showNudgeButtons = true,
        dragPeekEnabled = false,
        onReset = if (enabled) onReset else null,
        onValueChangeFinished = { if (enabled) dragSession.finish(latestOnChange) else dragSession.reset() },
        onValueChangeCancelled = { if (enabled) dragSession.cancel(latestOnChange) else dragSession.reset() },
        colors = colors
    )
}

@NonRestartableComposable @Composable
internal fun WorkspaceActionRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: String = "",
    enabled: Boolean = true
) {
    val colors = GmoTheme.colors
    val titleColor = if (enabled) colors.textPrimary else colors.textMuted
    val subtitleColor = if (enabled) colors.textSecondary else colors.textMuted
    val trailingColor = if (enabled) colors.accentText else colors.textMuted
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = colors.surfaceWell,
        modifier = modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = titleColor)
                if (subtitle.isNotBlank()) {
                    Text(subtitle, fontSize = 11.5.sp, color = subtitleColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (trailing.isNotBlank()) {
                Text(trailing, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = trailingColor)
            }
            if (enabled) {
                Icon(Icons.Rounded.KeyboardArrowRight, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@NonRestartableComposable @Composable
internal fun WorkspaceColorSwatchStrip(
    title: String,
    choices: List<Pair<String, Long>>,
    selectedHex: Long,
    enabled: Boolean = true,
    onSelect: (Long) -> Unit
) {
    val colors = GmoTheme.colors
    val normalizedSelected = if (selectedHex < 0L) -1L else (selectedHex and 0x00FFFFFFL)
    val items = choices.map { (label, hex) ->
        val norm = if (hex < 0L) -1L else (hex and 0x00FFFFFFL)
        GmoPresetChipItem(
            value = norm,
            label = label,
            swatchColor = if (hex < 0L) null else Color((hex and 0x00FFFFFFL) or 0xFF000000L)
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = if (enabled) colors.textSecondary else colors.textMuted)
        GmoHorizontalPresetRail(
            items = items,
            selected = normalizedSelected,
            enabled = enabled,
            onSelect = { norm ->
                val raw = choices.firstOrNull { (_, hex) ->
                    val h = if (hex < 0L) -1L else (hex and 0x00FFFFFFL)
                    h == norm
                }?.second ?: norm
                onSelect(raw)
            },
            colors = colors
        )
    }
}

@NonRestartableComposable
@Composable
internal fun WorkspaceGestureGrid(
    entries: List<Triple<String, String, String>>,
    onSelectKey: (String) -> Unit,
    enabled: Boolean = true
) {
    val colors = GmoTheme.colors
    Column(
        modifier = Modifier.alpha(if (enabled) 1f else 0.45f),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        entries.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                pair.forEach { (key, gestureLabel, actionLabel) ->
                    Surface(
                        onClick = { onSelectKey(key) },
                        enabled = enabled,
                        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
                        color = colors.surfaceWell,
                        modifier = Modifier.weight(1f)
                    ) {
                        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                            Text(gestureLabel, fontSize = 11.sp, color = colors.textMuted)
                            Text(
                                actionLabel,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (enabled) colors.textPrimary else colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}
