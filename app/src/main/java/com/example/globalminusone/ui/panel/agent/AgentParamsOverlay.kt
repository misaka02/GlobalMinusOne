package com.example.globalminusone.ui.panel.agent

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.system.ai.updateAiGenerationParams
import com.example.globalminusone.system.ai.upsertAiModelOverride
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Text(
            text = badge,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.primary,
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
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pool by AiModelPoolStore.config.collectAsState()
    val params = pool.generationParams
    val active = remember(pool) { AiModelPoolPolicy.resolveActiveTarget(pool, AiUsageSlot.AGENT) }

    val onSave: (AiGenerationParams) -> Unit = { next ->
        scope.launch { withContext(Dispatchers.IO) { updateAiGenerationParams(context, next) } }
    }

    LazyColumn(
        modifier = modifier.fillMaxWidth().heightIn(max = 360.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "effort") { ReasoningEffortSection(params, onSave) }
        item(key = "temp") { TemperatureSection(params, onSave) }
        item(key = "max_tokens") { MaxOutputTokensSection(params, onSave) }
        item(key = "context_tier") { ContextTierSection(params, onSave) }
        if (active != null) {
            item(key = "model_caps") {
                ActiveModelOverrideCard(active.model, active.profile) { nextOv ->
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            upsertAiModelOverride(context, active.profile.id, active.model, nextOv)
                        }
                    }
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun ReasoningEffortSection(params: AiGenerationParams, onSave: (AiGenerationParams) -> Unit) {
    ParamsSectionCard("思考强度（Reasoning Effort）", "按模型族自动发送 reasoning_effort / enable_thinking，不支持的端点将自动兼容降级") {
        CompactChoiceRow(
            items = AiReasoningEffort.entries,
            isSelected = { params.reasoningEffort == it },
            label = { it.label },
            onSelect = { onSave(params.copy(reasoningEffort = it)) }
        )
    }
}

@NonRestartableComposable
@Composable
private fun TemperatureSection(params: AiGenerationParams, onSave: (AiGenerationParams) -> Unit) {
    val tempLabel = params.temperature?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "跟随模型默认"
    ParamsSectionCard("采样温度：$tempLabel", "推理模型（如 o3/o4/GPT-5）在「自动」下会自动省略 temperature 避免 400") {
        CompactChoiceRow(
            items = TEMP_PRESETS,
            isSelected = { (_, v) ->
                (v == null && params.temperature == null) ||
                    (v != null && params.temperature != null && kotlin.math.abs(params.temperature - v) < 0.03)
            },
            label = { it.first },
            onSelect = { (_, v) -> onSave(params.copy(temperature = v)) }
        )
        Slider(
            value = (params.temperature ?: 0.2).toFloat(),
            onValueChange = { raw -> onSave(params.copy(temperature = (raw * 20f).roundToInt() / 20.0)) },
            valueRange = 0f..2f,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@NonRestartableComposable
@Composable
private fun MaxOutputTokensSection(params: AiGenerationParams, onSave: (AiGenerationParams) -> Unit) {
    ParamsSectionCard("最大输出 Tokens", "防止长卡片代码或长分析被低默认值截断，0 表示跟随接口默认") {
        CompactChoiceRow(
            items = MAX_OUTPUT_TOKEN_OPTIONS,
            isSelected = { params.maxOutputTokens == it },
            label = { if (it == 0) "自动" else "${it / 1024}K" },
            onSelect = { onSave(params.copy(maxOutputTokens = it)) }
        )
    }
}

@NonRestartableComposable
@Composable
private fun ContextTierSection(params: AiGenerationParams, onSave: (AiGenerationParams) -> Unit) {
    ParamsSectionCard("多轮上下文记忆长度", "越大越适合长讨论与自定义卡片迭代，同时会增加输入 Token 消耗") {
        CompactChoiceRow(
            items = AiHistoryContextTier.entries,
            isSelected = { params.contextTier == it },
            label = { "${it.label}(${it.maxTurns}轮)" },
            onSelect = { onSave(params.copy(contextTier = it)) }
        )
    }
}

@Composable
private fun <T> CompactChoiceRow(
    items: List<T>,
    isSelected: (T) -> Boolean,
    label: (T) -> String,
    onSelect: (T) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items.forEach { item ->
            val selected = isSelected(item)
            Surface(
                onClick = { onSelect(item) },
                shape = RoundedCornerShape(8.dp),
                color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                border = BorderStroke(
                    0.6.dp,
                    if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant
                )
            ) {
                Text(
                    text = label(item),
                    fontSize = 11.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun ActiveModelOverrideCard(
    model: String,
    profile: com.example.globalminusone.data.ai.AiProviderProfile,
    onSaveOverride: (AiModelOverride?) -> Unit
) {
    val ov = remember(profile, model) { findModelOverride(profile, model) ?: AiModelOverride() }
    val caps = remember(profile, model) { resolveEffectiveCapabilities(profile, model) }
    val hasCapOverride = ov.supportsVision != null || ov.supportsTools != null
    ParamsSectionCard(
        title = "当前模型独立能力（$model）",
        subtitle = if (caps.contextLength > 0) "上下文窗口约 ${caps.contextLength / 1000}K tokens · 仅作用于此模型" else "仅作用于此模型，不影响同接口下其他模型"
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("视觉识图（发截图/图片）", fontSize = 12.sp)
            Switch(checked = caps.supportsVision, onCheckedChange = { onSaveOverride(ov.copy(supportsVision = it)) })
        }
        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("原生工具调用（操作面板）", fontSize = 12.sp)
            Switch(checked = caps.supportsTools, onCheckedChange = { onSaveOverride(ov.copy(supportsTools = it)) })
        }
        if (hasCapOverride) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = {
                    onSaveOverride(ov.copy(supportsVision = null, supportsTools = null))
                }) { Text("恢复自动识别", fontSize = 11.sp) }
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
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}
