package com.example.globalminusone.ui.panel.keyboard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ComponentItem
import com.example.globalminusone.data.ComponentType
import com.example.globalminusone.data.policy.FloatingPodStyleSpec
import com.example.globalminusone.data.policy.floatingPodSizeBoundsFor
import com.example.globalminusone.data.policy.formatRgbHexColor
import com.example.globalminusone.data.policy.parseFloatingPodStyle
import com.example.globalminusone.data.policy.parseRgbHexColor
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.theme.GmoColors
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.theme.GmoTypography
import com.example.globalminusone.ui.panel.LocalPanelPalette
import com.example.globalminusone.ui.panel.cards.resolveCardPalette
import com.example.globalminusone.ui.panel.editor.ExactNumberInput
import com.example.globalminusone.ui.panel.editor.PropertyModalBack
import com.example.globalminusone.ui.panel.currentPanelOverlayTokens
import com.example.globalminusone.ui.panel.shell.InspectorSheetConfig
import com.example.globalminusone.ui.panel.shell.InspectorSheetContainer
import com.example.globalminusone.ui.panel.shell.LocalInspectorHintHandler
import com.example.globalminusone.ui.shared.GmoFooterBar
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.GmoSectionCaption
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.GmoSlimSliderRow
import com.example.globalminusone.ui.shared.gmoDragPeekChromeFade
import kotlin.math.roundToInt

private val POD_BG_PRESETS = listOf<Pair<String, Long?>>(
    "跟随主题" to null,
    "纯白亮色" to 0xFFFFFFFFL,
    "柔和暖白" to 0xFFF7F8FAL,
    "暗黑深灰" to 0xFF1E222BL,
    "纯黑OLED" to 0xFF000000L,
    "雾蓝深灰" to 0xFF1E3A5FL,
    "墨绿深灰" to 0xFF1B3B36L,
    "淡紫深灰" to 0xFF2D253AL
)

private val POD_TEXT_PRESETS = listOf<Pair<String, Long?>>(
    "自动适配" to null,
    "深炭黑字" to 0xFF1F2329L,
    "纯白亮字" to 0xFFFFFFFFL,
    "柔和灰白" to 0xFFD0D5DDL,
    "科技蓝字" to 0xFF2196F3L,
    "琥珀金字" to 0xFFF59E0BL
)

@Immutable
private data class PodExactInputTarget(
    val label: String,
    val value: Int,
    val minimum: Int,
    val maximum: Int,
    val onApply: (Int) -> Unit
)

internal fun normalizeFloatingPodHexInput(raw: String): String =
    raw.trim().take(7)

internal fun applyFloatingPodHexChange(raw: String, currentColor: Long?): Pair<String, Long?> {
    val normalized = normalizeFloatingPodHexInput(raw)
    val nextColor = if (normalized.isBlank()) null else parseRgbHexColor(normalized) ?: currentColor
    return normalized to nextColor
}

internal fun isFloatingPodHexInputInvalid(input: String): Boolean =
    input.isNotBlank() && parseRgbHexColor(input) == null

