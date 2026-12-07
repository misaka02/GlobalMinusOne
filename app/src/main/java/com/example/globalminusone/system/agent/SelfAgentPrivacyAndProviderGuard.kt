package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.data.agent.AgentChatUiMessage
import com.example.globalminusone.data.agent.AgentMessageRole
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
    val endpointPart = runCatching {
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
