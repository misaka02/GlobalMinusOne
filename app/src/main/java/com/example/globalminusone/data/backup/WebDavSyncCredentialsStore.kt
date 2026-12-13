package com.example.globalminusone.data.backup

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import com.example.globalminusone.data.security.SecretCipherEnvelope
import com.example.globalminusone.data.storage.AppPrefs
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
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

internal data class VersionedWebDavConfig(
    val generation: Long,
    val config: WebDavSyncConfig
)

/**
 * Isolated credential storage for optional WebDAV sync. Never written to `GlobalMinusOneState`
 * or backup snapshots; password & passphrase are encrypted via AndroidKeyStore AES-256-GCM.
 */
private fun webDavPrefs(context: Context) = AppPrefs.open(context, AppPrefs.WEBDAV_SYNC)

private val webDavFlagPersistExecutor = Executors.newSingleThreadExecutor { task ->
    Thread(task, "GmoWebDavFlagPersist").apply { isDaemon = true }
}

internal fun flushWebDavFlagPersistenceForTest() {
    webDavFlagPersistExecutor.submit { }.get(5, TimeUnit.SECONDS)
}

internal fun resetWebDavFlagMirrorForTest() {
    WebDavSyncCredentialsStore.clearMemoryMirror()
}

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

    private val stateLock = Any()
    private val flagLock = Any()
    private val configGenerationCounter = AtomicLong(1L)
    private val autoSyncWriteSeq = AtomicLong(0L)
    private val pendingWriteSeq = AtomicLong(0L)
    @Volatile
    private var cachedAutoSyncWifi: Boolean? = null
    @Volatile
    private var cachedPendingAutoSync: Boolean? = null
    val currentConfigGeneration: Long get() = configGenerationCounter.get()
    private val _metadataVersion = MutableStateFlow(0L)
    val metadataVersion: StateFlow<Long> = _metadataVersion.asStateFlow()

    internal fun clearMemoryMirror() {
        synchronized(flagLock) {
            cachedAutoSyncWifi = null
            cachedPendingAutoSync = null
            autoSyncWriteSeq.incrementAndGet()
            pendingWriteSeq.incrementAndGet()
        }
    }

    fun loadVersioned(context: Context): VersionedWebDavConfig = synchronized(stateLock) {
        VersionedWebDavConfig(configGenerationCounter.get(), loadUnlocked(context))
    }

    fun load(context: Context): WebDavSyncConfig = synchronized(stateLock) { loadUnlocked(context) }

    private fun loadUnlocked(context: Context): WebDavSyncConfig {
        val p = webDavPrefs(context)
        val historyPaths = p.getString(KEY_HISTORY_PATHS, "").orEmpty()
            .lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val autoSync = cachedAutoSyncWifi ?: p.getBoolean(KEY_AUTO_SYNC_WIFI, false)
        return WebDavSyncConfig(
            serverUrl = p.getString(KEY_SERVER_URL, "").orEmpty(),
            username = p.getString(KEY_USERNAME, "").orEmpty(),
            password = decryptWebDavField(p.getString(KEY_PASSWORD, "").orEmpty()),
            remotePath = p.getString(KEY_REMOTE_PATH, DEFAULT_WEB_DAV_REMOTE_PATH).orEmpty(),
            encryptionPassphrase = decryptWebDavField(p.getString(KEY_PASSPHRASE, "").orEmpty()),
            lastSyncSummary = p.getString(KEY_LAST_SYNC, "").orEmpty(),
            lastRemoteValidator = p.getString(KEY_LAST_VALIDATOR, "").orEmpty(),
            historyRetentionCount = sanitizeHistoryRetentionCount(p.getInt(KEY_HISTORY_RETENTION, 0)),
            historySnapshotPaths = historyPaths,
            autoSyncWifiEnabled = autoSync,
            conflictPending = p.getBoolean(KEY_CONFLICT_PENDING, false)
        )
    }

    fun save(context: Context, config: WebDavSyncConfig): Boolean = synchronized(stateLock) {
        val encPass = encryptWebDavOrNull(config.password) ?: return@synchronized false
        val encPhrase = encryptWebDavOrNull(config.encryptionPassphrase) ?: return@synchronized false
        val p = webDavPrefs(context)
        val cleanUrl = config.serverUrl.trim()
        val cleanPath = config.remotePath.trim().ifBlank { DEFAULT_WEB_DAV_REMOTE_PATH }
        val cleanUser = config.username.trim()
        val prevPass = decryptWebDavField(p.getString(KEY_PASSWORD, "").orEmpty())
        val prevPassphrase = decryptWebDavField(p.getString(KEY_PASSPHRASE, "").orEmpty())
        val prevAutoSync = cachedAutoSyncWifi ?: p.getBoolean(KEY_AUTO_SYNC_WIFI, false)
        val passwordChanged = prevPass != config.password
        val passphraseChanged = prevPassphrase != config.encryptionPassphrase
        val autoSyncChanged = prevAutoSync != config.autoSyncWifiEnabled
        val endpointChanged = isWebDavEndpointOrAccountChanged(
            prevUrl = p.getString(KEY_SERVER_URL, "").orEmpty(),
            prevPath = p.getString(KEY_REMOTE_PATH, DEFAULT_WEB_DAV_REMOTE_PATH).orEmpty(),
            prevUser = p.getString(KEY_USERNAME, "").orEmpty(),
            newUrl = cleanUrl,
            newPath = cleanPath,
            newUser = cleanUser
        )
        val committed = p.edit().apply {
            applyWebDavConfigFields(
                this, cleanUrl, cleanUser, cleanPath, config, encPass, encPhrase, endpointChanged, passphraseChanged
            )
        }.commit()
        if (!committed) return@synchronized false
        synchronized(flagLock) {
            cachedAutoSyncWifi = config.autoSyncWifiEnabled
            autoSyncWriteSeq.incrementAndGet()
        }
        if (endpointChanged || passphraseChanged || passwordChanged || autoSyncChanged) {
            configGenerationCounter.incrementAndGet()
        }
        if (endpointChanged || passphraseChanged || passwordChanged || !config.autoSyncWifiEnabled) {
            WebDavAutoSyncCoordinator.onSyncConfigChanged(context)
        }
        _metadataVersion.update { it + 1L }
        true
    }

    fun updateLastSyncMetadata(
        context: Context,
        summary: String? = null,
        remoteValidator: String? = null,
        clearConflict: Boolean = false,
        expectedGeneration: Long? = null
    ) {
        synchronized(stateLock) {
            if (expectedGeneration != null && configGenerationCounter.get() != expectedGeneration) return
            val ok = webDavPrefs(context).edit().apply {
                summary?.let { putString(KEY_LAST_SYNC, it) }
                remoteValidator?.let { putString(KEY_LAST_VALIDATOR, it) }
                if (clearConflict) remove(KEY_CONFLICT_PENDING)
            }.commit()
            if (ok) _metadataVersion.update { it + 1L }
        }
    }

    fun markConflictPending(context: Context, pending: Boolean, expectedGeneration: Long? = null) {
        synchronized(stateLock) {
            if (expectedGeneration != null && configGenerationCounter.get() != expectedGeneration) return
            val ok = webDavPrefs(context).edit().putBoolean(KEY_CONFLICT_PENDING, pending).commit()
            if (ok) _metadataVersion.update { it + 1L }
        }
    }

    fun isAutoSyncEligibleFast(context: Context): Boolean = webDavPrefs(context).let {
        val autoEnabled = cachedAutoSyncWifi ?: it.getBoolean(KEY_AUTO_SYNC_WIFI, false)
        autoEnabled &&
            it.getString(KEY_SERVER_URL, "").orEmpty().isNotBlank() &&
            it.getString(KEY_PASSPHRASE, "").orEmpty().isNotBlank()
    }

    fun loadTargetMetadataFast(context: Context): WebDavTargetMetadata = synchronized(stateLock) {
        val p = webDavPrefs(context)
        val gen = configGenerationCounter.get()
        WebDavTargetMetadata(
            serverUrl = p.getString(KEY_SERVER_URL, "").orEmpty().trim(),
            remotePath = p.getString(KEY_REMOTE_PATH, DEFAULT_WEB_DAV_REMOTE_PATH).orEmpty()
                .trim().ifBlank { DEFAULT_WEB_DAV_REMOTE_PATH },
            username = p.getString(KEY_USERNAME, "").orEmpty().trim(),
            configGeneration = gen
        )
    }

    fun setAutoSyncWifiEnabled(context: Context, enabled: Boolean, onPersisted: ((Boolean) -> Unit)? = null) {
        val app = context.applicationContext
        val seq = synchronized(flagLock) {
            cachedAutoSyncWifi = enabled
            configGenerationCounter.incrementAndGet()
            autoSyncWriteSeq.incrementAndGet()
        }
        if (!enabled) WebDavAutoSyncCoordinator.onSyncConfigChanged(app)
        webDavFlagPersistExecutor.execute {
            val outcome = synchronized(stateLock) {
                if (seq != autoSyncWriteSeq.get()) return@synchronized null
                val committed = runCatching {
                    webDavPrefs(app).edit().putBoolean(KEY_AUTO_SYNC_WIFI, enabled).commit()
                }.getOrDefault(false)
                if (!committed) {
                    synchronized(flagLock) {
                        if (seq == autoSyncWriteSeq.get()) cachedAutoSyncWifi = null
                    }
                }
                committed
            } ?: return@execute
            onPersisted?.invoke(outcome)
        }
    }

    fun isPendingAutoSync(context: Context): Boolean =
        cachedPendingAutoSync ?: webDavPrefs(context).getBoolean(KEY_PENDING_AUTO_SYNC, false)

    fun markPendingAutoSync(
        context: Context,
        pending: Boolean,
        expectedGeneration: Long? = null,
        onPersisted: ((Boolean) -> Unit)? = null
    ) {
        val app = context.applicationContext
        val seq = synchronized(flagLock) {
            if (expectedGeneration != null && configGenerationCounter.get() != expectedGeneration) return
            cachedPendingAutoSync = pending
            pendingWriteSeq.incrementAndGet()
        }
        webDavFlagPersistExecutor.execute {
            val outcome = synchronized(stateLock) {
                val stale = seq != pendingWriteSeq.get() ||
                    (expectedGeneration != null && configGenerationCounter.get() != expectedGeneration)
                if (stale) null else commitPendingAutoSyncLocked(app, pending)
            } ?: return@execute
            if (!outcome) {
                synchronized(flagLock) {
                    if (seq == pendingWriteSeq.get()) cachedPendingAutoSync = null
                }
            }
            onPersisted?.invoke(outcome)
        }
    }

    fun loadLastAutoSyncDigest(context: Context): String =
        webDavPrefs(context).getString(KEY_LAST_AUTO_SYNC_DIGEST, "").orEmpty()

    fun saveLastAutoSyncDigest(context: Context, digest: String, expectedGeneration: Long? = null) {
        synchronized(stateLock) {
            if (expectedGeneration != null && configGenerationCounter.get() != expectedGeneration) return
            webDavPrefs(context).edit().putString(KEY_LAST_AUTO_SYNC_DIGEST, digest).commit()
        }
    }

    fun updateHistorySnapshotPaths(context: Context, paths: List<String>, expectedGeneration: Long? = null) {
        synchronized(stateLock) {
            if (expectedGeneration != null && configGenerationCounter.get() != expectedGeneration) return
            val ok = webDavPrefs(context).edit()
                .putString(KEY_HISTORY_PATHS, paths.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n"))
                .commit()
            if (ok) _metadataVersion.update { it + 1L }
        }
    }
}

