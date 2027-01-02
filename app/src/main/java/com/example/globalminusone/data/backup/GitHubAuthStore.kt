package com.example.globalminusone.data.backup

import android.content.Context
import com.example.globalminusone.BuildConfig
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.security.AndroidKeyStoreSecretBox
import com.example.globalminusone.data.storage.AppPrefs
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal data class GitHubSyncConfig(
    val accessToken: String = "",
    val accountLogin: String = "",
    val repoName: String = GitHubAuthStore.DEFAULT_REPO_NAME,
    val snapshotPath: String = GitHubAuthStore.DEFAULT_SNAPSHOT_PATH,
    val encryptionPassphrase: String = "",
    val lastSyncSummary: String = "",
    val lastRemoteSha: String = "",
    val credentialCorrupted: Boolean = false
) {
    val isAuthorized: Boolean get() = accessToken.isNotBlank() && accountLogin.isNotBlank()
    val isReadyForSync: Boolean
        get() = isAuthorized && encryptionPassphrase.length >= CloudBackupArchiveHelper.MIN_PASSPHRASE_LENGTH
}

internal class GitHubDeviceCodeResponse(
    val deviceCode: String, val userCode: String, val verificationUri: String,
    val expiresInSeconds: Int, val intervalSeconds: Int
)

internal class PendingGitHubDeviceSession(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresAtMs: Long,
    val intervalSeconds: Int
)

internal sealed interface GitHubDevicePollOutcome {
    data class Authorized(val accessToken: String) : GitHubDevicePollOutcome
    data object Pending : GitHubDevicePollOutcome
    data class SlowDown(val nextIntervalSeconds: Int) : GitHubDevicePollOutcome
    data object Expired : GitHubDevicePollOutcome
    data object Denied : GitHubDevicePollOutcome
}

internal data class GitHubCommitEntry(val sha: String, val shortSha: String, val message: String, val dateIso: String)

internal sealed interface GitHubUploadOutcome {
    data class Success(val summary: String, val remoteSha: String) : GitHubUploadOutcome
    data class Conflict(val remoteSha: String, val reason: String) : GitHubUploadOutcome
}

internal enum class CloudAuthWriteOutcome {
    SAVED,
    STALE_EPOCH,
    FAILED
}

/**
 * AndroidKeyStore-backed credential store for optional GitHub E2EE cloud sync.
 * Stored exclusively in [AppPrefs.GITHUB_SYNC] (`SECRET_NEVER_BACKUP`).
 */
internal object GitHubAuthStore {
    const val DEFAULT_REPO_NAME = "globalminusone-sync"
    const val DEFAULT_SNAPSHOT_PATH = "snapshots/gmo-snapshot-v1.gmo.enc"
    const val DEVICE_FLOW_SCOPE = "repo"

    private const val KEY_ACCESS_TOKEN_ENC = "access_token_enc"
    private const val KEY_ACCOUNT_LOGIN = "account_login"
    private const val KEY_REPO_NAME = "repo_name"
    private const val KEY_SNAPSHOT_PATH = "snapshot_path"
    private const val KEY_PASSPHRASE_ENC = "passphrase_enc"
    private const val KEY_LAST_SYNC = "last_sync_summary"
    private const val KEY_LAST_REMOTE_SHA = "last_remote_sha"
    internal const val KEY_PENDING_DEVICE_ENC = "pending_device_flow_enc"

    internal const val KEYSTORE_ALIAS = "gmo_github_sync_secret_v1"
    private val repoNamePattern = Regex("^[A-Za-z0-9._-]{1,100}$")
    private val secretBox = AndroidKeyStoreSecretBox(KEYSTORE_ALIAS, "GitHubAuthStore")
    private val stateLock = Any()
    private val authEpoch = AtomicLong(0L)

    private val _metadataVersion = MutableStateFlow(0L)
    val metadataVersion: StateFlow<Long> = _metadataVersion.asStateFlow()

    fun currentAuthEpoch(): Long = authEpoch.get()

    fun invalidateAuthEpoch(): Long = authEpoch.incrementAndGet()

    fun builtInClientId(): String = BuildConfig.GITHUB_DEFAULT_CLIENT_ID.trim()

    fun sanitizeRepoName(raw: String): String {
        val candidate = raw.trim()
        if (candidate.isEmpty() || candidate == "." || candidate == "..") return DEFAULT_REPO_NAME
        return if (repoNamePattern.matches(candidate)) candidate else DEFAULT_REPO_NAME
    }

    fun sanitizeSnapshotPath(raw: String): String {
        val segments = raw.trim().replace('\\', '/').split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." }
        return if (segments.isEmpty()) DEFAULT_SNAPSHOT_PATH else segments.joinToString("/")
    }

