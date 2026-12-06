package com.example.globalminusone.data.backup

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import com.example.globalminusone.data.security.SecretCipherEnvelope
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal data class WebDavTargetMetadata(
    val serverUrl: String = "",
    val remotePath: String = DEFAULT_WEB_DAV_REMOTE_PATH,
    val username: String = "",
    val configGeneration: Long = 1L
)

internal data class WebDavSyncConfig(
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val remotePath: String = DEFAULT_WEB_DAV_REMOTE_PATH,
    val encryptionPassphrase: String = "",
    val lastSyncSummary: String = "",
    val lastRemoteValidator: String = "",
    val historyRetentionCount: Int = 0,
    val historySnapshotPaths: List<String> = emptyList(),
    val autoSyncWifiEnabled: Boolean = false,
    val conflictPending: Boolean = false
)

/**
 * Isolated credential storage for optional WebDAV sync. Never written to `GlobalMinusOneState`
 * or backup snapshots; password & passphrase are encrypted via AndroidKeyStore AES-256-GCM.
 */
private fun webDavPrefs(context: Context) =
    context.applicationContext.getSharedPreferences("gmo_webdav_sync_v1", Context.MODE_PRIVATE)

internal object WebDavSyncCredentialsStore {
    private const val TAG = "WebDavSyncStore"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "gmo_webdav_sync_secret_v1"

    private const val KEY_SERVER_URL = "server_url"
    private const val KEY_USERNAME = "username"
    private const val KEY_PASSWORD = "password_enc"
    private const val KEY_REMOTE_PATH = "remote_path"
    private const val KEY_PASSPHRASE = "passphrase_enc"
    private const val KEY_LAST_SYNC = "last_sync_summary"
    private const val KEY_LAST_VALIDATOR = "last_remote_validator"
    private const val KEY_HISTORY_RETENTION = "history_retention_count"
    private const val KEY_HISTORY_PATHS = "history_snapshot_paths"
    private const val KEY_AUTO_SYNC_WIFI = "auto_sync_wifi_enabled"
    private const val KEY_PENDING_AUTO_SYNC = "pending_auto_sync"
    private const val KEY_LAST_AUTO_SYNC_DIGEST = "last_auto_sync_digest"
    private const val KEY_CONFLICT_PENDING = "conflict_pending"

    private val configGenerationCounter = AtomicLong(1L)
    val currentConfigGeneration: Long get() = configGenerationCounter.get()
    private val _metadataVersion = MutableStateFlow(0L)
    val metadataVersion: StateFlow<Long> = _metadataVersion.asStateFlow()

    @Synchronized
    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    fun load(context: Context): WebDavSyncConfig {
        val p = webDavPrefs(context)
        val historyPaths = p.getString(KEY_HISTORY_PATHS, "").orEmpty()
            .lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        return WebDavSyncConfig(
            serverUrl = p.getString(KEY_SERVER_URL, "").orEmpty(),
            username = p.getString(KEY_USERNAME, "").orEmpty(),
            password = decryptField(p.getString(KEY_PASSWORD, "").orEmpty()),
            remotePath = p.getString(KEY_REMOTE_PATH, DEFAULT_WEB_DAV_REMOTE_PATH).orEmpty(),
            encryptionPassphrase = decryptField(p.getString(KEY_PASSPHRASE, "").orEmpty()),
            lastSyncSummary = p.getString(KEY_LAST_SYNC, "").orEmpty(),
            lastRemoteValidator = p.getString(KEY_LAST_VALIDATOR, "").orEmpty(),
            historyRetentionCount = sanitizeHistoryRetentionCount(p.getInt(KEY_HISTORY_RETENTION, 0)),
            historySnapshotPaths = historyPaths,
            autoSyncWifiEnabled = p.getBoolean(KEY_AUTO_SYNC_WIFI, false),
            conflictPending = p.getBoolean(KEY_CONFLICT_PENDING, false)
        )
    }

    fun save(context: Context, config: WebDavSyncConfig): Boolean {
        val encPass = encryptOrNull(config.password) ?: return false
        val encPhrase = encryptOrNull(config.encryptionPassphrase) ?: return false
        val p = webDavPrefs(context)
        val cleanUrl = config.serverUrl.trim()
        val cleanPath = config.remotePath.trim().ifBlank { DEFAULT_WEB_DAV_REMOTE_PATH }
        val cleanUser = config.username.trim()
        val prevPassphrase = decryptField(p.getString(KEY_PASSPHRASE, "").orEmpty())
        val passphraseChanged = prevPassphrase != config.encryptionPassphrase
        val endpointChanged = isWebDavEndpointOrAccountChanged(
            prevUrl = p.getString(KEY_SERVER_URL, "").orEmpty(),
            prevPath = p.getString(KEY_REMOTE_PATH, DEFAULT_WEB_DAV_REMOTE_PATH).orEmpty(),
            prevUser = p.getString(KEY_USERNAME, "").orEmpty(),
            newUrl = cleanUrl,
            newPath = cleanPath,
            newUser = cleanUser
        )
        p.edit()
            .putString(KEY_SERVER_URL, cleanUrl)
            .putString(KEY_USERNAME, cleanUser)
            .putString(KEY_REMOTE_PATH, cleanPath)
            .putInt(KEY_HISTORY_RETENTION, sanitizeHistoryRetentionCount(config.historyRetentionCount))
            .putBoolean(KEY_AUTO_SYNC_WIFI, config.autoSyncWifiEnabled)
            .apply {
                if (endpointChanged) {
                    remove(KEY_HISTORY_PATHS)
                    remove(KEY_LAST_VALIDATOR)
                    remove(KEY_CONFLICT_PENDING)
                }
                if (endpointChanged || passphraseChanged) remove(KEY_LAST_AUTO_SYNC_DIGEST)
                if (encPass.isEmpty()) remove(KEY_PASSWORD) else putString(KEY_PASSWORD, encPass)
                if (encPhrase.isEmpty()) remove(KEY_PASSPHRASE) else putString(KEY_PASSPHRASE, encPhrase)
            }
            .apply()
        if (endpointChanged || passphraseChanged) {
            configGenerationCounter.incrementAndGet()
            WebDavAutoSyncCoordinator.onSyncConfigChanged(context)
        }
        _metadataVersion.update { it + 1L }
        return true
    }

