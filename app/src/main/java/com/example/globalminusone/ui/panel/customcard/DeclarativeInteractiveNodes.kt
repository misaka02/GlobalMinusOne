package com.example.globalminusone.ui.panel.customcard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.customcard.DeclarativeAction
import com.example.globalminusone.data.customcard.DeclarativeEvalContext
import com.example.globalminusone.data.customcard.DeclarativeNode
import com.example.globalminusone.data.customcard.DeclarativeTemplateEvaluator
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

internal val INTERACTIVE_LEAF_TYPES = setOf("icon", "input", "textarea", "toggle", "switch", "checkbox", "slider")

@NonRestartableComposable
@Composable
internal fun RenderDeclarativeInteractiveLeaf(
    kind: String,
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    isEditMode: Boolean,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    modifier: Modifier = Modifier
) {
    when (kind) {
        "icon" -> RenderDeclarativeIconNode(node, ctx, colors, modifier)
        "input" -> RenderDeclarativeInputNode(node, ctx, colors, isEditMode, false, onAction, modifier)
        "textarea" -> RenderDeclarativeInputNode(node, ctx, colors, isEditMode, true, onAction, modifier)
        "toggle", "switch" -> RenderDeclarativeToggleNode(node, ctx, colors, isEditMode, false, onAction, modifier)
        "checkbox" -> RenderDeclarativeToggleNode(node, ctx, colors, isEditMode, true, onAction, modifier)
        "slider" -> RenderDeclarativeSliderNode(node, ctx, colors, isEditMode, onAction, modifier)
    }
}