    fun load(context: Context): GitHubSyncConfig = synchronized(stateLock) {
        val prefs = AppPrefs.open(context, AppPrefs.GITHUB_SYNC)
        val rawToken = prefs.getString(KEY_ACCESS_TOKEN_ENC, "").orEmpty()
        val accessToken = secretBox.decryptOrEmpty(rawToken)
        GitHubSyncConfig(
            accessToken = accessToken,
            accountLogin = prefs.getString(KEY_ACCOUNT_LOGIN, "").orEmpty(),
            repoName = sanitizeRepoName(prefs.getString(KEY_REPO_NAME, DEFAULT_REPO_NAME).orEmpty()),
            snapshotPath = sanitizeSnapshotPath(prefs.getString(KEY_SNAPSHOT_PATH, DEFAULT_SNAPSHOT_PATH).orEmpty()),
            encryptionPassphrase = secretBox.decryptOrEmpty(prefs.getString(KEY_PASSPHRASE_ENC, "").orEmpty()),
            lastSyncSummary = prefs.getString(KEY_LAST_SYNC, "").orEmpty(),
            lastRemoteSha = prefs.getString(KEY_LAST_REMOTE_SHA, "").orEmpty(),
            credentialCorrupted = rawToken.isNotBlank() && accessToken.isEmpty()
        )
    }

    fun saveSettings(
        context: Context,
        repoName: String,
        snapshotPath: String,
        encryptionPassphrase: String
    ): Boolean = synchronized(stateLock) {
        val prefs = AppPrefs.open(context, AppPrefs.GITHUB_SYNC)
        val cleanRepo = sanitizeRepoName(repoName)
        val cleanPath = sanitizeSnapshotPath(snapshotPath)
        val prevRepo = prefs.getString(KEY_REPO_NAME, DEFAULT_REPO_NAME).orEmpty()
        val prevPath = prefs.getString(KEY_SNAPSHOT_PATH, DEFAULT_SNAPSHOT_PATH).orEmpty()
        val encPhrase = secretBox.encryptOrNull(encryptionPassphrase) ?: return false
        val editor = prefs.edit()
            .putString(KEY_REPO_NAME, cleanRepo)
            .putString(KEY_SNAPSHOT_PATH, cleanPath)
        AndroidKeyStoreSecretBox.putOrRemove(editor, KEY_PASSPHRASE_ENC, encPhrase)
        if (cleanRepo != prevRepo || cleanPath != prevPath) {
            editor.remove(KEY_LAST_REMOTE_SHA)
        }
        val ok = editor.commit()
        if (ok) _metadataVersion.update { it + 1L }
        ok
    }

    fun saveAuth(context: Context, accessToken: String, accountLogin: String): Boolean =
        saveAuthIfEpochMatches(context, accessToken, accountLogin, expectedEpoch = null) == CloudAuthWriteOutcome.SAVED

    fun saveAuthIfEpochMatches(
        context: Context,
        accessToken: String,
        accountLogin: String,
        expectedEpoch: Long?
    ): CloudAuthWriteOutcome = synchronized(stateLock) {
        if (isStaleEpoch(expectedEpoch)) return@synchronized CloudAuthWriteOutcome.STALE_EPOCH
        val cleanToken = accessToken.trim()
        val cleanLogin = accountLogin.trim()
        if (cleanToken.isEmpty() || cleanLogin.isEmpty()) return@synchronized CloudAuthWriteOutcome.FAILED
        val prefs = AppPrefs.open(context, AppPrefs.GITHUB_SYNC)
        val encToken = secretBox.encryptOrNull(cleanToken) ?: return@synchronized CloudAuthWriteOutcome.FAILED
        if (isStaleEpoch(expectedEpoch)) return@synchronized CloudAuthWriteOutcome.STALE_EPOCH
        if (!writeAuthPrefs(prefs, cleanLogin, encToken)) return@synchronized CloudAuthWriteOutcome.FAILED
        finalizeAuthEpochAdvance(prefs, expectedEpoch)
    }

    private fun isStaleEpoch(expectedEpoch: Long?): Boolean =
        expectedEpoch != null && authEpoch.get() != expectedEpoch

    private fun writeAuthPrefs(
        prefs: android.content.SharedPreferences,
        cleanLogin: String,
        encToken: String
    ): Boolean {
        val prevLogin = prefs.getString(KEY_ACCOUNT_LOGIN, "").orEmpty()
        val editor = prefs.edit().putString(KEY_ACCOUNT_LOGIN, cleanLogin).remove(KEY_PENDING_DEVICE_ENC)
        AndroidKeyStoreSecretBox.putOrRemove(editor, KEY_ACCESS_TOKEN_ENC, encToken)
        if (cleanLogin != prevLogin) {
            editor.remove(KEY_LAST_REMOTE_SHA)
        }
        return editor.commit()
    }

