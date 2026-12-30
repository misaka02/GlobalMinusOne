package com.example.globalminusone.ui.shared

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoColors
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.motion.MotionTokens

@Immutable
internal data class GmoTabItem(
    val label: String,
    val hint: String? = null
)

@Immutable
internal data class GmoSegmentOption<T>(
    val value: T,
    val label: String,
    val hint: String? = null,
    val enabled: Boolean = true
)

@Immutable
internal data class GmoPresetChipItem<T>(
    val value: T,
    val label: String,
    val swatchColor: Color? = null,
    val hint: String? = null
)

/**
 * Hairline divider (6% white dark / 7% slate light) reserved strictly for tab bars,
 * footer top borders, and in-card row splits.
 */
@Composable
internal fun GmoHairlineDivider(
    modifier: Modifier = Modifier,
    colors: GmoColors = GmoTheme.colors
) {
    HorizontalDivider(
        modifier = modifier.gmoDragPeekChromeFade(),
        thickness = 1.dp,
        color = colors.hairline
    )
}

/**
 * Section caption placed directly on `sheetBg` above a [GmoSectionCard], with 4dp start inset
 * and an optional right-side action slot (e.g. `紧凑对齐`).
 */
@Composable
internal fun GmoSectionCaption(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    colors: GmoColors = GmoTheme.colors,
    trailing: (@Composable RowScope.() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .gmoDragPeekChromeFade()
            .padding(start = 4.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = GmoTypography.sectionCaption,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = GmoTypography.hint,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                content = trailing
            )
        }
    }
}

/**
 * Pure-elevation section card (`16dp` radius, `12dp` inner padding by default).
 * Dark mode uses pure luminance step with zero outline stroke; light mode uses an ultra-subtle
 * `0.5dp` rim and soft shadow.
 */
@Composable
internal fun GmoSectionCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(GmoMetricsDp.CARD_PADDING.dp),
    contentSpacing: Dp = 10.dp,
    colors: GmoColors = GmoTheme.colors,
    content: @Composable ColumnScope.() -> Unit
) {
    val dragPeek = LocalGmoDragPeek.current
    if (dragPeek == null) {
        val cardBorder = if (colors.isDark) null else BorderStroke(0.5.dp, colors.cardBorder)
        val elevation = if (colors.isDark) 0.dp else 1.dp
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp),
            color = colors.surfaceCard,
            contentColor = colors.textPrimary,
            border = cardBorder,
            shadowElevation = elevation
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(contentSpacing),
                content = content
            )
        }
        return
    }
    CompositionLocalProvider(LocalContentColor provides colors.textPrimary) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .drawBehind {
                    val bgAlpha = dragPeek.currentAlphaFor(sliderId = null)
                    val radiusPx = GmoMetricsDp.CARD_RADIUS.dp.toPx()
                    val corner = CornerRadius(radiusPx, radiusPx)
                    drawRoundRect(
                        color = colors.surfaceCard.copy(alpha = colors.surfaceCard.alpha * bgAlpha),
                        cornerRadius = corner
                    )
                    if (!colors.isDark && bgAlpha > 0.01f) {
                        drawRoundRect(
                            color = colors.cardBorder.copy(alpha = colors.cardBorder.alpha * bgAlpha),
                            cornerRadius = corner,
                            style = Stroke(width = 0.5.dp.toPx())
                        )
                    }
                }
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(contentSpacing),
            content = content
        )
    }
}

/**
 * Top-level page / sheet navigation tab bar (`Navigation != Selection`).
 * Uses a `1dp` bottom hairline and a centered `~52%` width `2.5dp` rounded accent indicator bar.
 */
@Composable
internal fun GmoUnderlineTabBar(
    tabs: List<GmoTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    scrollable: Boolean = false,
    onShowHint: ((String) -> Unit)? = null,
    colors: GmoColors = GmoTheme.colors
) {
    Column(modifier = modifier.fillMaxWidth().gmoDragPeekChromeFade()) {
        val rowModifier = if (scrollable) {
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
        } else {
            Modifier.fillMaxWidth()
        }
        Row(
            modifier = rowModifier,
            horizontalArrangement = if (scrollable) Arrangement.spacedBy(4.dp) else Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEachIndexed { index, item ->
                val selected = index == selectedIndex
                val itemModifier = if (scrollable) {
                    Modifier.widthIn(min = 56.dp)
                } else {
                    Modifier.weight(1f)
                }
                GmoUnderlineTabCell(
                    item = item,
                    selected = selected,
                    onClick = { onSelect(index) },
                    onShowHint = onShowHint,
                    colors = colors,
                    modifier = itemModifier
                )
            }
        }
        GmoHairlineDivider(colors = colors)
    }
}