@Suppress("LongParameterList")
private fun commitPendingAutoSyncLocked(app: Context, pending: Boolean): Boolean =
    runCatching {
        webDavPrefs(app).edit().putBoolean("pending_auto_sync", pending).commit()
    }.getOrDefault(false)

private fun applyWebDavConfigFields(
    editor: android.content.SharedPreferences.Editor,
    cleanUrl: String,
    cleanUser: String,
    cleanPath: String,
    config: WebDavSyncConfig,
    encPass: String,
    encPhrase: String,
    endpointChanged: Boolean,
    passphraseChanged: Boolean
) {
    editor.putString("server_url", cleanUrl)
        .putString("username", cleanUser)
        .putString("remote_path", cleanPath)
        .putInt("history_retention_count", sanitizeHistoryRetentionCount(config.historyRetentionCount))
        .putBoolean("auto_sync_wifi_enabled", config.autoSyncWifiEnabled)
    if (endpointChanged) {
        editor.remove("history_snapshot_paths").remove("last_remote_validator").remove("conflict_pending")
    }
    if (endpointChanged || passphraseChanged) editor.remove("last_auto_sync_digest")
    if (encPass.isEmpty()) editor.remove("password_enc") else editor.putString("password_enc", encPass)
    if (encPhrase.isEmpty()) editor.remove("passphrase_enc") else editor.putString("passphrase_enc", encPhrase)
}