    private fun finalizeAuthEpochAdvance(
        prefs: android.content.SharedPreferences,
        expectedEpoch: Long?
    ): CloudAuthWriteOutcome {
        if (expectedEpoch == null) {
            authEpoch.incrementAndGet()
            _metadataVersion.update { it + 1L }
            return CloudAuthWriteOutcome.SAVED
        }
        if (!authEpoch.compareAndSet(expectedEpoch, expectedEpoch + 1L)) {
            clearAuthPrefs(prefs)
            return CloudAuthWriteOutcome.STALE_EPOCH
        }
        _metadataVersion.update { it + 1L }
        return CloudAuthWriteOutcome.SAVED
    }

    private fun clearAuthPrefs(prefs: android.content.SharedPreferences): Boolean =
        prefs.edit()
            .remove(KEY_ACCESS_TOKEN_ENC)
            .remove(KEY_ACCOUNT_LOGIN)
            .remove(KEY_LAST_REMOTE_SHA)
            .remove(KEY_PENDING_DEVICE_ENC)
            .commit()

    fun updateLastSyncMetadata(
        context: Context,
        summary: String? = null,
        remoteSha: String? = null
    ) {
        synchronized(stateLock) {
            val prefs = AppPrefs.open(context, AppPrefs.GITHUB_SYNC)
            val editor = prefs.edit()
            if (summary != null) editor.putString(KEY_LAST_SYNC, summary)
            if (remoteSha != null) editor.putString(KEY_LAST_REMOTE_SHA, remoteSha)
            editor.apply()
            _metadataVersion.update { it + 1L }
        }
    }

    fun clearAuth(context: Context): Boolean = synchronized(stateLock) {
        authEpoch.incrementAndGet()
        val ok = clearAuthPrefs(AppPrefs.open(context, AppPrefs.GITHUB_SYNC))
        if (ok) _metadataVersion.update { it + 1L }
        ok
    }

    fun savePendingDeviceSession(context: Context, session: PendingGitHubDeviceSession) = synchronized(stateLock) {
        val saved = runCatching {
            val enc = secretBox.encryptOrNull(encodePendingGitHubDeviceSession(session)) ?: return@runCatching false
            val editor = AppPrefs.open(context, AppPrefs.GITHUB_SYNC).edit()
            AndroidKeyStoreSecretBox.putOrRemove(editor, KEY_PENDING_DEVICE_ENC, enc)
            editor.commit()
        }.getOrDefault(false)
        if (!saved) {
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.BACKUP,
                "GITHUB_DEVICE_PERSIST_WARN",
                "无法持久化 GitHub 待授权会话，将仅依赖当前界面内存"
            )
        }
    }

    fun loadPendingDeviceSession(
        context: Context,
        nowMs: Long = System.currentTimeMillis()
    ): PendingGitHubDeviceSession? = synchronized(stateLock) {
        val prefs = AppPrefs.open(context, AppPrefs.GITHUB_SYNC)
        val enc = prefs.getString(KEY_PENDING_DEVICE_ENC, "").orEmpty()
        if (enc.isBlank()) return@synchronized null
        val decoded = decodePendingGitHubDeviceSession(secretBox.decryptOrEmpty(enc))
        if (decoded == null || decoded.expiresAtMs <= nowMs) {
            prefs.edit().remove(KEY_PENDING_DEVICE_ENC).apply()
            null
        } else {
            decoded
        }
    }

    fun clearPendingDeviceSession(context: Context) = synchronized(stateLock) {
        runCatching {
            AppPrefs.open(context, AppPrefs.GITHUB_SYNC).edit().remove(KEY_PENDING_DEVICE_ENC).apply()
        }.onFailure { err ->
            AppRuntimeLogStore.warn(
                RuntimeLogCategory.BACKUP,
                "GITHUB_DEVICE_CLEAR_WARN",
                "清理 GitHub 待授权会话失败：${err.message ?: err.javaClass.simpleName}"
            )
        }
    }
}

internal fun encodePendingGitHubDeviceSession(s: PendingGitHubDeviceSession): String =
    listOf(s.deviceCode, s.userCode, s.verificationUri, s.expiresAtMs.toString(), s.intervalSeconds.toString())
        .joinToString("\n")

internal fun decodePendingGitHubDeviceSession(raw: String): PendingGitHubDeviceSession? {
    val parts = raw.split('\n')
    if (parts.size != 5) return null
    val expiresAt = parts[3].toLongOrNull() ?: return null
    val interval = parts[4].toIntOrNull()?.coerceIn(3, 60) ?: return null
    if (parts[0].isBlank() || parts[1].isBlank() || parts[2].isBlank()) return null
    return PendingGitHubDeviceSession(parts[0], parts[1], parts[2], expiresAt, interval)
}

internal fun isRetryableGitHubPollError(err: Throwable): Boolean =
    err !is IllegalArgumentException && (err is IOException || err.cause is IOException)

