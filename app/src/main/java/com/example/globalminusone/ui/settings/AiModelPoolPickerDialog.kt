package com.example.globalminusone.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.widget.Toast
import com.example.globalminusone.data.ai.AiModelOverride
import com.example.globalminusone.data.ai.AiModelPoolConfig
import com.example.globalminusone.data.ai.AiModelPoolPolicy
import com.example.globalminusone.data.ai.AiPricingCatalog
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.ai.ResolvedAiTarget
import com.example.globalminusone.data.ai.encodeModelOverride
import com.example.globalminusone.data.ai.filterModelChoices
import com.example.globalminusone.system.ai.AiChatMessage
import com.example.globalminusone.system.ai.AiChatRequest
import com.example.globalminusone.system.ai.AiLivePricingStore
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.system.ai.SharedAiLlmClient
import com.example.globalminusone.ui.AppIcons as Icons
import com.example.globalminusone.ui.panel.LocalPanelModalHostOrNull
import com.example.globalminusone.ui.panel.PanelAlertDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

internal object AiModelPoolPickerDialog

internal data class AiProfileDraft(
    val editingId: String = "",
    val name: String = "DeepSeek",
    val baseUrl: String = "https://api.deepseek.com/v1",
    val apiKey: String = "",
    val modelsText: String = "deepseek-chat, deepseek-reasoner",
    val selectedModel: String = "deepseek-chat",
    val supportsVision: Boolean = false,
    val supportsTools: Boolean = true,
    val inputPriceText: String = "",
    val outputPriceText: String = "",
    val currencySymbol: String = "¥",
    val cachePriceText: String = "",
    val modelOverrides: Map<String, AiModelOverride> = emptyMap()
)

private fun formatEditablePrice(price: Double): String =
    if (!price.isFinite() || price <= 0.0) "" else price.toBigDecimal().stripTrailingZeros().toPlainString()

private fun parseOptionalPrice(raw: String, label: String): Double {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return 0.0
    val v = trimmed.toDoubleOrNull()
    require(v != null && v.isFinite() && v >= 0.0) { "$label 必须为非负数字" }
    return v
}

internal fun profileToDraft(p: AiProviderProfile): AiProfileDraft {
    val sel = p.selectedModel.trim().ifBlank { p.models.firstOrNull().orEmpty() }
    val overrides = p.decodedOverrides()
    val ov = overrides[sel]
    val inP = ov?.inputPricePerMillion ?: p.inputPricePerMillion
    val outP = ov?.outputPricePerMillion ?: p.outputPricePerMillion
    val cacheP = ov?.cacheReadPricePerMillion ?: 0.0
    val sym = AiPricingCatalog.normalizeCurrency(ov?.currencySymbol ?: p.currencySymbol)
    return AiProfileDraft(
        p.id, p.name, p.baseUrl, "",
        p.models.joinToString(", "), sel, p.supportsVision, p.supportsTools,
        formatEditablePrice(inP), formatEditablePrice(outP), sym,
        formatEditablePrice(cacheP), overrides
    )
}

internal fun switchDraftSelectedModel(draft: AiProfileDraft, nextModel: String): AiProfileDraft {
    val prev = draft.selectedModel.trim()
    val updated = LinkedHashMap(draft.modelOverrides)
    if (prev.isNotEmpty()) {
        val prevIn = draft.inputPriceText.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
        val prevOut = draft.outputPriceText.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
        val prevCache = draft.cachePriceText.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
        val baseOv = updated[prev] ?: AiModelOverride()
        val merged = baseOv.copy(
            inputPricePerMillion = prevIn,
            outputPricePerMillion = prevOut,
            cacheReadPricePerMillion = prevCache,
            currencySymbol = if (prevIn != null || prevOut != null || prevCache != null) draft.currencySymbol else null
        )
        if (merged == AiModelOverride()) updated.remove(prev) else updated[prev] = merged
    }
    val nextOv = updated[nextModel]
    return draft.copy(
        selectedModel = nextModel,
        inputPriceText = formatEditablePrice(nextOv?.inputPricePerMillion ?: 0.0),
        outputPriceText = formatEditablePrice(nextOv?.outputPricePerMillion ?: 0.0),
        cachePriceText = formatEditablePrice(nextOv?.cacheReadPricePerMillion ?: 0.0),
        currencySymbol = AiPricingCatalog.normalizeCurrency(nextOv?.currencySymbol ?: draft.currencySymbol),
        modelOverrides = updated
    )
}

