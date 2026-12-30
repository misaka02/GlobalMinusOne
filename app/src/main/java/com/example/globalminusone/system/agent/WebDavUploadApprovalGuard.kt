package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.backup.WebDavSyncCredentialsStore
import com.example.globalminusone.data.backup.WebDavTargetMetadata
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Binds staged `webdav_upload` actions to the serverUrl / remotePath / username / configGeneration
 * visible when approved by the user, preventing silent upload if config mutates before confirm.
 */
internal object WebDavUploadApprovalGuard {
    private const val KEY_APPROVED_URL = "_approvedServerUrl"
    private const val KEY_APPROVED_PATH = "_approvedRemotePath"
    private const val KEY_APPROVED_USER = "_approvedUsername"
    private const val KEY_APPROVED_GEN = "_approvedConfigGen"

    fun attachApprovedTarget(context: Context?, args: JsonObject): JsonObject {
        val meta = context?.let { ctx -> runCatchingCancellable { WebDavSyncCredentialsStore.loadTargetMetadataFast(ctx) }.getOrNull() }
        return attachApprovedTarget(meta, args)
    }

    fun attachApprovedTarget(target: WebDavTargetMetadata?, args: JsonObject): JsonObject {
        if (target == null || target.serverUrl.isBlank()) return args
        return JsonObject(
            args + mapOf(
                KEY_APPROVED_URL to JsonPrimitive(target.serverUrl.trim()),
                KEY_APPROVED_PATH to JsonPrimitive(target.remotePath.trim()),
                KEY_APPROVED_USER to JsonPrimitive(target.username.trim()),
                KEY_APPROVED_GEN to JsonPrimitive(target.configGeneration)
            )
        )
    }

    fun verifyApprovedTarget(live: WebDavSyncConfig, args: JsonObject, liveGeneration: Long? = null) {
        val expectedUrl = (args[KEY_APPROVED_URL] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        check(expectedUrl.isNotBlank()) { "WebDAV 目标配置未在审批时绑定，请重新发起审批确认" }
        val expectedPath = (args[KEY_APPROVED_PATH] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val expectedUser = (args[KEY_APPROVED_USER] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val expectedGen = (args[KEY_APPROVED_GEN] as? JsonPrimitive)?.longOrNull
        val endpointMatched = live.serverUrl.trim() == expectedUrl &&
            live.remotePath.trim() == expectedPath &&
            live.username.trim() == expectedUser
        val genMatched = expectedGen == null || liveGeneration == null || liveGeneration == expectedGen
        check(endpointMatched && genMatched) { "WebDAV 目标配置在审批后已变更，已取消静默上传；请重新发起审批确认" }
    }
}
