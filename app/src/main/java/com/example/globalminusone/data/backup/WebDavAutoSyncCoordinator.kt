package com.example.globalminusone.data.backup

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest

/**
 * Debounced Wi-Fi unmetered WebDAV background auto-sync triggered on accepted repository changes.
 * Skips silently when unconfigured, disabled, metered/offline, or state hash is unchanged.
 */
internal object WebDavAutoSyncCoordinator {
    const val DEFAULT_DEBOUNCE_MS = 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val uploadMutex = Mutex()
    private val lock = Any()
    private var pendingJob: Job? = null

    @Volatile
    private var lastSyncedDigest: String = ""

    fun onRepositoryStateCommitted(
        context: Context,
        debounceMs: Long = DEFAULT_DEBOUNCE_MS,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) {
        val app = context.applicationContext
        val cfg = runCatching { WebDavSyncCredentialsStore.load(app) }.getOrNull() ?: return
        if (!isEligibleConfig(cfg)) return
        synchronized(lock) {
            pendingJob?.cancel()
            pendingJob = scope.launch(ioDispatcher) {
                delay(debounceMs.coerceAtLeast(50L))
                runAutoSyncIfEligible(app)
            }
        }
    }

    internal suspend fun runAutoSyncIfEligible(
        context: Context,
        isUnmeteredWifiCheck: (Context) -> Boolean = ::isOnUnmeteredWifi,
        uploader: suspend (Context, MinusOneRepository, WebDavSyncConfig) -> Result<WebDavUploadOutcome> = { ctx, repo, cfg ->
            WebDavSyncClient.uploadEncryptedSnapshot(ctx, repo, cfg, forceOverwrite = false)
        }
    ): String = uploadMutex.withLock {
        val app = context.applicationContext
        val cfg = WebDavSyncCredentialsStore.load(app)
        if (!isEligibleConfig(cfg)) return@withLock "SKIP_DISABLED"
        if (!isUnmeteredWifiCheck(app)) {
            AppRuntimeLogStore.info(RuntimeLogCategory.WEBDAV, "AUTO_SYNC_DEFER", "当前非不计费 Wi-Fi，已跳过本次自动同步")
            return@withLock "SKIP_NETWORK"
        }
        val repo = MinusOneRepository.getInstance(app)
        val digest = sha256Hex(repo.exportConfigCode().toByteArray(Charsets.UTF_8))
        if (digest == lastSyncedDigest) return@withLock "SKIP_UNCHANGED"
        val res = uploader(app, repo, cfg)
        res.fold(
            onSuccess = { outcome ->
                when (outcome) {
                    is WebDavUploadOutcome.Success -> {
                        lastSyncedDigest = digest
                        AppRuntimeLogStore.info(RuntimeLogCategory.WEBDAV, "AUTO_SYNC_OK", "Wi-Fi 自动同步完成：${outcome.summary}")
                        "OK"
                    }
                    is WebDavUploadOutcome.Conflict -> {
                        AppRuntimeLogStore.warn(RuntimeLogCategory.WEBDAV, "AUTO_SYNC_CONFLICT", "Wi-Fi 自动同步发现远端冲突，保留本地未覆盖")
                        "CONFLICT"
                    }
                }
            },
            onFailure = { err ->
                val detail = err.message ?: err.javaClass.simpleName
                AppRuntimeLogStore.warn(RuntimeLogCategory.WEBDAV, "AUTO_SYNC_FAIL", "Wi-Fi 自动同步失败：$detail")
                "FAILED"
            }
        )
    }

    internal fun isEligibleConfig(cfg: WebDavSyncConfig): Boolean =
        cfg.autoSyncWifiEnabled &&
            cfg.serverUrl.isNotBlank() &&
            cfg.encryptionPassphrase.length >= 6

    internal fun isOnUnmeteredWifi(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@runCatching false
        val active = cm.activeNetwork ?: return@runCatching false
        val caps = cm.getNetworkCapabilities(active) ?: return@runCatching false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }.getOrDefault(false)

    internal fun resetForTest() {
        synchronized(lock) {
            pendingJob?.cancel()
            pendingJob = null
        }
        lastSyncedDigest = ""
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