internal suspend fun applyFetchModelsForDraft(
    context: android.content.Context,
    draft: AiProfileDraft
): Pair<AiProfileDraft?, String> {
    val key = draft.apiKey.ifBlank {
        withContext(Dispatchers.IO) { AiModelPoolStore.getApiKey(context, draft.editingId) }
    }
    val label = draft.name.trim().ifBlank { "接口" }
    return SharedAiLlmClient.fetchAvailableModelsWithMetadata(draft.baseUrl, key, label).fold(
        onSuccess = { res ->
            if (res.metadataByModel.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    AiLivePricingStore.mergeProviderEndpointMeta(
                        context = context,
                        providerName = label,
                        metaByModel = res.metadataByModel,
                        providerBaseUrl = draft.baseUrl
                    )
                }
            }
            val next = draft.copy(
                modelsText = res.models.joinToString(", "),
                selectedModel = draft.selectedModel.ifBlank { res.models.firstOrNull().orEmpty() }
            )
            val metaNote = if (res.metadataByModel.isNotEmpty()) "（含 ${res.metadataByModel.size} 项实时价格/能力）" else ""
            next to "拉取成功：共 ${res.models.size} 个模型$metaNote"
        },
        onFailure = { err -> null to "拉取失败：${err.message ?: "请检查地址与密钥"}" }
    )
}

internal fun resolveDraftTargetModel(draft: AiProfileDraft): String =
    draft.selectedModel.trim().ifBlank {
        draft.modelsText.split(',', '\n').firstOrNull { it.isNotBlank() }?.trim().orEmpty()
    }

internal fun resolveApiKeyUpdate(editingId: String, draftApiKey: String): String? {
    val trimmed = draftApiKey.trim()
    return when {
        trimmed.isNotEmpty() -> trimmed
        editingId.isNotBlank() -> null
        else -> ""
    }
}

internal fun resolvePoolActiveProfileId(pool: AiModelPoolConfig, slot: AiUsageSlot): String = when (slot) {
    AiUsageSlot.AGENT, AiUsageSlot.USAGE_EVAL -> pool.activeAgentProfileId
    AiUsageSlot.TRANSLATE -> pool.activeTranslateProfileId
    AiUsageSlot.VISION_OCR -> pool.activeVisionProfileId
}

internal fun resetDraftIfEditingDeleted(
    draft: AiProfileDraft,
    deletedProfileId: String,
    targetSlot: AiUsageSlot = AiUsageSlot.AGENT
): AiProfileDraft = if (draft.editingId == deletedProfileId) {
    AiProfileDraft(supportsVision = targetSlot == AiUsageSlot.VISION_OCR)
} else {
    draft
}

internal suspend fun saveDraftProfileAction(
    context: android.content.Context,
    draft: AiProfileDraft,
    targetSlot: AiUsageSlot = AiUsageSlot.AGENT,
    onNotify: (String) -> Unit = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
): Pair<AiProfileDraft?, String> {
    val built = buildSavedDraftProfile(draft)
    if (built.isFailure) return null to (built.exceptionOrNull()?.message ?: "接口配置无效")
    val prof = built.getOrThrow()
    val blockedByVision = targetSlot == AiUsageSlot.VISION_OCR && !prof.supportsVision
    val saved = withContext(Dispatchers.IO) {
        if (AiModelPoolStore.upsertProfile(context, prof, resolveApiKeyUpdate(draft.editingId, draft.apiKey))) {
            if (!blockedByVision) {
                AiModelPoolStore.selectActiveModel(context, targetSlot, prof.id, prof.selectedModel)
            }
            true
        } else {
            false
        }
    }
    return if (saved) {
        val msg = if (blockedByVision) {
            "已保存接口 ${prof.name}（未开启识图，未设为当前${targetSlot.label}）"
        } else {
            "已保存并设为当前${targetSlot.label}：${prof.name} · ${prof.selectedModel}"
        }
        onNotify(msg)
        draft.copy(editingId = prof.id, apiKey = "", selectedModel = prof.selectedModel) to msg
    } else {
        null to "密钥或接口校验失败，未保存"
    }
}

internal fun buildSavedDraftProfile(draft: AiProfileDraft): Result<AiProviderProfile> = runCatching {
    AiModelPoolPolicy.validateEndpointSyntactic(draft.baseUrl).getOrThrow()
    val models = draft.modelsText.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val sel = draft.selectedModel.trim().ifBlank { models.firstOrNull().orEmpty() }
    require(sel.isNotEmpty()) { "请至少填写或选择一个模型 ID" }
    val id = draft.editingId.ifBlank { "custom_${UUID.randomUUID().toString().take(8)}" }
    val inPrice = parseOptionalPrice(draft.inputPriceText, "输入单价")
    val outPrice = parseOptionalPrice(draft.outputPriceText, "输出单价")
    val cachePrice = parseOptionalPrice(draft.cachePriceText, "缓存读单价")
    val sym = AiPricingCatalog.normalizeCurrency(draft.currencySymbol)
    val nextOverrides = LinkedHashMap(draft.modelOverrides)
    val baseOv = nextOverrides[sel] ?: AiModelOverride()
    val hasCustomPrice = inPrice > 0.0 || outPrice > 0.0 || cachePrice > 0.0
    val updatedOv = baseOv.copy(
        inputPricePerMillion = inPrice.takeIf { it > 0.0 },
        outputPricePerMillion = outPrice.takeIf { it > 0.0 },
        cacheReadPricePerMillion = cachePrice.takeIf { it > 0.0 },
        currencySymbol = if (hasCustomPrice) sym else null
    )
    if (updatedOv == AiModelOverride()) nextOverrides.remove(sel) else nextOverrides[sel] = updatedOv
    val allModels = (models + sel).distinct()
    val keepProfilePrice = allModels.size <= 1
    AiProviderProfile(
        id = id,
        name = draft.name.trim().ifEmpty { "自定义模型接口" },
        baseUrl = draft.baseUrl.trim(),
        models = allModels,
        selectedModel = sel,
        supportsVision = draft.supportsVision,
        supportsTools = draft.supportsTools,
        inputPricePerMillion = if (keepProfilePrice) inPrice else 0.0,
        outputPricePerMillion = if (keepProfilePrice) outPrice else 0.0,
        currencySymbol = sym,
        modelOverridesEncoded = nextOverrides.mapValues { (_, ov) -> encodeModelOverride(ov) }
    )
}

