package com.example.globalminusone.data.backup

import android.content.Context
import android.net.Uri
import com.example.globalminusone.BuildConfig
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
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
    val lastRemoteFileId: String = "",
    val credentialCorrupted: Boolean = false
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
    val eventId: Long

    data class CodeReceived(
        val code: String,
        val codeVerifier: String,
        val clientId: String,
        val redirectUri: String,
        override val eventId: Long,
        val authEpoch: Long = 0L
    ) : GoogleOAuthCallbackEvent

    data class Failed(val reason: String, override val eventId: Long) : GoogleOAuthCallbackEvent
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
    val REDIRECT_SCHEME: String = BuildConfig.APPLICATION_ID
    const val REDIRECT_HOST = "oauth2redirect"
    const val REDIRECT_PATH = "/oauth2redirect"
    val REDIRECT_URI: String = buildGoogleOAuthRedirectUri(REDIRECT_SCHEME)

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
    internal const val KEY_PENDING_SESSION_ENC = "pending_session_enc"

    internal const val KEYSTORE_ALIAS = "gmo_gdrive_sync_secret_v1"
    private val secretBox = AndroidKeyStoreSecretBox(KEYSTORE_ALIAS, "GoogleDriveAuthStore")
    private val stateLock = Any()

    fun builtInClientId(): String = BuildConfig.GDRIVE_DEFAULT_CLIENT_ID.trim()
    private val eventSeq = AtomicLong(0L)
    private var authEpoch: Long = 0L
    private var pendingSession: PendingGoogleOAuthSession? = null

    fun currentAuthEpoch(): Long = synchronized(stateLock) { authEpoch }

    fun invalidateAuthEpoch(): Long = synchronized(stateLock) {
        pendingSession = null
        _callbackEvent.value = null
        ++authEpoch
    }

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
        random: SecureRandom = SecureRandom(),
        context: Context? = null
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
            ++authEpoch
            pendingSession = session
            _callbackEvent.value = null
            if (context != null) persistPendingSessionLocked(context, secretBox, session)
        }
        return Result.success(buildAuthorizationUrl(cleanClientId, challenge, state, REDIRECT_URI))
    }

    /**
     * Validates an incoming OAuth redirect URI against the active PKCE session (in-memory or
     * encrypted-disk restored across process death) using constant-time CSRF `state` verification.
     * Returns `true` if a matching active authorization session existed and was consumed.
     */
    fun deliverCallbackUri(
        uri: Uri?,
        nowMs: Long = System.currentTimeMillis(),
        context: Context? = null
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
            path = uri.path,
            context = context
        )
    }

    internal fun deliverCallbackParameters(
        scheme: String?,
        host: String?,
        code: String?,
        state: String?,
        error: String?,
        errorDescription: String?,
        nowMs: Long = System.currentTimeMillis(),
        path: String? = null,
        context: Context? = null
    ): Boolean {
        if (!isGoogleOAuthRedirectRoute(scheme, host, path)) return false
        val session = synchronized(stateLock) {
            pendingSession ?: context?.let { restorePendingSessionLocked(it, secretBox) }?.also {
                pendingSession = it
            }
        }
        if (session == null) {
            _callbackEvent.value = GoogleOAuthCallbackEvent.Failed(
                "Google 授权会话已失效或已被系统回收，请重新点击「一键登录」完成授权",
                eventSeq.incrementAndGet()
            )
            return false
        }
        if (nowMs - session.createdAtMs > PENDING_SESSION_TTL_MS) {
            synchronized(stateLock) {
                if (pendingSession == session) pendingSession = null
                if (context != null) clearPersistedPendingSessionLocked(context)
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
        val capturedEpoch = synchronized(stateLock) {
            if (pendingSession == session) pendingSession = null
            if (context != null) clearPersistedPendingSessionLocked(context)
            authEpoch
        }
        val outcome = buildOAuthCallbackOutcome(
            session = session,
            code = code,
            error = error,
            errorDescription = errorDescription,
            eventId = eventSeq.incrementAndGet()
        )
        _callbackEvent.value = when (outcome) {
            is GoogleOAuthCallbackEvent.CodeReceived -> outcome.copy(authEpoch = capturedEpoch)
            is GoogleOAuthCallbackEvent.Failed -> outcome
        }
        return true
    }

    fun consumeCallbackEvent(eventId: Long): Boolean = synchronized(stateLock) {
        val current = _callbackEvent.value ?: return@synchronized false
        if (current.eventId != eventId) return@synchronized false
        _callbackEvent.value = null
        true
    }

    internal fun resetPendingSessionForTest() {
        synchronized(stateLock) {
            authEpoch = 0L
            pendingSession = null
            _callbackEvent.value = null
        }
    }

    fun load(context: Context): GoogleDriveSyncConfig = synchronized(stateLock) {
        val prefs = AppPrefs.open(context, AppPrefs.GOOGLE_DRIVE_SYNC)
        val rawRefresh = prefs.getString(KEY_REFRESH_TOKEN_ENC, "").orEmpty()
        val refreshToken = secretBox.decryptOrEmpty(rawRefresh)
        GoogleDriveSyncConfig(
            clientId = prefs.getString(KEY_CLIENT_ID, "").orEmpty(),
            clientSecret = secretBox.decryptOrEmpty(prefs.getString(KEY_CLIENT_SECRET_ENC, "").orEmpty()),
            encryptionPassphrase = secretBox.decryptOrEmpty(prefs.getString(KEY_PASSPHRASE_ENC, "").orEmpty()),
            refreshToken = refreshToken,
            accessToken = secretBox.decryptOrEmpty(prefs.getString(KEY_ACCESS_TOKEN_ENC, "").orEmpty()),
            accessTokenExpiresAtMs = prefs.getLong(KEY_ACCESS_EXPIRES_MS, 0L),
            lastSyncSummary = prefs.getString(KEY_LAST_SYNC, "").orEmpty(),
            lastRemoteValidator = prefs.getString(KEY_LAST_VALIDATOR, "").orEmpty(),
            lastRemoteFileId = prefs.getString(KEY_LAST_FILE_ID, "").orEmpty(),
            credentialCorrupted = rawRefresh.isNotBlank() && refreshToken.isEmpty()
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
            ++authEpoch
            pendingSession = null
            _callbackEvent.value = null
            editor.remove(KEY_REFRESH_TOKEN_ENC)
                .remove(KEY_ACCESS_TOKEN_ENC)
                .remove(KEY_ACCESS_EXPIRES_MS)
                .remove(KEY_LAST_VALIDATOR)
                .remove(KEY_LAST_FILE_ID)
                .remove(KEY_PENDING_SESSION_ENC)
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
    ): Boolean = saveTokensIfEpochMatches(
        context = context,
        accessToken = accessToken,
        expiresAtMs = expiresAtMs,
        refreshToken = refreshToken,
        expectedEpoch = null
    ) == CloudAuthWriteOutcome.SAVED

    fun saveTokensIfEpochMatches(
        context: Context,
        accessToken: String,
        expiresAtMs: Long,
        refreshToken: String? = null,
        expectedEpoch: Long?
    ): CloudAuthWriteOutcome = synchronized(stateLock) {
        if (expectedEpoch != null && authEpoch != expectedEpoch) return@synchronized CloudAuthWriteOutcome.STALE_EPOCH
        val prefs = AppPrefs.open(context, AppPrefs.GOOGLE_DRIVE_SYNC)
        val encAccess = secretBox.encryptOrNull(accessToken) ?: return@synchronized CloudAuthWriteOutcome.FAILED
        val encRefresh = if (refreshToken != null) {
            secretBox.encryptOrNull(refreshToken) ?: return@synchronized CloudAuthWriteOutcome.FAILED
        } else null
        val editor = prefs.edit().putLong(KEY_ACCESS_EXPIRES_MS, expiresAtMs)
        AndroidKeyStoreSecretBox.putOrRemove(editor, KEY_ACCESS_TOKEN_ENC, encAccess)
        if (encRefresh != null) AndroidKeyStoreSecretBox.putOrRemove(editor, KEY_REFRESH_TOKEN_ENC, encRefresh)
        val ok = editor.commit()
        if (ok) {
            _metadataVersion.update { it + 1L }
            CloudAuthWriteOutcome.SAVED
        } else {
            CloudAuthWriteOutcome.FAILED
        }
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
        ++authEpoch
        pendingSession = null
        _callbackEvent.value = null
        val prefs = AppPrefs.open(context, AppPrefs.GOOGLE_DRIVE_SYNC)
        val ok = prefs.edit()
            .remove(KEY_REFRESH_TOKEN_ENC)
            .remove(KEY_ACCESS_TOKEN_ENC)
            .remove(KEY_ACCESS_EXPIRES_MS)
            .remove(KEY_LAST_VALIDATOR)
            .remove(KEY_LAST_FILE_ID)
            .remove(KEY_PENDING_SESSION_ENC)
            .commit()
        if (ok) _metadataVersion.update { it + 1L }
        ok
    }
}

internal fun buildGoogleOAuthRedirectUri(scheme: String): String =
    "${scheme.trim()}:${GoogleDriveAuthStore.REDIRECT_PATH}"

internal fun isGoogleOAuthRedirectRoute(
    scheme: String?,
    host: String?,
    path: String?,
    expectedScheme: String = GoogleDriveAuthStore.REDIRECT_SCHEME
): Boolean =
    scheme == expectedScheme &&
        (path == GoogleDriveAuthStore.REDIRECT_PATH || host == GoogleDriveAuthStore.REDIRECT_HOST)

internal fun isGoogleOAuthRedirectUri(uri: Uri?): Boolean =
    uri != null && uri.isHierarchical && isGoogleOAuthRedirectRoute(uri.scheme, uri.host, uri.path)

internal fun encodePendingGoogleOAuthSession(s: PendingGoogleOAuthSession): String =
    listOf(s.state, s.codeVerifier, s.clientId, s.redirectUri, s.createdAtMs.toString()).joinToString("\n")

internal fun decodePendingGoogleOAuthSession(raw: String): PendingGoogleOAuthSession? {
    val parts = raw.split('\n')
    if (parts.size != 5) return null
    val created = parts[4].toLongOrNull() ?: return null
    if (parts[0].isBlank() || parts[1].isBlank() || parts[2].isBlank() || parts[3].isBlank()) return null
    return PendingGoogleOAuthSession(parts[0], parts[1], parts[2], parts[3], created)
}

private fun persistPendingSessionLocked(
    context: Context,
    secretBox: AndroidKeyStoreSecretBox,
    session: PendingGoogleOAuthSession
) {
    val saved = runCatching {
        val enc = secretBox.encryptOrNull(encodePendingGoogleOAuthSession(session)) ?: return@runCatching false
        val editor = AppPrefs.open(context, AppPrefs.GOOGLE_DRIVE_SYNC).edit()
        AndroidKeyStoreSecretBox.putOrRemove(editor, GoogleDriveAuthStore.KEY_PENDING_SESSION_ENC, enc)
        editor.commit()
    }.getOrDefault(false)
    if (!saved) {
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.BACKUP,
            "GDRIVE_OAUTH_PERSIST_WARN",
            "无法加密持久化待回调的 Google OAuth 会话，将仅依赖内存会话"
        )
    }
}

private fun restorePendingSessionLocked(
    context: Context,
    secretBox: AndroidKeyStoreSecretBox
): PendingGoogleOAuthSession? = runCatching {
    val enc = AppPrefs.open(context, AppPrefs.GOOGLE_DRIVE_SYNC)
        .getString(GoogleDriveAuthStore.KEY_PENDING_SESSION_ENC, "").orEmpty()
    if (enc.isBlank()) null else decodePendingGoogleOAuthSession(secretBox.decryptOrEmpty(enc))
}.getOrNull()

private fun buildOAuthCallbackOutcome(
    session: PendingGoogleOAuthSession,
    code: String?,
    error: String?,
    errorDescription: String?,
    eventId: Long
): GoogleOAuthCallbackEvent {
    if (!error.isNullOrBlank()) {
        val detail = errorDescription?.takeIf { it.isNotBlank() }?.let { "：$it" }.orEmpty()
        return GoogleOAuthCallbackEvent.Failed("Google 授权已取消或失败（$error$detail）", eventId)
    }
    val cleanCode = code?.trim().orEmpty()
    if (cleanCode.isEmpty()) {
        return GoogleOAuthCallbackEvent.Failed("Google 授权回调缺少授权码（code）", eventId)
    }
    return GoogleOAuthCallbackEvent.CodeReceived(
        code = cleanCode,
        codeVerifier = session.codeVerifier,
        clientId = session.clientId,
        redirectUri = session.redirectUri,
        eventId = eventId
    )
}

private fun clearPersistedPendingSessionLocked(context: Context) {
    runCatching {
        AppPrefs.open(context, AppPrefs.GOOGLE_DRIVE_SYNC).edit()
            .remove(GoogleDriveAuthStore.KEY_PENDING_SESSION_ENC)
            .apply()
    }.onFailure { err ->
        AppRuntimeLogStore.warn(
            RuntimeLogCategory.BACKUP,
            "GDRIVE_OAUTH_CLEAR_WARN",
            "清理待回调 Google OAuth 会话失败：${err.message ?: err.javaClass.simpleName}"
        )
    }
}
