package com.example.globalminusone.data.backup

import android.content.Context
import com.example.globalminusone.BuildConfig
import com.example.globalminusone.data.security.AndroidKeyStoreSecretBox
import com.example.globalminusone.data.storage.AppPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal data class GitHubSyncConfig(
    val accessToken: String = "",
    val accountLogin: String = "",
    val repoName: String = GitHubAuthStore.DEFAULT_REPO_NAME,
    val snapshotPath: String = GitHubAuthStore.DEFAULT_SNAPSHOT_PATH,
    val encryptionPassphrase: String = "",
    val lastSyncSummary: String = "",
    val lastRemoteSha: String = ""
) {
    val isAuthorized: Boolean get() = accessToken.isNotBlank() && accountLogin.isNotBlank()
    val isReadyForSync: Boolean
        get() = isAuthorized && encryptionPassphrase.length >= CloudBackupArchiveHelper.MIN_PASSPHRASE_LENGTH
}

internal data class GitHubDeviceCodeResponse(
    val deviceCode: String, val userCode: String, val verificationUri: String,
    val expiresInSeconds: Int, val intervalSeconds: Int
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

    private val repoNamePattern = Regex("^[A-Za-z0-9._-]{1,100}$")
    private val secretBox = AndroidKeyStoreSecretBox("gmo_github_sync_secret_v1", "GitHubAuthStore")
    private val stateLock = Any()

    private val _metadataVersion = MutableStateFlow(0L)
    val metadataVersion: StateFlow<Long> = _metadataVersion.asStateFlow()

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
        GitHubSyncConfig(
            accessToken = secretBox.decryptOrEmpty(prefs.getString(KEY_ACCESS_TOKEN_ENC, "").orEmpty()),
            accountLogin = prefs.getString(KEY_ACCOUNT_LOGIN, "").orEmpty(),
            repoName = sanitizeRepoName(prefs.getString(KEY_REPO_NAME, DEFAULT_REPO_NAME).orEmpty()),
            snapshotPath = sanitizeSnapshotPath(prefs.getString(KEY_SNAPSHOT_PATH, DEFAULT_SNAPSHOT_PATH).orEmpty()),
            encryptionPassphrase = secretBox.decryptOrEmpty(prefs.getString(KEY_PASSPHRASE_ENC, "").orEmpty()),
            lastSyncSummary = prefs.getString(KEY_LAST_SYNC, "").orEmpty(),
            lastRemoteSha = prefs.getString(KEY_LAST_REMOTE_SHA, "").orEmpty()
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

    fun saveAuth(context: Context, accessToken: String, accountLogin: String): Boolean = synchronized(stateLock) {
        val cleanToken = accessToken.trim()
        val cleanLogin = accountLogin.trim()
        if (cleanToken.isEmpty() || cleanLogin.isEmpty()) return false
        val prefs = AppPrefs.open(context, AppPrefs.GITHUB_SYNC)
        val prevLogin = prefs.getString(KEY_ACCOUNT_LOGIN, "").orEmpty()
        val encToken = secretBox.encryptOrNull(cleanToken) ?: return false
        val editor = prefs.edit().putString(KEY_ACCOUNT_LOGIN, cleanLogin)
        AndroidKeyStoreSecretBox.putOrRemove(editor, KEY_ACCESS_TOKEN_ENC, encToken)
        if (cleanLogin != prevLogin) {
            editor.remove(KEY_LAST_REMOTE_SHA)
        }
        val ok = editor.commit()
        if (ok) _metadataVersion.update { it + 1L }
        ok
    }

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
        val prefs = AppPrefs.open(context, AppPrefs.GITHUB_SYNC)
        val ok = prefs.edit()
            .remove(KEY_ACCESS_TOKEN_ENC)
            .remove(KEY_ACCOUNT_LOGIN)
            .remove(KEY_LAST_REMOTE_SHA)
            .commit()
        if (ok) _metadataVersion.update { it + 1L }
        ok
    }
}