@NonRestartableComposable
@Composable
internal fun AiPoolStatusBanner(status: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Text(
            text = status,
            fontSize = 11.5.sp,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
        )
    }
}

@Suppress("LongParameterList")
@Composable
internal fun SearchableAiModelPickerModal(
    slot: AiUsageSlot,
    choices: List<ResolvedAiTarget>,
    active: ResolvedAiTarget?,
    onDismiss: () -> Unit,
    onManage: () -> Unit,
    onSelect: (ResolvedAiTarget) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(choices, query) { filterModelChoices(choices, query) }
    val grouped = remember(filtered) { filtered.groupBy { it.profile } }

    if (LocalPanelModalHostOrNull.current != null) {
        PanelAlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("切换 ${slot.label} 模型", fontWeight = FontWeight.Bold, fontSize = 15.sp) },
            text = {
                ModelPickerBody(query, { query = it }, grouped, active) { target ->
                    onSelect(target)
                    onDismiss()
                }
            },
            confirmButton = {
                TextButton(onClick = { onDismiss(); onManage() }) { Text("管理模型池") }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        )
    } else {
        WorkspaceDialogFrame(
            title = "切换 ${slot.label} 模型",
            subtitle = "按名称、模型 ID 或接口地址快速筛选",
            onDismiss = onDismiss,
            confirmButton = {
                FilledTonalButton(onClick = { onDismiss(); onManage() }) { Text("管理模型池") }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        ) {
            ModelPickerBody(query, { query = it }, grouped, active) { target ->
                onSelect(target)
                onDismiss()
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun ModelPickerBody(
    query: String,
    onQueryChange: (String) -> Unit,
    grouped: Map<com.example.globalminusone.data.ai.AiProviderProfile, List<ResolvedAiTarget>>,
    active: ResolvedAiTarget?,
    onSelect: (ResolvedAiTarget) -> Unit
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            leadingIcon = { Icon(Icons.Rounded.Search, null, Modifier.size(16.dp)) },
            placeholder = { Text("搜索模型 / 接口名 / 域名", fontSize = 12.sp) },
            modifier = Modifier.fillMaxWidth()
        )
        if (grouped.isEmpty()) {
            Text(
                "未找到匹配模型，可前往管理模型池新增或拉取 /models",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 10.dp)
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                grouped.forEach { (profile, targets) ->
                    item(key = "hdr_${profile.id}") {
                        Text(
                            "${profile.name} · ${profile.baseUrl.removePrefix("https://").removePrefix("http://")}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                        )
                    }
                    items(targets, key = { "${it.profile.id}:${it.model}" }) { target ->
                        val isSelected = active?.profile?.id == target.profile.id && active.model == target.model
                        ModelPickerRow(target, isSelected) { onSelect(target) }
                    }
                }
            }
        }
    }
}

@NonRestartableComposable
@Composable
private fun ModelPickerRow(
    target: ResolvedAiTarget,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            0.6.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = target.model,
                fontSize = 12.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (selected) {
                Icon(Icons.Rounded.Check, "当前使用", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

internal suspend fun testAiEndpointConnectivity(
    baseUrl: String,
    apiKey: String,
    model: String
): String {
    if (model.isBlank()) return "请先选择或填写测试模型 ID"
    val startMs = System.currentTimeMillis()
    val res = SharedAiLlmClient.chatCompletion(
        AiChatRequest(
            baseUrl = baseUrl,
            apiKey = apiKey,
            model = model,
            messages = listOf(AiChatMessage(role = "user", text = "ping")),
            temperature = 0.0,
            timeoutMs = 15_000
        )
    )
    val cost = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
    return res.fold(
        onSuccess = { resp ->
            val preview = resp.text.trim().replace('\n', ' ').take(24).ifBlank { "OK" }
            "连通成功 (${cost}ms)：$preview"
        },
        onFailure = { err ->
            "测试失败 (${cost}ms)：${err.message ?: "请求异常"}"
        }
    )
}
