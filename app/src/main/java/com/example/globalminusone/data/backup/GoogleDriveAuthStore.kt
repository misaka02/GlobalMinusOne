package com.example.globalminusone.data.backup

import android.content.Context
import android.net.Uri
import com.example.globalminusone.BuildConfig
import com.example.globalminusone.data.security.AndroidKeyStoreSecretBox
import com.example.globalminusone.data.storage.AppPrefs
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal data class GoogleDriveSyncConfig(
    val clientId: String = "",
    val clientSecret: String = "",
    val encryptionPassphrase: String = "",
    val refreshToken: String = "",
    val accessToken: String = "",
    val accessTokenExpiresAtMs: Long = 0L,
    val lastSyncSummary: String = "",
    val lastRemoteValidator: String = "",
    val lastRemoteFileId: String = ""
) {
    fun effectiveClientId(defaultClientId: String = GoogleDriveAuthStore.builtInClientId()): String =
        clientId.trim().ifBlank { defaultClientId.trim() }

    fun effectiveClientSecret(): String =
        if (clientId.isNotBlank()) clientSecret.trim() else ""

    fun usesBuiltInClient(defaultClientId: String = GoogleDriveAuthStore.builtInClientId()): Boolean =
        clientId.isBlank() && defaultClientId.isNotBlank()

    val isAuthorized: Boolean get() = effectiveClientId().isNotBlank() && refreshToken.isNotBlank()
    val isReadyForSync: Boolean
        get() = isAuthorized && encryptionPassphrase.length >= CloudBackupArchiveHelper.MIN_PASSPHRASE_LENGTH
}

internal data class PendingGoogleOAuthSession(
    val state: String,
    val codeVerifier: String,
    val clientId: String,
    val redirectUri: String,
    val createdAtMs: Long
)

internal sealed interface GoogleOAuthCallbackEvent {
    data class CodeReceived(
        val code: String,
        val codeVerifier: String,
        val clientId: String,
        val redirectUri: String,
        val eventId: Long
    ) : GoogleOAuthCallbackEvent

    data class Failed(val reason: String, val eventId: Long) : GoogleOAuthCallbackEvent
}

/**
 * Pure-Kotlin RFC 7636 PKCE (S256) + CSRF `state` validator and AndroidKeyStore-backed
 * credential store for optional Google Drive (`drive.appdata`) cloud backup sync.
 * Credentials are stored strictly in [AppPrefs.GOOGLE_DRIVE_SYNC] (`SECRET_NEVER_BACKUP`).
 */
internal object GoogleDriveAuthStore {
    const val OAUTH_AUTHORIZE_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
    const val OAUTH_TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
    const val OAUTH_REVOKE_ENDPOINT = "https://oauth2.googleapis.com/revoke"
    const val DRIVE_APPDATA_SCOPE = "https://www.googleapis.com/auth/drive.appdata"
    const val REDIRECT_SCHEME = "com.example.globalminusone"
    const val REDIRECT_HOST = "oauth2redirect"
    const val REDIRECT_PATH = "/oauth2redirect"
    const val REDIRECT_URI = "$REDIRECT_SCHEME:$REDIRECT_PATH"

    private const val PENDING_SESSION_TTL_MS = 10 * 60 * 1000L

    private const val KEY_CLIENT_ID = "client_id"
    private const val KEY_CLIENT_SECRET_ENC = "client_secret_enc"
    private const val KEY_PASSPHRASE_ENC = "passphrase_enc"
    private const val KEY_REFRESH_TOKEN_ENC = "refresh_token_enc"
    private const val KEY_ACCESS_TOKEN_ENC = "access_token_enc"
    private const val KEY_ACCESS_EXPIRES_MS = "access_expires_ms"
    private const val KEY_LAST_SYNC = "last_sync_summary"
    private const val KEY_LAST_VALIDATOR = "last_remote_validator"
    private const val KEY_LAST_FILE_ID = "last_remote_file_id"

