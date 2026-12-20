package com.example.globalminusone

import android.os.Bundle
import android.Manifest
import android.content.Intent
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.lifecycleScope
import com.example.globalminusone.data.IconClickBehavior
import com.example.globalminusone.data.MinusOneRepository
import com.example.globalminusone.data.policy.Android17CompatPolicy
import com.example.globalminusone.data.policy.TabletAdaptiveUiPolicy
import com.example.globalminusone.data.state.SettingsThemeSlice
import com.example.globalminusone.service.OverlayService
import com.example.globalminusone.service.overlay.OverlayReconcileSignal
import com.example.globalminusone.service.overlay.OverlayStartOutcomeBus
import com.example.globalminusone.service.overlay.OverlayStartReceipt
import com.example.globalminusone.service.overlay.awaitOverlayStartReady
import com.example.globalminusone.service.overlay.shouldFinishSettingsOnReturn
import com.example.globalminusone.theme.SettingsTheme
import com.example.globalminusone.ui.collectStateSlice
import com.example.globalminusone.ui.settings.GlobalMinusOneMainApp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    // Activity receives these only after the focused view declines the key.
    // Use public callbacks rather than androidx.core's restricted dispatcher.
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean =
        com.example.globalminusone.service.overlay.isAndroid12CallFallback(
            android.os.Build.VERSION.SDK_INT, keyCode, event.action
        ) || super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (com.example.globalminusone.service.overlay.isAndroid12CallFallback(
                android.os.Build.VERSION.SDK_INT, keyCode, event.action
            )
        ) {
            return true
        }
        if (TabletAdaptiveUiPolicy.shouldDismissOnEscapeKeyUp(keyCode, isKeyUp = true, isCanceled = event.isCanceled)) {
            currentFocus?.clearFocus()
            if (onBackPressedDispatcher.hasEnabledCallbacks()) {
                onBackPressedDispatcher.onBackPressed()
                return true
            }
        }
        return super.onKeyUp(keyCode, event)
    }

    private lateinit var repository: MinusOneRepository
    private val navigationNonceGenerator = java.util.concurrent.atomic.AtomicLong(0L)
    private val navigationRequestState = androidx.compose.runtime.mutableStateOf<com.example.globalminusone.ui.settings.SettingsNavigationRequest?>(null)
    private val awaitingDirectOpenState = androidx.compose.runtime.mutableStateOf(false)
    private var pendingPanelTransitionJob: kotlinx.coroutines.Job? = null
    private var overlayBootstrapDispatchedOnCreate = false

    private fun nextNavigationNonce(): Long = navigationNonceGenerator.incrementAndGet()
    private fun finishPermissionRequest() {
        if (Settings.canDrawOverlays(this) && repository.state.value.triggerConfig.serviceEnabled) {
            OverlayService.start(this, OverlayService.ACTION_OPEN_PANEL)
        }
        finish()
    }
    private val bluetoothPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        Toast.makeText(this, if (granted) "已允许读取蓝牙状态，请再次点按开关" else "附近设备权限未授予，可使用系统蓝牙设置", Toast.LENGTH_SHORT).show()
        if (!granted) showPermissionSettings(android.Manifest.permission.BLUETOOTH_CONNECT) else finishPermissionRequest()
    }
    private fun requestBluetoothPermission() {
        OverlayService.start(this, OverlayService.ACTION_CLOSE_PANEL)
        if (android.os.Build.VERSION.SDK_INT >= 31) requestRuntimePermission(Manifest.permission.BLUETOOTH_CONNECT) {
            bluetoothPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
        }
        else finishPermissionRequest()
    }
    private fun requestRuntimePermission(permission: String, launch: () -> Unit) {
        if (androidx.core.content.ContextCompat.checkSelfPermission(this, permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            finishPermissionRequest()
        } else if (shouldShowRequestPermissionRationale(permission)) {
            android.app.AlertDialog.Builder(this).setTitle("允许所需权限")
                .setMessage("读取蓝牙状态需要附近设备权限；Android 13 及以上仍需在系统界面切换。")
                .setPositiveButton("继续") { _, _ -> launch() }
                .setNegativeButton("取消") { _, _ -> finishPermissionRequest() }
                .setOnCancelListener { finishPermissionRequest() }.show()
        } else launch()
    }
    private fun showPermissionSettings(permission: String) {
        if (shouldShowRequestPermissionRationale(permission)) { finishPermissionRequest(); return }
        android.app.AlertDialog.Builder(this).setTitle("权限未授予")
            .setMessage("可在应用设置中手动允许权限，也可以取消。")
            .setPositiveButton("应用设置") { _, _ ->
                runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName"))) }
                finish()
            }.setNegativeButton("取消") { _, _ -> finishPermissionRequest() }
            .setOnCancelListener { finishPermissionRequest() }.show()
    }
    override fun onResume() {
        super.onResume()
        if (!::repository.isInitialized) return
        val enabled = repository.state.value.triggerConfig.serviceEnabled
        val skipFirstBootstrap = overlayBootstrapDispatchedOnCreate
        overlayBootstrapDispatchedOnCreate = false
        if (!skipFirstBootstrap && enabled && Settings.canDrawOverlays(this)) {
            if (!repository.isOverlayServiceRunning.value) {
                OverlayService.start(this, silentOnReject = true)
            } else {
                OverlayReconcileSignal.request("activity_resume")
            }
        }
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.example.globalminusone.system.accessibility.AccessibilityKeepAliveManager.ensureAccessibilityAliveIfOptedIn(
                this@MainActivity, enabled, { com.example.globalminusone.service.GlobalAccessibilityService.instance != null },
                allowZombiePulse = true
            )
        }
    }

    override fun onStop() {
        if (::repository.isInitialized) repository.flushPendingPersistenceAsync()
        super.onStop()
    }

    private fun isForceSettingsIntent(intent: Intent?): Boolean {
        val requestedScreen = intent?.getStringExtra("open_screen")?.takeIf { it.isNotBlank() }
        return (intent?.getBooleanExtra("force_settings", false) ?: false) || requestedScreen != null
    }

    private fun tryDispatchDirectOverlayOpen(intent: Intent?, isFreshCreate: Boolean, fromNewIntent: Boolean = false): Boolean {
        val permissionRequest = intent?.action == ACTION_REQUEST_BLUETOOTH_PERMISSION
        val forceSettings = isForceSettingsIntent(intent)
        val state = repository.state.value
        val directOpenEnabled = if (fromNewIntent) {
            Android17CompatPolicy.shouldTriggerDirectOverlayOpenOnNewIntent(
                isPermissionRequest = permissionRequest,
                forceSettings = forceSettings,
                iconClickBehavior = state.advancedConfig.iconClickBehavior
            )
        } else {
            Android17CompatPolicy.shouldTriggerDirectOverlayOpen(
                isFreshCreate = isFreshCreate,
                isPermissionRequest = permissionRequest,
                forceSettings = forceSettings,
                iconClickBehavior = state.advancedConfig.iconClickBehavior
            )
        }
        val canOpenOverlay = Settings.canDrawOverlays(this) && state.triggerConfig.serviceEnabled
        if (!directOpenEnabled || !canOpenOverlay) return false

        val baselineSeq = OverlayStartOutcomeBus.currentSequence()
        val directReceipt = OverlayService.dispatch(this, OverlayService.ACTION_TOGGLE_PANEL)
        if (directReceipt == OverlayStartReceipt.ALREADY_SHOWN) {
            finish()
            return true
        }
        if (directReceipt == OverlayStartReceipt.REQUEST_ACCEPTED) {
            awaitingDirectOpenState.value = true
            pendingPanelTransitionJob?.cancel()
            pendingPanelTransitionJob = lifecycleScope.launch {
                val ready = awaitOverlayStartReady(
                    receipt = directReceipt,
                    baselineSequence = baselineSeq,
                    isAlreadyReady = { repository.isOverlayServiceRunning.value },
                    outcomeFlow = OverlayStartOutcomeBus.outcome
                )
                if (ready) {
                    if (!isFinishing && !isDestroyed) finish()
                } else {
                    awaitingDirectOpenState.value = false
                    Toast.makeText(this@MainActivity, "悬浮服务未能就绪，请在设置中检查后重试", Toast.LENGTH_SHORT).show()
                }
            }
            return true
        }
        return false
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val requestedScreen = intent.getStringExtra("open_screen")?.takeIf { it.isNotBlank() }
        com.example.globalminusone.ui.settings.SettingsNavigationPolicy.buildRequest(
            requestedScreen,
            ::nextNavigationNonce
        )?.let { request ->
            navigationRequestState.value = request
        }
        if (intent.action == ACTION_REQUEST_BLUETOOTH_PERMISSION) {
            pendingPanelTransitionJob?.cancel()
            awaitingDirectOpenState.value = false
            requestBluetoothPermission()
            return
        }
        if (!::repository.isInitialized) return
        if (tryDispatchDirectOverlayOpen(intent, isFreshCreate = true, fromNewIntent = true)) return
        pendingPanelTransitionJob?.cancel()
        awaitingDirectOpenState.value = false
    }
    companion object {
        const val ACTION_REQUEST_BLUETOOTH_PERMISSION = "com.example.globalminusone.action.REQUEST_BLUETOOTH_PERMISSION"
        private const val STATE_PENDING_NAV_SCREEN = "pending_nav_screen"
        private const val STATE_PENDING_NAV_NONCE = "pending_nav_nonce"
    }

    override fun onSaveInstanceState(outState: Bundle) {
        navigationRequestState.value?.let { req ->
            outState.putString(STATE_PENDING_NAV_SCREEN, req.screen)
            outState.putLong(STATE_PENDING_NAV_NONCE, req.nonce)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        repository = MinusOneRepository.getInstance(this)
        val permissionRequest = intent?.action == ACTION_REQUEST_BLUETOOTH_PERMISSION
        if (permissionRequest && savedInstanceState == null) {
            requestBluetoothPermission()
        }

        val requestedScreen = intent?.getStringExtra("open_screen")?.takeIf { it.isNotBlank() }
        if (savedInstanceState == null) {
            com.example.globalminusone.ui.settings.SettingsNavigationPolicy.buildRequest(
                requestedScreen,
                ::nextNavigationNonce
            )?.let { request ->
                navigationRequestState.value = request
            }
        } else {
            val savedScreen = savedInstanceState.getString(STATE_PENDING_NAV_SCREEN)?.takeIf { it.isNotBlank() }
            val savedNonce = savedInstanceState.getLong(STATE_PENDING_NAV_NONCE, 0L)
            if (savedScreen != null && savedNonce > 0L) {
                navigationNonceGenerator.accumulateAndGet(savedNonce, ::maxOf)
                navigationRequestState.value = com.example.globalminusone.ui.settings.SettingsNavigationRequest(
                    screen = savedScreen,
                    nonce = savedNonce
                )
            }
        }
        val state = repository.state.value
        val hasOverlayPermission = Settings.canDrawOverlays(this)

        // 支持点击桌面图标行为：直接呼出负一屏或进入设置（配置重建时不重复触发）
        val directOpenAccepted = tryDispatchDirectOverlayOpen(intent, isFreshCreate = savedInstanceState == null)
        if (isFinishing) return

        // 若已获得悬浮窗权限且服务主开关已开启，自动启动常驻边缘手势服务
        if (!directOpenAccepted && !permissionRequest && hasOverlayPermission && state.triggerConfig.serviceEnabled) {
            overlayBootstrapDispatchedOnCreate = true
            OverlayService.start(this)
        } else if (directOpenAccepted) {
            overlayBootstrapDispatchedOnCreate = true
        }

        enableEdgeToEdge()
        setContent {
            if (!Android17CompatPolicy.shouldRenderMainSettingsContent(awaitingDirectOpenState.value)) {
                androidx.compose.foundation.layout.Box(modifier = Modifier.fillMaxSize())
                return@setContent
            }
            com.example.globalminusone.ui.RepositoryPersistenceFeedback(repository)
            val themeSlice by repository.collectStateSlice {
                SettingsThemeSlice(
                    followSystemTheme = it.advancedConfig.settingsFollowSystemTheme,
                    darkMode = it.advancedConfig.settingsDarkMode,
                    useDynamicColor = it.appearanceConfig.useDynamicColor
                )
            }
            val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
            val darkMode = if (themeSlice.followSystemTheme) systemDark else themeSlice.darkMode
            SideEffect {
                val barStyle = if (darkMode) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
            }
            SettingsTheme(
                darkTheme = darkMode,
                dynamicColor = themeSlice.useDynamicColor
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    GlobalMinusOneMainApp(
                        repository = repository,
                        initialScreen = null,
                        navigationRequest = navigationRequestState.value,
                        onConsumeNavigationRequest = { consumedNonce ->
                            if (navigationRequestState.value?.nonce == consumedNonce) {
                                navigationRequestState.value = null
                                intent?.removeExtra("open_screen")
                            }
                        },
                        onReturnToPanel = {
                            val canOpen = Settings.canDrawOverlays(this) &&
                                repository.state.value.triggerConfig.serviceEnabled
                            if (!canOpen) {
                                Toast.makeText(this, "请先授予悬浮窗权限并开启服务", Toast.LENGTH_SHORT).show()
                            } else {
                                pendingPanelTransitionJob?.cancel()
                                val baselineSeq = OverlayStartOutcomeBus.currentSequence()
                                val receipt = OverlayService.dispatch(this, OverlayService.ACTION_OPEN_PANEL)
                                pendingPanelTransitionJob = lifecycleScope.launch {
                                    val ready = awaitOverlayStartReady(
                                        receipt = receipt,
                                        baselineSequence = baselineSeq,
                                        isAlreadyReady = { repository.isOverlayServiceRunning.value },
                                        outcomeFlow = OverlayStartOutcomeBus.outcome
                                    )
                                    if (shouldFinishSettingsOnReturn(canOpen, receipt, windowsReady = ready)) {
                                        if (!isFinishing && !isDestroyed) finish()
                                    } else {
                                        Toast.makeText(this@MainActivity, "未能呼出负一屏面板，请重试", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}