@Composable
internal fun RenderDeclarativeInputNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    isEditMode: Boolean,
    multiline: Boolean,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    modifier: Modifier = Modifier
) {
    val expr = node.value.ifBlank { if (node.key.isNotBlank()) "{{storage.${node.key}}}" else "" }
    val committed = DeclarativeTemplateEvaluator.renderText(expr, ctx)
    var draft by remember(node.key, node.label, multiline) {
        mutableStateOf(TextFieldValue(committed, TextRange(committed.length)))
    }
    var syncedText by remember(node.key, node.label, multiline) { mutableStateOf(committed) }
    LaunchedEffect(committed) {
        if (committed != syncedText) {
            syncedText = committed
            if (committed != draft.text) draft = TextFieldValue(committed, TextRange(committed.length))
        }
    }
    val submitAction = remember(node.action, node.key) { resolveDeclarativeInputAction(node) }
    val requiresExplicitSubmit = requiresExplicitInputSubmit(node.action, multiline)
    val latestOnAction by rememberUpdatedState(onAction)
    val latestCtx by rememberUpdatedState(ctx)
    BindDeclarativeInputAutoCommit(
        draftText = draft.text,
        syncedText = syncedText,
        enabled = !isEditMode && !requiresExplicitSubmit && submitAction != null,
        onCommit = { text ->
            syncedText = text
            submitAction?.let { latestOnAction(it, latestCtx.copy(inputValue = text)) }
        }
    )

    val label = DeclarativeTemplateEvaluator.renderText(node.label, ctx)
    val placeholder = DeclarativeTemplateEvaluator.renderText(node.placeholder, ctx).ifBlank { "点击输入..." }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = modifier) {
        if (label.isNotEmpty()) {
            Text(label, color = colors.textSecondary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DeclarativeInputFieldBox(
            draft = draft, placeholder = placeholder, colors = colors, isEditMode = isEditMode,
            multiline = multiline, maxLinesCfg = node.maxLines, showSubmitButton = requiresExplicitSubmit,
            onDraftChange = { draft = it },
            onSubmit = {
                submitDeclarativeInputValue(draft.text, isEditMode, submitAction, latestCtx, latestOnAction) { cleared ->
                    syncedText = draft.text
                    if (cleared) draft = TextFieldValue("")
                }
            }
        )
    }
}

private val EXPLICIT_SUBMIT_ACTION_TYPES = setOf(
    "todo_add", "storage_list_add", "storage_list_remove", "storage_inc", "storage_toggle",
    "stash", "copy", "open_uri", "launch_app", "media_control", "toast", "refresh", "expand_pod", "todo_toggle"
)

internal fun requiresExplicitInputSubmit(action: DeclarativeAction?, multiline: Boolean): Boolean =
    action != null && (!multiline || action.type.trim().lowercase(Locale.ROOT) in EXPLICIT_SUBMIT_ACTION_TYPES)

private fun resolveDeclarativeInputAction(node: DeclarativeNode): DeclarativeAction? =
    node.action ?: node.key.takeIf { it.isNotBlank() }?.let {
        DeclarativeAction(type = "storage_set", key = it, value = "{{input}}")
    }

@Composable
private fun BindDeclarativeInputAutoCommit(
    draftText: String,
    syncedText: String,
    enabled: Boolean,
    onCommit: (String) -> Unit
) {
    val latestCommit by rememberUpdatedState(onCommit)
    LaunchedEffect(draftText, syncedText, enabled) {
        if (!enabled || draftText == syncedText) return@LaunchedEffect
        delay(350L)
        latestCommit(draftText)
    }
}

private fun submitDeclarativeInputValue(
    text: String,
    isEditMode: Boolean,
    submitAction: DeclarativeAction?,
    ctx: DeclarativeEvalContext,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    onAfterSubmit: (clearDraft: Boolean) -> Unit
) {
    if (isEditMode || submitAction == null) return
    onAction(submitAction, ctx.copy(inputValue = text))
    val actType = submitAction.type.trim().lowercase(Locale.ROOT)
    onAfterSubmit(actType == "todo_add" || actType == "storage_list_add")
}

@Suppress("LongParameterList")
@Composable
private fun DeclarativeInputFieldBox(
    draft: TextFieldValue,
    placeholder: String,
    colors: CardColorPalette,
    isEditMode: Boolean,
    multiline: Boolean,
    maxLinesCfg: Int,
    showSubmitButton: Boolean,
    onDraftChange: (TextFieldValue) -> Unit,
    onSubmit: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val interaction = remember { MutableInteractionSource() }
    val minLines = if (multiline) (maxLinesCfg.takeIf { it > 0 } ?: 3).coerceIn(2, 8) else 1
    val maxLines = if (multiline) (maxLinesCfg.takeIf { it > 0 } ?: 6).coerceIn(minLines, 12) else 1
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = colors.iconBackground.copy(alpha = 0.72f),
        border = BorderStroke(0.6.dp, colors.trackColor.copy(alpha = 0.8f)),
        modifier = Modifier.fillMaxWidth().clickable(
            enabled = !isEditMode,
            interactionSource = interaction,
            indication = null
        ) {
            onDraftChange(draft.copy(selection = TextRange(draft.text.length)))
            focusRequester.requestFocus()
            keyboard?.show()
        }
    ) {
        Row(
            verticalAlignment = if (multiline) Alignment.Top else Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            BasicTextField(
                value = draft,
                onValueChange = onDraftChange,
                enabled = !isEditMode,
                singleLine = !multiline,
                minLines = minLines,
                maxLines = maxLines,
                keyboardOptions = KeyboardOptions(imeAction = if (multiline) ImeAction.Default else ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onSubmit(); keyboard?.hide() }),
                textStyle = TextStyle(color = colors.textPrimary, fontSize = 12.sp, lineHeight = 16.sp),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier.weight(1f).focusRequester(focusRequester),
                decorationBox = { inner ->
                    if (draft.text.isEmpty()) Text(placeholder, color = colors.textPlaceholder, fontSize = 12.sp)
                    inner()
                }
            )
            if (showSubmitButton) {
                IconButton(onClick = onSubmit, enabled = !isEditMode, modifier = Modifier.size(22.dp)) {
                    Icon(
                        Icons.Rounded.ArrowForward,
                        contentDescription = "提交",
                        tint = colors.accent,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
internal fun RenderDeclarativeToggleNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    isEditMode: Boolean,
    isCheckbox: Boolean,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    modifier: Modifier = Modifier
) {
    val expr = node.checked.ifBlank { if (node.key.isNotBlank()) "{{storage.${node.key}}}" else "" }
    val checked = DeclarativeTemplateEvaluator.evaluateCondition(expr, ctx)
    val label = DeclarativeTemplateEvaluator.renderText(node.label.ifBlank { node.text }, ctx)
    val targetAction = node.action ?: node.key.takeIf { it.isNotBlank() }?.let {
        DeclarativeAction(type = "storage_toggle", key = it)
    }
    val trigger = { next: Boolean ->
        if (!isEditMode && targetAction != null) {
            onAction(targetAction, ctx.copy(inputValue = next.toString()))
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier.clickable(enabled = !isEditMode && targetAction != null) { trigger(!checked) }
    ) {
        if (isCheckbox) {
            Checkbox(
                checked = checked,
                onCheckedChange = { trigger(it) },
                enabled = !isEditMode && targetAction != null,
                modifier = Modifier.size(20.dp)
            )
        }
        Text(
            text = label,
            color = if (checked && isCheckbox) colors.textSecondary else colors.textPrimary,
            fontSize = 12.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (!isCheckbox) {
            Switch(
                checked = checked,
                onCheckedChange = { trigger(it) },
                enabled = !isEditMode && targetAction != null
            )
        }
    }
}

@Composable
internal fun RenderDeclarativeSliderNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    isEditMode: Boolean,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    modifier: Modifier = Modifier
) {
    val hasValidRange = node.max > node.min
    val minVal = node.min.toFloat()
    val maxVal = if (hasValidRange) node.max.toFloat() else minVal + 1f
    val expr = node.value.ifBlank { if (node.key.isNotBlank()) "{{storage.${node.key}}}" else "" }
    val remoteVal = DeclarativeTemplateEvaluator.renderText(expr, ctx).trim().toFloatOrNull()
        ?.let { snapToSliderStep(it, minVal, maxVal, node.step) } ?: minVal
    var sliderVal by remember(node.key, node.label, minVal, maxVal) { mutableFloatStateOf(remoteVal) }
    LaunchedEffect(remoteVal) { sliderVal = remoteVal }
    val steps = if (hasValidRange) computeSliderStepCount(minVal, maxVal, node.step) else 0
    val label = DeclarativeTemplateEvaluator.renderText(node.label, ctx)
    val unit = DeclarativeTemplateEvaluator.renderText(node.unit, ctx)
    val formatted = formatSliderNumber(sliderVal, node.step)
    val targetAction = node.action ?: node.key.takeIf { it.isNotBlank() }?.let {
        DeclarativeAction(type = "storage_set", key = it, value = "{{input}}")
    }
    Column(modifier = modifier) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                label, color = colors.textSecondary, fontSize = 10.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
            Text(
                text = if (unit.isNotEmpty()) "$formatted $unit" else formatted,
                color = colors.textPrimary, style = TextStyle(fontSize = 11.sp, fontFeatureSettings = "tnum")
            )
        }
        Slider(
            value = sliderVal,
            onValueChange = { sliderVal = snapToSliderStep(it, minVal, maxVal, node.step) },
            onValueChangeFinished = {
                val snapped = snapToSliderStep(sliderVal, minVal, maxVal, node.step)
                sliderVal = snapped
                if (!isEditMode && hasValidRange && targetAction != null) {
                    onAction(targetAction, ctx.copy(inputValue = formatSliderNumber(snapped, node.step)))
                }
            },
            valueRange = minVal..maxVal, steps = steps, enabled = !isEditMode && hasValidRange,
            colors = SliderDefaults.colors(thumbColor = colors.accent, activeTrackColor = colors.accent),
            modifier = Modifier.fillMaxWidth()
                .ownPanelScrollGestures(
                    enabled = !isEditMode && hasValidRange,
                    lockFromDown = true,
                    axis = PanelGestureAxis.Horizontal
                )
        )
    }
}

private fun computeSliderStepCount(minVal: Float, maxVal: Float, step: Double): Int {
    if (step <= 0.0 || maxVal <= minVal) return 0
    val intervals = (maxVal - minVal) / step.toFloat()
    return if (intervals in 1f..100f && abs(intervals - intervals.roundToInt()) < 1e-3f) {
        intervals.roundToInt() - 1
    } else 0
}

@NonRestartableComposable
@Composable
internal fun RenderDeclarativeGridNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    isEditMode: Boolean,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    modifier: Modifier = Modifier,
    renderChild: @Composable (
        DeclarativeNode,
        DeclarativeEvalContext,
        CardColorPalette,
        Boolean,
        (DeclarativeAction, DeclarativeEvalContext) -> Unit,
        Modifier
    ) -> Unit
) {
    val cols = node.columns.coerceIn(1, 6)
    val visibleChildren = node.children.filter { DeclarativeTemplateEvaluator.evaluateCondition(it.visibleIf, ctx) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = modifier) {
        visibleChildren.chunked(cols).forEach { rowItems ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                rowItems.forEach { child ->
                    renderChild(child, ctx, colors, isEditMode, onAction, Modifier.weight(1f))
                }
                repeat(cols - rowItems.size) { Spacer(modifier = Modifier.weight(1f)) }
            }
        }
    }
}

@NonRestartableComposable
@Composable
internal fun RenderDeclarativeIconNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    modifier: Modifier = Modifier
) {
    val name = DeclarativeTemplateEvaluator.renderText(node.icon.ifBlank { node.text }, ctx).trim().lowercase(Locale.ROOT)
    val vec = resolveDeclarativeIcon(name)
    Icon(
        imageVector = vec,
        contentDescription = node.label.ifBlank { name },
        tint = resolveToneColor(node.tone, colors, defaultColor = colors.accent),
        modifier = modifier.size(16.dp)
    )
}

