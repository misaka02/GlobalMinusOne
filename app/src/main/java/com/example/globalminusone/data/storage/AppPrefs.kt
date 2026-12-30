package com.example.globalminusone.data.storage

import android.content.Context
import android.content.SharedPreferences

/** Backup classification policy for every `SharedPreferences` file in the codebase. */
enum class AppPrefsPolicy {
    CORE_STATE,
    BACKUP_NON_SECRET,
    EXCLUDE_RUNTIME,
    SECRET_NEVER_BACKUP
}

/** Single-source specification for a registered `SharedPreferences` store. */
data class AppPrefsSpec(
    val name: String,
    val policy: AppPrefsPolicy,
    val allowedKeys: Set<String>? = null,
    val maxEntryBytes: Int = 512_000,
    val reason: String = ""
)

/**
 * Authoritative single registry and accessor for ALL `SharedPreferences` across the codebase.
 * Production code must open preferences via [open] or [openByRegisteredName] rather than raw calls.
 */
object AppPrefs {
    val MAIN_STATE = AppPrefsSpec(
        name = "global_minus_one_prefs",
        policy = AppPrefsPolicy.CORE_STATE,
        reason = "主状态 state_json_v5，已由 NativeBackupPayload.state 完整备份"
    )
    val BROWSER_LIBRARY = AppPrefsSpec(
        name = "independent_browser",
        policy = AppPrefsPolicy.CORE_STATE,
        reason = "内置浏览器书签与历史，已由 NativeBackupPayload.browserLibrary 备份"
    )
    val BROWSER_SETTINGS = AppPrefsSpec(
        name = "independent_browser_prefs",
        policy = AppPrefsPolicy.CORE_STATE,
        reason = "内置浏览器设置，已由 NativeBackupPayload.browserSettings 备份"
    )
    val AI_SESSIONS = AppPrefsSpec(
        name = "gmo_ai_agent_sessions_v1",
        policy = AppPrefsPolicy.CORE_STATE,
        reason = "AI 历史对话记录，已由 NativeBackupPayload.aiSessionsJson 单独可选备份"
    )

    val AI_MODEL_POOL = AppPrefsSpec(
        name = "gmo_ai_model_pool_v1",
        policy = AppPrefsPolicy.BACKUP_NON_SECRET,
        allowedKeys = setOf("pool_config_json")
    )
    val AI_AGENT_PRIVACY = AppPrefsSpec(
        name = "gmo_ai_agent_prefs_v1",
        policy = AppPrefsPolicy.BACKUP_NON_SECRET,
        allowedKeys = setOf("allow_notes", "allow_clipboard", "allow_todos", "allow_stash")
    )
    val AI_WINDOW = AppPrefsSpec(
        name = "gmo_ai_window_prefs",
        policy = AppPrefsPolicy.BACKUP_NON_SECRET,
        allowedKeys = setOf(
            "wFrac", "hFrac", "xFrac", "yFrac", "isExpanded",
            "restoreW", "restoreH", "restoreX", "restoreY"
        )
    )
    val EMBEDDED_APP_WINDOW = AppPrefsSpec(
        name = "embedded_app_window_prefs",
        policy = AppPrefsPolicy.BACKUP_NON_SECRET,
        allowedKeys = null
    )
    val A11Y_KEEPALIVE = AppPrefsSpec(
        name = "gmo_a11y_keepalive_prefs",
        policy = AppPrefsPolicy.BACKUP_NON_SECRET,
        allowedKeys = setOf("keep_alive_enabled")
    )
    val OCR_EXTENSION = AppPrefsSpec(
        name = "ocr_extension_private",
        policy = AppPrefsPolicy.BACKUP_NON_SECRET,
        allowedKeys = setOf("github_mirror_prefix")
    )
    val TRANSFER_STASH = AppPrefsSpec(
        name = "gmo_transfer_stash_v1",
        policy = AppPrefsPolicy.BACKUP_NON_SECRET,
        allowedKeys = setOf("items_json", "burn_after_read", "auto_expire_days")
    )
    val UI_APPEARANCE = AppPrefsSpec(
        name = "gmo_ui_appearance_v1",
        policy = AppPrefsPolicy.BACKUP_NON_SECRET,
        allowedKeys = setOf("accent_preset")
    )

    val SCREEN_ASSISTANT_SECRETS = AppPrefsSpec(
        name = "screen_assistant_secrets",
        policy = AppPrefsPolicy.SECRET_NEVER_BACKUP,
        reason = "AndroidKeyStore 加密的识别与翻译 API 密钥，严禁随备份导出"
    )
    val WEBDAV_SYNC = AppPrefsSpec(
        name = "gmo_webdav_sync_v1",
        policy = AppPrefsPolicy.SECRET_NEVER_BACKUP,
        reason = "WebDAV 服务器凭据与端到端加密口令，禁止随备份导出"
    )
    val GOOGLE_DRIVE_SYNC = AppPrefsSpec(
        name = "gmo_google_drive_sync_v1",
        policy = AppPrefsPolicy.SECRET_NEVER_BACKUP,
        reason = "Google Drive OAuth2 令牌与端到端加密口令，禁止随备份导出"
    )
    val GITHUB_SYNC = AppPrefsSpec(
        name = "gmo_github_sync_v1",
        policy = AppPrefsPolicy.SECRET_NEVER_BACKUP,
        reason = "GitHub OAuth/PAT 令牌与端到端加密口令，禁止随备份导出"
    )

