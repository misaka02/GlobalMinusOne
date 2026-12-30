package com.example.globalminusone.ui.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoColors
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.AppIcons as Icons

internal enum class GmoButtonTone {
    NEUTRAL,
    PRIMARY,
    ACCENT_SOFT,
    DESTRUCTIVE
}

/**
 * Pure-elevation recessed text field (`surfaceWell`, `11dp` radius, zero idle gray border).
 * Shows a subtle `1dp` `accentRing` while focused or `destructive` stroke when [isError] is true.
 * Replaces Material 3 `OutlinedTextField` app-wide.
 */
@Composable
internal fun GmoTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    shape: Shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
    textStyle: TextStyle = TextStyle.Default,
    colors: GmoColors = GmoTheme.colors
) {
    var focused by remember { mutableStateOf(false) }
    val resolvedTextStyle = resolveGmoTextFieldStyle(textStyle, enabled, colors)

    Column(
        modifier = modifier.alpha(if (enabled) 1f else 0.62f),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (label != null) {
            GmoTextFieldLabel(label, isError, focused, enabled, colors)
        }
        GmoTextFieldWellRow(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            readOnly = readOnly,
            focused = focused,
            isError = isError,
            singleLine = singleLine,
            maxLines = maxLines,
            minLines = minLines,
            shape = shape,
            textStyle = resolvedTextStyle,
            visualTransformation = visualTransformation,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            placeholder = placeholder,
            leadingIcon = leadingIcon,
            trailingIcon = trailingIcon,
            colors = colors,
            onFocusChange = { focused = it }
        )
        if (supportingText != null) {
            GmoTextFieldSupportingText(supportingText, isError, colors)
        }
    }
}

private fun resolveGmoTextFieldStyle(
    textStyle: TextStyle,
    enabled: Boolean,
    colors: GmoColors
): TextStyle = textStyle.merge(
    TextStyle(
        color = if (enabled) colors.textPrimary else colors.textMuted,
        fontSize = if (textStyle.fontSize.value.isNaN()) 13.5.sp else textStyle.fontSize,
        lineHeight = if (textStyle.lineHeight.value.isNaN()) 19.sp else textStyle.lineHeight
    )
)

@Composable
private fun GmoTextFieldLabel(
    label: @Composable () -> Unit,
    isError: Boolean,
    focused: Boolean,
    enabled: Boolean,
    colors: GmoColors
) {
    val labelColor = when {
        isError -> colors.destructive
        focused -> colors.accentText
        enabled -> colors.textSecondary
        else -> colors.textMuted
    }
    CompositionLocalProvider(LocalContentColor provides labelColor) {
        ProvideTextStyle(GmoTypography.sectionCaption.copy(color = labelColor)) {
            Box(Modifier.padding(start = 2.dp)) { label() }
        }
    }
}

@Composable
private fun GmoTextFieldWellRow(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    readOnly: Boolean,
    focused: Boolean,
    isError: Boolean,
    singleLine: Boolean,
    maxLines: Int,
    minLines: Int,
    shape: Shape,
    textStyle: TextStyle,
    visualTransformation: VisualTransformation,
    keyboardOptions: KeyboardOptions,
    keyboardActions: KeyboardActions,
    placeholder: (@Composable () -> Unit)?,
    leadingIcon: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    colors: GmoColors,
    onFocusChange: (Boolean) -> Unit
) {
    val rimColor = when {
        isError -> colors.destructive
        focused -> colors.accentRing
        else -> Color.Transparent
    }
    val rimModifier = if (rimColor != Color.Transparent) Modifier.border(1.dp, rimColor, shape) else Modifier
    val minHeightDp = if (minLines > 1) (22 * minLines + 18).dp else 42.dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = minHeightDp)
            .clip(shape)
            .background(colors.surfaceWell)
            .then(rimModifier)
            .padding(horizontal = 12.dp, vertical = if (singleLine) 10.dp else 9.dp),
        verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (leadingIcon != null) {
            CompositionLocalProvider(LocalContentColor provides colors.textSecondary) { leadingIcon() }
        }
        GmoTextFieldBasicBox(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            readOnly = readOnly,
            singleLine = singleLine,
            maxLines = maxLines,
            minLines = minLines,
            textStyle = textStyle,
            visualTransformation = visualTransformation,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            placeholder = placeholder,
            cursorColor = if (isError) colors.destructive else colors.accent,
            placeholderColor = colors.textMuted,
            onFocusChange = onFocusChange,
            modifier = Modifier.weight(1f)
        )
        if (trailingIcon != null) {
            CompositionLocalProvider(LocalContentColor provides colors.textSecondary) { trailingIcon() }
        }
    }
}