internal fun snapToSliderStep(value: Float, min: Float, max: Float, step: Double): Float {
    if (step <= 0.0 || max <= min) return value.coerceIn(min, max)
    val snapped = min + (kotlin.math.round((value - min) / step) * step).toFloat()
    return snapped.coerceIn(min, max)
}

internal fun formatSliderNumber(value: Float, step: Double): String {
    val rounded = value.roundToInt()
    if (step >= 1.0 && abs(value - rounded) < 1e-3f) return rounded.toString()
    val decimals = when {
        step <= 0.0 -> 2
        step >= 0.1 -> 1
        step >= 0.01 -> 2
        else -> 3
    }
    val raw = String.format(Locale.US, "%.${decimals}f", value)
    return if ('.' in raw) raw.trimEnd('0').trimEnd('.') else raw
}

private val DECLARATIVE_ICON_MAP: Map<String, ImageVector> = mapOf(
    "note" to Icons.Rounded.EditNote, "edit" to Icons.Rounded.EditNote,
    "check" to Icons.Rounded.CheckCircle, "done" to Icons.Rounded.CheckCircle,
    "todo" to Icons.Rounded.Checklist, "checklist" to Icons.Rounded.Checklist,
    "bolt" to Icons.Rounded.Bolt, "flash" to Icons.Rounded.Bolt,
    "wifi" to Icons.Rounded.Wifi, "play" to Icons.Rounded.PlayArrow, "music" to Icons.Rounded.PlayArrow,
    "volume" to Icons.Rounded.VolumeUp, "mute" to Icons.Rounded.VolumeMute,
    "brightness" to Icons.Rounded.BrightnessMedium, "copy" to Icons.Rounded.ContentCopy,
    "paste" to Icons.Rounded.ContentPaste, "share" to Icons.Rounded.Share,
    "refresh" to Icons.Rounded.Refresh, "search" to Icons.Rounded.Search,
    "add" to Icons.Rounded.Add, "delete" to Icons.Rounded.Delete,
    "settings" to Icons.Rounded.Tune, "tune" to Icons.Rounded.Tune,
    "apps" to Icons.Rounded.Apps, "grid" to Icons.Rounded.Apps,
    "clock" to Icons.Rounded.AccessTime, "time" to Icons.Rounded.AccessTime,
    "battery" to Icons.Rounded.BatteryStd, "folder" to Icons.Rounded.Folder,
    "link" to Icons.Rounded.OpenInNew, "open" to Icons.Rounded.OpenInNew,
    "home" to Icons.Rounded.Home, "code" to Icons.Rounded.Code,
    "memory" to Icons.Rounded.Memory, "ram" to Icons.Rounded.Memory,
    "storage" to Icons.Rounded.Storage
)

private fun resolveDeclarativeIcon(name: String): ImageVector =
    DECLARATIVE_ICON_MAP[name] ?: Icons.Rounded.AutoAwesome