@Composable
private fun GmoUnderlineTabCell(
    item: GmoTabItem,
    selected: Boolean,
    onClick: () -> Unit,
    onShowHint: ((String) -> Unit)?,
    colors: GmoColors,
    modifier: Modifier = Modifier
) {
    val labelColor = if (selected) colors.textPrimary else colors.textSecondary
    val labelWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
    val clickMod = if (onShowHint != null && !item.hint.isNullOrBlank()) {
        Modifier.clickableWithHint(hint = item.hint, onShowHint = onShowHint, onClick = onClick)
    } else {
        Modifier.clickable(onClick = onClick)
    }
    Column(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
            .then(clickMod)
            .padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Spacer(Modifier.height(6.dp))
        Text(
            text = item.label,
            style = GmoTypography.tabLabel,
            fontWeight = labelWeight,
            color = labelColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth(0.52f)
                .height(2.5.dp)
                .clip(CircleShape)
                .background(if (selected) colors.accent else Color.Transparent)
        )
    }
}

/**
 * In-card option selector inside a sunken `surfaceWell` tray (`11dp` radius, `3dp` padding).
 * Active option elevates as a neutral tonal `segActive` pill (`8dp` radius) rather than a loud
 * saturated accent block. Supports per-option long-press micro-hints via [clickableWithHint].
 */