private const val KEYSTORE_TAG = "WebDavSyncStore"
private const val KEYSTORE_PROVIDER_NAME = "AndroidKeyStore"
private const val KEYSTORE_ALIAS = "gmo_webdav_sync_secret_v1"
private val keystoreLock = Any()

private fun getOrCreateWebDavKey(): SecretKey = synchronized(keystoreLock) {
    val ks = KeyStore.getInstance(KEYSTORE_PROVIDER_NAME).apply { load(null) }
    val existing = ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey
    if (existing != null) return@synchronized existing
    val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER_NAME)
    val spec = KeyGenParameterSpec.Builder(
        KEYSTORE_ALIAS,
        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
    )
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build()
    gen.init(spec)
    gen.generateKey()
}

private fun encryptWebDavOrNull(raw: String): String? {
    if (raw.isEmpty()) return ""
    return try {
        SecretCipherEnvelope.encryptWithKey(raw, getOrCreateWebDavKey())
    } catch (e: GeneralSecurityException) {
        Log.w(KEYSTORE_TAG, "Failed encrypting WebDAV secret", e)
        null
    } catch (e: IllegalStateException) {
        Log.w(KEYSTORE_TAG, "Keystore unavailable", e)
        null
    } catch (e: IOException) {
        Log.w(KEYSTORE_TAG, "Keystore I/O failed", e)
        null
    } catch (e: ProviderException) {
        Log.w(KEYSTORE_TAG, "Keystore provider error", e)
        null
    }
}

private fun decryptWebDavField(stored: String): String {
    if (stored.isBlank() || !SecretCipherEnvelope.isEncrypted(stored)) return ""
    return try {
        SecretCipherEnvelope.decryptWithKey(stored, getOrCreateWebDavKey())
    } catch (e: GeneralSecurityException) {
        Log.w(KEYSTORE_TAG, "Failed decrypting WebDAV secret", e)
        ""
    } catch (e: IllegalArgumentException) {
        Log.w(KEYSTORE_TAG, "Corrupt WebDAV secret envelope", e)
        ""
    } catch (e: IOException) {
        Log.w(KEYSTORE_TAG, "Keystore I/O decrypt error", e)
        ""
    } catch (e: ProviderException) {
        Log.w(KEYSTORE_TAG, "Keystore provider error", e)
        ""
    }
}
