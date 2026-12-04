package com.example.globalminusone.data.backup

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString

/**
 * Reliable Wi-Fi unmetered WebDAV auto-sync triggered on repository, browser, or custom-card commits:
 * marks durable pending state on disk, hashes the exact snapshot uploaded, defers while editing,
 * retries transient failures with bounded exponential backoff, and reconciles on startup.
 */
internal object WebDavAutoSyncCoordinator {
    const val DEFAULT_DEBOUNCE_MS = 60_000L
    internal val RETRY_BACKOFF_DELAYS_MS = longArrayOf(120_000L, 300_000L, 900_000L)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val uploadMutex = Mutex()
    private val lock = Any()
    private var pendingJob: Job? = null
    private var activeNetworkCallback: ConnectivityManager.NetworkCallback? = null
    private var consecutiveFailures = 0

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

    fun onSyncConfigChanged(context: Context) {
        synchronized(lock) {
            pendingJob?.cancel()
            pendingJob = null
            consecutiveFailures = 0
        }
        lastSyncedDigest = ""
        unregisterWifiRetryCallback(context.applicationContext)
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

    private fun scheduleSync(
        context: Context,
        debounceMs: Long,
        ioDispatcher: CoroutineDispatcher,
        resetBackoff: Boolean = true
    ) {
        val app = context.applicationContext
        if (!WebDavSyncCredentialsStore.isAutoSyncWifiEnabledFast(app)) return
        val cfg = runCatching { WebDavSyncCredentialsStore.load(app) }.getOrNull() ?: return
        if (!isEligibleConfig(cfg)) return
        runCatching { WebDavSyncCredentialsStore.markPendingAutoSync(app, true) }
        synchronized(lock) {
            if (resetBackoff) consecutiveFailures = 0
            pendingJob?.cancel()
            pendingJob = scope.launch(ioDispatcher) {
                delay(debounceMs.coerceAtLeast(50L))
                runAutoSyncIfEligible(app, ioDispatcher = ioDispatcher)
            }
        }
    }

    internal suspend fun runAutoSyncIfEligible(
        context: Context,
        isUnmeteredWifiCheck: (Context) -> Boolean = ::isOnUnmeteredWifi,
        snapshotCapture: (Context, MinusOneRepository) -> DecodedNativeBackup = { ctx, repo ->
            NativeBackupStore(ctx, repo).capture()
        },
        uploader: suspend (
            Context,
            MinusOneRepository,
            WebDavSyncConfig,
            Pair<NativeBackupPayload, ByteArray>
        ) -> Result<WebDavUploadOutcome> = { ctx, repo, cfg, snap ->
            WebDavSyncClient.uploadEncryptedSnapshot(
                ctx, repo, cfg, forceOverwrite = false, preCapturedSnapshot = snap
            )
        },
        retryScheduler: ((Context, Long) -> Unit)? = null,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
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
        if (repo.state.value.editMode) {
            AppRuntimeLogStore.info(RuntimeLogCategory.WEBDAV, "AUTO_SYNC_DEFER", "正在编辑面板，待保存后再自动同步")
            "SKIP_EDITING"
        } else {
            runUploadPipelineSafely(app, repo, cfg, snapshotCapture, uploader, retryScheduler, ioDispatcher)
        }
    }

    @Suppress("LongParameterList")
    private suspend fun runUploadPipelineSafely(
        app: Context,
        repo: MinusOneRepository,
        cfg: WebDavSyncConfig,
        snapshotCapture: (Context, MinusOneRepository) -> DecodedNativeBackup,
        uploader: suspend (
            Context,
            MinusOneRepository,
            WebDavSyncConfig,
            Pair<NativeBackupPayload, ByteArray>
        ) -> Result<WebDavUploadOutcome>,
        retryScheduler: ((Context, Long) -> Unit)?,
        ioDispatcher: CoroutineDispatcher
    ): String {
        val capturedDigest = try {
            val captured = snapshotCapture(app, repo)
            val digest = computeSnapshotSyncDigest(captured)
            val storedDigest = lastSyncedDigest.ifBlank {
                runCatching { WebDavSyncCredentialsStore.loadLastAutoSyncDigest(app) }.getOrDefault("")
            }
            if (digest == storedDigest) {
                lastSyncedDigest = digest
                synchronized(lock) { consecutiveFailures = 0 }
                runCatching { WebDavSyncCredentialsStore.markPendingAutoSync(app, false) }
                unregisterWifiRetryCallback(app)
                return "SKIP_UNCHANGED"
            }
            val zipBytes = ByteArrayOutputStream().also { NativeBackupCodec.write(it, captured) }.toByteArray()
            digest to uploader(app, repo, cfg, captured.payload to zipBytes)
        } catch (c: CancellationException) {
            throw c
        } catch (e: IllegalArgumentException) {
            "" to Result.failure<WebDavUploadOutcome>(e)
        } catch (e: IllegalStateException) {
            "" to Result.failure<WebDavUploadOutcome>(e)
        } catch (e: IOException) {
            "" to Result.failure<WebDavUploadOutcome>(e)
        } catch (e: SerializationException) {
            "" to Result.failure<WebDavUploadOutcome>(e)
        } catch (e: SecurityException) {
            "" to Result.failure<WebDavUploadOutcome>(e)
        }
        return handleUploadResult(app, capturedDigest.first, capturedDigest.second, retryScheduler, ioDispatcher)
    }

    private fun handleUploadResult(
        app: Context,
        digest: String,
        res: Result<WebDavUploadOutcome>,
        retryScheduler: ((Context, Long) -> Unit)?,
        ioDispatcher: CoroutineDispatcher
    ): String = res.fold(
        onSuccess = { outcome ->
            synchronized(lock) { consecutiveFailures = 0 }
            when (outcome) {
                is WebDavUploadOutcome.Success -> {
                    lastSyncedDigest = digest
                    runCatching {
                        WebDavSyncCredentialsStore.saveLastAutoSyncDigest(app, digest)
                        WebDavSyncCredentialsStore.markPendingAutoSync(app, false)
                        WebDavSyncCredentialsStore.markConflictPending(app, false)
                    }
                    unregisterWifiRetryCallback(app)
                    AppRuntimeLogStore.info(RuntimeLogCategory.WEBDAV, "AUTO_SYNC_OK", "Wi-Fi 自动同步完成：${outcome.summary}")
                    "OK"
                }
                is WebDavUploadOutcome.Conflict -> {
                    runCatching {
                        WebDavSyncCredentialsStore.markPendingAutoSync(app, false)
                        WebDavSyncCredentialsStore.markConflictPending(app, true)
                    }
                    unregisterWifiRetryCallback(app)
                    AppRuntimeLogStore.warn(
                        RuntimeLogCategory.WEBDAV,
                        "AUTO_SYNC_CONFLICT",
                        "Wi-Fi 自动同步发现远端冲突，已保留本地未覆盖：${outcome.remoteValidator}"
                    )
                    "CONFLICT"
                }
            }
        },
        onFailure = { err ->
            val detail = err.message ?: err.javaClass.simpleName
            AppRuntimeLogStore.warn(RuntimeLogCategory.WEBDAV, "AUTO_SYNC_FAIL", "Wi-Fi 自动同步失败：$detail")
            val delayMs = if (isRetryableAutoSyncFailure(err)) {
                synchronized(lock) {
                    val idx = consecutiveFailures
                    if (idx < RETRY_BACKOFF_DELAYS_MS.size) {
                        consecutiveFailures = idx + 1
                        RETRY_BACKOFF_DELAYS_MS[idx]
                    } else null
                }
            } else null
            if (delayMs != null) {
                AppRuntimeLogStore.info(
                    RuntimeLogCategory.WEBDAV,
                    "AUTO_SYNC_RETRY",
                    "Wi-Fi 自动同步将在 ${delayMs / 1000}s 后重试"
                )
                retryScheduler?.invoke(app, delayMs) ?: scheduleSync(app, delayMs, ioDispatcher, resetBackoff = false)
            } else if (!isRetryableAutoSyncFailure(err)) {
                runCatching { WebDavSyncCredentialsStore.markPendingAutoSync(app, false) }
                unregisterWifiRetryCallback(app)
            }
            "FAILED"
        }
    )

    internal fun isRetryableAutoSyncFailure(err: Throwable): Boolean {
        if (err is IllegalArgumentException) return false
        val msg = err.message.orEmpty()
        return !msg.contains("HTTP 401") &&
            !msg.contains("HTTP 403") &&
            !msg.contains("认证失败") &&
            !msg.contains("加密口令")
    }

    internal fun computeSnapshotSyncDigest(backup: DecodedNativeBackup): String {
        val canonical = buildString {
            append(NativeBackupCodec.json.encodeToString(backup.payload.state)).append('\n')
            backup.payload.browserLibrary.entries.sortedBy { it.key }.forEach { (k, pref) ->
                append("L|").append(k).append('|').append(pref.type).append('|')
                    .append(pref.value).append('|').append(pref.values.joinToString(",")).append('\n')
            }
            backup.payload.browserSettings.entries.sortedBy { it.key }.forEach { (k, pref) ->
                append("S|").append(k).append('|').append(pref.type).append('|')
                    .append(pref.value).append('|').append(pref.values.joinToString(",")).append('\n')
            }
            backup.payload.assets.entries.sortedBy { it.key }.forEach { (k, v) ->
                append("A|").append(k).append("->").append(v).append('\n')
            }
            backup.payload.customCardPackages.entries.sortedBy { it.key }.forEach { (k, v) ->
                append("CP|").append(k).append("->").append(v).append('\n')
            }
            backup.payload.customCardStates.entries.sortedBy { it.key }.forEach { (id, st) ->
                val storageStr = st.storage.entries.sortedBy { it.key }.joinToString("&") { "${it.key}=${it.value}" }
                append("CS|").append(id).append('|').append(st.enabled).append('|')
                    .append(st.revokedPermissions.sorted().joinToString(",")).append('|').append(storageStr).append('\n')
            }
            backup.customCardArchives.entries.sortedBy { it.key }.forEach { (path, bytes) ->
                append("CA|").append(path).append("->").append(NativeBackupCodec.sha256(bytes)).append('\n')
            }
        }
        return NativeBackupCodec.sha256(canonical.toByteArray(Charsets.UTF_8))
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
            consecutiveFailures = 0
        }
        lastSyncedDigest = ""
    }
}
