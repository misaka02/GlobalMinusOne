package com.example.globalminusone.system.media

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.core.ports.ActivityEntryRequestsOwner
import com.example.globalminusone.data.diagnostics.RuntimeLogCategory
import com.example.globalminusone.data.storage.AppPrefs
import com.example.globalminusone.system.SystemDiagnostics
import com.example.globalminusone.system.privilege.PrivilegeAction
import com.example.globalminusone.system.privilege.ShizukuRadioSession
import com.example.globalminusone.system.privilege.UserRootSession
import com.example.globalminusone.system.panelVisibilityRequests

class RadioController(context: Context) {
    enum class Backend { PUBLIC, SHIZUKU, ROOT }
    private val app = context.applicationContext
    private val preferences = AppPrefs.open(app, AppPrefs.RADIO_CONTROL)
    private val selectedBackend = MutableStateFlow(runCatchingCancellable {
        Backend.valueOf(preferences.getString("backend", Backend.PUBLIC.name) ?: Backend.PUBLIC.name)
    }.getOrDefault(Backend.PUBLIC))
    val backend = selectedBackend.asStateFlow()
    private val shizuku = ShizukuRadioSession(app)
    private val backendEpoch = java.util.concurrent.atomic.AtomicLong(0L)
    fun selectBackend(value: Backend) {
        backendEpoch.incrementAndGet()
        cancelBluetoothObservationRefresh()
        selectedBackend.value = value
        preferences.edit().putString("backend", value.name).apply()
        if (value != Backend.SHIZUKU) shizuku.close()
    }
    fun hasShizukuAuthorization() = shizuku.authorized()
    suspend fun requestShizukuAuthorization() = shizuku.requestAuthorization()
    private val wifiManager = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val wifiMutable = MutableStateFlow(RadioState.Unknown)
    private val bluetoothMutable = MutableStateFlow(RadioState.Unknown)
    val wifi = wifiMutable.asStateFlow()
    val bluetooth = bluetoothMutable.asStateFlow()
    private val operation = Mutex()
    private var observers = 0
    private var wifiReceiverRegistered = false
    private var btReceiverRegistered = false
    private val observationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val rootCommandScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var bluetoothRefreshJob: Job? = null
    private var bluetoothRefreshPending = false
    private val wifiReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { refreshWifi() }
    }
    private val btReceiver = object : BroadcastReceiver() {
        // Bluetooth APEX (UID 1002) runs out-of-process from system_server; ignore extras and re-query adapter state.
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == BluetoothAdapter.ACTION_STATE_CHANGED) refreshBluetoothPublic()
        }
    }
    private fun supported(kind: RadioKind) = app.packageManager.hasSystemFeature(
        if (kind == RadioKind.WIFI) PackageManager.FEATURE_WIFI else PackageManager.FEATURE_BLUETOOTH)
    internal val receiversHealthy: Boolean
        get() = (!supported(RadioKind.WIFI) || wifiReceiverRegistered) &&
            (!supported(RadioKind.BLUETOOTH) || btReceiverRegistered)
    private fun ensureReceiversRegistered() {
        if (supported(RadioKind.WIFI) && !wifiReceiverRegistered) {
            wifiReceiverRegistered = runCatchingCancellable {
                ContextCompat.registerReceiver(
                    app, wifiReceiver, IntentFilter(WifiManager.WIFI_STATE_CHANGED_ACTION),
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
                true
            }.onFailure {
                SystemDiagnostics.warn(RuntimeLogCategory.PRIVILEGE, "WIFI_RECEIVER_REG_FAIL", "Wi-Fi 状态广播注册失败", it)
            }.getOrDefault(false)
        }
        if (supported(RadioKind.BLUETOOTH) && !btReceiverRegistered) {
            btReceiverRegistered = runCatchingCancellable {
                ContextCompat.registerReceiver(
                    app, btReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
                    ContextCompat.RECEIVER_EXPORTED
                )
                true
            }.onFailure {
                SystemDiagnostics.warn(RuntimeLogCategory.PRIVILEGE, "BT_RECEIVER_REG_FAIL", "蓝牙状态广播注册失败", it)
            }.getOrDefault(false)
        }
    }
    fun startObserving() {
        observers++
        ensureReceiversRegistered()
        refreshWifi(); refreshBluetoothPublic()
    }
    fun stopObserving() {
        if (observers > 0 && --observers == 0) {
            cancelBluetoothObservationRefresh()
            unregisterReceivers()
        }
    }
    private fun unregisterReceivers() {
        if (wifiReceiverRegistered) {
            wifiReceiverRegistered = false
            runCatchingCancellable { app.unregisterReceiver(wifiReceiver) }
        }
        if (btReceiverRegistered) {
            btReceiverRegistered = false
            runCatchingCancellable { app.unregisterReceiver(btReceiver) }
        }
    }
    fun release() {
        cancelBluetoothObservationRefresh()
        observationScope.cancel()
        rootCommandScope.cancel()
        unregisterReceivers()
        observers = 0; shizuku.close()
    }
    private fun refreshWifi(commit: Boolean = true): RadioState {
        val state = if (!supported(RadioKind.WIFI)) RadioState.Unsupported else runCatchingCancellable {
            when (wifiManager?.wifiState) {
                WifiManager.WIFI_STATE_ENABLED -> RadioState.On
                WifiManager.WIFI_STATE_DISABLED -> RadioState.Off
                WifiManager.WIFI_STATE_ENABLING -> RadioState.TurningOn
                WifiManager.WIFI_STATE_DISABLING -> RadioState.TurningOff
                else -> RadioState.Unknown
            }
        }.getOrDefault(RadioState.Unknown)
        if (commit) wifiMutable.value = state
        return state
    }
    @Suppress("MissingPermission")
    private fun readBluetoothPublic(): RadioState {
        if (!supported(RadioKind.BLUETOOTH)) return RadioState.Unsupported
        if (Build.VERSION.SDK_INT >= 31 && ContextCompat.checkSelfPermission(app, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return RadioState.Unknown
        return runCatchingCancellable {
            when ((app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.state) {
                BluetoothAdapter.STATE_ON -> RadioState.On
                BluetoothAdapter.STATE_OFF -> RadioState.Off
                BluetoothAdapter.STATE_TURNING_ON -> RadioState.TurningOn
                BluetoothAdapter.STATE_TURNING_OFF -> RadioState.TurningOff
                else -> RadioState.Unknown
            }
        }.getOrDefault(RadioState.Unknown)
    }
    private fun refreshBluetoothPublic() {
        val state = readBluetoothPublic()
        // Without CONNECT, a broadcast/public read supplies no new state. Keep the
        // privileged observation until refresh() can query the selected backend again.
        val lacksConnect = Build.VERSION.SDK_INT >= 31 &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        if (state != RadioState.Unknown || !lacksConnect || backend.value == Backend.PUBLIC) bluetoothMutable.value = state
        else requestBluetoothObservationRefresh()
    }
    private fun canRefreshBluetoothObservation() = observers > 0 && when (backend.value) {
        Backend.SHIZUKU -> shizuku.authorized()
        Backend.ROOT -> UserRootSession.authorizedEpoch() != null
        Backend.PUBLIC -> false
    }
    private fun requestBluetoothObservationRefresh() {
        if (!canRefreshBluetoothObservation()) return
        bluetoothRefreshPending = true
        if (bluetoothRefreshJob?.isActive == true) return
        bluetoothRefreshJob = observationScope.launch {
            do {
                bluetoothRefreshPending = false
                refresh(RadioKind.BLUETOOTH)
            } while (bluetoothRefreshPending && canRefreshBluetoothObservation())
        }
    }
    private fun cancelBluetoothObservationRefresh() {
        bluetoothRefreshPending = false
        bluetoothRefreshJob?.cancel()
        bluetoothRefreshJob = null
    }
    suspend fun refresh(
        kind: RadioKind,
        route: Backend = backend.value,
        expectedEpoch: Long = backendEpoch.get()
    ): RadioState {
        if (!supported(kind)) return RadioState.Unsupported.also { update(kind, it) }
        if (observers > 0) ensureReceiversRegistered()
        var state = if (kind == RadioKind.WIFI) refreshWifi(commit = false) else readBluetoothPublic()
        val action = if (kind == RadioKind.WIFI) PrivilegeAction.WIFI_STATE else PrivilegeAction.BLUETOOTH_STATE
        val routeAuthorized = when (route) {
            Backend.SHIZUKU -> shizuku.authorized()
            Backend.ROOT -> UserRootSession.authorizedEpoch() != null
            Backend.PUBLIC -> false
        }
        if (state == RadioState.Unknown && routeAuthorized) {
            val result = command(action, route = route)
            if (result.first == 0) state = parseRadioShellState(kind, result.second)
        }
        return if (shouldCommitRadioRefresh(expectedEpoch, backendEpoch.get())) {
            state.also { update(kind, it) }
        } else {
            if (kind == RadioKind.WIFI) wifiMutable.value else bluetoothMutable.value
        }
    }
    private fun update(kind: RadioKind, state: RadioState) { if (kind == RadioKind.WIFI) wifiMutable.value = state else bluetoothMutable.value = state }
    private suspend fun command(action: PrivilegeAction, route: Backend = backend.value): Pair<Int, String> =
        runCatchingCancellable {
            when (route) {
                Backend.SHIZUKU -> shizuku.run(action)
                // A UI cancellation stops awaiting and releases RadioController's mutex immediately
                // without cancelling the shared authorized broker (which has its own 8s server watchdog).
                Backend.ROOT -> {
                    executeDetachedRootAction(rootCommandScope) {
                        UserRootSession.runPrivilegeAction(action)
                    }.let { (if (it.succeeded) 0 else -1) to if (it.succeeded) it.stdout else it.reason }
                }
                Backend.PUBLIC -> -1 to "系统控制不执行特权命令"
            }
        }.getOrElse { error ->
            SystemDiagnostics.warn(RuntimeLogCategory.PRIVILEGE, "RADIO_CMD_FAIL", "无线开关特权命令($route/$action)失败", error)
            -1 to (error.message ?: "控制服务不可用")
        }

    @Suppress("DEPRECATION", "MissingPermission")
    private fun publicCommand(kind: RadioKind, enabled: Boolean): Boolean = runCatchingCancellable {
        if (!supportsPublicRadioToggle(kind, Build.VERSION.SDK_INT,
                Build.VERSION.SDK_INT < 31 || ContextCompat.checkSelfPermission(app, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED)) return@runCatchingCancellable false
        when {
            kind == RadioKind.WIFI -> wifiManager?.setWifiEnabled(enabled) == true
            kind == RadioKind.BLUETOOTH -> (app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.let { if (enabled) it.enable() else it.disable() } == true
            else -> false
        }
    }.getOrDefault(false)

    suspend fun setEnabled(kind: RadioKind, enabled: Boolean): RadioControlResult = operation.withLock {
        val route = backend.value
        val expectedEpoch = backendEpoch.get()
        if (!supported(kind)) return@withLock RadioControlResult(false, "设备没有此控制能力")
        if (route == Backend.ROOT && UserRootSession.authorizedEpoch() == null)
            return@withLock RadioControlResult(false, "请先主动授权本次Root会话")
        if (route == Backend.SHIZUKU && !shizuku.authorized())
            return@withLock RadioControlResult(false, "请先明确授权 Shizuku；未请求 Root")
        if (route == Backend.PUBLIC && kind == RadioKind.BLUETOOTH && Build.VERSION.SDK_INT >= 31 &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            app.panelVisibilityRequests().close(app)
            val requested = (app as? ActivityEntryRequestsOwner)?.activityEntryRequests?.requestBluetoothPermission() == true
            return@withLock RadioControlResult(false, if (requested) "请先允许附近设备权限以读取蓝牙状态" else "请在应用设置授予附近设备权限")
        }
        if (route == Backend.PUBLIC && !publicCommand(kind, enabled)) {
            return@withLock RadioControlResult(
                false,
                if (openOfficialControl(kind, wantEnable = enabled)) {
                    if (kind == RadioKind.BLUETOOTH && enabled) "已弹出系统蓝牙开启确认框" else "已打开系统控制，请在系统界面确认开关状态"
                } else "系统未提供可用控制入口"
            )
        }
        val action = when (kind) {
            RadioKind.WIFI -> if (enabled) PrivilegeAction.WIFI_ON else PrivilegeAction.WIFI_OFF
            RadioKind.BLUETOOTH -> if (enabled) PrivilegeAction.BLUETOOTH_ON else PrivilegeAction.BLUETOOTH_OFF
        }
        var commandFailure = ""
        withTimeoutOrNull(16_000L) {
            val verified = verifyRadioChange(
                enabled,
                command = {
                    if (route == Backend.PUBLIC) true else {
                        val result = command(action, route)
                        if (result.first != 0) commandFailure = result.second
                        result.first == 0
                    }
                },
                observe = { refresh(kind, route = route, expectedEpoch = expectedEpoch) },
                shouldContinue = { shouldCommitRadioRefresh(expectedEpoch, backendEpoch.get()) }
            )
            if (!verified.succeeded && commandFailure.isNotBlank()) verified.copy(message = commandFailure) else verified
        } ?: RadioControlResult(false, "控制等待超时，请刷新系统状态")
    }

    fun openOfficialControl(kind: RadioKind): Boolean = openOfficialControl(kind, wantEnable = null)

    @Suppress("MissingPermission")
    fun openOfficialControl(kind: RadioKind, wantEnable: Boolean?): Boolean = runCatchingCancellable {
        app.panelVisibilityRequests().close(app)
        if (kind == RadioKind.BLUETOOTH && wantEnable == true) {
            val hasBtConnect = Build.VERSION.SDK_INT < 31 ||
                ContextCompat.checkSelfPermission(app, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            if (hasBtConnect) {
                val requestOk = runCatchingCancellable {
                    app.startActivity(
                        Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }.isSuccess
                if (requestOk) return@runCatchingCancellable true
            }
        }
        val action = if (kind == RadioKind.WIFI && Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_WIFI
            else if (kind == RadioKind.WIFI) Settings.ACTION_WIFI_SETTINGS else Settings.ACTION_BLUETOOTH_SETTINGS
        app.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    }.getOrElse { failure ->
        SystemDiagnostics.warn(RuntimeLogCategory.PRIVILEGE, "RADIO_OFFICIAL_PANEL_FAIL", "打开系统无线设置($kind)失败", failure)
        false
    }
}

/**
 * Launches a fixed-watchdog root action on a detached supervisor scope so caller cancellation
 * immediately unblocks the caller (and releases any caller mutex) without cancelling the shared
 * authorized root broker.
 */
internal suspend fun <T> executeDetachedRootAction(
    detachedScope: CoroutineScope,
    action: suspend () -> T
): T {
    currentCoroutineContext().ensureActive()
    return detachedScope.async { action() }.await()
}
