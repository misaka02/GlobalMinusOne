package com.example.globalminusone.ui.panel.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.globalminusone.data.ai.AiGenerationParams
import com.example.globalminusone.data.ai.AiHistoryContextTier
import com.example.globalminusone.data.ai.AiModelOverride
import com.example.globalminusone.data.ai.AiModelPoolPolicy
import com.example.globalminusone.data.ai.AiReasoningEffort
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.ai.findModelOverride
import com.example.globalminusone.data.ai.resolveEffectiveCapabilities
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.system.ai.enqueueAiGenerationParamsUpdate
import com.example.globalminusone.system.ai.enqueueAiModelOverrideUpdate
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.shared.GmoCompactSwitch
import com.example.globalminusone.ui.shared.GmoHairlineDivider
import com.example.globalminusone.ui.shared.GmoHorizontalPresetRail
import com.example.globalminusone.ui.shared.GmoPresetChipItem
import com.example.globalminusone.ui.shared.GmoSectionCaption
import com.example.globalminusone.ui.shared.GmoSectionCard
import com.example.globalminusone.ui.shared.GmoSlimSliderRow
import java.util.Locale
import kotlin.math.roundToInt

private val MAX_OUTPUT_TOKEN_OPTIONS = listOf(0, 2048, 4096, 8192, 16384, 32768)
private val TEMP_PRESETS: List<Pair<String, Double?>> = listOf(
    "自动" to null, "精准 0.2" to 0.2, "均衡 0.7" to 0.7, "创意 1.0" to 1.0
)

internal fun isAgentListNearBottom(
    totalItemsCount: Int,
    lastVisibleIndex: Int,
    lastVisibleBottomPx: Int,
    viewportEndPx: Int,
    thresholdPx: Int = 72
): Boolean {
    if (totalItemsCount <= 0) return true
    if (lastVisibleIndex < totalItemsCount - 2) return false
    return lastVisibleBottomPx <= viewportEndPx + thresholdPx
}

@NonRestartableComposable
@Composable
internal fun DockQuickParamsPill(badge: String, onClick: () -> Unit) {
    val gmo = GmoTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = gmo.surfaceWell
    ) {
        Text(
            text = badge,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            color = gmo.accentText,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
        )
    }
}

internal fun formatReasoningEffortBadge(params: AiGenerationParams): String = when (params.reasoningEffort) {
    AiReasoningEffort.AUTO -> if (params.maxOutputTokens > 0 || params.temperature != null) "参数*" else "参数"
    AiReasoningEffort.OFF -> "思·关"
    AiReasoningEffort.LOW -> "思·低"
    AiReasoningEffort.MEDIUM -> "思·中"
    AiReasoningEffort.HIGH -> "思·高"
    AiReasoningEffort.XHIGH -> "思·极"
}

