package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.ScenarioModeItem
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
import com.example.globalminusone.data.agent.AgentPrivacySettings
import com.example.globalminusone.data.ai.AiProviderProfile
import com.example.globalminusone.data.ai.AiUsageSlot
import com.example.globalminusone.data.diagnostics.AgentLogRedactor
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.policy.ScenarioSystemCondition
import com.example.globalminusone.system.AppAndIntentLauncher
import com.example.globalminusone.system.PanelVisibilityRequestsOwner
import com.example.globalminusone.system.ai.AiModelPoolStore
import com.example.globalminusone.system.ai.ScreenCaptureAiBridge
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

internal const val PROVIDER_SWITCH_ISOLATION_NOTICE =
    "已切换模型供应商，默认已隔离旧供应商历史上下文，可新建会话或手动确认继续当前新上下文对话。"

internal data class ProviderSwitchDecision(
    val targetProviderKey: String,
    val previousProviderKey: String,
    val switched: Boolean,
    val isolationCutoffMessageId: Long
)

internal data class SessionGuardMetadata(
    val privacyCutoffMessageId: Long = 0L,
    val lastOutboundProviderKey: String = "",
    val providerIsolationCutoffMessageId: Long = 0L
)

internal data class TurnGuardResolution(
    val targetProviderKey: String,
    val switchNotice: String?,
    val effectiveHistoryCutoffId: Long,
    val isolationCutoffId: Long
)

internal fun buildOutboundProviderKey(
    baseUrl: String,
    apiMode: String = "openai_chat",
    profileId: String = "",
    apiKey: String = ""
): String {
    val cleanUrl = baseUrl.trim().trimEnd('/').lowercase(Locale.ROOT)
    val cleanMode = apiMode.trim().lowercase(Locale.ROOT).ifBlank { "openai_chat" }
    val endpointPart = runCatchingCancellable {
        val uri = URI(cleanUrl)
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        if (host.isBlank()) null
        else {
            val scheme = uri.scheme?.lowercase(Locale.ROOT)?.ifBlank { "https" } ?: "https"
            val hostPort = if (uri.port > 0) "$host:${uri.port}" else host
            val path = uri.path?.trimEnd('/').orEmpty()
            "$scheme://$hostPort$path"
        }
    }.getOrNull() ?: cleanUrl.ifBlank { "default" }
    val pidPart = profileId.trim().takeIf { it.isNotEmpty() }?.let { "|pid=$it" }.orEmpty()
    val keyHashPart = apiKey.trim().takeIf { it.isNotEmpty() }?.let { key ->
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        val shortHex = digest.take(6).joinToString("") { "%02x".format(it) }
        "|key=$shortHex"
    }.orEmpty()
    return "$endpointPart|$cleanMode$pidPart$keyHashPart"
}

internal fun evaluateProviderSwitch(
    previousProviderKey: String,
    targetProviderKey: String,
    historyBeforeTurn: List<AgentChatUiMessage>,
    existingIsolationCutoffId: Long
): ProviderSwitchDecision {
    val prev = previousProviderKey.trim()
    val hasActivePriorContext = historyBeforeTurn.any {
        it.role != AgentMessageRole.SYSTEM_NOTICE && it.id > existingIsolationCutoffId
    }
    val switched = hasActivePriorContext && (prev.isBlank() || prev != targetProviderKey)
    val nextCutoff = if (switched) {
        maxOf(existingIsolationCutoffId, historyBeforeTurn.maxOfOrNull { it.id } ?: 0L)
    } else {
        existingIsolationCutoffId
    }
    return ProviderSwitchDecision(targetProviderKey, prev, switched, nextCutoff)
}

