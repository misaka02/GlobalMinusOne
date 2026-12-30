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
import androidx.compose.material3.Surface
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
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.cards.CardColorPalette
import com.example.globalminusone.ui.panel.gesture.PanelGestureAxis
import com.example.globalminusone.ui.panel.gesture.ownPanelScrollGestures
import com.example.globalminusone.ui.shared.GmoCompactSwitch
import com.example.globalminusone.ui.shared.GmoSlimSliderRow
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
    modifier: Modifier = Modifier,
    onActionChain: ((List<DeclarativeAction>, String, DeclarativeEvalContext) -> Unit)? = null
) {
    when (kind) {
        "icon" -> RenderDeclarativeIconNode(node, ctx, colors, modifier)
        "input" -> RenderDeclarativeInputNode(node, ctx, colors, isEditMode, false, onAction, modifier, onActionChain)
        "textarea" -> RenderDeclarativeInputNode(node, ctx, colors, isEditMode, true, onAction, modifier, onActionChain)
        "toggle", "switch" -> RenderDeclarativeToggleNode(node, ctx, colors, isEditMode, false, onAction, modifier, onActionChain)
        "checkbox" -> RenderDeclarativeToggleNode(node, ctx, colors, isEditMode, true, onAction, modifier, onActionChain)
        "slider" -> RenderDeclarativeSliderNode(node, ctx, colors, isEditMode, onAction, modifier, onActionChain)
    }
}

private fun resolveDeclarativeInputExpr(node: DeclarativeNode): String =
    node.value.ifBlank { if (node.key.isNotBlank()) "{{storage.${node.key}}}" else "" }

