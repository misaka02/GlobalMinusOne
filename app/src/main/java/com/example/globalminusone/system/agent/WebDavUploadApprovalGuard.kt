package com.example.globalminusone.system.agent

import android.content.Context
import com.example.globalminusone.data.backup.WebDavSyncConfig
import com.example.globalminusone.data.backup.WebDavSyncCredentialsStore
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Binds staged `webdav_upload` actions to the serverUrl / remotePath / username visible when
 * approved by the user, preventing silent upload to a changed target if config mutates before confirm.
 */
internal object WebDavUploadApprovalGuard {
    private const val KEY_APPROVED_URL = "_approvedServerUrl"
    private const val KEY_APPROVED_PATH = "_approvedRemotePath"
    private const val KEY_APPROVED_USER = "_approvedUsername"

    fun attachApprovedTarget(context: Context?, args: JsonObject): JsonObject {
        val cfg = context?.let { ctx -> runCatching { WebDavSyncCredentialsStore.load(ctx) }.getOrNull() }
            ?: return args
        if (cfg.serverUrl.isBlank()) return args
        return JsonObject(
            args + mapOf(
                KEY_APPROVED_URL to JsonPrimitive(cfg.serverUrl.trim()),
                KEY_APPROVED_PATH to JsonPrimitive(cfg.remotePath.trim()),
                KEY_APPROVED_USER to JsonPrimitive(cfg.username.trim())
            )
        )
    }

    fun verifyApprovedTarget(live: WebDavSyncConfig, args: JsonObject) {
        val expectedUrl = (args[KEY_APPROVED_URL] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        check(expectedUrl.isNotBlank()) { "WebDAV 目标配置未在审批时绑定，请重新发起审批确认" }
        val expectedPath = (args[KEY_APPROVED_PATH] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val expectedUser = (args[KEY_APPROVED_USER] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val matched = live.serverUrl.trim() == expectedUrl &&
            live.remotePath.trim() == expectedPath &&
            live.username.trim() == expectedUser
        check(matched) { "WebDAV 目标配置在审批后已变更，已取消静默上传；请重新发起审批确认" }
    }
}