internal fun computeEffectiveHistoryCutoff(
    sessionId: String,
    messages: List<AgentChatUiMessage>,
    persistedPrivacyCutoffId: Long,
    globalPrivacyRevocationAtMs: Long,
    providerIsolationCutoffId: Long
): Long {
    val memCutoff = SelfAgentUndoAndApprovalSupport.getPrivacyContextCutoff(sessionId)
    val globalCutoff = if (globalPrivacyRevocationAtMs > 0L) {
        messages.filter { it.createdAtMs <= globalPrivacyRevocationAtMs }.maxOfOrNull { it.id } ?: 0L
    } else {
        0L
    }
    return maxOf(memCutoff, persistedPrivacyCutoffId, globalCutoff, providerIsolationCutoffId)
}

internal fun loadSessionGuardMetadata(
    context: Context,
    sessionId: String
): Pair<SessionGuardMetadata, Long> {
    val (_, all) = SelfAgentSessionStore.loadState(context)
    val record = all.firstOrNull { it.id == sessionId }
    val meta = if (record == null) {
        SessionGuardMetadata()
    } else {
        SessionGuardMetadata(
            privacyCutoffMessageId = record.privacyCutoffMessageId,
            lastOutboundProviderKey = record.lastOutboundProviderKey,
            providerIsolationCutoffMessageId = record.providerIsolationCutoffMessageId
        )
    }
    return meta to SelfAgentSessionStore.readPrivacyRevocationAtMs(context)
}

internal fun resolveTurnGuardState(
    context: Context,
    sessionId: String,
    baseUrl: String,
    historyBeforeTurn: List<AgentChatUiMessage>,
    profileId: String = "",
    apiKey: String = ""
): TurnGuardResolution {
    val targetKey = buildOutboundProviderKey(baseUrl, profileId = profileId, apiKey = apiKey)
    val (meta, globalRevokedAt) = loadSessionGuardMetadata(context, sessionId)
    val decision = evaluateProviderSwitch(
        meta.lastOutboundProviderKey,
        targetKey,
        historyBeforeTurn,
        meta.providerIsolationCutoffMessageId
    )
    val effectiveCutoff = computeEffectiveHistoryCutoff(
        sessionId = sessionId,
        messages = historyBeforeTurn,
        persistedPrivacyCutoffId = meta.privacyCutoffMessageId,
        globalPrivacyRevocationAtMs = globalRevokedAt,
        providerIsolationCutoffId = decision.isolationCutoffMessageId
    )
    return TurnGuardResolution(
        targetProviderKey = targetKey,
        switchNotice = if (decision.switched) PROVIDER_SWITCH_ISOLATION_NOTICE else null,
        effectiveHistoryCutoffId = effectiveCutoff,
        isolationCutoffId = decision.isolationCutoffMessageId
    )
}

internal fun isLocalHostUrl(raw: String): Boolean = com.example.globalminusone.data.ai.AiModelPoolPolicy.isLocalHostUrl(raw)

internal fun resolveAgentTurnCredential(
    context: Context,
    repository: MinusOneRepository
): Result<Triple<AiProviderProfile, String, String>> {
    com.example.globalminusone.system.ai.AiLivePricingStore.ensureLoaded(context)
    val saCfg = repository.state.value.advancedConfig.screenAssistantConfig
    val resolved = AiModelPoolStore.resolveCredentialedTarget(context, AiUsageSlot.AGENT, saCfg)
        ?: return Result.failure(IllegalStateException("尚未配置 AI 模型，请先点击底部模型栏完成配置。"))
    val (target, apiKey) = resolved
    if (apiKey.isBlank() && !isLocalHostUrl(target.profile.baseUrl)) {
        return Result.failure(IllegalStateException("当前模型接口「${target.profile.name}」尚未填写 API Key。"))
    }
    return Result.success(Triple(target.profile, target.model, apiKey))
}

internal fun loadAgentPrivacyPrefs(context: Context): AgentPrivacySettings {
    val p = com.example.globalminusone.data.storage.AppPrefs.open(
        context,
        com.example.globalminusone.data.storage.AppPrefs.AI_AGENT_PRIVACY
    )
    return AgentPrivacySettings(
        p.getBoolean("allow_notes", false), p.getBoolean("allow_clipboard", false),
        p.getBoolean("allow_todos", false), p.getBoolean("allow_stash", false)
    )
}