@Composable
internal fun AgentParamsOverlayBody(modifier: Modifier = Modifier) {
    val appContext = LocalContext.current.applicationContext
    val pool by AiModelPoolStore.config.collectAsState()
    val params = pool.generationParams
    val active = remember(pool) { AiModelPoolPolicy.resolveActiveTarget(pool, AiUsageSlot.AGENT) }

    val onUpdateParams: ((AiGenerationParams) -> AiGenerationParams) -> Unit = { transform ->
        enqueueAiGenerationParamsUpdate(appContext, transform)
    }

    LazyColumn(
        modifier = modifier.fillMaxWidth().heightIn(max = 360.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "effort") { ReasoningEffortSection(params, onUpdateParams) }
        item(key = "temp") { TemperatureSection(params, onUpdateParams) }
        item(key = "max_tokens") { MaxOutputTokensSection(params, onUpdateParams) }
        item(key = "context_tier") { ContextTierSection(params, onUpdateParams) }
        if (active != null) {
            item(key = "model_caps") {
                ActiveModelOverrideCard(active.model, active.profile) { transformOv ->
                    enqueueAiModelOverrideUpdate(appContext, active.profile.id, active.model, transformOv)
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun ReasoningEffortSection(
    params: AiGenerationParams,
    onUpdateParams: ((AiGenerationParams) -> AiGenerationParams) -> Unit
) {
    ParamsSectionCard("思考强度（Reasoning Effort）", "按模型族自动发送 reasoning_effort / enable_thinking，不支持的端点将自动兼容降级") {
        CompactChoiceRow(
            items = AiReasoningEffort.entries,
            selected = params.reasoningEffort,
            label = { it.label },
            onSelect = { effort -> onUpdateParams { it.copy(reasoningEffort = effort) } }
        )
    }
}

@Composable
private fun TemperatureSection(
    params: AiGenerationParams,
    onUpdateParams: ((AiGenerationParams) -> AiGenerationParams) -> Unit
) {
    val gmo = GmoTheme.colors
    var draftTemp by remember(params.temperature) { mutableStateOf<Double?>(null) }
    val latestDraft by rememberUpdatedState(draftTemp)
    val latestTemperature by rememberUpdatedState(params.temperature)
    val latestOnUpdate by rememberUpdatedState(onUpdateParams)
    DisposableEffect(Unit) {
        onDispose {
            latestDraft?.let { pending ->
                if (pending != latestTemperature) latestOnUpdate { it.copy(temperature = pending) }
            }
        }
    }
    val effectiveTemp = draftTemp ?: params.temperature
    val tempLabel = effectiveTemp?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "自动"
    val selectedPreset = TEMP_PRESETS.firstOrNull { (_, v) ->
        (v == null && effectiveTemp == null) ||
            (v != null && effectiveTemp != null && kotlin.math.abs(effectiveTemp - v) < 0.03)
    }
    ParamsSectionCard("采样温度", "推理模型（如 o3/o4/GPT-5）在「自动」下会自动省略 temperature 避免 400") {
        CompactChoiceRow(
            items = TEMP_PRESETS,
            selected = selectedPreset,
            label = { it.first },
            onSelect = { (_, v) ->
                draftTemp = null
                onUpdateParams { it.copy(temperature = v) }
            }
        )
        GmoSlimSliderRow(
            label = "温度精细值",
            value = (effectiveTemp ?: 0.2).toFloat(),
            valueRange = 0f..2f,
            valueText = tempLabel,
            step = 0.05f,
            nudgeStep = 0.1f,
            dragPeekEnabled = false,
            onReset = if (effectiveTemp != null) {
                { draftTemp = null; onUpdateParams { it.copy(temperature = null) } }
            } else null,
            onValueChange = { raw -> draftTemp = (raw * 20f).roundToInt() / 20.0 },
            onValueChangeFinished = {
                draftTemp?.let { committed ->
                    draftTemp = null
                    if (committed != params.temperature) onUpdateParams { it.copy(temperature = committed) }
                }
            },
            onValueChangeCancelled = { draftTemp = null },
            colors = gmo
        )
    }
}

@NonRestartableComposable
@Composable
private fun MaxOutputTokensSection(
    params: AiGenerationParams,
    onUpdateParams: ((AiGenerationParams) -> AiGenerationParams) -> Unit
) {
    ParamsSectionCard("最大输出 Tokens", "防止长卡片代码或长分析被低默认值截断，0 表示跟随接口默认") {
        CompactChoiceRow(
            items = MAX_OUTPUT_TOKEN_OPTIONS,
            selected = params.maxOutputTokens,
            label = { if (it == 0) "自动" else "${it / 1024}K" },
            onSelect = { tokens -> onUpdateParams { it.copy(maxOutputTokens = tokens) } }
        )
    }
}

@NonRestartableComposable
@Composable
private fun ContextTierSection(
    params: AiGenerationParams,
    onUpdateParams: ((AiGenerationParams) -> AiGenerationParams) -> Unit
) {
    ParamsSectionCard("多轮上下文记忆长度", "越大越适合长讨论与自定义卡片迭代，同时会增加输入 Token 消耗") {
        CompactChoiceRow(
            items = AiHistoryContextTier.entries,
            selected = params.contextTier,
            label = { "${it.label}(${it.maxTurns}轮)" },
            onSelect = { tier -> onUpdateParams { it.copy(contextTier = tier) } }
        )
    }
}

@Composable
private fun <T> CompactChoiceRow(
    items: List<T>,
    selected: T?,
    label: (T) -> String,
    onSelect: (T) -> Unit
) {
    val gmo = GmoTheme.colors
    val chips = remember(items) { items.map { GmoPresetChipItem(value = it, label = label(it)) } }
    GmoHorizontalPresetRail(
        items = chips,
        selected = selected,
        onSelect = onSelect,
        colors = gmo
    )
}

@Composable
private fun ActiveModelOverrideCard(
    model: String,
    profile: com.example.globalminusone.data.ai.AiProviderProfile,
    onUpdateOverride: ((AiModelOverride) -> AiModelOverride?) -> Unit
) {
    val gmo = GmoTheme.colors
    val ov = remember(profile, model) { findModelOverride(profile, model) ?: AiModelOverride() }
    val caps = remember(profile, model) { resolveEffectiveCapabilities(profile, model) }
    val hasCapOverride = ov.supportsVision != null || ov.supportsTools != null
    ParamsSectionCard(
        title = "当前模型独立能力（$model）",
        subtitle = if (caps.contextLength > 0) "上下文窗口约 ${caps.contextLength / 1000}K tokens · 仅作用于此模型" else "仅作用于此模型，不影响同接口下其他模型"
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("视觉识图（发截图/图片）", fontSize = 12.sp, color = gmo.textPrimary, modifier = Modifier.weight(1f))
            GmoCompactSwitch(
                checked = caps.supportsVision,
                onCheckedChange = { checked -> onUpdateOverride { it.copy(supportsVision = checked) } },
                colors = gmo
            )
        }
        GmoHairlineDivider(colors = gmo)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("原生工具调用（操作面板）", fontSize = 12.sp, color = gmo.textPrimary, modifier = Modifier.weight(1f))
            GmoCompactSwitch(
                checked = caps.supportsTools,
                onCheckedChange = { checked -> onUpdateOverride { it.copy(supportsTools = checked) } },
                colors = gmo
            )
        }
        if (hasCapOverride) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = {
                    onUpdateOverride { it.copy(supportsVision = null, supportsTools = null) }
                }) { Text("恢复自动识别", fontSize = 11.sp, color = gmo.accentText) }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun ParamsSectionCard(
    title: String,
    subtitle: String,
    content: @Composable () -> Unit
) {
    val gmo = GmoTheme.colors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        GmoSectionCaption(title = title, subtitle = subtitle, colors = gmo)
        GmoSectionCard(contentSpacing = 8.dp, colors = gmo) {
            content()
        }
    }
}
