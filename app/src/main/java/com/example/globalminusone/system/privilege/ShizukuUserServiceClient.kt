package com.example.globalminusone.system.privilege

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.system.SystemDiagnostics
import com.example.globalminusone.system.monotonicSystemNowMs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume

/** Shared Shizuku permission checks and explicit authorization flow. */
internal object ShizukuPermissions {
    private val requestCodes = AtomicInteger(31000)

    fun isServiceAvailable(): Boolean =
        runCatchingCancellable { Shizuku.pingBinder() }.getOrDefault(false)

    fun isAuthorized(): Boolean = runCatchingCancellable {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    suspend fun requestAuthorization(timeoutMs: Long = 30_000L): Boolean = withContext(Dispatchers.Main.immediate) {
        requestAuthorizationWithBridge(isAuthorized = ::isAuthorized, isAvailable = ::isServiceAvailable) {
            val code = requestCodes.incrementAndGet()
            var listener: Shizuku.OnRequestPermissionResultListener? = null
            try {
                withTimeoutOrNull(timeoutMs) {
                    suspendCancellableCoroutine { continuation ->
                        listener = Shizuku.OnRequestPermissionResultListener { reqCode, result ->
                            if (reqCode == code && continuation.isActive) {
                                continuation.resume(result == PackageManager.PERMISSION_GRANTED)
                            }
                        }.also(Shizuku::addRequestPermissionResultListener)
                        runCatchingCancellable { Shizuku.requestPermission(code) }.onFailure { failure ->
                            SystemDiagnostics.warn(RuntimeLogCategory.PRIVILEGE, "SHIZUKU_PERM_REQ_FAIL", "请求 Shizuku 权限失败", failure)
                            if (continuation.isActive) continuation.resume(false)
                        }
                    }
                } == true
            } finally {
                listener?.let(Shizuku::removeRequestPermissionResultListener)
            }
        }
    }

    internal suspend fun requestAuthorizationWithBridge(
        isAuthorized: () -> Boolean,
        isAvailable: () -> Boolean,
        requestPrompt: suspend () -> Boolean
    ): Boolean {
        if (isAuthorized()) return true
        if (!isAvailable()) return false
        return ExternalAuthorizationGate.runWithPrompt(needsPrompt = true) {
            requestPrompt()
        }
    }
}

private fun buildUserServiceArgs(
    serviceClassName: String,
    tag: String,
    processSuffix: String,
    version: Int,
    pkg: String
): Shizuku.UserServiceArgs = Shizuku.UserServiceArgs(ComponentName(pkg, serviceClassName))
    .daemon(false)
    .tag(tag)
    .processNameSuffix(processSuffix)
    .version(version)

/**
 * Shared Shizuku UserService binder lifecycle manager with coalesced in-flight connect
 * and generation-isolated teardown so concurrent callers or single-caller cancellation
 * cannot unbind an active shared UserService.
 */
internal class ShizukuUserServiceClient(
    private val serviceClassName: String,
    private val tag: String,
    private val processSuffix: String,
    private val version: Int,
    private val connectTimeoutMs: Long = 10_000L,
    private val failureCooldownMs: Long = 0L,
    private val clockMs: () -> Long = { monotonicSystemNowMs() },
    private val bindAction: (String, ServiceConnection) -> Unit = { pkg, conn ->
        Shizuku.bindUserService(buildUserServiceArgs(serviceClassName, tag, processSuffix, version, pkg), conn)
    },
    private val unbindAction: (String, ServiceConnection) -> Unit = { pkg, conn ->
        runCatchingCancellable {
            Shizuku.unbindUserService(buildUserServiceArgs(serviceClassName, tag, processSuffix, version, pkg), conn, true)
        }
    },
    private val mainDispatcherProvider: () -> CoroutineContext = { Dispatchers.Main.immediate }
) {
    private val connectLock = Any()
    private val timeoutScope by lazy { CoroutineScope(SupervisorJob() + mainDispatcherProvider()) }
    private var generation: Long = 0L
    private var binder: IBinder? = null
    private var connection: ServiceConnection? = null
    private var boundPackage: String? = null
    private var inFlightConnect: CompletableDeferred<IBinder?>? = null
    private var inFlightTimeoutJob: Job? = null
    private var activeOneShotLeases: Int = 0
    private var persistentAttached: Boolean = false

    @Volatile
    private var lastFailureMs: Long = 0L

    fun peekLiveBinder(): IBinder? = synchronized(connectLock) {
        binder?.takeIf { it.isBinderAlive }
    }

    fun hasInFlightConnect(): Boolean = synchronized(connectLock) {
        inFlightConnect?.isCompleted == false
    }

    fun closeIfBinderMatches(expectedBinder: IBinder): Boolean {
        val oldConn: ServiceConnection?
        val oldPkg: String?
        synchronized(connectLock) {
            if (binder !== expectedBinder) return false
            generation++
            binder = null
            oldConn = connection
            oldPkg = boundPackage
            connection = null
        }
        if (oldConn != null && !oldPkg.isNullOrBlank()) {
            unbindAction(oldPkg, oldConn)
        }
        return true
    }

    fun clearCooldown() {
        lastFailureMs = 0L
    }

    suspend fun connect(context: Context): IBinder? = connectInternal(context, persistent = true)

    private suspend fun connectInternal(context: Context, persistent: Boolean): IBinder? {
        if (persistent) {
            synchronized(connectLock) { persistentAttached = true }
        }
        peekLiveBinder()?.let { return it }
        val appPkg = (context.applicationContext ?: context).packageName
        val (sharedDeferred, start) = prepareConnect(appPkg) ?: return null
        if (start != null) {
            launchBindForGeneration(appPkg, start, sharedDeferred)
        }
        return sharedDeferred.await()
    }

    private class PendingBindStart(
        val gen: Long,
        val conn: ServiceConnection,
        val staleConn: ServiceConnection?,
        val stalePkg: String?
    )

    private fun prepareConnect(appPkg: String): Pair<CompletableDeferred<IBinder?>, PendingBindStart?>? {
        synchronized(connectLock) {
            binder?.takeIf { it.isBinderAlive }?.let { live ->
                return CompletableDeferred<IBinder?>(live) to null
            }
            inFlightConnect?.takeUnless { it.isCompleted }?.let { inflight ->
                return inflight to null
            }
            if (failureCooldownMs > 0L) {
                val prev = lastFailureMs
                if (prev > 0L && clockMs() - prev < failureCooldownMs) return null
            }
            val staleConn = connection
            val stalePkg = boundPackage
            val gen = ++generation
            binder = null
            connection = null
            inFlightTimeoutJob?.cancel()
            inFlightTimeoutJob = null
            val deferred = CompletableDeferred<IBinder?>()
            val conn = createGenerationConnection(gen, appPkg, deferred)
            connection = conn
            boundPackage = appPkg
            inFlightConnect = deferred
            return deferred to PendingBindStart(gen, conn, staleConn, stalePkg)
        }
    }

    private fun unbindStaleSafely(start: PendingBindStart) {
        val staleConn = start.staleConn ?: return
        val stalePkg = start.stalePkg?.takeIf { it.isNotBlank() } ?: return
        runCatchingCancellable { unbindAction(stalePkg, staleConn) }.onFailure { err ->
            SystemDiagnostics.warn(
                RuntimeLogCategory.PRIVILEGE,
                "SHIZUKU_STALE_UNBIND_FAIL",
                "解绑旧 Shizuku UserService($tag) 失败",
                err
            )
        }
    }

    private fun armTimeoutForGeneration(start: PendingBindStart, deferred: CompletableDeferred<IBinder?>): Boolean {
        val timeoutJob = timeoutScope.launch {
            delay(connectTimeoutMs.coerceAtLeast(1L))
            SystemDiagnostics.warn(RuntimeLogCategory.PRIVILEGE, "SHIZUKU_BIND_TIMEOUT", "Shizuku UserService($tag) 绑定超时")
            failGeneration(start.gen, recordCooldown = true)
        }
        val active = synchronized(connectLock) {
            if (start.gen == generation && inFlightConnect === deferred) {
                inFlightTimeoutJob = timeoutJob
                true
            } else {
                false
            }
        }
        if (!active) timeoutJob.cancel()
        return active
    }

    private fun launchBindForGeneration(
        appPkg: String,
        start: PendingBindStart,
        deferred: CompletableDeferred<IBinder?>
    ) {
        timeoutScope.launch {
            var bindCompleted = false
            var cancelled = false
            try {
                unbindStaleSafely(start)
                if (!armTimeoutForGeneration(start, deferred)) {
                    bindCompleted = true
                    return@launch
                }
                runCatchingCancellable { bindAction(appPkg, start.conn) }.onFailure { err ->
                    SystemDiagnostics.warn(RuntimeLogCategory.PRIVILEGE, "SHIZUKU_BIND_FAIL", "Shizuku UserService($tag) 绑定失败", err)
                    failGeneration(start.gen, recordCooldown = true)
                }
                bindCompleted = true
            } catch (c: CancellationException) {
                cancelled = true
                throw c
            } finally {
                // Ensure fatal Error or CancellationException from bind/unbind never leaves inFlightConnect wedged.
                if (!bindCompleted && !deferred.isCompleted) {
                    failGeneration(start.gen, recordCooldown = !cancelled)
                }
            }
        }
    }

    private fun createGenerationConnection(
        gen: Long,
        appPkg: String,
        deferred: CompletableDeferred<IBinder?>
    ): ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            var accept = false
            var timeoutToCancel: Job? = null
            synchronized(connectLock) {
                if (gen == generation && connection === this) {
                    binder = service
                    lastFailureMs = 0L
                    if (inFlightConnect === deferred) inFlightConnect = null
                    timeoutToCancel = inFlightTimeoutJob
                    inFlightTimeoutJob = null
                    accept = true
                }
            }
            timeoutToCancel?.cancel()
            if (accept) {
                deferred.complete(service)
            } else {
                unbindAction(appPkg, this)
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            failGeneration(gen, expectedConn = this, recordCooldown = false, unbindRemote = false)
        }

        override fun onNullBinding(name: ComponentName) {
            SystemDiagnostics.warn(RuntimeLogCategory.PRIVILEGE, "SHIZUKU_NULL_BINDING", "Shizuku UserService($tag) 返回空绑定")
            failGeneration(gen, expectedConn = this, recordCooldown = true, unbindRemote = true)
        }

        override fun onBindingDied(name: ComponentName) {
            SystemDiagnostics.warn(RuntimeLogCategory.PRIVILEGE, "SHIZUKU_BINDING_DIED", "Shizuku UserService($tag) 绑定断开")
            failGeneration(gen, expectedConn = this, recordCooldown = false, unbindRemote = false)
        }
    }

