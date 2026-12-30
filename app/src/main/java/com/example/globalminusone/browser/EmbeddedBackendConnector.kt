package com.example.globalminusone.browser

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.system.privilege.UserRootSession
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ipc.RootService
import rikka.shizuku.Shizuku
import java.io.Closeable
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.Consumer

internal data class EmbeddedBackendCleanupState(
    val retainedLease: EmbeddedBackendPool.Entry?,
    val mode: ChromeSurfaceView.Backend?,
    val connection: ServiceConnection?,
    val shizukuArgs: Shizuku.UserServiceArgs?
)

/**
 * Manages privileged backend connection & authorization lifecycle (Public / Shizuku / Root)
 * for [ChromeSurfaceView], including [EmbeddedBackendPool] lease acquisition/adoption,
 * permission & revocation listeners, and bounded connection timeouts.
 */
internal class EmbeddedBackendConnector(
    private val context: Context,
    private val main: Handler,
    private val ui: (() -> Unit) -> Unit,
    private val executor: () -> ExecutorService,
    private val generationProvider: () -> Long,
    private val rootAuthorizerProvider: () -> ChromeSurfaceView.RootAuthorizer?,
    private val onStatus: (String) -> Unit,
    private val onExternalAuthorization: (Boolean) -> Unit,
    private val onFail: (Long, Throwable) -> Unit,
    private val onSessionConnected: (token: Long, binder: IBinder, owner: EmbeddedBackendPool.Entry?, client: ChromeBridge.Client?) -> Unit
) {
    @Volatile var selected: ChromeSurfaceView.Backend? = null
        private set
    @Volatile private var rootEpoch: Long? = null
    var connecting: Boolean = false
        private set
    private var mayRequestAuthorization = true
    private var backendLease: EmbeddedBackendPool.Entry? = null
    private var connection: ServiceConnection? = null
    private var shizukuArgs: Shizuku.UserServiceArgs? = null
    private var permissionListener: Shizuku.OnRequestPermissionResultListener? = null
    private var shizukuDeath: Shizuku.OnBinderDeadListener? = null
    private var rootRevocation: Closeable? = null
    private var rootBindTask: Shell.Task? = null
    private var connectionTimeout: Runnable? = null

    fun select(mode: ChromeSurfaceView.Backend, allowAuthorization: Boolean) {
        selected = mode
        mayRequestAuthorization = allowAuthorization
    }

    fun leaseValid(token: Long): Boolean = token == generationProvider() && selected != null && when (selected) {
        ChromeSurfaceView.Backend.ROOT -> rootEpoch?.let(UserRootSession::isAuthorizationCurrent) == true
        ChromeSurfaceView.Backend.SHIZUKU ->
            runCatchingCancellable { Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }
                .getOrDefault(false)
        else -> true
    }

    fun connect(token: Long) {
        val mode = selected ?: return
        if (connecting) return
        connecting = true
        EmbeddedBackendPool.acquire(mode)?.let { cached ->
            backendLease = cached
            rootEpoch = cached.epoch
            if (mode == ChromeSurfaceView.Backend.ROOT) {
                rootRevocation = UserRootSession.registerRevocationListener {
                    onFail(token, SecurityException("Root会话已撤销，应用小窗已释放"))
                }
            }
            connectedSession(token, cached.factory)
            return
        }
        when (mode) {
            ChromeSurfaceView.Backend.PUBLIC ->
                onSessionConnected(token, ChromeBridge.Server(context.applicationContext, false), null, null)
            ChromeSurfaceView.Backend.SHIZUKU -> connectShizuku(token)
            ChromeSurfaceView.Backend.ROOT -> connectRoot(token)
        }
    }

    fun markConnected() {
        cancelConnectionTimeout()
        connecting = false
    }

    fun clearAndDetach(): EmbeddedBackendCleanupState {
        cancelConnectionTimeout()
        val state = EmbeddedBackendCleanupState(
            retainedLease = backendLease,
            mode = selected,
            connection = connection,
            shizukuArgs = shizukuArgs
        )
        backendLease = null
        selected = null
        connection = null
        shizukuArgs = null
        permissionListener?.let(Shizuku::removeRequestPermissionResultListener)
        permissionListener = null
        shizukuDeath?.let(Shizuku::removeBinderDeadListener)
        shizukuDeath = null
        runCatchingCancellable { rootRevocation?.close() }
        rootRevocation = null
        rootEpoch = null
        rootBindTask?.let { RootService.cancelBindTask(it) }
        rootBindTask = null
        connecting = false
        return state
    }

    private fun connectShizuku(token: Long) {
        if (!Shizuku.pingBinder()) {
            onFail(token, IllegalStateException("Shizuku服务未运行，请在Shizuku中启动后重试"))
            return
        }
        shizukuDeath = Shizuku.OnBinderDeadListener {
            onFail(token, IllegalStateException("Shizuku连接已断开"))
        }.also { Shizuku.addBinderDeadListener(it) }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            bindShizuku(token)
            return
        }
        if (!mayRequestAuthorization) {
            onFail(token, SecurityException("Shizuku授权已失效，请明确选择后重试"))
            return
        }
        val code = permissionCodes.incrementAndGet()
        permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == code) ui {
                if (token != generationProvider()) return@ui
                onExternalAuthorization(false)
                permissionListener?.let(Shizuku::removeRequestPermissionResultListener)
                permissionListener = null
                if (grantResult == PackageManager.PERMISSION_GRANTED) bindShizuku(token)
                else onFail(token, SecurityException("Shizuku授权已拒绝；没有启动Chrome"))
            }
        }.also { Shizuku.addRequestPermissionResultListener(it) }
        onStatus("等待您明确授予Shizuku权限…")
        onExternalAuthorization(true)
        runCatchingCancellable { Shizuku.requestPermission(code) }.onFailure { onFail(token, it) }
    }

    private fun connectRoot(token: Long) {
        val epoch = UserRootSession.authorizedEpoch()
        if (epoch != null) {
            bindRoot(token, epoch)
            return
        }
        if (!mayRequestAuthorization) {
            onFail(token, SecurityException("Root会话已失效，请明确选择后重试"))
            return
        }
        val authorizer = rootAuthorizerProvider()
        if (authorizer == null) {
            onFail(token, SecurityException("请先明确授予本次共享Root会话"))
            return
        }
        onStatus("等待您明确授予Root权限…")
        onExternalAuthorization(true)
        runCatchingCancellable {
            authorizer.requestAuthorization(Consumer { granted ->
                ui {
                    if (token != generationProvider()) return@ui
                    onExternalAuthorization(false)
                    val lease = UserRootSession.authorizedEpoch()
                    if (granted && lease != null) bindRoot(token, lease)
                    else onFail(token, SecurityException("Root未授权；没有启动Chrome"))
                }
            })
        }.onFailure { onFail(token, it) }
    }

    private fun bindShizuku(token: Long) {
        if (token != generationProvider()) return
        val args = Shizuku.UserServiceArgs(ComponentName(context.packageName, ShizukuChromeService::class.java.name))
            .daemon(false).tag("chrome-${UUID.randomUUID()}").processNameSuffix("chrome_surface").version(1)
        shizukuArgs = args
        val conn = newConnection(token, ChromeSurfaceView.Backend.SHIZUKU, args)
        connection = conn
        onStatus("连接Shizuku Chrome服务…")
        runCatchingCancellable { Shizuku.bindUserService(args, conn) }.onFailure { onFail(token, it) }
        bindTimeout(token)
    }

    private fun bindRoot(token: Long, epoch: Long) {
        if (token != generationProvider() || !UserRootSession.isAuthorizationCurrent(epoch)) {
            onFail(token, SecurityException("Root会话已失效"))
            return
        }
        rootEpoch = epoch
        rootRevocation = UserRootSession.registerRevocationListener {
            onFail(token, SecurityException("Root会话已撤销，Chrome容器已释放"))
        }
        if (!UserRootSession.isAuthorizationCurrent(epoch)) {
            onFail(token, SecurityException("Root会话已失效"))
            return
        }
        val retained = AtomicBoolean()
        val conn = newConnection(token, ChromeSurfaceView.Backend.ROOT, null, retained)
        connection = conn
        onStatus("连接已授权Root Chrome服务…")
        runCatchingCancellable {
            val task = RootService.bindOrTask(
                Intent().setComponent(ComponentName(context.packageName, "com.example.globalminusone.browser.RootChromeService")),
                Executor { action -> main.post(action) },
                conn
            )
            rootBindTask = task
            if (task != null) executeRootBindTask(token, task, retained)
        }.onFailure { onFail(token, it) }
        if (!UserRootSession.isAuthorizationCurrent(epoch)) {
            onFail(token, SecurityException("Root会话在连接期间结束"))
        }
        bindTimeout(token)
    }

    private fun executeRootBindTask(token: Long, task: Shell.Task, retained: AtomicBoolean) {
        executor().execute {
            runCatchingCancellable {
                val shell = Shell.getCachedShell()
                if (!leaseValid(token) || shell == null || !shell.isRoot) {
                    throw SecurityException("Root缓存会话已结束，请明确重新授权")
                }
                shell.execTask(task)
                if (!leaseValid(token) && !retained.get()) {
                    throw SecurityException("Root会话在启动期间结束")
                }
            }.onFailure {
                if (!retained.get()) RootService.cancelBindTask(task)
                onFail(token, it)
            }
        }
    }

    private fun cancelConnectionTimeout() {
        connectionTimeout?.let(main::removeCallbacks)
        connectionTimeout = null
    }

    private fun bindTimeout(token: Long) {
        if (token != generationProvider() || !connecting) return
        cancelConnectionTimeout()
        val timeout = Runnable {
            connectionTimeout = null
            if (token == generationProvider() && connecting) {
                onFail(token, IllegalStateException("Chrome服务连接超时"))
            }
        }
        connectionTimeout = timeout
        main.postDelayed(timeout, BIND_TIMEOUT_MS)
    }

    private fun newConnection(
        token: Long,
        mode: ChromeSurfaceView.Backend,
        args: Shizuku.UserServiceArgs?,
        retained: AtomicBoolean? = null
    ): ServiceConnection {
        val target = WeakReference(this)
        val handedToPool = AtomicBoolean(false)
        return object : ServiceConnection {
            @Suppress("TooGenericExceptionCaught")
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                val connector = target.get()
                if (connector == null) {
                    EmbeddedBackendPool.unbind(mode, this, args)
                    return
                }
                connector.ui {
                    if (handedToPool.get()) return@ui
                    if (token != connector.generationProvider() || !connector.leaseValid(token)) {
                        EmbeddedBackendPool.unbind(mode, this, args)
                        return@ui
                    }
                    try {
                        handedToPool.set(true)
                        val cached = EmbeddedBackendPool.adopt(mode, binder, this, args, connector.rootEpoch)
                        retained?.set(true)
                        connector.backendLease = cached
                        connector.connection = null
                        connector.shizukuArgs = null
                        connector.rootBindTask = null
                        connector.connectedSession(token, cached.factory)
                    } catch (error: Exception) {
                        connector.onFail(token, error)
                    }
                }
            }

            override fun onServiceDisconnected(name: ComponentName) {
                if (!handedToPool.get()) target.get()?.onFail(token, IllegalStateException("小窗服务已断开"))
            }

            override fun onBindingDied(name: ComponentName) {
                if (!handedToPool.get()) target.get()?.onFail(token, IllegalStateException("小窗服务绑定已失效"))
            }

            override fun onNullBinding(name: ComponentName) {
                if (!handedToPool.get()) target.get()?.onFail(token, IllegalStateException("小窗服务未提供有效连接"))
            }
        }
    }

    private fun connectedSession(token: Long, factory: ChromeBridge.Client) {
        val owner = backendLease ?: run {
            onFail(token, IllegalStateException("后端连接已结束"))
            return
        }
        executor().execute {
            if (!leaseValid(token)) return@execute
            runCatchingCancellable { factory.newSession() }.onSuccess { session ->
                ui { onSessionConnected(token, session.binder(), owner, session) }
            }.onFailure { onFail(token, it) }
        }
    }

    companion object {
        private const val BIND_TIMEOUT_MS = 10_000L
        private val permissionCodes = AtomicInteger(20400)
    }
}