@Composable
internal fun FloatingPodStyleDialog(
    item: ComponentItem,
    onDismiss: () -> Unit,
    onSave: (FloatingPodStyleSpec) -> Boolean
) {
    val palette = LocalPanelPalette.current
    val tokens = currentPanelOverlayTokens(palette)
    val colors = GmoTheme.colors
    val baseCardColors = remember(item, palette.themeConfig) { resolveCardPalette(item, palette.themeConfig) }
    val isSlider = item.type == ComponentType.BRIGHTNESS_BAR || item.type == ComponentType.VOLUME_BAR
    val defaultCornerDp = if (isSlider) 20 else 16
    val bounds = remember(item.type) { floatingPodSizeBoundsFor(item.type) }
    val initial = remember(item.id, item.intentUri) { parseFloatingPodStyle(item.intentUri) }

    var draft by remember(item.id, item.intentUri) { mutableStateOf(initial) }
    var bgHexInput by remember(item.id, item.intentUri) {
        mutableStateOf(initial.bgColorHex?.let(::formatRgbHexColor).orEmpty())
    }
    var textHexInput by remember(item.id, item.intentUri) {
        mutableStateOf(initial.textColorHex?.let(::formatRgbHexColor).orEmpty())
    }
    var saveError by remember(item.id, item.intentUri) { mutableStateOf<String?>(null) }
    var exactTarget by remember { mutableStateOf<PodExactInputTarget?>(null) }

    val previewVisuals = remember(draft, palette, baseCardColors, defaultCornerDp) {
        resolvePodVisuals(draft, palette, baseCardColors, defaultCornerDp)
    }
    val effectiveWidth = if (draft.widthDp > 0) draft.widthDp else bounds.defaultWidthDp
    val effectiveHeight = if (draft.heightDp > 0) draft.heightDp else bounds.defaultHeightDp
    val effectiveAlpha = if (draft.bgAlphaPercent in 10..100) draft.bgAlphaPercent else 96
    val effectiveCorner = previewVisuals.cornerRadiusDp
    PropertyModalBack { if (exactTarget != null) exactTarget = null else onDismiss() }

    InspectorSheetContainer(
        config = InspectorSheetConfig(
            title = "弹窗尺寸与样式",
            subtitle = "${item.title.ifBlank { item.type.label }} · 拖动滑条实时透视",
            peekLabel = "正在预览弹窗效果 · 点击恢复编辑",
            allowAutoPeek = true
        ),
        accent = tokens.accent,
        tokens = tokens,
        onDismiss = onDismiss
    ) {
        val onShowHint = LocalInspectorHintHandler.current
        Column(modifier = Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PodStylePreviewHeader(item, effectiveWidth, effectiveHeight, effectiveAlpha, effectiveCorner, colors, previewVisuals)
            Column(
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PodSizeEditorBlock(
                    title = "弹窗宽度",
                    sliderId = "pod_width_dp",
                    currentCustom = draft.widthDp,
                    effectiveValue = effectiveWidth,
                    minVal = bounds.minWidthDp,
                    maxVal = bounds.maxWidthDp,
                    defaultVal = bounds.defaultWidthDp,
                    presets = bounds.widthPresets,
                    colors = colors,
                    onShowHint = onShowHint,
                    onRequestExact = {
                        exactTarget = PodExactInputTarget("弹窗宽度 (dp)", effectiveWidth, bounds.minWidthDp, bounds.maxWidthDp) {
                            draft = draft.copy(widthDp = it)
                        }
                    }
                ) { draft = draft.copy(widthDp = it) }

                PodSizeEditorBlock(
                    title = "弹窗高度",
                    sliderId = "pod_height_dp",
                    currentCustom = draft.heightDp,
                    effectiveValue = effectiveHeight,
                    minVal = bounds.minHeightDp,
                    maxVal = bounds.maxHeightDp,
                    defaultVal = bounds.defaultHeightDp,
                    presets = bounds.heightPresets,
                    colors = colors,
                    onShowHint = onShowHint,
                    onRequestExact = {
                        exactTarget = PodExactInputTarget("弹窗高度 (dp)", effectiveHeight, bounds.minHeightDp, bounds.maxHeightDp) {
                            draft = draft.copy(heightDp = it)
                        }
                    }
                ) { draft = draft.copy(heightDp = it) }

                PodColorPresetAndHexBlock(
                    title = "弹窗背景颜色",
                    presets = POD_BG_PRESETS,
                    selectedColor = draft.bgColorHex,
                    hexInput = bgHexInput,
                    placeholder = "#1E222B",
                    colors = colors,
                    onSelectPreset = { hex ->
                        saveError = null
                        draft = draft.copy(bgColorHex = hex)
                        bgHexInput = hex?.let(::formatRgbHexColor).orEmpty()
                    },
                    onHexTextChange = { text ->
                        saveError = null
                        val (normalized, nextColor) = applyFloatingPodHexChange(text, draft.bgColorHex)
                        bgHexInput = normalized
                        draft = draft.copy(bgColorHex = nextColor)
                    }
                )

                PodAlphaAndCornerBlock(
                    draft = draft,
                    effectiveAlpha = effectiveAlpha,
                    effectiveCorner = effectiveCorner,
                    defaultCornerDp = defaultCornerDp,
                    colors = colors,
                    onShowHint = onShowHint,
                    onRequestExact = { exactTarget = it }
                ) { draft = it }

                PodColorPresetAndHexBlock(
                    title = "弹窗文字与图标色",
                    presets = POD_TEXT_PRESETS,
                    columns = 3,
                    selectedColor = draft.textColorHex,
                    hexInput = textHexInput,
                    placeholder = "#FFFFFF",
                    colors = colors,
                    onSelectPreset = { hex ->
                        saveError = null
                        draft = draft.copy(textColorHex = hex)
                        textHexInput = hex?.let(::formatRgbHexColor).orEmpty()
                    },
                    onHexTextChange = { text ->
                        saveError = null
                        val (normalized, nextColor) = applyFloatingPodHexChange(text, draft.textColorHex)
                        textHexInput = normalized
                        draft = draft.copy(textColorHex = nextColor)
                    }
                )
            }
            saveError?.let { err ->
                Text(err, color = colors.destructive, style = GmoTypography.hint)
            }
            val saveEnabled = !isFloatingPodHexInputInvalid(bgHexInput) && !isFloatingPodHexInputInvalid(textHexInput)
            GmoFooterBar(
                primaryLabel = "保存样式",
                onPrimaryClick = {
                    val saved = onSave(draft)
                    saveError = if (saved) null else "样式未保存，布局可能已锁定或目标已失效"
                },
                primaryEnabled = saveEnabled,
                secondaryLabel = "恢复默认",
                onSecondaryClick = {
                    saveError = null
                    draft = FloatingPodStyleSpec()
                    bgHexInput = ""
                    textHexInput = ""
                },
                onShowHint = onShowHint,
                colors = colors
            )
        }
    }

    exactTarget?.let { target ->
        ExactNumberInput(
            label = target.label,
            value = target.value,
            minimum = target.minimum,
            maximum = target.maximum,
            onCommit = target.onApply,
            onDismiss = { exactTarget = null }
        )
    }
}

