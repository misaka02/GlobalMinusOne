package com.example.globalminusone.ui.shared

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
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import com.example.globalminusone.data.style.GmoMetricsDp
import com.example.globalminusone.system.ai.AiChatMessage
import com.example.globalminusone.system.ai.AiChatRequest
import com.example.globalminusone.system.ai.AiLivePricingStore
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.system.ai.SharedAiLlmClient
import com.example.globalminusone.theme.GmoColors
import com.example.globalminusone.theme.GmoTheme
import com.example.globalminusone.ui.AppIcons as Icons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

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

/**
 * Merges fetched `/models` IDs with any user-entered custom model IDs without discarding manual entries.
 */
internal fun mergeFetchedModelsPreservingCustom(
    existingModelsText: String,
    fetchedModels: List<String>
): List<String> {
    val merged = LinkedHashSet<String>()
    existingModelsText.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.forEach { merged.add(it) }
    fetchedModels.map { it.trim() }.filter { it.isNotEmpty() }.forEach { merged.add(it) }
    return merged.toList()
}

internal fun isAiProfileDraftDirty(draft: AiProfileDraft, baseline: AiProfileDraft): Boolean =
    draft != baseline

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
            val mergedModels = mergeFetchedModelsPreservingCustom(draft.modelsText, res.models)
            val resolvedSelected = draft.selectedModel.trim().takeIf { it.isNotEmpty() && it in mergedModels }
                ?: mergedModels.firstOrNull().orEmpty()
            val next = draft.copy(
                modelsText = mergedModels.joinToString(", "),
                selectedModel = resolvedSelected
            )
            val metaNote = if (res.metadataByModel.isNotEmpty()) "（含 ${res.metadataByModel.size} 项实时价格/能力）" else ""
            next to "拉取成功：合并后共 ${mergedModels.size} 个模型（远端 ${res.models.size} 个）$metaNote"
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
    val (upserted, selected) = withContext(Dispatchers.IO) {
        val okUpsert = AiModelPoolStore.upsertProfile(context, prof, resolveApiKeyUpdate(draft.editingId, draft.apiKey))
        if (!okUpsert) {
            false to false
        } else if (blockedByVision) {
            true to false
        } else {
            true to AiModelPoolStore.selectActiveModel(context, targetSlot, prof.id, prof.selectedModel)
        }
    }
    if (!upserted) {
        return null to "密钥或接口校验失败，未保存"
    }
    val savedDraft = draft.copy(editingId = prof.id, apiKey = "", selectedModel = prof.selectedModel)
    val msg = when {
        blockedByVision -> "已保存接口 ${prof.name}（未开启识图，未设为当前${targetSlot.label}）"
        selected -> "已保存并设为当前${targetSlot.label}：${prof.name} · ${prof.selectedModel}"
        else -> "已保存接口 ${prof.name}，但设为当前${targetSlot.label}失败，请重试"
    }
    onNotify(msg)
    return savedDraft to msg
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
    val gmo = GmoTheme.colors
    val isFailure = status.contains("失败") || status.contains("无效")
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = if (isFailure) gmo.destructiveSoft else gmo.accentSoft
    ) {
        Text(
            text = status,
            fontSize = 11.5.sp,
            color = if (isFailure) gmo.destructive else gmo.accentText,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
        )
    }
}

@Composable
internal fun SearchableAiModelPickerModal(
    slot: AiUsageSlot,
    choices: List<ResolvedAiTarget>,
    active: ResolvedAiTarget?,
    onDismiss: () -> Unit,
    onManage: () -> Unit,
    onSelect: (ResolvedAiTarget) -> Unit,
    busy: Boolean = false,
    dismissOnSelect: Boolean = true,
    dialogHost: (
        @Composable (
            title: String,
            subtitle: String,
            onDismiss: () -> Unit,
            onManage: () -> Unit,
            body: @Composable () -> Unit
        ) -> Unit
    )? = null
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(choices, query) { filterModelChoices(choices, query) }
    val grouped = remember(filtered) { filtered.groupBy { it.profile } }
    val title = "切换 ${slot.label} 模型"
    val subtitle = if (busy) "正在保存模型切换…" else "按名称、模型 ID 或接口地址快速筛选"
    val guardedDismiss: () -> Unit = { if (!busy) onDismiss() }
    val guardedManage: () -> Unit = { if (!busy) onManage() }
    val body: @Composable () -> Unit = {
        ModelPickerBody(query, { query = it }, grouped, active, busy = busy) { target ->
            if (!busy) {
                onSelect(target)
                if (dismissOnSelect) onDismiss()
            }
        }
    }

    if (dialogHost != null) {
        dialogHost(title, subtitle, guardedDismiss, guardedManage, body)
    } else {
        WorkspaceDialogFrame(
            title = title,
            subtitle = subtitle,
            onDismiss = guardedDismiss,
            dismissOnClickOutside = !busy,
            confirmButton = {
                GmoTonalButton(enabled = !busy, tone = GmoButtonTone.PRIMARY, onClick = { onDismiss(); onManage() }) {
                    Text("管理模型池")
                }
            },
            dismissButton = {
                GmoTextButton(enabled = !busy, contentColor = GmoTheme.colors.textSecondary, onClick = guardedDismiss) {
                    Text("取消")
                }
            }
        ) {
            body()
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
    busy: Boolean = false,
    onSelect: (ResolvedAiTarget) -> Unit
) {
    val gmo = GmoTheme.colors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GmoTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
            colors = gmo,
            leadingIcon = { Icon(Icons.Rounded.Search, null, Modifier.size(16.dp), tint = gmo.textSecondary) },
            placeholder = { Text("搜索模型 / 接口名 / 域名", fontSize = 12.sp, color = gmo.textMuted) },
            modifier = Modifier.fillMaxWidth()
        )
        if (grouped.isEmpty()) {
            Text(
                "未找到匹配模型，可前往管理模型池新增或拉取 /models",
                fontSize = 12.sp,
                color = gmo.textSecondary,
                modifier = Modifier.padding(vertical = 10.dp)
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                grouped.forEach { (profile, targets) ->
                    val distinctTargets = targets.distinctBy { it.model }
                    item(key = "hdr_${profile.id}") {
                        Text(
                            "${profile.name} · ${profile.baseUrl.removePrefix("https://").removePrefix("http://")}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = gmo.accentText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                        )
                    }
                    items(distinctTargets, key = { "${it.profile.id}:${it.model}" }) { target ->
                        val isSelected = active?.profile?.id == target.profile.id && active.model == target.model
                        ModelPickerRow(target, isSelected, enabled = !busy) { onSelect(target) }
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
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val gmo = GmoTheme.colors
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(GmoMetricsDp.WELL_RADIUS.dp),
        color = if (selected) gmo.accentSoft else gmo.surfaceCard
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
                color = if (selected) gmo.accentText else gmo.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (selected) {
                Icon(Icons.Rounded.Check, "当前使用", Modifier.size(16.dp), tint = gmo.accentText)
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