internal suspend fun pollGitHubDeviceFlow(
    session: PendingGitHubDeviceSession,
    immediateFirstPoll: Boolean = false,
    nowProvider: () -> Long = System::currentTimeMillis,
    sleepFn: suspend (Long) -> Unit = { delay(it) },
    pollFn: suspend (String, Int) -> Result<GitHubDevicePollOutcome>,
    onAuthorized: suspend (String) -> String
): String {
    var intervalSec = session.intervalSeconds
    var outcomeMessage: String? = null
    var firstAttempt = true
    var loggedTransient = false
    while (outcomeMessage == null && nowProvider() < session.expiresAtMs && currentCoroutineContext().isActive) {
        if (!firstAttempt || !immediateFirstPoll) sleepFn(intervalSec * 1000L)
        firstAttempt = false
        val poll = pollFn(session.deviceCode, intervalSec)
        outcomeMessage = poll.fold(
            onFailure = { err ->
                if (isRetryableGitHubPollError(err)) {
                    if (!loggedTransient) {
                        loggedTransient = true
                        AppRuntimeLogStore.warn(
                            RuntimeLogCategory.BACKUP,
                            "GITHUB_DEVICE_POLL_RETRY",
                            "后台或网络波动，将继续等待 GitHub 授权完成：${err.message.orEmpty().take(80)}"
                        )
                    }
                    null
                } else {
                    err.message ?: "GitHub 授权轮询失败"
                }
            },
            onSuccess = { outcome ->
                loggedTransient = false
                when (outcome) {
                    GitHubDevicePollOutcome.Pending -> null
                    is GitHubDevicePollOutcome.SlowDown -> { intervalSec = outcome.nextIntervalSeconds; null }
                    GitHubDevicePollOutcome.Expired -> "GitHub 设备验证码已过期，请重新点击一键登录"
                    GitHubDevicePollOutcome.Denied -> "您已取消 GitHub 授权"
                    is GitHubDevicePollOutcome.Authorized -> onAuthorized(outcome.accessToken)
                }
            }
        )
    }
    return outcomeMessage ?: "GitHub 授权等待超时，请重试"
}

internal suspend fun finishGitHubDeviceLogin(
    context: Context,
    accessToken: String,
    expectedEpoch: Long? = null,
    isStillCurrent: () -> Boolean = { true }
): String = finishGitHubDeviceLoginWithHooks(
    accessToken = accessToken,
    expectedEpoch = expectedEpoch,
    currentEpoch = { GitHubAuthStore.currentAuthEpoch() },
    isStillCurrent = isStillCurrent,
    fetchLogin = { GitHubSyncClient.fetchAuthenticatedLogin(it) },
    saveAuth = { token, login, epoch ->
        withContext(Dispatchers.IO) { GitHubAuthStore.saveAuthIfEpochMatches(context, token, login, epoch) }
    }
)

internal suspend fun finishGitHubDeviceLoginWithHooks(
    accessToken: String,
    expectedEpoch: Long?,
    currentEpoch: () -> Long,
    isStillCurrent: () -> Boolean,
    fetchLogin: suspend (String) -> Result<String>,
    saveAuth: suspend (String, String, Long?) -> CloudAuthWriteOutcome
): String {
    if (!isStillCurrent() || (expectedEpoch != null && currentEpoch() != expectedEpoch)) {
        return "GitHub 授权已取消，未写入旧令牌"
    }
    val login = fetchLogin(accessToken).getOrElse { err ->
        return err.message ?: "获取 GitHub 账号信息失败"
    }
    if (!isStillCurrent() || (expectedEpoch != null && currentEpoch() != expectedEpoch)) {
        return "GitHub 授权已取消，未写入旧令牌"
    }
    return when (saveAuth(accessToken, login, expectedEpoch)) {
        CloudAuthWriteOutcome.SAVED -> {
            AppRuntimeLogStore.info(RuntimeLogCategory.BACKUP, "GITHUB_OAUTH_OK", "GitHub 登录成功（@$login）")
            "GitHub 登录成功（@$login），请确认已设置 6 位以上加密口令"
        }
        CloudAuthWriteOutcome.STALE_EPOCH -> {
            AppRuntimeLogStore.info(RuntimeLogCategory.BACKUP, "GITHUB_OAUTH_STALE_DROP", "检测到已断开或新授权会话，已丢弃过期 GitHub 令牌")
            "GitHub 授权已取消，未写入旧令牌"
        }
        CloudAuthWriteOutcome.FAILED -> {
            AppRuntimeLogStore.error(RuntimeLogCategory.BACKUP, "GITHUB_OAUTH_SAVE_FAIL", "GitHub 令牌加密保存失败")
            "GitHub 令牌加密保存失败，请检查系统密钥库状态"
        }
    }
}