@Composable
private fun PodStylePreviewHeader(
    item: ComponentItem,
    w: Int,
    h: Int,
    alpha: Int,
    corner: Int,
    colors: GmoColors,
    visuals: ResolvedPodVisuals
) {
    Surface(
        shape = RoundedCornerShape(corner.dp),
        color = visuals.surfaceColor,
        modifier = Modifier
            .fillMaxWidth()
            .gmoDragPeekChromeFade()
            .border(1.dp, colors.accentRing, RoundedCornerShape(corner.dp))
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "${item.title.ifBlank { item.type.label }} · 弹窗实时预览",
                color = visuals.cardColors.textPrimary,
                style = GmoTypography.rowLabel,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "${w}×${h}dp · 不透明 $alpha% · 圆角 ${corner}dp",
                color = visuals.cardColors.textSecondary,
                style = GmoTypography.numericValueCompact,
                fontWeight = FontWeight.Normal
            )
        }
    }
}

@Composable
private fun PodAlphaAndCornerBlock(
    draft: FloatingPodStyleSpec,
    effectiveAlpha: Int,
    effectiveCorner: Int,
    defaultCornerDp: Int,
    colors: GmoColors,
    onShowHint: ((String) -> Unit)?,
    onRequestExact: (PodExactInputTarget) -> Unit,
    onUpdate: (FloatingPodStyleSpec) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = "不透明度与圆角")
        GmoSectionCard(colors = colors) {
            Row(Modifier.fillMaxWidth().gmoDragPeekChromeFade(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("默认" to -1, "75%" to 75, "88%" to 88, "100%" to 100).forEach { (label, valPct) ->
                    PodQuickChip(label, draft.bgAlphaPercent == valPct, colors, Modifier.weight(1f)) {
                        onUpdate(draft.copy(bgAlphaPercent = valPct))
                    }
                }
            }
            GmoSlimSliderRow(
                label = "弹窗不透明度",
                sliderId = "pod_bg_alpha",
                value = effectiveAlpha.toFloat(),
                valueRange = 10f..100f,
                valueText = if (draft.bgAlphaPercent in 10..100) "${draft.bgAlphaPercent}%" else "默认 96%",
                onValueChange = { onUpdate(draft.copy(bgAlphaPercent = it.roundToInt().coerceIn(10, 100))) },
                onValueClick = {
                    onRequestExact(PodExactInputTarget("弹窗不透明度 (%)", effectiveAlpha, 10, 100) {
                        onUpdate(draft.copy(bgAlphaPercent = it))
                    })
                },
                onReset = if (draft.bgAlphaPercent in 10..100) {
                    { onUpdate(draft.copy(bgAlphaPercent = -1)) }
                } else null,
                onShowHint = onShowHint,
                colors = colors
            )
            GmoHairlineDivider(colors = colors)
            GmoSlimSliderRow(
                label = "弹窗圆角",
                sliderId = "pod_corner_dp",
                value = effectiveCorner.toFloat(),
                valueRange = 0f..FloatingPodStyleSpec.MAX_POD_CORNER_DP.toFloat(),
                valueText = if (draft.cornerRadiusDp >= 0) "${draft.cornerRadiusDp}dp" else "默认 ${defaultCornerDp}dp",
                onValueChange = {
                    onUpdate(draft.copy(cornerRadiusDp = it.roundToInt().coerceIn(0, FloatingPodStyleSpec.MAX_POD_CORNER_DP)))
                },
                onValueClick = {
                    onRequestExact(
                        PodExactInputTarget("弹窗圆角 (dp)", effectiveCorner, 0, FloatingPodStyleSpec.MAX_POD_CORNER_DP) {
                            onUpdate(draft.copy(cornerRadiusDp = it))
                        }
                    )
                },
                onReset = if (draft.cornerRadiusDp >= 0) {
                    { onUpdate(draft.copy(cornerRadiusDp = -1)) }
                } else null,
                onShowHint = onShowHint,
                colors = colors
            )
        }
    }
}