    private fun failGeneration(
        gen: Long,
        expectedConn: ServiceConnection? = null,
        recordCooldown: Boolean,
        unbindRemote: Boolean = true
    ) {
        val oldConn: ServiceConnection?
        val oldPkg: String?
        val pending: CompletableDeferred<IBinder?>?
        val timeoutJob: Job?
        synchronized(connectLock) {
            if (gen != generation) return
            if (expectedConn != null && connection !== expectedConn) return
            if (recordCooldown && failureCooldownMs > 0L) lastFailureMs = clockMs()
            generation++
            binder = null
            oldConn = connection
            oldPkg = boundPackage
            pending = inFlightConnect
            timeoutJob = inFlightTimeoutJob
            connection = null
            inFlightConnect = null
            inFlightTimeoutJob = null
        }
        timeoutJob?.cancel()
        pending?.complete(null)
        if (unbindRemote && oldConn != null && !oldPkg.isNullOrBlank()) {
            unbindAction(oldPkg, oldConn)
        }
    }

    fun close() {
        val oldConn: ServiceConnection?
        val oldPkg: String?
        val pending: CompletableDeferred<IBinder?>?
        val timeoutJob: Job?
        synchronized(connectLock) {
            generation++
            persistentAttached = false
            binder = null
            oldConn = connection
            oldPkg = boundPackage
            pending = inFlightConnect
            timeoutJob = inFlightTimeoutJob
            connection = null
            inFlightConnect = null
            inFlightTimeoutJob = null
        }
        timeoutJob?.cancel()
        pending?.complete(null)
        if (oldConn != null && !oldPkg.isNullOrBlank()) {
            unbindAction(oldPkg, oldConn)
        }
    }

