package com.example.globalminusone.data.backup

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.core.result.AppErrorKind
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.diagnostics.AppRuntimeLogStore
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import java.io.ByteArrayOutputStream
import java.io.IOException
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
    const val STORAGE_DEBOUNCE_MS = 300_000L
    internal val RETRY_BACKOFF_DELAYS_MS = longArrayOf(120_000L, 300_000L, 900_000L)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val uploadMutex = Mutex()
    private val lock = Any()
    private var pendingJob: Job? = null
    private var activeNetworkCallback: ConnectivityManager.NetworkCallback? = null
    private var consecutiveFailures = 0
    private var syncInFlight = false
    private var requestedSeq = 0L
    private var followUpDebounceMs: Long? = null
    private var followUpGeneration = 0L
    private var lastSyncedDigest: String = ""
    private var lastSyncedDigestGeneration: Long = -1L

    internal fun commitSyncedDigestIfCurrent(
        digest: String,
        expectedGeneration: Long,
        currentGeneration: Long = WebDavSyncCredentialsStore.currentConfigGeneration
    ): Boolean = synchronized(lock) {
        if (expectedGeneration != currentGeneration || expectedGeneration < lastSyncedDigestGeneration) {
            false
        } else {
            lastSyncedDigest = digest
            lastSyncedDigestGeneration = expectedGeneration
            true
        }
    }

    internal fun peekCachedSyncedDigest(expectedGeneration: Long): String = synchronized(lock) {
        if (lastSyncedDigestGeneration == expectedGeneration) lastSyncedDigest else ""
    }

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
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        replacePending: Boolean = true
    ) {
        scheduleSync(context, debounceMs, ioDispatcher, replacePending = replacePending)
    }

    fun onSyncConfigChanged(context: Context) {
        synchronized(lock) {
            pendingJob?.cancel()
            pendingJob = null
            consecutiveFailures = 0
            followUpDebounceMs = null
            lastSyncedDigest = ""
            lastSyncedDigestGeneration = -1L
        }
        unregisterWifiRetryCallback(context.applicationContext)
    }

    fun reconcilePendingOnStartup(
        context: Context,
        debounceMs: Long = 4_000L,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) {
        val app = context.applicationContext
        if (!WebDavSyncCredentialsStore.isAutoSyncEligibleFast(app)) return
        if (!WebDavSyncCredentialsStore.isPendingAutoSync(app)) return
        scheduleSync(app, debounceMs = debounceMs, ioDispatcher = ioDispatcher, replacePending = false)
    }

    private fun scheduleSync(
        context: Context,
        debounceMs: Long,
        ioDispatcher: CoroutineDispatcher,
        resetBackoff: Boolean = true,
        replacePending: Boolean = true
    ) {
        val app = context.applicationContext
        if (!WebDavSyncCredentialsStore.isAutoSyncEligibleFast(app)) return
        runCatching { WebDavSyncCredentialsStore.markPendingAutoSync(app, true) }
        synchronized(lock) {
            requestedSeq++
            if (resetBackoff) consecutiveFailures = 0
            if (syncInFlight) {
                followUpDebounceMs = followUpDebounceMs?.let { minOf(it, debounceMs) } ?: debounceMs
                followUpGeneration = WebDavSyncCredentialsStore.currentConfigGeneration
                return
            }
            if (!replacePending && pendingJob?.isActive == true) return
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
            NativeBackupStore(ctx, repo).captureStrictForSync()
        },
        uploader: (suspend (
            Context,
            MinusOneRepository,
            WebDavSyncConfig,
            Pair<NativeBackupPayload, ByteArray>
        ) -> Result<WebDavUploadOutcome>)? = null,
        retryScheduler: ((Context, Long) -> Unit)? = null,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        configLoader: (Context) -> VersionedWebDavConfig = WebDavSyncCredentialsStore::loadVersioned,
        repositoryProvider: (Context) -> MinusOneRepository = MinusOneRepository::getInstance
    ): String = uploadMutex.withLock {
        val app = context.applicationContext
        val versioned = configLoader(app)
        val startGen = versioned.generation
        val cfg = versioned.config
        val batchSeq = synchronized(lock) {
            syncInFlight = true
            followUpDebounceMs = null
            requestedSeq
        }
        var outcome = ""
        try {
            val repo = if (isEligibleConfig(cfg) && isUnmeteredWifiCheck(app)) repositoryProvider(app) else null
            outcome = when {
                !isEligibleConfig(cfg) -> {
                    unregisterWifiRetryCallback(app)
                    "SKIP_DISABLED"
                }
                repo == null -> {
                    registerWifiRetryCallbackIfNeeded(app)
                    AppRuntimeLogStore.info(RuntimeLogCategory.WEBDAV, "AUTO_SYNC_DEFER", "当前非不计费 Wi-Fi，已登记恢复后自动补传")
                    "SKIP_NETWORK"
                }
                repo.state.value.editMode -> {
                    AppRuntimeLogStore.info(RuntimeLogCategory.WEBDAV, "AUTO_SYNC_DEFER", "正在编辑面板，待保存后再自动同步")
                    "SKIP_EDITING"
                }
                else -> runUploadPipelineSafely(
                    app, repo, cfg, startGen, batchSeq, snapshotCapture, uploader, retryScheduler, ioDispatcher
                )
            }
            return@withLock outcome
        } finally {
            val (nextMs, nextGen) = synchronized(lock) {
                syncInFlight = false
                (followUpDebounceMs to followUpGeneration).also { followUpDebounceMs = null }
            }
            val genMatches = nextGen == WebDavSyncCredentialsStore.currentConfigGeneration
            val allowFollowUp = nextMs != null && genMatches &&
                (outcome !in setOf("", "SKIP_DISABLED") || nextGen != startGen)
            if (allowFollowUp && nextMs != null) {
                scheduleSync(app, nextMs, ioDispatcher, resetBackoff = false, replacePending = true)
            }
        }
    }

    private suspend fun runUploadPipelineSafely(
        app: Context,
        repo: MinusOneRepository,
        cfg: WebDavSyncConfig,
        startGen: Long,
        batchSeq: Long,
        snapshotCapture: (Context, MinusOneRepository) -> DecodedNativeBackup,
        uploader: (suspend (
            Context,
            MinusOneRepository,
            WebDavSyncConfig,
            Pair<NativeBackupPayload, ByteArray>
        ) -> Result<WebDavUploadOutcome>)?,
        retryScheduler: ((Context, Long) -> Unit)?,
        ioDispatcher: CoroutineDispatcher
    ): String {
        val capturedDigest = runCatchingCancellable {
            val captured = snapshotCapture(app, repo)
            findBlockingIncompleteSyncReason(captured)?.let { reason ->
                throw IllegalStateException("自动同步已中止，快照不完整：$reason")
            }
            val digest = computeSnapshotSyncDigest(captured)
            if (isSnapshotUnchanged(app, digest, startGen)) {
                return finishUnchangedSnapshot(app, digest, startGen, batchSeq)
            }
            val zipBytes = ByteArrayOutputStream().also { NativeBackupCodec.write(it, captured) }.toByteArray()
            if (WebDavSyncCredentialsStore.currentConfigGeneration != startGen) return "STALE_CONFIG"
            val outcome = executeSnapshotUpload(app, repo, cfg, startGen, captured.payload to zipBytes, uploader)
            digest to outcome
        }.getOrElse { err ->
            if (!isHandledAutoSyncFailure(err)) throw err
            "" to Result.failure<WebDavUploadOutcome>(err)
        }
        return handleUploadResult(
            app, capturedDigest.first, startGen, batchSeq, capturedDigest.second, retryScheduler, ioDispatcher
        )
    }

    private fun isSnapshotUnchanged(app: Context, digest: String, startGen: Long): Boolean {
        val storedDigest = peekCachedSyncedDigest(startGen).ifBlank {
            runCatchingCancellable { WebDavSyncCredentialsStore.loadLastAutoSyncDigest(app) }
                .onFailure { err ->
                    AppRuntimeLogStore.warn(
                        RuntimeLogCategory.WEBDAV,
                        "AUTO_SYNC_DIGEST_READ_WARN",
                        "读取上次自动同步摘要失败：${err.message ?: err.javaClass.simpleName}"
                    )
                }
                .getOrDefault("")
        }
        return digest == storedDigest
    }

    private fun finishUnchangedSnapshot(app: Context, digest: String, startGen: Long, batchSeq: Long): String {
        if (!commitSyncedDigestIfCurrent(digest, startGen)) return "STALE_CONFIG"
        val noNewWrites = synchronized(lock) {
            consecutiveFailures = 0
            followUpDebounceMs == null && requestedSeq == batchSeq
        }
        if (noNewWrites) {
            runCatchingCancellable { WebDavSyncCredentialsStore.markPendingAutoSync(app, false, startGen) }
                .onFailure { err ->
                    AppRuntimeLogStore.warn(
                        RuntimeLogCategory.WEBDAV,
                        "AUTO_SYNC_PENDING_CLEAR_WARN",
                        "清理待同步标记失败：${err.message ?: err.javaClass.simpleName}"
                    )
                }
        }
        unregisterWifiRetryCallback(app)
        return "SKIP_UNCHANGED"
    }

    private suspend fun executeSnapshotUpload(
        app: Context,
        repo: MinusOneRepository,
        cfg: WebDavSyncConfig,
        startGen: Long,
        payloadAndZip: Pair<NativeBackupPayload, ByteArray>,
        uploader: (suspend (
            Context,
            MinusOneRepository,
            WebDavSyncConfig,
            Pair<NativeBackupPayload, ByteArray>
        ) -> Result<WebDavUploadOutcome>)?
    ): Result<WebDavUploadOutcome> = if (uploader != null) {
        uploader(app, repo, cfg, payloadAndZip)
    } else {
        WebDavSyncClient.uploadEncryptedSnapshot(
            app, repo, cfg, forceOverwrite = false,
            preCapturedSnapshot = payloadAndZip, expectedGeneration = startGen
        )
    }

    private fun isHandledAutoSyncFailure(err: Throwable): Boolean =
        err is IllegalArgumentException ||
            err is IllegalStateException ||
            err is IOException ||
            err is SerializationException ||
            err is SecurityException

    private fun handleUploadResult(
        app: Context,
        digest: String,
        startGen: Long,
        batchSeq: Long,
        res: Result<WebDavUploadOutcome>,
        retryScheduler: ((Context, Long) -> Unit)?,
        ioDispatcher: CoroutineDispatcher
    ): String = res.fold(
        onSuccess = { outcome -> handleUploadSuccess(app, digest, startGen, batchSeq, outcome) },
        onFailure = { err -> handleUploadFailure(app, startGen, err, retryScheduler, ioDispatcher) }
    )

    private fun handleUploadSuccess(
        app: Context,
        digest: String,
        startGen: Long,
        batchSeq: Long,
        outcome: WebDavUploadOutcome
    ): String {
        if (WebDavSyncCredentialsStore.currentConfigGeneration != startGen || outcome is WebDavUploadOutcome.StaleConfig) {
            return "STALE_CONFIG"
        }
        val noNewWrites = synchronized(lock) {
            consecutiveFailures = 0
            followUpDebounceMs == null && requestedSeq == batchSeq
        }
        if (noNewWrites) runCatching { WebDavSyncCredentialsStore.markPendingAutoSync(app, false, startGen) }
        unregisterWifiRetryCallback(app)
        return when (outcome) {
            is WebDavUploadOutcome.Success -> {
                if (!commitSyncedDigestIfCurrent(digest, startGen)) return "STALE_CONFIG"
                runCatching {
                    WebDavSyncCredentialsStore.saveLastAutoSyncDigest(app, digest, startGen)
                    WebDavSyncCredentialsStore.markConflictPending(app, false, startGen)
                }
                AppRuntimeLogStore.info(RuntimeLogCategory.WEBDAV, "AUTO_SYNC_OK", "Wi-Fi 自动同步完成：${outcome.summary}")
                "OK"
            }
            is WebDavUploadOutcome.Conflict -> {
                runCatching { WebDavSyncCredentialsStore.markConflictPending(app, true, startGen) }
                AppRuntimeLogStore.warn(
                    RuntimeLogCategory.WEBDAV,
                    "AUTO_SYNC_CONFLICT",
                    "Wi-Fi 自动同步发现远端冲突，已保留本地未覆盖：${outcome.remoteValidator}"
                )
                "CONFLICT"
            }
            is WebDavUploadOutcome.StaleConfig -> "STALE_CONFIG"
        }
    }

    private fun handleUploadFailure(
        app: Context,
        startGen: Long,
        err: Throwable,
        retryScheduler: ((Context, Long) -> Unit)?,
        ioDispatcher: CoroutineDispatcher
    ): String {
        if (WebDavSyncCredentialsStore.currentConfigGeneration != startGen) return "STALE_CONFIG"
        val detail = err.message ?: err.javaClass.simpleName
        AppRuntimeLogStore.warn(RuntimeLogCategory.WEBDAV, "AUTO_SYNC_FAIL", "Wi-Fi 自动同步失败：$detail")
        val retryable = isRetryableAutoSyncFailure(err)
        val delayMs = if (!retryable) null else synchronized(lock) {
            RETRY_BACKOFF_DELAYS_MS.getOrNull(consecutiveFailures)?.also { consecutiveFailures += 1 }
        }
        if (delayMs != null) {
            AppRuntimeLogStore.info(RuntimeLogCategory.WEBDAV, "AUTO_SYNC_RETRY", "Wi-Fi 自动同步将在 ${delayMs / 1000}s 后重试")
            retryScheduler?.invoke(app, delayMs) ?: scheduleSync(app, delayMs, ioDispatcher, resetBackoff = false)
        } else if (!retryable) {
            runCatching { WebDavSyncCredentialsStore.markPendingAutoSync(app, false, startGen) }
            unregisterWifiRetryCallback(app)
        }
        return "FAILED"
    }

    internal fun isRetryableAutoSyncFailure(err: Throwable): Boolean {
        val httpErr = findCauseInChain(err) { it is WebDavHttpException } as? WebDavHttpException
        if (httpErr != null) {
            return httpErr.statusCode == 408 || httpErr.statusCode == 429 || httpErr.statusCode in 500..599
        }
        val kind = CloudSyncErrorClassifier.classify(err)
        if (kind == AppErrorKind.AUTH || kind == AppErrorKind.CONFLICT || kind == AppErrorKind.VALIDATION) {
            return false
        }
        if (findCauseInChain(err) { it.message.orEmpty().contains("加密口令", ignoreCase = true) } != null) {
            return false
        }
        return true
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
                append("A|").append(k.length).append(':').append(k).append("->").append(v).append('\n')
            }
            backup.assets.entries.sortedBy { it.key }.forEach { (path, bytes) ->
                append("AB|").append(path.length).append(':').append(path).append("->")
                    .append(NativeBackupCodec.sha256(bytes)).append('\n')
            }
            backup.payload.customCardPackages.entries.sortedBy { it.key }.forEach { (k, v) ->
                append("CP|").append(k).append("->").append(v).append('\n')
            }
            backup.payload.customCardStates.entries.sortedBy { it.key }.forEach { (id, st) ->
                val storageStr = st.storage.entries.sortedBy { it.key }
                    .joinToString("&") { (k, v) -> "${k.length}:$k=${v.length}:$v" }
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
            syncInFlight = false
            followUpDebounceMs = null
            requestedSeq = 0L
            lastSyncedDigest = ""
            lastSyncedDigestGeneration = -1L
        }
    }
}