@Composable
private fun PodSizeEditorBlock(
    title: String,
    sliderId: String,
    currentCustom: Int,
    effectiveValue: Int,
    minVal: Int,
    maxVal: Int,
    defaultVal: Int,
    presets: List<Int>,
    colors: GmoColors,
    onShowHint: ((String) -> Unit)?,
    onRequestExact: () -> Unit,
    onChange: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = title)
        GmoSectionCard(colors = colors) {
            Row(Modifier.fillMaxWidth().gmoDragPeekChromeFade(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PodQuickChip("默认", currentCustom <= 0, colors, Modifier.weight(1f)) { onChange(0) }
                presets.forEach { preset ->
                    PodQuickChip("$preset", currentCustom == preset, colors, Modifier.weight(1f)) { onChange(preset) }
                }
            }
            GmoSlimSliderRow(
                label = title,
                sliderId = sliderId,
                value = effectiveValue.toFloat(),
                valueRange = minVal.toFloat()..maxVal.toFloat(),
                valueText = if (currentCustom > 0) "${currentCustom}dp" else "默认 ${defaultVal}dp",
                onValueChange = { onChange(it.roundToInt().coerceIn(minVal, maxVal)) },
                onValueClick = onRequestExact,
                onReset = if (currentCustom > 0) { { onChange(0) } } else null,
                onShowHint = onShowHint,
                colors = colors
            )
        }
    }
}

@Composable
private fun PodColorPresetAndHexBlock(
    title: String,
    presets: List<Pair<String, Long?>>,
    selectedColor: Long?,
    hexInput: String,
    placeholder: String,
    colors: GmoColors,
    onSelectPreset: (Long?) -> Unit,
    onHexTextChange: (String) -> Unit,
    columns: Int = 4
) {
    val hexInvalid = isFloatingPodHexInputInvalid(hexInput)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GmoSectionCaption(title = title)
        GmoSectionCard(colors = colors, contentSpacing = 8.dp) {
            Column(modifier = Modifier.gmoDragPeekChromeFade(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                presets.chunked(columns.coerceAtLeast(1)).forEach { rowItems ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        rowItems.forEach { (label, hex) ->
                            val selected = selectedColor == hex
                            val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
                            val ringMod = if (selected) Modifier.border(1.dp, colors.accentRing, shape) else Modifier
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 32.dp)
                                    .clip(shape)
                                    .background(if (selected) colors.accentSoft else colors.surfaceWell)
                                    .then(ringMod)
                                    .clickable { onSelectPreset(hex) }
                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                if (hex != null) {
                                    Box(
                                        modifier = Modifier
                                            .size(9.dp)
                                            .clip(CircleShape)
                                            .background(Color(hex))
                                            .border(0.6.dp, colors.hairline, CircleShape)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                }
                                Text(
                                    text = label,
                                    fontSize = 10.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) colors.accentText else colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        repeat(columns.coerceAtLeast(1) - rowItems.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().gmoDragPeekChromeFade(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(selectedColor?.let { Color(it) } ?: colors.surfaceWell)
                        .border(1.dp, if (hexInvalid) colors.destructive else colors.hairline, CircleShape)
                )
                val wellShape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
                val invalidRing = if (hexInvalid) Modifier.border(1.dp, colors.destructive, wellShape) else Modifier
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 36.dp)
                        .clip(wellShape)
                        .background(colors.surfaceWell)
                        .then(invalidRing)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("HEX", style = GmoTypography.hint, color = colors.textMuted, fontWeight = FontWeight.SemiBold)
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (hexInput.isEmpty()) {
                            Text(placeholder, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = colors.textMuted)
                        }
                        BasicTextField(
                            value = hexInput,
                            onValueChange = onHexTextChange,
                            singleLine = true,
                            textStyle = TextStyle(color = colors.textPrimary, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
                            cursorBrush = SolidColor(colors.accent),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
            if (hexInvalid) {
                Text("请输入 6 位十六进制色值，如 $placeholder", color = colors.destructive, style = GmoTypography.hint)
            }
        }
    }
}

@Composable
private fun PodQuickChip(
    label: String,
    selected: Boolean,
    colors: GmoColors,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp)
    val ringMod = if (selected) Modifier.border(1.dp, colors.accentRing, shape) else Modifier
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = 32.dp)
            .clip(shape)
            .background(if (selected) colors.accentSoft else colors.surfaceWell)
            .then(ringMod)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) colors.accentText else colors.textSecondary,
            maxLines = 1
        )
    }
}