@Composable
internal fun <T> GmoSegmentedControl(
    options: List<GmoSegmentOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onShowHint: ((String) -> Unit)? = null,
    colors: GmoColors = GmoTheme.colors
) {
    val wellShape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .gmoDragPeekChromeFade()
            .clip(wellShape)
            .background(colors.surfaceWell)
            .alpha(if (enabled) 1f else 0.45f)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        options.forEach { option ->
            val isSelected = option.value == selected
            GmoSegmentPill(
                option = if (enabled) option else option.copy(enabled = false),
                selected = isSelected,
                onClick = { if (enabled && option.enabled) onSelect(option.value) },
                onShowHint = onShowHint,
                colors = colors,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun <T> GmoSegmentPill(
    option: GmoSegmentOption<T>,
    selected: Boolean,
    onClick: () -> Unit,
    onShowHint: ((String) -> Unit)?,
    colors: GmoColors,
    modifier: Modifier = Modifier
) {
    val pillShape = RoundedCornerShape(GmoMetricsDp.PILL_RADIUS.dp)
    val bgColor = if (selected) colors.segActive else Color.Transparent
    val fgColor = when {
        !option.enabled -> colors.textMuted
        selected -> colors.textPrimary
        else -> colors.textSecondary
    }
    val clickMod = if (onShowHint != null && !option.hint.isNullOrBlank()) {
        Modifier.clickableWithHint(
            hint = option.hint,
            onShowHint = onShowHint,
            enabled = option.enabled,
            onClick = onClick
        )
    } else {
        Modifier.clickable(enabled = option.enabled, onClick = onClick)
    }
    val shadowMod = if (selected && !colors.isDark) {
        Modifier.shadow(elevation = 1.dp, shape = pillShape, clip = false)
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .heightIn(min = 34.dp)
            .then(shadowMod)
            .clip(pillShape)
            .background(bgColor)
            .then(clickMod)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = option.label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fgColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Single-row horizontally scrollable preset rail (`surfaceWell` inactive, `accentSoft` + subtle
 * `accentRing` when active). Preserves horizontal scrolling for appearance & accent preset rails.
 */
@Composable
internal fun <T> GmoHorizontalPresetRail(
    items: List<GmoPresetChipItem<T>>,
    selected: T?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onShowHint: ((String) -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    colors: GmoColors = GmoTheme.colors
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .gmoDragPeekChromeFade()
            .horizontalScroll(rememberScrollState())
            .alpha(if (enabled) 1f else 0.45f)
            .padding(contentPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEach { item ->
            val isSelected = item.value == selected
            GmoPresetChip(
                item = item,
                selected = isSelected,
                enabled = enabled,
                onClick = { if (enabled) onSelect(item.value) },
                onShowHint = onShowHint,
                colors = colors
            )
        }
    }
}

@Composable
private fun <T> GmoPresetChip(
    item: GmoPresetChipItem<T>,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onShowHint: ((String) -> Unit)?,
    colors: GmoColors
) {
    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    val bgColor = if (selected) colors.accentSoft else colors.surfaceWell
    val fgColor = when {
        !enabled -> colors.textMuted
        selected -> colors.accentText
        else -> colors.textSecondary
    }
    val ringMod = if (selected) Modifier.border(1.dp, colors.accentRing, shape) else Modifier
    val clickMod = if (onShowHint != null && !item.hint.isNullOrBlank()) {
        Modifier.clickableWithHint(hint = item.hint, onShowHint = onShowHint, enabled = enabled, onClick = onClick)
    } else {
        Modifier.clickable(enabled = enabled, onClick = onClick)
    }
    Row(
        modifier = Modifier
            .heightIn(min = 32.dp)
            .clip(shape)
            .background(bgColor)
            .then(ringMod)
            .then(clickMod)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (item.swatchColor != null) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(item.swatchColor)
            )
        }
        Text(
            text = item.label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fgColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Compact `38x22dp` capsule switch wrapped inside a comfortable `44x34dp` hit box so high-density
 * rows remain effortless to tap. Uses unified `accent` when checked and `surfaceTrack` when off.
 */
@Composable
internal fun GmoCompactSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    hint: String? = null,
    onShowHint: ((String) -> Unit)? = null,
    colors: GmoColors = GmoTheme.colors
) {
    val trackColor by animateColorAsState(
        targetValue = if (checked) colors.accent else colors.surfaceTrack,
        animationSpec = tween(durationMillis = 150),
        label = "gmo-switch-track"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 16.dp else 0.dp,
        animationSpec = tween(durationMillis = 150),
        label = "gmo-switch-thumb"
    )
    val toggleInteractionSource = remember { MutableInteractionSource() }
    val interactionMod = if (onShowHint != null && !hint.isNullOrBlank()) {
        Modifier
            .semantics {
                role = Role.Switch
                toggleableState = ToggleableState(checked)
                stateDescription = if (checked) "已开启" else "已关闭"
            }
            .clickableWithHint(
                hint = hint,
                onShowHint = onShowHint,
                enabled = enabled,
                onClick = { onCheckedChange(!checked) }
            )
    } else {
        Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            interactionSource = toggleInteractionSource,
            indication = null,
            onValueChange = onCheckedChange
        )
    }
    Box(
        modifier = modifier
            .gmoDragPeekChromeFade()
            .size(width = 44.dp, height = 34.dp)
            .clip(RoundedCornerShape(12.dp))
            .then(interactionMod)
            .alpha(if (enabled) 1f else 0.42f),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = GmoMetricsDp.SWITCH_WIDTH.dp, height = GmoMetricsDp.SWITCH_HEIGHT.dp)
                .clip(CircleShape)
                .background(trackColor)
                .padding(3.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .size(16.dp)
                    .shadow(elevation = 1.dp, shape = CircleShape, clip = false)
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}

/**
 * Calm sheet footer bar with `1dp` top hairline, optional leading tonal secondary button(s)
 * (`撤销` / `复位`), and a neutral `ctaPrimaryBg` primary confirmation button (`完成`).
 */
@Composable
internal fun GmoFooterBar(
    primaryLabel: String,
    onPrimaryClick: () -> Unit,
    modifier: Modifier = Modifier,
    primaryEnabled: Boolean = true,
    primaryHint: String? = null,
    secondaryLabel: String? = null,
    onSecondaryClick: (() -> Unit)? = null,
    secondaryEnabled: Boolean = true,
    secondaryHint: String? = null,
    onShowHint: ((String) -> Unit)? = null,
    leadingExtra: (@Composable RowScope.() -> Unit)? = null,
    colors: GmoColors = GmoTheme.colors
) {
    Column(modifier = modifier.fillMaxWidth().gmoDragPeekChromeFade()) {
        GmoHairlineDivider(colors = colors)
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (leadingExtra != null) {
                leadingExtra()
            }
            if (secondaryLabel != null && onSecondaryClick != null) {
                GmoFooterButton(
                    label = secondaryLabel,
                    containerColor = colors.surfaceControl,
                    contentColor = if (secondaryEnabled) colors.textPrimary else colors.textMuted,
                    enabled = secondaryEnabled,
                    hint = secondaryHint,
                    onShowHint = onShowHint,
                    onClick = onSecondaryClick,
                    modifier = Modifier.widthIn(min = 76.dp)
                )
            }
            GmoFooterButton(
                label = primaryLabel,
                containerColor = colors.ctaPrimaryBg,
                contentColor = if (primaryEnabled) colors.ctaPrimaryFg else colors.textMuted,
                enabled = primaryEnabled,
                hint = primaryHint,
                onShowHint = onShowHint,
                onClick = onPrimaryClick,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun GmoFooterButton(
    label: String,
    containerColor: Color,
    contentColor: Color,
    enabled: Boolean,
    hint: String?,
    onShowHint: ((String) -> Unit)?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(GmoMetricsDp.CTA_RADIUS.dp)
    val clickMod = if (onShowHint != null && !hint.isNullOrBlank()) {
        Modifier.clickableWithHint(hint = hint, onShowHint = onShowHint, enabled = enabled, onClick = onClick)
    } else {
        Modifier.clickable(enabled = enabled, onClick = onClick)
    }
    Box(
        modifier = modifier
            .heightIn(min = 42.dp)
            .clip(shape)
            .background(containerColor)
            .then(clickMod)
            .alpha(if (enabled) 1f else 0.5f)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = GmoTypography.ctaLabel,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Restrained destructive action pill (`destructive` brick-red foreground on `destructiveSoft` tint).
 * Replaces loud solid red blocks across modals, menus, and settings.
 */
@Composable
internal fun GmoDestructivePill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    hint: String? = null,
    onShowHint: ((String) -> Unit)? = null,
    colors: GmoColors = GmoTheme.colors
) {
    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    val clickMod = if (onShowHint != null && !hint.isNullOrBlank()) {
        Modifier.clickableWithHint(hint = hint, onShowHint = onShowHint, enabled = enabled, onClick = onClick)
    } else {
        Modifier.clickable(enabled = enabled, onClick = onClick)
    }
    Row(
        modifier = modifier
            .gmoDragPeekChromeFade()
            .heightIn(min = 38.dp)
            .clip(shape)
            .background(colors.destructiveSoft)
            .then(clickMod)
            .alpha(if (enabled) 1f else 0.45f)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.destructive,
                modifier = Modifier.size(16.dp)
            )
        }
        Text(
            text = label,
            style = GmoTypography.rowLabel,
            fontWeight = FontWeight.SemiBold,
            color = colors.destructive,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Collapsible summary card for low-frequency fine-tuning groups (e.g. `位置与大小` or
 * `内外边距与旋转`). Displays a live tabular-numeral summary on a single scannable header row
 * and expands in place without hiding functionality.
 */
@Composable
internal fun GmoCollapsibleSummaryCard(
    title: String,
    summary: String,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    modifier: Modifier = Modifier,
    hint: String? = null,
    onShowHint: ((String) -> Unit)? = null,
    animMs: Int = LocalSettingsMotionMs.current,
    colors: GmoColors = GmoTheme.colors,
    content: @Composable ColumnScope.() -> Unit
) {
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(durationMillis = animMs.coerceIn(100, 260)),
        label = "gmo-collapsible-chevron"
    )
    val headerClickMod = if (onShowHint != null && !hint.isNullOrBlank()) {
        Modifier.clickableWithHint(hint = hint, onShowHint = onShowHint, onClick = onToggleExpanded)
    } else {
        Modifier.clickable(onClick = onToggleExpanded)
    }
    GmoSectionCard(
        modifier = modifier,
        contentPadding = PaddingValues(0.dp),
        contentSpacing = 0.dp,
        colors = colors
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .gmoDragPeekChromeFade()
                .heightIn(min = 44.dp)
                .clip(RoundedCornerShape(GmoMetricsDp.CARD_RADIUS.dp))
                .then(headerClickMod)
                .padding(horizontal = GmoMetricsDp.CARD_PADDING.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = title,
                style = GmoTypography.rowLabel,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = summary,
                style = GmoTypography.numericValueCompact,
                fontWeight = FontWeight.Normal,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = if (expanded) "收起" else "展开",
                tint = colors.textSecondary,
                modifier = Modifier
                    .size(18.dp)
                    .rotate(chevronRotation)
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = MotionTokens.expandFadeEnter(animMs),
            exit = MotionTokens.shrinkFadeExit(animMs)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                GmoHairlineDivider(colors = colors)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = GmoMetricsDp.CARD_PADDING.dp,
                            end = GmoMetricsDp.CARD_PADDING.dp,
                            bottom = GmoMetricsDp.CARD_PADDING.dp
                        ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = content
                )
            }
        }
    }
}