    val NATIVE_BACKUP_IDENTITY = AppPrefsSpec(
        name = "native_backup_identity",
        policy = AppPrefsPolicy.EXCLUDE_RUNTIME,
        reason = "本机安装唯一标识，仅用于同机小部件恢复绑定校验"
    )
    val PRIVATE_WEB_PROFILES = AppPrefsSpec(
        name = "private_web_profiles",
        policy = AppPrefsPolicy.EXCLUDE_RUNTIME,
        reason = "临时无痕浏览器隔离状态，退出即毁不备份"
    )
    val ACTIVITY_STATISTICS = AppPrefsSpec(
        name = "activity_statistics",
        policy = AppPrefsPolicy.EXCLUDE_RUNTIME,
        reason = "本机前台活动时长统计，属于本机运行遥测"
    )
    val AI_USAGE_STATS = AppPrefsSpec(
        name = "gmo_ai_usage_stats_v1",
        policy = AppPrefsPolicy.EXCLUDE_RUNTIME,
        reason = "本机 AI Token 与费用消耗统计流水"
    )
    val KBD_LAUNCHER_RECENCY = AppPrefsSpec(
        name = "gmo_kbd_launcher_recency",
        policy = AppPrefsPolicy.EXCLUDE_RUNTIME,
        reason = "本机快捷启动键盘历史点击频次缓存"
    )
    val TRANSLATE_DISCLOSURE = AppPrefsSpec(
        name = "gmo_translate_disclosure_v1",
        policy = AppPrefsPolicy.EXCLUDE_RUNTIME,
        reason = "外部翻译服务首次授权提示确认标记"
    )
    val WIDGET_AUTH_GUARD = AppPrefsSpec(
        name = "gmo_widget_auth_guard",
        policy = AppPrefsPolicy.EXCLUDE_RUNTIME,
        reason = "本机桌面小部件 Host 绑定权限守护标识"
    )
    val EMBEDDED_APP_BACKEND = AppPrefsSpec(
        name = "embedded_app_backend",
        policy = AppPrefsPolicy.EXCLUDE_RUNTIME,
        reason = "本机当前选用的 Root/Shizuku 小窗后端状态"
    )
    val RADIO_CONTROL = AppPrefsSpec(
        name = "radio_control",
        policy = AppPrefsPolicy.EXCLUDE_RUNTIME,
        reason = "网络电台播放器运行时频道与状态缓存"
    )
    val SCENARIO_PENDING_RESTORE = AppPrefsSpec(
        name = "scenario_pending_restore",
        policy = AppPrefsPolicy.EXCLUDE_RUNTIME,
        reason = "情景模式切出应用后待恢复音量/亮度的瞬态记录"
    )
    val EDIT_TOOLS = AppPrefsSpec(
        name = "edit_tools",
        policy = AppPrefsPolicy.EXCLUDE_RUNTIME,
        reason = "编辑模式工具条展开/折叠瞬态界面状态"
    )
    val APP_UPDATE_PREFS = AppPrefsSpec(
        name = "gmo_app_update_v1",
        policy = AppPrefsPolicy.EXCLUDE_RUNTIME,
        reason = "在线检查更新频道、可选代理前缀与本机最近检测缓存"
    )

    val allSpecs: List<AppPrefsSpec> = listOf(
        MAIN_STATE, BROWSER_LIBRARY, BROWSER_SETTINGS, AI_SESSIONS,
        AI_MODEL_POOL, AI_AGENT_PRIVACY, AI_WINDOW, EMBEDDED_APP_WINDOW,
        A11Y_KEEPALIVE, OCR_EXTENSION, TRANSFER_STASH, UI_APPEARANCE,
        SCREEN_ASSISTANT_SECRETS, WEBDAV_SYNC, GOOGLE_DRIVE_SYNC, GITHUB_SYNC,
        NATIVE_BACKUP_IDENTITY, PRIVATE_WEB_PROFILES, ACTIVITY_STATISTICS,
        AI_USAGE_STATS, KBD_LAUNCHER_RECENCY, TRANSLATE_DISCLOSURE,
        WIDGET_AUTH_GUARD, EMBEDDED_APP_BACKEND, RADIO_CONTROL,
        SCENARIO_PENDING_RESTORE, EDIT_TOOLS, APP_UPDATE_PREFS
    )

    val byName: Map<String, AppPrefsSpec> = allSpecs.associateBy { it.name }

    val backupCompanionSpecs: Map<String, AppPrefsSpec> = allSpecs
        .filter { it.policy == AppPrefsPolicy.BACKUP_NON_SECRET }
        .associateBy { it.name }

    fun open(context: Context, spec: AppPrefsSpec): SharedPreferences =
        (context.applicationContext ?: context).getSharedPreferences(spec.name, Context.MODE_PRIVATE)

    fun openByRegisteredName(context: Context, name: String): SharedPreferences =
        open(context, requireNotNull(byName[name]) { "Unregistered SharedPreferences: $name" })
}