    suspend fun <T> withOneShotBinder(context: Context, block: suspend (IBinder?) -> T): T {
        synchronized(connectLock) { activeOneShotLeases++ }
        var remote: IBinder? = null
        return try {
            remote = connectInternal(context, persistent = false)
            block(remote)
        } finally {
            var oldConn: ServiceConnection? = null
            var oldPkg: String? = null
            var pending: CompletableDeferred<IBinder?>? = null
            var timeoutJob: Job? = null
            synchronized(connectLock) {
                activeOneShotLeases = (activeOneShotLeases - 1).coerceAtLeast(0)
                val bound = remote
                val canTeardown = activeOneShotLeases == 0 && !persistentAttached &&
                    (bound == null || binder === bound)
                if (canTeardown) {
                    generation++
                    binder = null
                    oldConn = connection
                    oldPkg = boundPackage
                    pending = inFlightConnect
                    timeoutJob = inFlightTimeoutJob
                    connection = null
                    inFlightConnect = null
                    inFlightTimeoutJob = null
                }
            }
            timeoutJob?.cancel()
            pending?.complete(null)
            val conn = oldConn
            val pkg = oldPkg
            if (conn != null && !pkg.isNullOrBlank()) {
                unbindAction(pkg, conn)
            }
        }
    }
}