    private val secretBox = AndroidKeyStoreSecretBox("gmo_gdrive_sync_secret_v1", "GoogleDriveAuthStore")
    private val stateLock = Any()

    fun builtInClientId(): String = BuildConfig.GDRIVE_DEFAULT_CLIENT_ID.trim()
    private val eventSeq = AtomicLong(0L)
    private var pendingSession: PendingGoogleOAuthSession? = null

    private val _metadataVersion = MutableStateFlow(0L)
    val metadataVersion: StateFlow<Long> = _metadataVersion.asStateFlow()

    private val _callbackEvent = MutableStateFlow<GoogleOAuthCallbackEvent?>(null)
    val callbackEvent: StateFlow<GoogleOAuthCallbackEvent?> = _callbackEvent.asStateFlow()

    fun generateCodeVerifier(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(48).also { random.nextBytes(it) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun computeCodeChallengeS256(codeVerifier: String): String {
        require(codeVerifier.length in 43..128) { "PKCE code_verifier 长度必须在 43..128 之间" }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(codeVerifier.toByteArray(StandardCharsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun generateOAuthState(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(24).also { random.nextBytes(it) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun buildAuthorizationUrl(
        clientId: String,
        codeChallenge: String,
        state: String,
        redirectUri: String = REDIRECT_URI,
        authorizeEndpoint: String = OAUTH_AUTHORIZE_ENDPOINT
    ): String {
        val cleanClientId = clientId.trim()
        require(cleanClientId.isNotEmpty()) { "请先填写 Google OAuth Client ID" }
        fun enc(v: String) = URLEncoder.encode(v, StandardCharsets.UTF_8.name())
        return buildString {
            append(authorizeEndpoint)
            append("?client_id=").append(enc(cleanClientId))
            append("&redirect_uri=").append(enc(redirectUri))
            append("&response_type=code")
            append("&scope=").append(enc(DRIVE_APPDATA_SCOPE))
            append("&code_challenge=").append(enc(codeChallenge))
            append("&code_challenge_method=S256")
            append("&state=").append(enc(state))
            append("&access_type=offline")
            append("&prompt=consent")
        }
    }

    fun beginAuthorization(
        clientId: String,
        nowMs: Long = System.currentTimeMillis(),
        random: SecureRandom = SecureRandom()
    ): Result<String> {
        val cleanClientId = clientId.trim()
        if (cleanClientId.isEmpty()) {
            return Result.failure(IllegalArgumentException("请先填写 Google OAuth Client ID"))
        }
        val verifier = generateCodeVerifier(random)
        val challenge = computeCodeChallengeS256(verifier)
        val state = generateOAuthState(random)
        val session = PendingGoogleOAuthSession(
            state = state,
            codeVerifier = verifier,
            clientId = cleanClientId,
            redirectUri = REDIRECT_URI,
            createdAtMs = nowMs
        )
        synchronized(stateLock) {
            pendingSession = session
            _callbackEvent.value = null
        }
        return Result.success(buildAuthorizationUrl(cleanClientId, challenge, state, REDIRECT_URI))
    }

    /**
     * Validates an incoming OAuth redirect URI against the active in-memory PKCE session
     * using constant-time CSRF `state` verification. Returns `true` if a matching active
     * authorization session existed and was consumed.
     */
    fun deliverCallbackUri(
        uri: Uri?,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (uri == null || !uri.isHierarchical) return false
        return deliverCallbackParameters(
            scheme = uri.scheme,
            host = uri.host,
            code = uri.getQueryParameter("code"),
            state = uri.getQueryParameter("state"),
            error = uri.getQueryParameter("error"),
            errorDescription = uri.getQueryParameter("error_description"),
            nowMs = nowMs,
            path = uri.path
        )
    }

    @Suppress("LongParameterList")
    internal fun deliverCallbackParameters(
        scheme: String?,
        host: String?,
        code: String?,
        state: String?,
        error: String?,
        errorDescription: String?,
        nowMs: Long = System.currentTimeMillis(),
        path: String? = null
    ): Boolean {
        val routeMatches = path == REDIRECT_PATH || host == REDIRECT_HOST
        if (scheme != REDIRECT_SCHEME || !routeMatches) return false
        val session = synchronized(stateLock) { pendingSession } ?: return false
        if (nowMs - session.createdAtMs > PENDING_SESSION_TTL_MS) {
            synchronized(stateLock) {
                if (pendingSession == session) pendingSession = null
            }
            _callbackEvent.value = GoogleOAuthCallbackEvent.Failed(
                "Google 授权会话已超时（超过 10 分钟），请重新点击授权",
                eventSeq.incrementAndGet()
            )
            return true
        }
        val returnedState = state.orEmpty()
        val stateMatches = returnedState.isNotEmpty() && MessageDigest.isEqual(
            session.state.toByteArray(StandardCharsets.UTF_8),
            returnedState.toByteArray(StandardCharsets.UTF_8)
        )
        if (!stateMatches) {
            _callbackEvent.value = GoogleOAuthCallbackEvent.Failed(
                "OAuth 回调安全校验失败（state 不匹配），已拒绝可疑回调",
                eventSeq.incrementAndGet()
            )
            return false
        }
        synchronized(stateLock) {
            if (pendingSession == session) pendingSession = null
        }
        if (!error.isNullOrBlank()) {
            val detail = errorDescription?.takeIf { it.isNotBlank() }?.let { "：$it" }.orEmpty()
            _callbackEvent.value = GoogleOAuthCallbackEvent.Failed(
                "Google 授权已取消或失败（$error$detail）",
                eventSeq.incrementAndGet()
            )
            return true
        }
        val cleanCode = code?.trim().orEmpty()
        if (cleanCode.isEmpty()) {
            _callbackEvent.value = GoogleOAuthCallbackEvent.Failed(
                "Google 授权回调缺少授权码（code）",
                eventSeq.incrementAndGet()
            )
            return true
        }
        _callbackEvent.value = GoogleOAuthCallbackEvent.CodeReceived(
            code = cleanCode,
            codeVerifier = session.codeVerifier,
            clientId = session.clientId,
            redirectUri = session.redirectUri,
            eventId = eventSeq.incrementAndGet()
        )
        return true
    }

    fun consumeCallbackEvent(eventId: Long) {
        synchronized(stateLock) {
            val current = _callbackEvent.value ?: return
            val currentId = when (current) {
                is GoogleOAuthCallbackEvent.CodeReceived -> current.eventId
                is GoogleOAuthCallbackEvent.Failed -> current.eventId
            }
            if (currentId == eventId) _callbackEvent.value = null
        }
    }

    internal fun resetPendingSessionForTest() {
        synchronized(stateLock) {
            pendingSession = null
            _callbackEvent.value = null
        }
    }

    fun load(context: Context): GoogleDriveSyncConfig = synchronized(stateLock) {
        val prefs = AppPrefs.open(context, AppPrefs.GOOGLE_DRIVE_SYNC)
        GoogleDriveSyncConfig(
            clientId = prefs.getString(KEY_CLIENT_ID, "").orEmpty(),
            clientSecret = secretBox.decryptOrEmpty(prefs.getString(KEY_CLIENT_SECRET_ENC, "").orEmpty()),
            encryptionPassphrase = secretBox.decryptOrEmpty(prefs.getString(KEY_PASSPHRASE_ENC, "").orEmpty()),
            refreshToken = secretBox.decryptOrEmpty(prefs.getString(KEY_REFRESH_TOKEN_ENC, "").orEmpty()),
            accessToken = secretBox.decryptOrEmpty(prefs.getString(KEY_ACCESS_TOKEN_ENC, "").orEmpty()),
            accessTokenExpiresAtMs = prefs.getLong(KEY_ACCESS_EXPIRES_MS, 0L),
            lastSyncSummary = prefs.getString(KEY_LAST_SYNC, "").orEmpty(),
            lastRemoteValidator = prefs.getString(KEY_LAST_VALIDATOR, "").orEmpty(),
            lastRemoteFileId = prefs.getString(KEY_LAST_FILE_ID, "").orEmpty()
        )
    }

    fun saveSettings(
        context: Context,
        clientId: String,
        clientSecret: String,
        encryptionPassphrase: String
    ): Boolean = synchronized(stateLock) {
        val prefs = AppPrefs.open(context, AppPrefs.GOOGLE_DRIVE_SYNC)
        val cleanClientId = clientId.trim()
        val prevClientId = prefs.getString(KEY_CLIENT_ID, "").orEmpty()
        val encSecret = secretBox.encryptOrNull(clientSecret.trim()) ?: return false
        val encPhrase = secretBox.encryptOrNull(encryptionPassphrase) ?: return false
        val editor = prefs.edit().putString(KEY_CLIENT_ID, cleanClientId)
        AndroidKeyStoreSecretBox.putOrRemove(editor, KEY_CLIENT_SECRET_ENC, encSecret)
        AndroidKeyStoreSecretBox.putOrRemove(editor, KEY_PASSPHRASE_ENC, encPhrase)
        if (cleanClientId != prevClientId) {
            editor.remove(KEY_REFRESH_TOKEN_ENC)
                .remove(KEY_ACCESS_TOKEN_ENC)
                .remove(KEY_ACCESS_EXPIRES_MS)
                .remove(KEY_LAST_VALIDATOR)
                .remove(KEY_LAST_FILE_ID)
        }
        val ok = editor.commit()
        if (ok) _metadataVersion.update { it + 1L }
        ok
    }

    fun saveTokens(
        context: Context,
        accessToken: String,
        expiresAtMs: Long,
        refreshToken: String? = null
    ): Boolean = synchronized(stateLock) {
        val prefs = AppPrefs.open(context, AppPrefs.GOOGLE_DRIVE_SYNC)
        val encAccess = secretBox.encryptOrNull(accessToken) ?: return false
        val encRefresh = if (refreshToken != null) {
            secretBox.encryptOrNull(refreshToken) ?: return false
        } else null
        val editor = prefs.edit().putLong(KEY_ACCESS_EXPIRES_MS, expiresAtMs)
        AndroidKeyStoreSecretBox.putOrRemove(editor, KEY_ACCESS_TOKEN_ENC, encAccess)
        if (encRefresh != null) AndroidKeyStoreSecretBox.putOrRemove(editor, KEY_REFRESH_TOKEN_ENC, encRefresh)
        val ok = editor.commit()
        if (ok) _metadataVersion.update { it + 1L }
        ok
    }

    fun updateLastSyncMetadata(
        context: Context,
        summary: String? = null,
        validator: String? = null,
        fileId: String? = null
    ) {
        synchronized(stateLock) {
            val prefs = AppPrefs.open(context, AppPrefs.GOOGLE_DRIVE_SYNC)
            val editor = prefs.edit()
            if (summary != null) editor.putString(KEY_LAST_SYNC, summary)
            if (validator != null) editor.putString(KEY_LAST_VALIDATOR, validator)
            if (fileId != null) editor.putString(KEY_LAST_FILE_ID, fileId)
            editor.apply()
            _metadataVersion.update { it + 1L }
        }
    }

    fun clearTokens(context: Context): Boolean = synchronized(stateLock) {
        val prefs = AppPrefs.open(context, AppPrefs.GOOGLE_DRIVE_SYNC)
        val ok = prefs.edit()
            .remove(KEY_REFRESH_TOKEN_ENC)
            .remove(KEY_ACCESS_TOKEN_ENC)
            .remove(KEY_ACCESS_EXPIRES_MS)
            .remove(KEY_LAST_VALIDATOR)
            .remove(KEY_LAST_FILE_ID)
            .commit()
        if (ok) _metadataVersion.update { it + 1L }
        ok
    }
}