@Composable
private fun GmoTextFieldBasicBox(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    readOnly: Boolean,
    singleLine: Boolean,
    maxLines: Int,
    minLines: Int,
    textStyle: TextStyle,
    visualTransformation: VisualTransformation,
    keyboardOptions: KeyboardOptions,
    keyboardActions: KeyboardActions,
    placeholder: (@Composable () -> Unit)?,
    cursorColor: Color,
    placeholderColor: Color,
    onFocusChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier,
        contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart
    ) {
        if (value.isEmpty() && placeholder != null) {
            CompositionLocalProvider(LocalContentColor provides placeholderColor) {
                ProvideTextStyle(TextStyle(color = placeholderColor, fontSize = 13.sp)) { placeholder() }
            }
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            readOnly = readOnly,
            textStyle = textStyle,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            singleLine = singleLine,
            maxLines = maxLines,
            minLines = minLines,
            visualTransformation = visualTransformation,
            cursorBrush = SolidColor(cursorColor),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { onFocusChange(it.isFocused) }
        )
    }
}

@Composable
private fun GmoTextFieldSupportingText(
    supportingText: @Composable () -> Unit,
    isError: Boolean,
    colors: GmoColors
) {
    val supportColor = if (isError) colors.destructive else colors.textMuted
    CompositionLocalProvider(LocalContentColor provides supportColor) {
        ProvideTextStyle(GmoTypography.hint.copy(color = supportColor)) {
            Box(Modifier.padding(start = 2.dp)) { supportingText() }
        }
    }
}

/**
 * Compact, accessible checkbox (`36dp` hit target, `20dp` rounded visual indicator) styled with
 * unified [GmoColors] tokens instead of Material 3 default purple.
 */
@Composable
internal fun GmoCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: GmoColors = GmoTheme.colors
) {
    val boxShape = RoundedCornerShape(6.dp)
    val toggleMod = if (onCheckedChange != null) {
        Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Checkbox,
            onValueChange = onCheckedChange
        )
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .then(toggleMod)
            .alpha(if (enabled) 1f else 0.42f),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(boxShape)
                .background(if (checked) colors.accent else colors.surfaceWell)
                .then(if (checked) Modifier else Modifier.border(1.4.dp, colors.surfaceTrack, boxShape)),
            contentAlignment = Alignment.Center
        ) {
            if (checked) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = colors.accentFg,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

/**
 * Compact, accessible radio button (`36dp` hit target, `20dp` ring + `10dp` active dot) styled with
 * unified [GmoColors] tokens instead of Material 3 default purple.
 */
@Composable
internal fun GmoRadioButton(
    selected: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: GmoColors = GmoTheme.colors
) {
    val selectMod = if (onClick != null) {
        Modifier.selectable(
            selected = selected,
            enabled = enabled,
            role = Role.RadioButton,
            onClick = onClick
        )
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(CircleShape)
            .then(selectMod)
            .alpha(if (enabled) 1f else 0.42f),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .border(
                    width = if (selected) 2.dp else 1.5.dp,
                    color = if (selected) colors.accent else colors.surfaceTrack,
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(colors.accent)
                )
            }
        }
    }
}

/**
 * Borderless text action button (`>= 36dp` hit height) styled with [GmoColors.accentText].
 * Replaces Material 3 `TextButton`.
 */
@Composable
internal fun GmoTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentColor: Color = GmoTheme.colors.accentText,
    contentPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
    content: @Composable RowScope.() -> Unit
) {
    val resolvedColor = if (enabled) contentColor else GmoTheme.colors.textMuted
    Row(
        modifier = modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.5f)
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
    ) {
        CompositionLocalProvider(LocalContentColor provides resolvedColor) {
            ProvideTextStyle(
                TextStyle(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = resolvedColor
                )
            ) {
                content()
            }
        }
    }
}

/**
 * Pure-elevation tonal action button (`>= 38dp` hit height, zero hard gray outline border).
 * Replaces Material 3 `OutlinedButton`, `FilledTonalButton`, and loud solid-accent `Button`.
 */
@Composable
internal fun GmoTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tone: GmoButtonTone = GmoButtonTone.NEUTRAL,
    shape: Shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
    colors: GmoColors = GmoTheme.colors,
    content: @Composable RowScope.() -> Unit
) {
    val (bgColor, fgColor) = when (tone) {
        GmoButtonTone.NEUTRAL -> colors.surfaceControl to colors.textPrimary
        GmoButtonTone.PRIMARY -> colors.ctaPrimaryBg to colors.ctaPrimaryFg
        GmoButtonTone.ACCENT_SOFT -> colors.accentSoft to colors.accentText
        GmoButtonTone.DESTRUCTIVE -> colors.destructiveSoft to colors.destructive
    }
    val resolvedFg = if (enabled) fgColor else colors.textMuted
    Row(
        modifier = modifier
            .heightIn(min = 38.dp)
            .clip(shape)
            .background(bgColor)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.48f)
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
    ) {
        CompositionLocalProvider(LocalContentColor provides resolvedFg) {
            ProvideTextStyle(
                TextStyle(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = resolvedFg
                )
            ) {
                content()
            }
        }
    }
}