internal fun saveAgentPrivacyPrefs(context: Context, next: AgentPrivacySettings): Boolean {
    val committed = com.example.globalminusone.data.storage.AppPrefs.open(
        context,
        com.example.globalminusone.data.storage.AppPrefs.AI_AGENT_PRIVACY
    ).edit()
        .putBoolean("allow_notes", next.allowReadNotes).putBoolean("allow_clipboard", next.allowReadClipboard)
        .putBoolean("allow_todos", next.allowReadTodos).putBoolean("allow_stash", next.allowReadStash).commit()
    if (!committed) {
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.AI_AGENT,
            "AGENT_PRIVACY_PREFS_COMMIT_FAIL",
            "AI 管家模块隐私权限同步写盘失败"
        )
    }
    return committed
}

internal fun logAndBuildCrashBubble(cur: AgentChatUiMessage, error: Throwable): AgentChatUiMessage {
    val safeErr = AgentLogRedactor.redact(error.message ?: "执行异常", 220)
    AppRuntimeLogStore.error(RuntimeLogCategory.AI_AGENT, "AGENT_TURN_CRASH", safeErr)
    val keepActions = cur.pendingActions.isNotEmpty()
    return cur.copy(
        text = if (keepActions) "后续处理异常（$safeErr），已保留已生成的待确认方案：" else "执行异常：$safeErr",
        isStreaming = false, isThinkingNow = false, streamingStatus = "", isError = !keepActions
    )
}

internal fun buildUpsertedScenarioItem(
    existing: ScenarioModeItem?,
    pkg: String,
    cond: ScenarioSystemCondition,
    currentPageId: String,
    args: JsonObject
): ScenarioModeItem {
    val hasTargetPageKey = args.containsKey("resolvedPageId") || args.containsKey("targetPageId")
    val rawPage = (args["resolvedPageId"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty())
        .ifBlank { args["targetPageId"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty() }
    val resolvedPage = when {
        rawPage == "current" -> currentPageId
        rawPage.isNotBlank() -> rawPage
        hasTargetPageKey -> ""
        else -> existing?.targetPageId.orEmpty()
    }
    val explicitLabel = args["appLabel"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
    val resolvedLabel = explicitLabel.ifBlank {
        existing?.appLabel?.takeIf { it.isNotBlank() } ?: if (pkg == "*") cond.label else pkg
    }
    val vol = (args["volumePercent"]?.jsonPrimitive?.intOrNull ?: existing?.volumePercent ?: -1).coerceIn(-1, 100)
    val bri = (args["brightnessPercent"]?.jsonPrimitive?.intOrNull ?: existing?.brightnessPercent ?: -1)
        .coerceIn(-1, 100)
    val enabled = args["enabled"]?.jsonPrimitive?.booleanOrNull ?: existing?.enabled ?: true
    return (existing ?: ScenarioModeItem(packageName = pkg, appLabel = resolvedLabel, systemCondition = cond)).copy(
        packageName = pkg,
        appLabel = resolvedLabel,
        volumePercent = vol,
        brightnessPercent = bri,
        enabled = enabled,
        targetPageId = resolvedPage,
        systemCondition = cond
    )
}

internal fun execOpenSettingsAction(
    context: Context,
    args: JsonObject,
    onDismissAiWindow: () -> Unit = ScreenCaptureAiBridge::closePanelAiWindow,
    launchSettings: (Context, String) -> Boolean = AppAndIntentLauncher::launchMainSettings
): String {
    onDismissAiWindow()
    (context.applicationContext as? PanelVisibilityRequestsOwner)?.panelVisibilityRequests?.close(context)
    val screen = args["settingsScreen"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "OVERVIEW" }
    val launched = launchSettings(context, screen)
    check(launched) { "拉起设置页面失败，请从桌面长按应用图标进入设置" }
    return "已关闭悬浮面板并跳转目标设置页面"
}