    fun updateLastSyncMetadata(
        context: Context,
        summary: String? = null,
        remoteValidator: String? = null,
        clearConflict: Boolean = false,
        expectedGeneration: Long? = null
    ) {
        if (expectedGeneration != null && configGenerationCounter.get() != expectedGeneration) return
        webDavPrefs(context).edit().apply {
            summary?.let { putString(KEY_LAST_SYNC, it) }
            remoteValidator?.let { putString(KEY_LAST_VALIDATOR, it) }
            if (clearConflict) remove(KEY_CONFLICT_PENDING)
        }.apply()
        _metadataVersion.update { it + 1L }
    }

    fun markConflictPending(context: Context, pending: Boolean, expectedGeneration: Long? = null) {
        if (expectedGeneration != null && configGenerationCounter.get() != expectedGeneration) return
        webDavPrefs(context).edit().putBoolean(KEY_CONFLICT_PENDING, pending).apply()
        _metadataVersion.update { it + 1L }
    }

    fun isAutoSyncEligibleFast(context: Context): Boolean = webDavPrefs(context).let {
        it.getBoolean(KEY_AUTO_SYNC_WIFI, false) &&
            it.getString(KEY_SERVER_URL, "").orEmpty().isNotBlank() &&
            it.getString(KEY_PASSPHRASE, "").orEmpty().isNotBlank()
    }

    fun loadTargetMetadataFast(context: Context): WebDavTargetMetadata {
        val p = webDavPrefs(context)
        val gen = configGenerationCounter.get()
        return WebDavTargetMetadata(
            serverUrl = p.getString(KEY_SERVER_URL, "").orEmpty().trim(),
            remotePath = p.getString(KEY_REMOTE_PATH, DEFAULT_WEB_DAV_REMOTE_PATH).orEmpty()
                .trim().ifBlank { DEFAULT_WEB_DAV_REMOTE_PATH },
            username = p.getString(KEY_USERNAME, "").orEmpty().trim(),
            configGeneration = gen
        )
    }

    fun setAutoSyncWifiEnabled(context: Context, enabled: Boolean) {
        webDavPrefs(context).edit().putBoolean(KEY_AUTO_SYNC_WIFI, enabled).apply()
    }

    fun isPendingAutoSync(context: Context): Boolean = webDavPrefs(context).getBoolean(KEY_PENDING_AUTO_SYNC, false)

    fun markPendingAutoSync(context: Context, pending: Boolean, expectedGeneration: Long? = null) {
        if (expectedGeneration != null && configGenerationCounter.get() != expectedGeneration) return
        webDavPrefs(context).edit().putBoolean(KEY_PENDING_AUTO_SYNC, pending).apply()
    }

    fun loadLastAutoSyncDigest(context: Context): String =
        webDavPrefs(context).getString(KEY_LAST_AUTO_SYNC_DIGEST, "").orEmpty()

    fun saveLastAutoSyncDigest(context: Context, digest: String, expectedGeneration: Long? = null) {
        if (expectedGeneration != null && configGenerationCounter.get() != expectedGeneration) return
        webDavPrefs(context).edit().putString(KEY_LAST_AUTO_SYNC_DIGEST, digest).apply()
    }

    fun updateHistorySnapshotPaths(context: Context, paths: List<String>) {
        webDavPrefs(context).edit()
            .putString(KEY_HISTORY_PATHS, paths.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n"))
            .apply()
        _metadataVersion.update { it + 1L }
    }

    private fun encryptOrNull(raw: String): String? {
        if (raw.isEmpty()) return ""
        return try {
            SecretCipherEnvelope.encryptWithKey(raw, getOrCreateKey())
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "Failed encrypting WebDAV secret", e)
            null
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Keystore unavailable", e)
            null
        } catch (e: IOException) {
            Log.w(TAG, "Keystore I/O failed", e)
            null
        } catch (e: ProviderException) {
            Log.w(TAG, "Keystore provider error", e)
            null
        }
    }

    private fun decryptField(stored: String): String {
        if (stored.isBlank() || !SecretCipherEnvelope.isEncrypted(stored)) return ""
        return try {
            SecretCipherEnvelope.decryptWithKey(stored, getOrCreateKey())
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "Failed decrypting WebDAV secret", e)
            ""
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Corrupt WebDAV secret envelope", e)
            ""
        } catch (e: IOException) {
            Log.w(TAG, "Keystore I/O decrypt error", e)
            ""
        } catch (e: ProviderException) {
            Log.w(TAG, "Keystore provider error", e)
            ""
        }
    }
}