@Composable
internal fun RenderDeclarativeInputNode(
    node: DeclarativeNode,
    ctx: DeclarativeEvalContext,
    colors: CardColorPalette,
    isEditMode: Boolean,
    multiline: Boolean,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    modifier: Modifier = Modifier,
    onActionChain: ((List<DeclarativeAction>, String, DeclarativeEvalContext) -> Unit)? = null
) {
    val committed = DeclarativeTemplateEvaluator.renderText(resolveDeclarativeInputExpr(node), ctx)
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
    val submitActions = remember(node.action, node.actions, node.key) { resolveDeclarativeInputActions(node) }
    val confirmMsg = remember(node.confirm, submitActions) { resolveDeclarativeNodeConfirm(node, submitActions) }
    val requiresExplicitSubmit = requiresExplicitInputSubmit(submitActions.firstOrNull(), multiline) || confirmMsg.isNotBlank()
    val latestOnAction by rememberUpdatedState(onAction)
    val latestOnActionChain by rememberUpdatedState(onActionChain)
    val latestCtx by rememberUpdatedState(ctx)
    BindDeclarativeInputAutoCommit(
        draftText = draft.text,
        syncedText = syncedText,
        enabled = !isEditMode && !requiresExplicitSubmit && submitActions.isNotEmpty(),
        onCommit = { text ->
            syncedText = text
            dispatchNodeActions(submitActions, "", latestCtx.copy(inputValue = text), latestOnAction, latestOnActionChain)
        }
    )

    val label = DeclarativeTemplateEvaluator.renderText(node.label, ctx)
    val placeholder = DeclarativeTemplateEvaluator.renderText(node.placeholder, ctx).ifBlank { "点击输入..." }
    val handleSubmit: () -> Unit = {
        submitDeclarativeInputValue(
            draft.text, isEditMode, submitActions, confirmMsg, latestCtx, latestOnAction, latestOnActionChain
        ) { cleared ->
            if (confirmMsg.isBlank()) {
                syncedText = draft.text
                if (cleared) draft = TextFieldValue("")
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = modifier) {
        if (label.isNotEmpty()) {
            Text(label, color = colors.textSecondary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DeclarativeInputFieldBox(
            draft = draft, placeholder = placeholder, colors = colors, isEditMode = isEditMode,
            multiline = multiline, maxLinesCfg = node.maxLines, showSubmitButton = requiresExplicitSubmit,
            onDraftChange = { draft = it },
            onSubmit = handleSubmit
        )
    }
}

private val EXPLICIT_SUBMIT_ACTION_TYPES = setOf(
    "todo_add", "storage_list_add", "storage_list_remove", "storage_inc", "storage_toggle",
    "stash", "copy", "open_uri", "launch_app", "media_control", "toast", "refresh", "expand_pod", "todo_toggle"
)

internal fun requiresExplicitInputSubmit(action: DeclarativeAction?, multiline: Boolean): Boolean =
    action != null && (!multiline || action.type.trim().lowercase(Locale.ROOT) in EXPLICIT_SUBMIT_ACTION_TYPES)

internal fun resolveDeclarativeNodeConfirm(node: DeclarativeNode, actions: List<DeclarativeAction>): String =
    node.confirm.ifBlank { actions.firstOrNull { it.confirm.isNotBlank() }?.confirm.orEmpty() }

internal fun resolveDeclarativeInputActions(node: DeclarativeNode): List<DeclarativeAction> {
    val explicit = collectNodeActions(node)
    if (explicit.isNotEmpty()) return explicit
    return node.key.takeIf { it.isNotBlank() }?.let {
        listOf(DeclarativeAction(type = "storage_set", key = it, value = "{{input}}"))
    }.orEmpty()
}

internal fun resolveDeclarativeToggleActions(node: DeclarativeNode): List<DeclarativeAction> {
    val explicit = collectNodeActions(node)
    if (explicit.isNotEmpty()) return explicit
    return node.key.takeIf { it.isNotBlank() }?.let {
        listOf(DeclarativeAction(type = "storage_toggle", key = it))
    }.orEmpty()
}

internal fun resolveDeclarativeSliderActions(node: DeclarativeNode): List<DeclarativeAction> {
    val explicit = collectNodeActions(node)
    if (explicit.isNotEmpty()) return explicit
    return node.key.takeIf { it.isNotBlank() }?.let {
        listOf(DeclarativeAction(type = "storage_set", key = it, value = "{{input}}"))
    }.orEmpty()
}

internal fun isDeclarativeSliderInteractive(node: DeclarativeNode, isEditMode: Boolean): Boolean {
    if (isEditMode) return false
    val minF = node.min.toFloat()
    val maxF = node.max.toFloat()
    val rangeValid = node.min.isFinite() && node.max.isFinite() && minF.isFinite() && maxF.isFinite() && maxF > minF
    val stepValid = node.step.isFinite() && node.step >= 0.0 && node.step.toFloat().isFinite()
    return rangeValid && stepValid && resolveDeclarativeSliderActions(node).isNotEmpty()
}

internal fun commitDeclarativeSliderValue(
    node: DeclarativeNode,
    snappedValue: Float,
    isEditMode: Boolean,
    ctx: DeclarativeEvalContext,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    onActionChain: ((List<DeclarativeAction>, String, DeclarativeEvalContext) -> Unit)?
): Boolean {
    if (!isDeclarativeSliderInteractive(node, isEditMode)) return false
    val actions = resolveDeclarativeSliderActions(node)
    val confirm = resolveDeclarativeNodeConfirm(node, actions)
    dispatchNodeActions(
        actions = actions,
        confirm = confirm,
        ctx = ctx.copy(inputValue = formatSliderNumber(snappedValue, node.step)),
        onAction = onAction,
        onActionChain = onActionChain
    )
    return confirm.isNotBlank()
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
    submitActions: List<DeclarativeAction>,
    confirm: String,
    ctx: DeclarativeEvalContext,
    onAction: (DeclarativeAction, DeclarativeEvalContext) -> Unit,
    onActionChain: ((List<DeclarativeAction>, String, DeclarativeEvalContext) -> Unit)?,
    onAfterSubmit: (clearDraft: Boolean) -> Unit
) {
    if (isEditMode || submitActions.isEmpty()) return
    dispatchNodeActions(submitActions, confirm, ctx.copy(inputValue = text), onAction, onActionChain)
    val actType = submitActions.first().type.trim().lowercase(Locale.ROOT)
    onAfterSubmit(actType == "todo_add" || actType == "storage_list_add")
}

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
    modifier: Modifier = Modifier,
    onActionChain: ((List<DeclarativeAction>, String, DeclarativeEvalContext) -> Unit)? = null
) {
    val expr = node.checked.ifBlank { if (node.key.isNotBlank()) "{{storage.${node.key}}}" else "" }
    val checked = DeclarativeTemplateEvaluator.evaluateCondition(expr, ctx)
    val label = DeclarativeTemplateEvaluator.renderText(node.label.ifBlank { node.text }, ctx)
    val targetActions = resolveDeclarativeToggleActions(node)
    val confirmMsg = resolveDeclarativeNodeConfirm(node, targetActions)
    val trigger = { next: Boolean ->
        if (!isEditMode && targetActions.isNotEmpty()) {
            dispatchNodeActions(targetActions, confirmMsg, ctx.copy(inputValue = next.toString()), onAction, onActionChain)
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier.clickable(enabled = !isEditMode && targetActions.isNotEmpty()) { trigger(!checked) }
    ) {
        if (isCheckbox) {
            val cbColors = GmoTheme.colors.copy(accent = colors.accent)
            com.example.globalminusone.ui.shared.GmoCheckbox(
                checked = checked,
                onCheckedChange = { trigger(it) },
                enabled = !isEditMode && targetActions.isNotEmpty(),
                colors = cbColors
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
            val switchColors = GmoTheme.colors.copy(accent = colors.accent)
            GmoCompactSwitch(
                checked = checked,
                onCheckedChange = { trigger(it) },
                enabled = !isEditMode && targetActions.isNotEmpty(),
                colors = switchColors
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
    modifier: Modifier = Modifier,
    onActionChain: ((List<DeclarativeAction>, String, DeclarativeEvalContext) -> Unit)? = null
) {
    val expr = node.value.ifBlank { if (node.key.isNotBlank()) "{{storage.${node.key}}}" else "" }
    val rawText = DeclarativeTemplateEvaluator.renderText(expr, ctx)
    val spec = resolveDeclarativeSliderSpec(node, rawText)
    var sliderVal by remember(node.key, node.label, spec.min, spec.max) { mutableFloatStateOf(spec.value) }
    LaunchedEffect(spec.value) { sliderVal = spec.value }
    val label = DeclarativeTemplateEvaluator.renderText(node.label, ctx)
    val unit = DeclarativeTemplateEvaluator.renderText(node.unit, ctx)
    val formatted = formatSliderNumber(sliderVal, spec.step)
    val canInteract = spec.valid && isDeclarativeSliderInteractive(node, isEditMode)
    val sliderColors = GmoTheme.colors.copy(
        accent = colors.accent,
        textPrimary = colors.textPrimary,
        textSecondary = colors.textSecondary
    )
    GmoSlimSliderRow(
        label = label,
        value = sliderVal,
        valueRange = spec.min..spec.max,
        valueText = if (unit.isNotEmpty()) "$formatted $unit" else formatted,
        step = if (spec.step > 0.0) spec.step.toFloat() else 0f,
        showNudgeButtons = false,
        dragPeekEnabled = false,
        enabled = canInteract,
        onValueChange = { if (canInteract) sliderVal = snapToSliderStep(it, spec.min, spec.max, spec.step) },
        onValueChangeFinished = {
            if (canInteract) {
                val snapped = snapToSliderStep(sliderVal, spec.min, spec.max, spec.step)
                val awaitedConfirm = commitDeclarativeSliderValue(
                    node = node,
                    snappedValue = snapped,
                    isEditMode = isEditMode,
                    ctx = ctx,
                    onAction = onAction,
                    onActionChain = onActionChain
                )
                // If awaiting confirmation, restore committed value so cancelling confirm leaves no stale drift.
                sliderVal = if (awaitedConfirm) spec.value else snapped
            }
        },
        onValueChangeCancelled = { sliderVal = spec.value },
        colors = sliderColors,
        modifier = modifier
            .fillMaxWidth()
            .ownPanelScrollGestures(
                enabled = canInteract,
                lockFromDown = true,
                axis = PanelGestureAxis.Horizontal
            )
    )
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

internal data class ResolvedDeclarativeSliderSpec(
    val min: Float,
    val max: Float,
    val step: Double,
    val value: Float,
    val valid: Boolean
)

internal fun resolveDeclarativeSliderSpec(
    node: DeclarativeNode,
    rawValueText: String
): ResolvedDeclarativeSliderSpec {
    val minVal = node.min.toFloat()
    val maxVal = node.max.toFloat()
    val stepVal = node.step
    val rangeValid = node.min.isFinite() && node.max.isFinite() &&
        minVal.isFinite() && maxVal.isFinite() && maxVal > minVal
    val stepValid = stepVal.isFinite() && stepVal >= 0.0 && stepVal.toFloat().isFinite()
    if (!rangeValid || !stepValid) {
        return ResolvedDeclarativeSliderSpec(min = 0f, max = 1f, step = 0.0, value = 0f, valid = false)
    }
    val parsed = rawValueText.trim().toFloatOrNull()?.takeIf { it.isFinite() }
    val resolvedValue = parsed?.let { snapToSliderStep(it, minVal, maxVal, stepVal) } ?: minVal
    return ResolvedDeclarativeSliderSpec(
        min = minVal,
        max = maxVal,
        step = stepVal,
        value = resolvedValue,
        valid = true
    )
}

internal fun snapToSliderStep(value: Float, min: Float, max: Float, step: Double): Float {
    if (!min.isFinite() || !max.isFinite() || max < min) return 0f
    if (!value.isFinite()) return min
    if (!step.isFinite() || step <= 0.0 || max <= min) return value.coerceIn(min, max)
    val snapped = min + (kotlin.math.round((value - min) / step) * step).toFloat()
    return if (snapped.isFinite()) snapped.coerceIn(min, max) else value.coerceIn(min, max)
}

internal fun formatSliderNumber(value: Float, step: Double): String {
    if (!value.isFinite()) return "0"
    val safeStep = if (step.isFinite() && step >= 0.0) step else 0.0
    if (safeStep >= 1.0 && abs(value) < 1e9f) {
        val rounded = value.roundToInt()
        if (abs(value - rounded) < 1e-3f) return rounded.toString()
    }
    val decimals = when {
        safeStep <= 0.0 -> 2
        safeStep >= 0.1 -> 1
        safeStep >= 0.01 -> 2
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
