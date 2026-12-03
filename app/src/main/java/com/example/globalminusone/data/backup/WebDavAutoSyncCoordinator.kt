package com.example.globalminusone.data.backup

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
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
import java.util.Locale

/**
 * Reliable Wi-Fi unmetered WebDAV auto-sync triggered on repository OR browser data commits:
 * marks durable pending state on disk, waits cleanly for unmetered Wi-Fi via NetworkCallback when
 * offline/metered, reconciles missed syncs on startup, and hashes config + browser prefs.
 */
internal object WebDavAutoSyncCoordinator {
    const val DEFAULT_DEBOUNCE_MS = 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val uploadMutex = Mutex()
    private val lock = Any()
    private var pendingJob: Job? = null
    private var activeNetworkCallback: ConnectivityManager.NetworkCallback? = null

    @Volatile
    private var lastSyncedDigest: String = ""

    fun onRepositoryStateCommitted(
        context: Context,
        debounceMs: Long = DEFAULT_DEBOUNCE_MS,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) {
        scheduleSync(context, debounceMs, ioDispatcher)
    }

    fun onExternalDataCommitted(
        context: Context,
        debounceMs: Long = DEFAULT_DEBOUNCE_MS,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) {
        scheduleSync(context, debounceMs, ioDispatcher)
    }

    fun reconcilePendingOnStartup(
        context: Context,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) {
        val app = context.applicationContext
        if (!WebDavSyncCredentialsStore.isAutoSyncWifiEnabledFast(app)) return
        if (!WebDavSyncCredentialsStore.isPendingAutoSync(app)) return
        val cfg = runCatching { WebDavSyncCredentialsStore.load(app) }.getOrNull() ?: return
        if (!isEligibleConfig(cfg)) return
        scheduleSync(app, debounceMs = 4_000L, ioDispatcher = ioDispatcher)
    }

    private fun scheduleSync(context: Context, debounceMs: Long, ioDispatcher: CoroutineDispatcher) {
        val app = context.applicationContext
        if (!WebDavSyncCredentialsStore.isAutoSyncWifiEnabledFast(app)) return
        val cfg = runCatching { WebDavSyncCredentialsStore.load(app) }.getOrNull() ?: return
        if (!isEligibleConfig(cfg)) return
        runCatching { WebDavSyncCredentialsStore.markPendingAutoSync(app, true) }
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
        if (!isEligibleConfig(cfg)) {
            unregisterWifiRetryCallback(app)
            return@withLock "SKIP_DISABLED"
        }
        if (!isUnmeteredWifiCheck(app)) {
            registerWifiRetryCallbackIfNeeded(app)
            AppRuntimeLogStore.info(RuntimeLogCategory.WEBDAV, "AUTO_SYNC_DEFER", "当前非不计费 Wi-Fi，已登记恢复后自动补传")
            return@withLock "SKIP_NETWORK"
        }
        val repo = MinusOneRepository.getInstance(app)
        val digest = computeCombinedSyncDigest(app, repo.exportConfigCode())
        val storedDigest = lastSyncedDigest.ifBlank {
            runCatching { WebDavSyncCredentialsStore.loadLastAutoSyncDigest(app) }.getOrDefault("")
        }
        if (digest == storedDigest) {
            lastSyncedDigest = digest
            runCatching { WebDavSyncCredentialsStore.markPendingAutoSync(app, false) }
            unregisterWifiRetryCallback(app)
            return@withLock "SKIP_UNCHANGED"
        }
        val res = uploader(app, repo, cfg)
        res.fold(
            onSuccess = { outcome ->
                when (outcome) {
                    is WebDavUploadOutcome.Success -> {
                        lastSyncedDigest = digest
                        runCatching {
                            WebDavSyncCredentialsStore.saveLastAutoSyncDigest(app, digest)
                            WebDavSyncCredentialsStore.markPendingAutoSync(app, false)
                        }
                        unregisterWifiRetryCallback(app)
                        AppRuntimeLogStore.info(RuntimeLogCategory.WEBDAV, "AUTO_SYNC_OK", "Wi-Fi 自动同步完成：${outcome.summary}")
                        "OK"
                    }
                    is WebDavUploadOutcome.Conflict -> {
                        runCatching { WebDavSyncCredentialsStore.markPendingAutoSync(app, false) }
                        unregisterWifiRetryCallback(app)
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

    internal fun computeCombinedSyncDigest(context: Context, repoConfigJson: String): String {
        val browserPref = runCatching {
            val p = context.getSharedPreferences("independent_browser", Context.MODE_PRIVATE)
            "${p.getString("bookmarks", "")}|${p.getString("history", "")}"
        }.getOrDefault("")
        val browserSettings = runCatching {
            val s = context.getSharedPreferences(INDEPENDENT_BROWSER_PREFS_NAME, Context.MODE_PRIVATE)
            s.all.entries.sortedBy { it.key }.joinToString("&") { "${it.key}=${it.value}" }
        }.getOrDefault("")
        return sha256Hex("$repoConfigJson\n$browserPref\n$browserSettings".toByteArray(Charsets.UTF_8))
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

    private fun registerWifiRetryCallbackIfNeeded(app: Context) {
        synchronized(lock) {
            if (activeNetworkCallback != null) return
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                .build()
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    scheduleSync(app, debounceMs = 2_500L, ioDispatcher = Dispatchers.IO)
                }
            }
            if (runCatching { cm.registerNetworkCallback(request, cb); true }.getOrDefault(false)) {
                activeNetworkCallback = cb
            }
        }
    }

    private fun unregisterWifiRetryCallback(app: Context) {
        synchronized(lock) {
            val cb = activeNetworkCallback ?: return
            activeNetworkCallback = null
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            runCatching { cm.unregisterNetworkCallback(cb) }
        }
    }

    internal fun resetForTest() {
        synchronized(lock) {
            pendingJob?.cancel()
            pendingJob = null
            activeNetworkCallback = null
        }
        lastSyncedDigest = ""
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(Locale.ROOT, it) }
}
